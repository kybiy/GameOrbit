import br.com.gameorbit.Game;
import br.com.gameorbit.Library;
import br.com.gameorbit.Session;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Synthetic data for scripts/installer-lifecycle-test.ps1 (disposable CI runner only). Run with the
 * installed app's jars on the classpath: java -cp "<app>\app\*" LifecycleFixture.java <mode> ...
 *
 *   seed <dataDir> <expected>        library with games, playtime, sessions, favorites, preferences,
 *                                    custom artwork, backups, migration marker and a random test
 *                                    SteamGridDB key sealed with the runner user's DPAPI
 *   verify <dataDir> <expected>      every table and file is identical and the key still decrypts
 *   verify-copy <recovery> <expected> the same for the newest verified recovery copy
 *   verify-migrated <dataDir> <expected> <schema> <skip>
 *                                    after a version with a newer database schema opened the data: the schema is
 *                                    <schema>, everything recorded before is identical except <skip> ("-" = nothing),
 *                                    the new tables are empty and the one automatic backup made before the
 *                                    migration still has the old schema and the old content
 *   refused <dataDir>                 the app on the classpath refuses the (newer) database and leaves it unchanged
 *
 * "seed" accepts "quiet" after <expected>: no scan at start and no network, for the isolated local test.
 *
 * Only digests are written or printed; the test key itself never leaves this process.
 */
public final class LifecycleFixture {
    private static final String KEY = "gridDbKey";

    public static void main(String[] a) throws Exception {
        switch (a[0]) {
            case "seed" -> seed(Path.of(a[1]), Path.of(a[2]), a.length > 3 && a[3].equals("quiet"));
            case "verify" -> exit(verify(Path.of(a[1]), Path.of(a[2])));
            case "verify-copy" -> exit(verify(newestVerifiedCopy(Path.of(a[1])).resolve("data"), Path.of(a[2])));
            case "snapshot" -> writeExpected(Path.of(a[1]), Path.of(a[2]), null);
            case "hold-wal" -> holdWal(Path.of(a[1]), Path.of(a[2]), Integer.parseInt(a[3]));
            case "absent" -> absent(Path.of(a[1]), a[2]);
            // verify-except <data> <expected> <table,...>: everything else must match (tables a running app may change)
            // Names are tables ("session") or single settings ("setting.update.lastCheck"); a listed setting is
            // also left out of the whole-table digest of "setting", which is then compared without it.
            case "verify-except" -> exit(verifyExcept(Path.of(a[1]), Path.of(a[2]), a[3]));
            case "verify-copy-except" -> exit(verifyExcept(newestVerifiedCopy(Path.of(a[1])).resolve("data"), Path.of(a[2]), a[3]));
            case "verify-migrated" -> exit(verifyMigrated(Path.of(a[1]), Path.of(a[2]), a[3], a[4]));
            case "refused" -> refused(Path.of(a[1]));
            case "played" -> played(Path.of(a[1]), a[2], Long.parseLong(a[3]));
            default -> throw new IllegalArgumentException(a[0]);
        }
    }

