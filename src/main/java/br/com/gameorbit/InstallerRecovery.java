package br.com.gameorbit;

import br.com.gameorbit.service.diagnostics.AppLogger;
import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

/**
 * Installer steps run headless by the installed GameOrbit.exe (see scripts/new-installer-resources.ps1).
 *
 * <p>{@code --installer-recovery-copy}: before the previous version is removed, copies the data folder
 * ({@code %LOCALAPPDATA%\GameOrbit}) to {@code %LOCALAPPDATA%\GameOrbit-recovery\<time>-<id>\data}, outside
 * every installation folder, and verifies it. The database is copied with {@code VACUUM INTO}: one
 * consistent file that includes committed WAL contents; the SteamGridDB key is copied as stored (DPAPI-sealed,
 * never decrypted). Other files are hashed while read and the copy is hashed again. Program files that
 * installers up to Beta 1 put in the data folder are skipped. A copy is "verified" only when its manifest
 * is written, which is the last step. Exit code 1 (any failure) makes the installer roll back before
 * touching the previous version.
 *
 * <p>{@code --installer-finish-upgrade}: after the previous version is removed, program files it left in the
 * data folder are removed ({@link #removeLeftoverProgram}) and a "Start with Windows"
 * entry that pointed to it now points to this executable (see {@link StartupRegistration#repairAfterInstall}).
 */
final class InstallerRecovery {
    static final String COPY_FLAG = "--installer-recovery-copy";
    static final String FINISH_FLAG = "--installer-finish-upgrade";
    static final String RECOVERY_DIR = "GameOrbit-recovery";
    static final String MANIFEST = "recovery-manifest.properties";
    static final String DATA = "data";
    /** Verified copies kept; older ones are deleted only after a new copy is verified. */
    static final int KEEP = 3;
    /** Top-level entries that are not user data: program files of installers up to Beta 1, the lock, the live database. */
    static final Set<String> NOT_COPIED_AS_FILES = Set.of("app", "runtime", "gameorbit.exe", "gameorbit.ico",
            "instance.lock", "library.db", "library.db-wal", "library.db-shm", "library.db-journal");
    private static final long SPACE_MARGIN = 64L * 1024 * 1024;
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private InstallerRecovery() {}

    enum Status { NOTHING_TO_COPY, VERIFIED, FAILED }

    record Result(Status status, Path copy, String detail) {}

    /** Free space of the volume that holds a folder; replaceable in tests. */
    interface Space { long usable(Path dir) throws IOException; }

    static int runCopy(List<String> args) {
        Path localAppData = DirectLaunchUninstall.pathAfter(args, "--localappdata", System.getenv("LOCALAPPDATA"));
        if (localAppData == null) return 1;
        Path data = localAppData.resolve("GameOrbit");
        Result r = createVerifiedCopy(data, localAppData.resolve(RECOVERY_DIR), Clock.systemUTC(),
                dir -> Files.getFileStore(dir).getUsableSpace());
        log(data, r.status() == Status.FAILED, "Installer recovery copy: " + r.status()
                + (r.copy() == null ? "" : " " + r.copy()) + (r.detail().isEmpty() ? "" : " (" + r.detail() + ")"));
        if (r.status() == Status.FAILED && args.contains("--ui")) showFailure(localAppData.resolve(RECOVERY_DIR), r.detail());
        return r.status() == Status.FAILED ? 1 : 0;
    }

    static int runFinishUpgrade(List<String> args) {
        Path localAppData = DirectLaunchUninstall.pathAfter(args, "--localappdata", System.getenv("LOCALAPPDATA"));
        if (localAppData == null) return 0;
        Path data = localAppData.resolve("GameOrbit");
        Path exe = StartupRegistration.packagedExecutable(System.getProperty("jpackage.app-path")).orElse(null);
        if (exe != null) {
            List<String> removed = removeLeftoverProgram(data, exe.getParent());
            if (!removed.isEmpty()) log(data, false, "Installer removed the previous program files from the data folder: " + removed);
        }
        try {
            StartupRegistration startup = StartupRegistration.forCurrentProcess();
            var repair = startup.repairAfterInstall(data);
            log(data, false, "Installer startup entry: " + repair);
        } catch (IOException | RuntimeException | LinkageError e) {
            log(data, true, "Installer startup entry not checked: " + e.getClass().getSimpleName());
        }
        return 0; // never blocks the installation; the app repairs a stale entry at its next start
    }

