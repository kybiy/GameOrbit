package br.com.gameorbit;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Backups that GameOrbit writes next to {@code library.db}, and their retention policy.
 *
 * <ul>
 *   <li>{@link Kind#ROUTINE}: the copy made before each restore ({@code before-restore-<uuid>.db}).
 *       Only the {@value #KEEP_ROUTINE} most recent are kept.</li>
 *   <li>{@link Kind#MIGRATION} ({@code library-before-schema-v…}) and {@link Kind#RECOVERY}
 *       ({@code failed-restore-<uuid>.db}): critical, never removed by the app.</li>
 *   <li>{@link Kind#OTHER}: any other {@code .db} file (manual copies, unknown files): never removed.</li>
 * </ul>
 *
 * A file is only {@code ROUTINE} (the only kind that can be removed) when its exact name pattern
 * <em>and</em> its content agree: a valid SQLite header carrying {@link #ROUTINE_MARK} in
 * {@code application_id} (written when the copy is made), or, for copies made before Alpha 5
 * (no mark), the GameOrbit tables read in read-only mode. Anything else is preserved. The live
 * database, its WAL/SHM/journal files, folders and links are never listed.
 */
final class Backups {
    static final int KEEP_ROUTINE = 5;
    /** SQLite {@code application_id} of the automatic copy made before a restore ("GOrb"). */
    static final int ROUTINE_MARK = 0x474F7262;
    /** SQLite {@code application_id} of the copy kept after a failed restore ("GOrf"). */
    static final int RECOVERY_MARK = 0x474F7266;

    private static final String UUID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final Pattern BEFORE_RESTORE = Pattern.compile("before-restore-" + UUID + "\\.db");
    private static final Pattern FAILED_RESTORE = Pattern.compile("failed-restore-" + UUID + "\\.db");
    private static final Pattern MIGRATION = Pattern.compile("library-before-schema-v\\d+-from-v\\d+-[0-9A-Za-z_-]+\\.db");
    private static final byte[] SQLITE_MAGIC = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);

    enum Kind { ROUTINE, MIGRATION, RECOVERY, OTHER }

    record Entry(Path path, Kind kind, long bytes, long modifiedMillis) {}

    record Summary(List<Entry> entries, int keep) {
        int count(Kind kind) { return (int) entries.stream().filter(e -> e.kind() == kind).count(); }
        long bytes(Kind kind) { return entries.stream().filter(e -> e.kind() == kind).mapToLong(Entry::bytes).sum(); }
        /** Routine copies beyond the {@code keep} most recent (newest first by date, then name). */
        List<Entry> removable() {
            return entries.stream().filter(e -> e.kind() == Kind.ROUTINE)
                    .sorted(Comparator.comparingLong(Entry::modifiedMillis).reversed()
                            .thenComparing(e -> e.path().getFileName().toString(), Comparator.reverseOrder()))
                    .skip(keep).toList();
        }
        long removableBytes() { return removable().stream().mapToLong(Entry::bytes).sum(); }
    }

    record Cleanup(int removed, long bytes, int failed) {}

    private Backups() {}

    /** Lists the {@code .db} files in the folder of {@code liveDb}, except the live database itself. */
    static Summary scan(Path liveDb, int keep) throws IOException {
        Path dir = liveDb.toAbsolutePath().getParent();
        List<Entry> entries = new ArrayList<>();
        if (dir == null || !Files.isDirectory(dir)) return new Summary(List.of(), keep);
        String live = liveDb.getFileName().toString().toLowerCase(Locale.ROOT);
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.{db,DB,Db,dB}")) {
            for (Path file : files) {
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                if (name.equals(live)) continue;
                BasicFileAttributes attrs;
                try { attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS); }
                catch (IOException gone) { continue; }
                if (!attrs.isRegularFile()) continue; // folders, links, junctions: never touched
                entries.add(new Entry(file, classify(file), attrs.size(), attrs.lastModifiedTime().toMillis()));
            }
        }
        entries.sort(Comparator.comparing(e -> e.path().getFileName().toString()));
        return new Summary(List.copyOf(entries), keep);
    }

    static Kind classify(Path file) {
        String name = file.getFileName().toString();
        if (MIGRATION.matcher(name).matches()) return Kind.MIGRATION;
        if (FAILED_RESTORE.matcher(name).matches()) return Kind.RECOVERY;
        if (BEFORE_RESTORE.matcher(name).matches()) {
            Integer id = applicationId(file);
            if (id != null && id == ROUTINE_MARK) return Kind.ROUTINE;
            if (id != null && id == 0 && hasGameOrbitTables(file)) return Kind.ROUTINE; // pre-Alpha 5 copy
        }
        return Kind.OTHER;
    }

    /**
     * Removes the routine copies beyond {@code summary.keep()}. Each file is classified again just
     * before deletion; anything that no longer qualifies is left alone.
     */
    static Cleanup prune(Summary summary) {
        int removed = 0, failed = 0;
        long bytes = 0;
        for (Entry e : summary.removable()) {
            try {
                if (classify(e.path()) != Kind.ROUTINE) continue;
                long size = Files.size(e.path());
                Files.delete(e.path());
                removed++;
                bytes += size;
            } catch (IOException ex) {
                failed++; // in use or no permission: kept, reported to the caller
            }
        }
        return new Cleanup(removed, bytes, failed);
    }

    /** Writes the backup mark into the SQLite header of a copy the app just made. */
    static void mark(Connection copy, int mark) throws SQLException {
        try (var sql = copy.createStatement()) { sql.execute("PRAGMA application_id=" + mark); }
    }

    /** {@code application_id} from the SQLite header, or null if the file is not an SQLite database. */
    static Integer applicationId(Path file) {
        byte[] header = new byte[100];
        try (InputStream in = Files.newInputStream(file)) {
            if (in.readNBytes(header, 0, 100) < 100) return null;
        } catch (IOException e) {
            return null;
        }
        if (!Arrays.equals(header, 0, SQLITE_MAGIC.length, SQLITE_MAGIC, 0, SQLITE_MAGIC.length)) return null;
        return ((header[68] & 0xff) << 24) | ((header[69] & 0xff) << 16) | ((header[70] & 0xff) << 8) | (header[71] & 0xff);
    }

    private static boolean hasGameOrbitTables(Path file) {
        var config = new org.sqlite.SQLiteConfig();
        config.setReadOnly(true);
        try (Connection c = config.createConnection("jdbc:sqlite:" + file.toAbsolutePath());
             var sql = c.createStatement();
             var r = sql.executeQuery("SELECT count(*) FROM sqlite_master WHERE type='table' AND name IN ('game','session','setting')")) {
            return r.next() && r.getInt(1) == 3;
        } catch (SQLException e) {
            return false;
        }
    }
}