    /**
     * Writes a change that stays only in the WAL (no checkpoint) and keeps the connection open for
     * {@code seconds}, as a running app would, so an upgrade happens with uncommitted-to-main-file data.
     * The expected digests are rewritten to include that change.
     */
    private static void holdWal(Path data, Path expected, int seconds) throws Exception {
        Properties old = new Properties();
        try (var in = Files.newInputStream(expected)) { old.load(in); }
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + data.resolve("library.db")); var st = c.createStatement()) {
            st.execute("PRAGMA journal_mode=WAL");
            st.execute("PRAGMA wal_autocheckpoint=0");
            st.executeUpdate("INSERT OR REPLACE INTO setting VALUES('lifecycle.walMarker','" + UUID.randomUUID() + "')");
            st.executeUpdate("UPDATE game SET seconds=seconds+77 WHERE id='steam:620'");
            long wal = Files.size(data.resolve("library.db-wal"));
            if (wal == 0) throw new IllegalStateException("the change is not in the WAL");
            writeExpected(data, expected, old.getProperty("keyDigest"));
            System.out.println("HOLDING wal bytes=" + wal);
            System.out.flush();
            Thread.sleep(seconds * 1000L);
        }
    }

    /** Expected digests from the current state (the key digest comes from decrypting a copy, or is given). */
    private static void writeExpected(Path data, Path expected, String keyDigest) throws Exception {
        Properties p = snapshot(data);
        p.remove("sealed");
        p.setProperty("sealedDigest", sha(sealedValue(data)));
        p.setProperty("keyDigest", keyDigest != null ? keyDigest : sha(decryptedFromACopy(data)));
        try (var out = Files.newOutputStream(expected)) { p.store(out, "lifecycle expected digests (no secrets)"); }
        System.out.println("snapshot " + p.size() + " digests");
    }

    /** Fails if the data folder's database holds that game (used to prove stale GameShelf data was not imported). */
    /**
     * played <data> <gameId> <sinceEpochMillis>: prints the seconds recorded for the game in sessions that
     * started at or after the given time, read from a copy (never writes the data folder). Exit 1 if none.
     */
    private static void played(Path data, String gameId, long since) throws Exception {
        Path tmp = Files.createTempDirectory("gameorbit-played-");
        try {
            for (String f : List.of("library.db", "library.db-wal", "library.db-shm")) {
                if (Files.isRegularFile(data.resolve(f))) Files.copy(data.resolve(f), tmp.resolve(f));
            }
            try (var c = DriverManager.getConnection("jdbc:sqlite:" + tmp.resolve("library.db")); var st = c.createStatement()) {
                String integrity;
                try (var r = st.executeQuery("PRAGMA integrity_check")) { r.next(); integrity = r.getString(1); }
                String table = null;
                try (var r = st.executeQuery("SELECT name FROM sqlite_master WHERE type='table' AND name LIKE '%session%' ORDER BY name")) { if (r.next()) table = r.getString(1); }
                if (table == null) { System.out.println("no session table"); System.exit(1); }
                List<String> cols = new ArrayList<>();
                try (var r = st.executeQuery("PRAGMA table_info(\"" + table + "\")")) { while (r.next()) cols.add(r.getString("name")); }
                String game = cols.stream().filter(x -> x.toLowerCase().contains("game")).findFirst().orElseThrow();
                String start = cols.stream().filter(x -> x.toLowerCase().startsWith("start")).findFirst().orElseThrow();
                String secs = cols.stream().filter(x -> x.toLowerCase().contains("second") || x.toLowerCase().contains("duration")).findFirst().orElseThrow();
                try (var ps = c.prepareStatement("SELECT COUNT(*), COALESCE(SUM(\"" + secs + "\"),0) FROM \"" + table + "\" WHERE \"" + game + "\"=? AND \"" + start + "\">=?")) {
                    ps.setString(1, gameId);
                    ps.setLong(2, since / 1000); // the app stores session times in epoch seconds
                    try (var r = ps.executeQuery()) {
                        r.next();
                        System.out.println("sessions=" + r.getLong(1) + " seconds=" + r.getLong(2) + " integrity=" + integrity);
                        if (r.getLong(1) == 0 || !"ok".equals(integrity)) System.exit(1);
                    }
                }
            }
        } finally {
            try (var w = Files.walk(tmp)) { for (Path p : w.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p); }
        }
    }

    private static void absent(Path data, String gameId) throws Exception {
        if (!Files.isRegularFile(data.resolve("library.db"))) { System.out.println("OK (no database)"); return; }
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + data.resolve("library.db")); var st = c.createStatement();
             var r = st.executeQuery("SELECT count(*) FROM game WHERE id='" + gameId.replace("'", "") + "'")) {
            r.next();
            if (r.getInt(1) != 0) { System.out.println("PRESENT " + gameId); System.exit(1); }
        }
        System.out.println("OK (absent)");
    }

    private static final List<String> SCHEMA_3_TABLES = List.of("collection", "collection_game", "game_meta");

    private static List<String> verifyMigrated(Path data, Path expected, String schema, String skip) throws Exception {
        Properties want = new Properties();
        try (var in = Files.newInputStream(expected)) { want.load(in); }
        String from = want.getProperty("schema");
        if (from.equals(schema)) throw new IllegalStateException("the expected data already has schema " + schema + ": nothing to migrate");
        String also = skip.equals("-") ? "" : "," + skip;
        List<String> problems = new ArrayList<>(verifyExcept(data, expected, "schema" + also));
        Properties got = snapshot(data);
        if (!schema.equals(got.getProperty("schema"))) problems.add("schema " + got.getProperty("schema") + ", expected " + schema);
        for (String t : SCHEMA_3_TABLES) {
            String rows = got.getProperty("table." + t);
            if (rows == null || !rows.startsWith("0:")) problems.add("new table " + t + ": " + (rows == null ? "missing" : "not empty"));
        }
        List<Path> backups;
        try (var files = Files.list(data)) {
            backups = files.filter(f -> f.getFileName().toString().matches("library-before-schema-v" + schema + "-from-v" + from + "-.*\\.db")).toList();
        }
        if (backups.size() != 1) { problems.add("backups made before the migration: " + backups.size() + ", expected 1"); return problems; }
        Path tmp = Files.createTempDirectory("gameorbit-backup-");
        try {
            Files.copy(backups.getFirst(), tmp.resolve("library.db"));
            // "schema" is compared here: the backup must still be the old database.
            for (String p : verifyExcept(tmp, expected, skip)) if (!p.startsWith("file.")) problems.add("backup: " + p);
            Properties old = snapshot(tmp);
            for (String t : SCHEMA_3_TABLES) if (old.containsKey("table." + t)) problems.add("backup: already has table " + t);
        } finally {
            try (var w = Files.walk(tmp)) { for (Path p : w.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p); }
        }
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + data.resolve("library.db")); var st = c.createStatement();
             var r = st.executeQuery("SELECT (SELECT count(*) FROM game), (SELECT count(*) FROM session), (SELECT sum(seconds) FROM game)")) {
            r.next();
            System.out.println("schema " + from + " -> " + got.getProperty("schema") + "; games=" + r.getLong(1) + " sessions=" + r.getLong(2)
                    + " seconds=" + r.getLong(3) + " integrity=" + got.getProperty("integrity"));
        }
        return problems;
    }

    private static void refused(Path data) throws Exception {
        String before = sha(Files.readAllBytes(data.resolve("library.db")));
        String error = "";
        try { new Library(data.resolve("library.properties")); } catch (Exception e) { error = e.getClass().getSimpleName(); }
        boolean same = before.equals(sha(Files.readAllBytes(data.resolve("library.db"))));
        System.out.println("error=" + error + " unchanged=" + same);
        if (!error.equals("UnsupportedSchemaException") || !same) System.exit(1);
    }

    private static void exit(List<String> problems) {
        if (problems.isEmpty()) { System.out.println("OK"); return; }
        problems.forEach(p -> System.out.println("MISMATCH " + p));
        System.exit(1);
    }

    private static void seed(Path data, Path expected, boolean quiet) throws Exception {
        Files.createDirectories(data);
        Library lib = new Library(data.resolve("library.properties"));
        lib.add(new Game("steam:620", "Portal 2", "Steam", "C:/Games/Portal 2", "", "steam://rungameid/620", true, "", 5400, true));
        lib.add(new Game("minecraft:java", "Minecraft", "Minecraft", "", "", "", true, "", 3600, false));
        lib.add(new Game("custom:1", "Lifecycle Test Game", "Custom", "C:/Games/Test", "C:/Games/Test/test.exe", "", true, "", 120, true));
        // Added by the user (manual): kept and tracked while its executable exists, which the running-upgrade
        // scenarios provide. A launcher game like custom:1 is dropped when no launcher reports it.
        lib.add(new Game("local:lifecycle", "Tracked Test Game", "Local", "C:/Games/Tracked", "C:/Games/Tracked/tracked.exe", "", true, "", 0, false));
        lib.checkpoint(new Session("s1", "steam:620", 1_700_000_000_000L, 1_700_000_900_000L, 900), 900);
        lib.checkpoint(new Session("s2", "minecraft:java", 1_700_001_000_000L, 1_700_001_600_000L, 600), 600);
        lib.settingValue("language", "pt-BR");
        lib.settingValue("accent", "#63b7aa");
        lib.settingValue("startMinimized", "true");
        lib.settingValue("startup.minimized", "true");   // "Start with Windows" opens in the tray
        lib.settingValue("customSearchDirs", "D:/MoreGames");
        lib.settingValue("cover.steam:620", "lifecycle-cover.png");
        lib.settingValue("minecraft.ownership", "owned-test");
        if (quiet) {
            lib.settingValue("scanOnStart", "false");
            lib.settingValue("offline", "true");
            lib.settingValue("update.auto", "false");
        }
        String testKey = "lifecycle-test-" + UUID.randomUUID();
        lib.settingValue(KEY, testKey);
        lib.save();
        Files.createDirectories(data.resolve("cache"));
        Files.write(data.resolve("cache/lifecycle-cover.png"), new byte[]{(byte) 0x89, 'P', 'N', 'G', 1, 2, 3});
        Files.createDirectories(data.resolve("backups"));
        Files.writeString(data.resolve("backups/library-before-test.db"), "synthetic backup");
        Files.writeString(data.resolve(".migrated-from-gameshelf"), "migratedAt=2026-11-26T12:00:00Z\n");

        Properties p = snapshot(data);
        if (!p.getProperty("sealed", "").startsWith("dpapi:")) throw new IllegalStateException("the test key was not sealed");
        p.remove("sealed");
        p.setProperty("sealedDigest", sha(sealedValue(data)));
        p.setProperty("keyDigest", sha(testKey));
        try (var out = Files.newOutputStream(expected)) { p.store(out, "lifecycle expected digests (no secrets)"); }
        System.out.println("seeded " + p.size() + " digests");
    }

    private static List<String> verifyExcept(Path data, Path expected, String list) throws Exception {
        List<String> skip = List.of(list.split(","));
        List<String> settings = skip.stream().filter(s -> s.startsWith("setting.")).toList();
        List<String> problems = new ArrayList<>(verify(data, expected).stream()
                .filter(n -> !skip.contains(n.replaceFirst("^table\\.", "")) && !skip.contains(n)).toList());
        if (!settings.isEmpty() && problems.remove("table.setting")) {
            // The table digest includes the skipped settings: compare the set of setting names instead
            // (each value is still compared through its own setting.* digest above).
            Properties want = new Properties();
            try (var in = Files.newInputStream(expected)) { want.load(in); }
            Properties got = snapshot(data);
            var wantNames = new TreeMap<>(want).keySet().stream().map(Object::toString).filter(k -> k.startsWith("setting.") && !settings.contains(k)).toList();
            var gotNames = new TreeMap<>(got).keySet().stream().map(Object::toString).filter(k -> k.startsWith("setting.") && !settings.contains(k)).toList();
            if (!wantNames.equals(gotNames)) problems.add("setting names: " + gotNames.stream().filter(k -> !wantNames.contains(k)).toList()
                    + " added, " + wantNames.stream().filter(k -> !gotNames.contains(k)).toList() + " removed");
        }
        return problems;
    }

    private static List<String> verify(Path data, Path expected) throws Exception {
        Properties want = new Properties();
        try (var in = Files.newInputStream(expected)) { want.load(in); }
        Properties got = snapshot(data);
        got.remove("sealed");
        got.setProperty("sealedDigest", sha(sealedValue(data)));
        got.setProperty("keyDigest", sha(decryptedFromACopy(data)));
        List<String> problems = new ArrayList<>();
        for (String name : new TreeMap<>(Map.copyOf(want)).keySet().stream().map(Object::toString).toList()) {
            if (!want.getProperty(name).equals(got.getProperty(name))) problems.add(name);
        }
        return problems;
    }

    /** Digest of every table and of every user file (logs, lock and live database files excluded). */
    private static Properties snapshot(Path data) throws Exception {
        Properties p = new Properties();
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + data.resolve("library.db")); var st = c.createStatement()) {
            List<String> tables = new ArrayList<>();
            try (var r = st.executeQuery("SELECT name FROM sqlite_master WHERE type='table' ORDER BY name")) { while (r.next()) tables.add(r.getString(1)); }
            for (String t : tables) {
                List<String> rows = new ArrayList<>();
                try (var r = st.executeQuery("SELECT * FROM \"" + t + "\"")) {
                    int n = r.getMetaData().getColumnCount();
                    while (r.next()) {
                        StringBuilder row = new StringBuilder();
                        for (int i = 1; i <= n; i++) row.append(r.getString(i)).append('\u0001');
                        rows.add(row.toString());
                    }
                }
                rows.sort(null);
                p.setProperty("table." + t, rows.size() + ":" + sha(String.join("\n", rows)));
                if (t.equals("setting")) {
                    // One digest per setting as well, so a mismatch names the setting (values stay hashed).
                    try (var r = st.executeQuery("SELECT name, value FROM setting")) {
                        while (r.next()) p.setProperty("setting." + r.getString(1), sha(String.valueOf(r.getString(2))));
                    }
                }
            }
            try (var r = st.executeQuery("PRAGMA integrity_check")) { r.next(); p.setProperty("integrity", r.getString(1)); }
            try (var r = st.executeQuery("PRAGMA user_version")) { r.next(); p.setProperty("schema", r.getString(1)); }
        }
        p.setProperty("sealed", sealedValue(data));
        try (var files = Files.walk(data)) {
            for (Path f : files.filter(Files::isRegularFile).sorted().toList()) {
                String rel = data.relativize(f).toString().replace('\\', '/');
                if (rel.startsWith("logs/") || rel.startsWith("library.db") || rel.equals("instance.lock")) continue;
                if (rel.startsWith("app/") || rel.startsWith("runtime/") || rel.equals("GameOrbit.exe")) continue; // Beta 1 program files
                p.setProperty("file." + rel, sha(Files.readAllBytes(f)));
            }
        }
        return p;
    }

    private static String sealedValue(Path data) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + data.resolve("library.db")); var st = c.createStatement();
             var r = st.executeQuery("SELECT value FROM setting WHERE name='" + KEY + "'")) {
            return r.next() ? r.getString(1) : "";
        }
    }

    /** Opens a temporary copy through the app's own code, so verifying never writes to the data folder. */
    private static String decryptedFromACopy(Path data) throws Exception {
        Path tmp = Files.createTempDirectory("gameorbit-lifecycle-");
        try {
            for (String f : List.of("library.db", "library.db-wal", "library.db-shm")) {
                if (Files.isRegularFile(data.resolve(f))) Files.copy(data.resolve(f), tmp.resolve(f));
            }
            return new Library(tmp.resolve("library.properties")).setting(KEY, "");
        } finally {
            try (var w = Files.walk(tmp)) { for (Path p : w.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p); }
        }
    }

    private static Path newestVerifiedCopy(Path recovery) throws Exception {
        try (var dirs = Files.list(recovery)) {
            for (Path d : dirs.sorted((x, y) -> y.getFileName().toString().compareTo(x.getFileName().toString())).toList()) {
                Path m = d.resolve("recovery-manifest.properties");
                if (!Files.isRegularFile(m)) continue;
                Properties p = new Properties();
                try (var in = Files.newInputStream(m)) { p.load(in); }
                if ("verified".equals(p.getProperty("status"))) return d;
            }
        }
        throw new IllegalStateException("no verified recovery copy in " + recovery);
    }

    private static String sha(String s) throws Exception { return sha(s.getBytes(StandardCharsets.UTF_8)); }

    private static String sha(byte[] b) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); }
}