    /**
     * At app start: finishes {@link #removeLeftoverProgram} when the installer could not (Beta 1 was running
     * during the upgrade, so its files were in use). Only for the installed app, running from
     * {@code %LOCALAPPDATA%\Programs\GameOrbit}: the upgrade that installed it already removed Beta 1, so the
     * files in the data folder belong to no installed product. A portable copy never removes anything.
     */
    static List<String> finishLeftoverRemoval(Path localAppData, Path exe) {
        if (localAppData == null || exe == null || exe.getParent() == null) return List.of();
        Path installed = localAppData.resolve("Programs").resolve("GameOrbit").toAbsolutePath().normalize();
        if (!exe.toAbsolutePath().normalize().getParent().toString().equalsIgnoreCase(installed.toString())) return List.of();
        Path data = localAppData.resolve("GameOrbit");
        List<String> removed = removeLeftoverProgram(data, installed);
        if (!removed.isEmpty()) log(data, false, "Removed the previous program files left in the data folder: " + removed);
        return removed;
    }

    /** The program files installers up to Beta 1 put at the top of the data folder (jpackage layout). */
    static final List<String> LEFTOVER_PROGRAM = List.of("GameOrbit.exe", "app", "runtime");

    /**
     * Installers up to Beta 1 put the program in the data folder. Their components have the same ids as
     * this version's (jpackage derives them from relative paths), so Windows Installer may keep those files
     * when the previous version is removed after this one is installed. Removes exactly those three entries,
     * each only when it is itself program content ({@link #isProgramEntry}), and only when this program runs
     * from another folder. If the previous version was running, its uninstall removes only the unlocked files
     * (such as {@code app\GameOrbit.cfg}); the locked jars, runtime and launcher are still recognized.
     * Links and junctions are never followed; user data is never touched.
     */
    static List<String> removeLeftoverProgram(Path data, Path currentProgramDir) {
        List<String> removed = new ArrayList<>();
        if (currentProgramDir == null || !Files.isDirectory(data, LinkOption.NOFOLLOW_LINKS)) return removed;
        if (inside(currentProgramDir, data) || inside(data, currentProgramDir)) return removed;
        for (String name : LEFTOVER_PROGRAM) {
            Path p = data.resolve(name);
            if (!isProgramEntry(p, name)) continue;
            try {
                BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (a.isSymbolicLink() || a.isOther()) continue;
                if (a.isDirectory()) deleteTree(p); else Files.delete(p);
                if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) removed.add(name);
            } catch (IOException | RuntimeException ignored) {
                // Missing or in use: left as is; it is not user data either way.
            }
        }
        return removed;
    }

    /**
     * {@code app}: holds {@code GameOrbit.cfg} or a jar. {@code runtime}: holds a Java runtime marker
     * ({@code release}, {@code lib\modules} or {@code bin\server\jvm.dll}). {@code GameOrbit.exe}: a Windows
     * executable ("MZ"). Anything else with those names is left alone.
     */
    static boolean isProgramEntry(Path p, String name) {
        try {
            BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (a.isSymbolicLink() || a.isOther()) return false;
            return switch (name) {
                case "app" -> a.isDirectory() && (Files.isRegularFile(p.resolve("GameOrbit.cfg"), LinkOption.NOFOLLOW_LINKS)
                        || hasJar(p));
                case "runtime" -> a.isDirectory() && (Files.isRegularFile(p.resolve("release"), LinkOption.NOFOLLOW_LINKS)
                        || Files.isRegularFile(p.resolve("lib").resolve("modules"), LinkOption.NOFOLLOW_LINKS)
                        || Files.isRegularFile(p.resolve("bin").resolve("server").resolve("jvm.dll"), LinkOption.NOFOLLOW_LINKS));
                case "GameOrbit.exe" -> a.isRegularFile() && startsWithMz(p);
                default -> false;
            };
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static boolean hasJar(Path app) throws IOException {
        try (var s = Files.newDirectoryStream(app, "*.jar")) {
            for (Path j : s) if (Files.isRegularFile(j, LinkOption.NOFOLLOW_LINKS)) return true;
        }
        Path lib = app.resolve("lib");
        if (!Files.isDirectory(lib, LinkOption.NOFOLLOW_LINKS)) return false;
        try (var s = Files.newDirectoryStream(lib, "*.jar")) {
            for (Path j : s) if (Files.isRegularFile(j, LinkOption.NOFOLLOW_LINKS)) return true;
        }
        return false;
    }

    private static boolean startsWithMz(Path f) throws IOException {
        try (InputStream in = Files.newInputStream(f)) {
            return in.read() == 'M' && in.read() == 'Z';
        }
    }

    static Result createVerifiedCopy(Path data, Path recoveryRoot, Clock clock, Space space) {
        Path copy = null;
        try {
            if (!Files.isDirectory(data, LinkOption.NOFOLLOW_LINKS)) return new Result(Status.NOTHING_TO_COPY, null, "");
            List<Path> entries = userEntries(data);
            Path db = data.resolve("library.db");
            boolean hasDb = Files.isRegularFile(db, LinkOption.NOFOLLOW_LINKS);
            if (!hasDb && entries.isEmpty()) return new Result(Status.NOTHING_TO_COPY, null, "");
            if (inside(recoveryRoot, data)) return new Result(Status.FAILED, null, "recovery folder inside the data folder");

            long needed = SPACE_MARGIN + (hasDb ? Files.size(db) : 0) + sizeOf(entries);
            Files.createDirectories(recoveryRoot);
            if (space.usable(recoveryRoot) < needed) return new Result(Status.FAILED, null, "not enough disk space");

            copy = recoveryRoot.resolve(TS.format(clock.instant()) + "-" + UUID.randomUUID().toString().substring(0, 8));
            Path target = copy.resolve(DATA);
            Files.createDirectories(target);
            Properties manifest = new Properties();
            if (hasDb) copyDatabase(db, target.resolve("library.db"), manifest);
            List<String> hashes = new ArrayList<>();
            long[] totals = new long[2];
            for (Path entry : entries) copyTree(data, entry, target, hashes, totals);
            Files.write(copy.resolve("files.sha256"), hashes, StandardCharsets.UTF_8);
            manifest.setProperty("status", "verified");
            manifest.setProperty("created", clock.instant().toString());
            manifest.setProperty("source", data.toString());
            manifest.setProperty("files", Long.toString(totals[0]));
            manifest.setProperty("bytes", Long.toString(totals[1]));
            Path tmp = copy.resolve(MANIFEST + ".tmp");
            try (OutputStream out = Files.newOutputStream(tmp)) { manifest.store(out, "GameOrbit recovery copy (no secrets)"); }
            Files.move(tmp, copy.resolve(MANIFEST), java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            prune(recoveryRoot, copy);
            return new Result(Status.VERIFIED, copy, "");
        } catch (IOException | SQLException | RuntimeException e) {
            if (copy != null) deleteTree(copy);
            String why = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return new Result(Status.FAILED, null, why.length() > 200 ? why.substring(0, 200) : why);
        }
    }

    /** True when a folder holds a copy whose manifest says it was verified. */
    static boolean isVerifiedCopy(Path dir) {
        Path m = dir.resolve(MANIFEST);
        if (!Files.isRegularFile(m)) return false;
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(m)) { p.load(in); } catch (IOException e) { return false; }
        return "verified".equals(p.getProperty("status")) && Files.isDirectory(dir.resolve(DATA));
    }

    /** Verified copies, newest first. */
    static List<Path> verifiedCopies(Path recoveryRoot) {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(recoveryRoot)) return out;
        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(recoveryRoot)) {
            for (Path d : dirs) if (Files.isDirectory(d, LinkOption.NOFOLLOW_LINKS) && isVerifiedCopy(d)) out.add(d);
        } catch (IOException e) {
            return out;
        }
        out.sort(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed());
        return out;
    }

    private static List<Path> userEntries(Path data) throws IOException {
        List<Path> out = new ArrayList<>();
        try (DirectoryStream<Path> s = Files.newDirectoryStream(data)) {
            for (Path p : s) {
                if (Files.isSymbolicLink(p)) continue;
                if (!NOT_COPIED_AS_FILES.contains(p.getFileName().toString().toLowerCase(Locale.ROOT))) out.add(p);
            }
        }
        out.sort(Comparator.naturalOrder());
        return out;
    }

    private static long sizeOf(List<Path> entries) throws IOException {
        long[] total = {0};
        for (Path e : entries) {
            Files.walkFileTree(e, new SimpleFileVisitor<>() {
                @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) {
                    if (a.isRegularFile()) total[0] += a.size();
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        return total[0];
    }

    /** Consistent snapshot (committed WAL pages included), verified against the live database. */
    private static void copyDatabase(Path db, Path dest, Properties manifest) throws IOException, SQLException {
        String failure = "database copy could not be verified";
        for (int attempt = 0; attempt < 3; attempt++) {
            Files.deleteIfExists(dest);
            DbFacts before = facts(db);
            try (Connection c = open(db); var vacuum = c.prepareStatement("VACUUM INTO ?")) {
                vacuum.setString(1, dest.toAbsolutePath().toString());
                vacuum.execute();
            }
            DbFacts after = facts(db);
            DbFacts copied = facts(dest);
            if (!"ok".equals(copied.integrity)) { failure = "database copy failed its integrity check"; continue; }
            if (before.equals(after) && after.sameData(copied)) {
                manifest.setProperty("db.games", Long.toString(copied.games));
                manifest.setProperty("db.sessions", Long.toString(copied.sessions));
                manifest.setProperty("db.settings", Long.toString(copied.settings));
                manifest.setProperty("db.schema", Integer.toString(copied.schema));
                manifest.setProperty("db.integrity", copied.integrity);
                manifest.setProperty("db.credential", copied.credentialSealed ? "sealed" : "none");
                return;
            }
            failure = "the database changed while it was copied";
        }
        throw new IOException(failure);
    }

    private static Connection open(Path file) throws SQLException {
        var config = new org.sqlite.SQLiteConfig();
        config.setBusyTimeout(10000);
        return config.createConnection("jdbc:sqlite:" + file.toAbsolutePath());
    }

    /**
     * What must match between the live database and the copy. The SteamGridDB key is compared as its
     * stored (sealed) text through a digest only: it is never decrypted, kept in memory or logged.
     */
    private record DbFacts(long games, long sessions, long settings, int schema, String integrity,
                           String credentialDigest, boolean credentialSealed, String favoritesDigest) {
        boolean sameData(DbFacts o) {
            return games == o.games && sessions == o.sessions && settings == o.settings && schema == o.schema
                    && Objects.equals(credentialDigest, o.credentialDigest) && Objects.equals(favoritesDigest, o.favoritesDigest);
        }
    }

    private static DbFacts facts(Path file) throws SQLException, IOException {
        try (Connection c = open(file); var sql = c.createStatement()) {
            String integrity;
            try (var r = sql.executeQuery("PRAGMA integrity_check")) { integrity = r.next() ? r.getString(1) : "error"; }
            int schema;
            try (var r = sql.executeQuery("PRAGMA user_version")) { r.next(); schema = r.getInt(1); }
            long games = count(sql, "game"), sessions = count(sql, "session"), settings = count(sql, "setting");
            String key = null;
            if (settings >= 0) try (var r = sql.executeQuery("SELECT value FROM setting WHERE name='gridDbKey'")) {
                if (r.next()) key = r.getString(1);
            }
            StringBuilder favorites = new StringBuilder();
            if (games >= 0) try (var r = sql.executeQuery("SELECT id,favorite,seconds FROM game ORDER BY id")) {
                while (r.next()) favorites.append(r.getString(1)).append('|').append(r.getInt(2)).append('|').append(r.getLong(3)).append('\n');
            }
            return new DbFacts(games, sessions, settings, schema, integrity, key == null ? null : sha256(key),
                    key != null && key.startsWith(Credential.PREFIX), sha256(favorites.toString()));
        }
    }

    private static long count(java.sql.Statement sql, String table) throws SQLException {
        try (var r = sql.executeQuery("SELECT count(*) FROM sqlite_master WHERE type='table' AND name='" + table + "'")) {
            if (!r.next() || r.getInt(1) == 0) return -1;
        }
        try (var r = sql.executeQuery("SELECT count(*) FROM " + table)) { r.next(); return r.getLong(1); }
    }

    private static void copyTree(Path root, Path entry, Path target, List<String> hashes, long[] totals) throws IOException {
        Files.walkFileTree(entry, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) throws IOException {
                if (a.isOther() || a.isSymbolicLink()) return FileVisitResult.SKIP_SUBTREE; // junctions are never followed
                Files.createDirectories(target.resolve(root.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                if (!a.isRegularFile()) return FileVisitResult.CONTINUE;
                String rel = root.relativize(f).toString();
                Path dest = target.resolve(rel);
                String read = copyHashing(f, dest);
                if (!read.equals(hashOf(dest))) throw new IOException("copy differs from what was read: " + rel);
                hashes.add(read + "  " + rel.replace('\\', '/'));
                totals[0]++;
                totals[1] += Files.size(dest);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static String copyHashing(Path from, Path to) throws IOException {
        MessageDigest md = sha256();
        Files.createDirectories(to.getParent());
        try (InputStream in = new DigestInputStream(Files.newInputStream(from), md);
             OutputStream out = Files.newOutputStream(to, StandardOpenOption.CREATE_NEW)) {
            in.transferTo(out);
        }
        return HexFormat.of().formatHex(md.digest());
    }

    private static String hashOf(Path file) throws IOException {
        MessageDigest md = sha256();
        try (InputStream in = new DigestInputStream(Files.newInputStream(file), md)) { in.transferTo(OutputStream.nullOutputStream()); }
        return HexFormat.of().formatHex(md.digest());
    }

    private static String sha256(String text) {
        return HexFormat.of().formatHex(sha256().digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** Deletes older verified copies beyond {@link #KEEP}; never the new one, never an unverified folder. */
    private static void prune(Path recoveryRoot, Path keep) {
        List<Path> verified = verifiedCopies(recoveryRoot);
        for (int i = KEEP; i < verified.size(); i++) {
            Path old = verified.get(i);
            if (!old.equals(keep) && recoveryRoot.equals(old.getParent())) deleteTree(old);
        }
    }

    private static boolean inside(Path child, Path parent) {
        Path c = child.toAbsolutePath().normalize(), p = parent.toAbsolutePath().normalize();
        return c.toString().toLowerCase(Locale.ROOT).startsWith(p.toString().toLowerCase(Locale.ROOT) + java.io.File.separator)
                || c.toString().equalsIgnoreCase(p.toString());
    }

    static void deleteTree(Path root) {
        try (var walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        } catch (IOException | RuntimeException ignored) {
            // A partial copy that cannot be removed is left; it has no manifest, so it is never used.
        }
    }

    private static void log(Path data, boolean warn, String line) {
        try {
            if (!Files.isDirectory(data)) return;
            AppLogger logger = new AppLogger(data);
            if (warn) logger.warn("Installer", line); else logger.info("Installer", line);
        } catch (RuntimeException ignored) {
            // Logging is optional for installer steps.
        }
    }

    private static void showFailure(Path recoveryRoot, String detail) {
        try {
            var i18n = new LocalizationService(LanguagePreference.SYSTEM);
            DirectLaunchUninstall.Dialogs.INSTANCE.MessageBox(null, i18n.t("installer.recoveryFailed", detail, recoveryRoot.toString()),
                    i18n.t("installer.title"), 0x10 | 0x40000); // MB_ICONERROR | MB_TOPMOST
        } catch (RuntimeException | LinkageError ignored) {
            // The installer still rolls back; the reason is in the GameOrbit log.
        }
    }
}
