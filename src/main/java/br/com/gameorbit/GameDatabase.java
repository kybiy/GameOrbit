package br.com.gameorbit;

import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** SQLite is opened only for a load or transaction, so a closed app has a portable database. */
final class GameDatabase {
    /** Current schema. Each migration runs once, in its own transaction, and bumps user_version only on success. */
    static final int SCHEMA_VERSION = 3;
    static final String KEY = "gridDbKey";
    private static final String WALLPAPER_ENGINE = "steam:431960";
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    /** A database written by a newer GameOrbit; never opened or modified by this version. */
    static final class UnsupportedSchemaException extends IOException {
        final int found;
        UnsupportedSchemaException(int found) {
            super("Unsupported database schema v" + found + " (this GameOrbit supports up to v" + SCHEMA_VERSION + ")");
            this.found = found;
        }
    }

    /** Test hook: called inside migration N's transaction, before user_version is bumped. */
    static volatile java.util.function.IntConsumer migrationFault = version -> {};

    final Path file;
    private final Credential.Codec codec;
    private volatile int schemaVersion;
    private volatile Credential.Status credentialStatus = Credential.Status.OK;
    private volatile Path lastMigrationBackup;

    GameDatabase(Path file) throws IOException { this(file, Credential.DPAPI); }
    GameDatabase(Path file, Credential.Codec codec) throws IOException {
        this.file = file;
        this.codec = codec;
        Files.createDirectories(file.toAbsolutePath().getParent());
    }
    int schemaVersion() { return schemaVersion; }
    Credential.Status credentialStatus() { return credentialStatus; }
    Path lastMigrationBackup() { return lastMigrationBackup; }

    Connection connect() throws SQLException {
        var config=new org.sqlite.SQLiteConfig();
        config.enforceForeignKeys(true);config.setBusyTimeout(5000);
        return config.createConnection("jdbc:sqlite:" + file.toAbsolutePath());
    }
    void export(Path destination)throws IOException { export(destination,0); }
    /** Sanitized full copy; a non-zero {@code mark} goes into its SQLite header (see {@link Backups}). */
    void export(Path destination,int mark)throws IOException {
        try(Connection source=connect();var vacuum=source.prepareStatement("VACUUM INTO ?")){
            vacuum.setString(1,destination.toString());vacuum.execute();
            try(Connection copy=DriverManager.getConnection("jdbc:sqlite:"+destination);var sql=copy.createStatement()){
                sql.execute("PRAGMA secure_delete=ON");
                sql.executeUpdate("DELETE FROM setting WHERE name='gridDbKey'");
                sql.execute("VACUUM");
                if(mark!=0)Backups.mark(copy,mark);
                try(var result=sql.executeQuery("PRAGMA integrity_check")){
                    if(!result.next()||!"ok".equals(result.getString(1)))throw new UserMessageException("error.backup.invalid", "Invalid backup");
                }
            }
        }catch(SQLException e){throw new UserMessageException("error.backup.failed", "Backup failed", e);}
    }
    void restore(Path source,Path safety)throws IOException{ restore(source,safety,0); }
    void restore(Path source,Path safety,int safetyMark)throws IOException{
        if(!Files.isRegularFile(source)||Files.isSameFile(file,source))throw new UserMessageException("error.backup.invalid", "Invalid backup source");
        try(Connection c=connect();var sql=c.createStatement();var attach=c.prepareStatement("ATTACH DATABASE ? AS incoming")){
            sql.execute("PRAGMA trusted_schema=OFF");
            attach.setString(1,source.toAbsolutePath().toUri().toASCIIString()+"?mode=ro");attach.execute();
            c.setAutoCommit(false);
            int incomingVersion;
            try(var r=sql.executeQuery("PRAGMA incoming.user_version")){r.next();incomingVersion=r.getInt(1);}
            if(incomingVersion>SCHEMA_VERSION)throw new UnsupportedSchemaException(incomingVersion);
            try(var r=sql.executeQuery("PRAGMA incoming.integrity_check")){if(!r.next()||!"ok".equals(r.getString(1)))throw new UserMessageException("error.backup.invalid", "Invalid backup integrity");}
            try(var r=sql.executeQuery("SELECT count(*) FROM pragma_table_list WHERE schema='incoming' AND type='table' AND name IN ('game','session','setting')")){
                if(!r.next()||r.getInt(1)!=3)throw new UserMessageException("error.backup.invalid", "Missing GameOrbit tables");
            }
            export(safety,safetyMark);
            sql.executeUpdate("DELETE FROM session");sql.executeUpdate("DELETE FROM game");
            sql.executeUpdate("DELETE FROM setting WHERE name<>'gridDbKey'");
            sql.executeUpdate("INSERT INTO game SELECT id,name,platform,folder,exe,uri,installed,monitor,seconds,favorite FROM incoming.game");
            sql.executeUpdate("INSERT INTO session SELECT id,game_id,start,end,seconds FROM incoming.session");
            sql.executeUpdate("INSERT INTO setting SELECT name,value FROM incoming.setting WHERE name<>'gridDbKey'");
            sql.executeUpdate("INSERT OR REPLACE INTO setting VALUES('migration.v1','1')");
            // Older backups get the data steps of the migrations they predate, inside the same transaction.
            if(incomingVersion<2)migrationV2(sql);
            // Collections and edited details: a v3 backup brings its own; an older one had none.
            sql.executeUpdate("DELETE FROM collection");
            sql.executeUpdate("DELETE FROM game_meta");
            if(incomingVersion>=3){
                sql.executeUpdate("INSERT INTO collection(id,name,kind,icon,color,position,pinned,rules,created) SELECT id,name,kind,icon,color,position,pinned,rules,created FROM incoming.collection");
                sql.executeUpdate("INSERT INTO collection_game(collection_id,game_id,added,ord) SELECT collection_id,game_id,added,ord FROM incoming.collection_game WHERE game_id IN (SELECT id FROM game) AND collection_id IN (SELECT id FROM collection)");
                sql.executeUpdate("INSERT INTO game_meta(game_id,display_name,genre,description,developer,publisher,release_year) SELECT game_id,display_name,genre,description,developer,publisher,release_year FROM incoming.game_meta WHERE game_id IN (SELECT id FROM game)");
            }
            try(var r=sql.executeQuery("SELECT count(*) FROM session LEFT JOIN game ON game.id=session.game_id WHERE game.id IS NULL")){
                if(r.next()&&r.getLong(1)>0)throw new UserMessageException("error.backup.invalid", "Orphan sessions");
            }
            try(var r=sql.executeQuery("SELECT name,value FROM setting WHERE name IN ('coverSize','cacheMb','accent') OR name LIKE 'added.%'")){
                while(r.next()){
                    String name=r.getString(1), value=r.getString(2);
                    boolean valid=switch(name){
                        case "coverSize" -> Set.of("134","176","222").contains(value);
                        case "cacheMb" -> Set.of("64","128","256","512").contains(value);
                        case "accent" -> value!=null && value.matches("#[a-fA-F0-9]{6}");
                        default -> value!=null && value.matches("[0-9]{1,15}");
                    };
                    if(!valid)throw new UserMessageException("error.backup.invalid", "Invalid backup settings");
                }
            }
            try(var r=sql.executeQuery("SELECT id FROM game WHERE id IS NULL OR name IS NULL OR platform IS NULL OR folder IS NULL OR exe IS NULL OR uri IS NULL OR monitor IS NULL OR seconds<0 LIMIT 1")){
                if(r.next())throw new UserMessageException("error.backup.invalid", "Invalid backup game");
            }
            c.commit();
        }catch(SQLException e){throw new UserMessageException("error.backup.invalid", "Invalid SQLite backup", e);}
    }
    String checkIntegrity() {
        try (Connection c = connect(); Statement sql = c.createStatement(); ResultSet rs = sql.executeQuery("PRAGMA quick_check")) {
            List<String> rows = new ArrayList<>();
            while (rs.next()) rows.add(rs.getString(1));
            return rows.isEmpty() ? "error" : String.join("; ", rows);
        } catch (SQLException e) {
            return "error: " + e.getMessage();
        }
    }

    /** Beta 6 data next to the library: collections (with members) and details typed by the user. */
    static final class Extras {
        final Map<String, GameCollection> collections = new LinkedHashMap<>();
        final Map<String, GameMetadata> metadata = new HashMap<>();
    }

    void load(Map<String, Game> games, Map<String, Session> sessions, Map<String, String> settings,
              Path legacy) throws IOException {
        load(games, sessions, settings, legacy, new Extras());
    }

    void load(Map<String, Game> games, Map<String, Session> sessions, Map<String, String> settings,
              Path legacy, Extras extras) throws IOException {
        try (Connection c = connect(); Statement sql = c.createStatement()) {
            int version = userVersion(sql);
            if (version > SCHEMA_VERSION) throw new UnsupportedSchemaException(version);
            if (version < 1) migrate(c, 1, () -> migrationV1(c, sql, legacy));
            // One full copy before the first data-changing migration of this start (v1 only creates the schema).
            boolean copied = false;
            if (version < 2) {
                if (hasData(sql)) { lastMigrationBackup = backupBeforeMigration(version); copied = true; }
                migrate(c, 2, () -> migrationV2(sql));
            }
            if (userVersion(sql) < 3) {
                if (!copied && hasData(sql)) lastMigrationBackup = backupBeforeMigration(userVersion(sql));
                migrate(c, 3, () -> migrationV3(sql));
            }
            schemaVersion = userVersion(sql);
            loadExtras(sql, extras);
            try (ResultSet rows = sql.executeQuery("SELECT name,value FROM setting")) {
                while (rows.next()) settings.put(rows.getString(1), rows.getString(2));
            }
            try (ResultSet r = sql.executeQuery("SELECT * FROM game")) {
                while (r.next()) games.put(r.getString(1), new Game(r.getString(1),r.getString(2),r.getString(3),
                    r.getString(4),r.getString(5),r.getString(6),r.getBoolean(7),r.getString(8),r.getLong(9),r.getBoolean(10)));
            }
            try (ResultSet r = sql.executeQuery("SELECT * FROM session ORDER BY start")) {
                while (r.next()) sessions.put(r.getString(1),new Session(r.getString(1),r.getString(2),r.getLong(3),r.getLong(4),r.getLong(5)));
            }
            loadCredential(c, settings);
        } catch (SQLException | IllegalArgumentException e) { throw new UserMessageException("error.library.read", "Failed to read the library", e); }
    }

    private interface Step { void run() throws SQLException, IOException; }

    /** Runs one migration atomically: on any failure the data and user_version stay as they were. */
    private static void migrate(Connection c, int target, Step body) throws SQLException, IOException {
        c.setAutoCommit(false);
        try (Statement sql = c.createStatement()) {
            body.run();
            migrationFault.accept(target);
            sql.execute("PRAGMA user_version=" + target);
            c.commit();
        } catch (SQLException | IOException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    /** v1: schema and one-time import of the pre-SQLite library.properties. */
    private static void migrationV1(Connection c, Statement sql, Path legacy) throws SQLException, IOException {
        sql.execute("CREATE TABLE IF NOT EXISTS game(id TEXT PRIMARY KEY,name TEXT,platform TEXT,folder TEXT,exe TEXT,uri TEXT,installed INTEGER,monitor TEXT,seconds INTEGER,favorite INTEGER)");
        sql.execute("CREATE TABLE IF NOT EXISTS session(id TEXT PRIMARY KEY,game_id TEXT,start INTEGER,end INTEGER,seconds INTEGER)");
        sql.execute("CREATE INDEX IF NOT EXISTS session_game ON session(game_id,start)");
        sql.execute("CREATE TABLE IF NOT EXISTS setting(name TEXT PRIMARY KEY,value TEXT)");
        try (ResultSet done = sql.executeQuery("SELECT 1 FROM setting WHERE name='migration.v1'")) {
            if (done.next()) return;
        }
        Properties p = new Properties();
        if (legacy != null && Files.exists(legacy)) try (InputStream input = Files.newInputStream(legacy)) { p.load(input); }
        int count = Integer.parseInt(p.getProperty("count", "0"));
        if (count < 0 || count > 100000) throw new UserMessageException("error.legacy.invalid", "Invalid game count in legacy library");
        Set<String> ids = new HashSet<>();
        try (PreparedStatement put = gameWriter(c)) {
            for (int i = 0; i < count; i++) {
                String k = "game." + i + ".";
                String id = p.getProperty(k + "id");
                if (id == null || id.isBlank() || !ids.add(id)) throw new UserMessageException("error.legacy.invalid", "Invalid game id in legacy library");
                bindGame(put, new Game(id, p.getProperty(k+"name","Sem nome"), p.getProperty(k+"platform","Local"),
                    p.getProperty(k+"folder",""), p.getProperty(k+"exe",""), p.getProperty(k+"uri",""),
                    Boolean.parseBoolean(p.getProperty(k+"installed","true")), p.getProperty(k+"monitor",""),
                    Math.max(0, Long.parseLong(p.getProperty(k+"seconds","0"))), Boolean.parseBoolean(p.getProperty(k+"favorite","false"))));
            }
            put.executeBatch();
        }
        sql.execute("INSERT INTO setting VALUES('migration.v1','1')");
    }

    /** v2: legacy Roblox platform folded into Local; Wallpaper Engine (a utility) removed once. */
    private static void migrationV2(Statement sql) throws SQLException {
        sql.executeUpdate("UPDATE game SET platform='Local' WHERE platform='Roblox'");
        sql.executeUpdate("DELETE FROM session WHERE game_id='" + WALLPAPER_ENGINE + "'");
        sql.executeUpdate("DELETE FROM game WHERE id='" + WALLPAPER_ENGINE + "'");
    }

    /**
     * v3 (Beta 6): collections, their members and user-edited game details. Only new tables: nothing
     * existing changes, so the step is idempotent ({@code IF NOT EXISTS}) and Beta 5 data stays as it was.
     * Members and details reference {@code game(id)}; removing a game from the library removes them too,
     * deleting a collection removes only its member rows (never games, sessions or files).
     */
    private static void migrationV3(Statement sql) throws SQLException {
        sql.execute("CREATE TABLE IF NOT EXISTS collection(id TEXT PRIMARY KEY, name TEXT NOT NULL, kind TEXT NOT NULL CHECK(kind IN ('manual','smart')),"
                + " icon TEXT NOT NULL DEFAULT 'folder', color TEXT NOT NULL DEFAULT '#929cff', position INTEGER NOT NULL DEFAULT 0,"
                + " pinned INTEGER NOT NULL DEFAULT 0, rules TEXT NOT NULL DEFAULT '', created INTEGER NOT NULL DEFAULT 0)");
        sql.execute("CREATE TABLE IF NOT EXISTS collection_game(collection_id TEXT NOT NULL REFERENCES collection(id) ON DELETE CASCADE,"
                + " game_id TEXT NOT NULL REFERENCES game(id) ON DELETE CASCADE, added INTEGER NOT NULL DEFAULT 0, ord INTEGER NOT NULL DEFAULT 0,"
                + " PRIMARY KEY(collection_id, game_id))");
        sql.execute("CREATE INDEX IF NOT EXISTS collection_game_game ON collection_game(game_id)");
        sql.execute("CREATE INDEX IF NOT EXISTS collection_position ON collection(position)");
        sql.execute("CREATE TABLE IF NOT EXISTS game_meta(game_id TEXT PRIMARY KEY REFERENCES game(id) ON DELETE CASCADE,"
                + " display_name TEXT NOT NULL DEFAULT '', genre TEXT NOT NULL DEFAULT '', description TEXT NOT NULL DEFAULT '',"
                + " developer TEXT NOT NULL DEFAULT '', publisher TEXT NOT NULL DEFAULT '', release_year INTEGER NOT NULL DEFAULT 0)");
    }

    private static void loadExtras(Statement sql, Extras extras) throws SQLException {
        Map<String, List<String>> members = new HashMap<>();
        try (ResultSet r = sql.executeQuery("SELECT collection_id, game_id FROM collection_game ORDER BY collection_id, ord, added")) {
            while (r.next()) members.computeIfAbsent(r.getString(1), k -> new ArrayList<>()).add(r.getString(2));
        }
        try (ResultSet r = sql.executeQuery("SELECT id,name,kind,icon,color,position,pinned,rules,created FROM collection ORDER BY position, created, id")) {
            while (r.next()) {
                String id = r.getString(1);
                extras.collections.put(id, new GameCollection(id, r.getString(2), GameCollection.Kind.parse(r.getString(3)), r.getString(4),
                        r.getString(5), r.getInt(6), r.getBoolean(7), r.getString(8), r.getLong(9), members.getOrDefault(id, List.of())));
            }
        }
        try (ResultSet r = sql.executeQuery("SELECT game_id,display_name,genre,description,developer,publisher,release_year FROM game_meta")) {
            while (r.next()) {
                var meta = new GameMetadata(r.getString(1), r.getString(2), r.getString(3), r.getString(4), r.getString(5), r.getString(6), r.getInt(7));
                if (!meta.isEmpty()) extras.metadata.put(meta.gameId(), meta);
            }
        }
    }

    /**
     * Rewrites the collections (all of them: the set is small and this keeps order and membership exact).
     * A member whose game row does not exist is skipped instead of failing the whole save.
     */
    private static void writeCollections(Connection c, Collection<GameCollection> collections) throws SQLException {
        try (var clear = c.createStatement();
             var put = c.prepareStatement("INSERT INTO collection(id,name,kind,icon,color,position,pinned,rules,created) VALUES(?,?,?,?,?,?,?,?,?)");
             var member = c.prepareStatement("INSERT OR IGNORE INTO collection_game(collection_id,game_id,added,ord) SELECT ?,?,?,? WHERE EXISTS(SELECT 1 FROM game WHERE id=?)")) {
            clear.executeUpdate("DELETE FROM collection");
            long now = java.time.Instant.now().getEpochSecond();
            for (GameCollection k : collections) {
                put.setString(1, k.id()); put.setString(2, k.name()); put.setString(3, k.kind().code()); put.setString(4, k.icon());
                put.setString(5, k.color()); put.setInt(6, k.position()); put.setBoolean(7, k.pinned()); put.setString(8, k.rules());
                put.setLong(9, k.created()); put.addBatch();
                int ord = 0;
                for (String g : k.members()) {
                    member.setString(1, k.id()); member.setString(2, g); member.setLong(3, now); member.setInt(4, ord++); member.setString(5, g);
                    member.addBatch();
                }
            }
            put.executeBatch();
            member.executeBatch();
        }
    }

    private static void writeMetadata(Connection c, Map<String, GameMetadata> changes) throws SQLException {
        try (var drop = c.prepareStatement("DELETE FROM game_meta WHERE game_id=?");
             var put = c.prepareStatement("INSERT INTO game_meta SELECT ?,?,?,?,?,?,? WHERE EXISTS(SELECT 1 FROM game WHERE id=?)")) {
            for (var e : changes.entrySet()) {
                drop.setString(1, e.getKey()); drop.addBatch();
                GameMetadata m = e.getValue();
                if (m == null || m.isEmpty()) continue;
                put.setString(1, e.getKey()); put.setString(2, m.displayName()); put.setString(3, m.genre()); put.setString(4, m.description());
                put.setString(5, m.developer()); put.setString(6, m.publisher()); put.setInt(7, m.releaseYear()); put.setString(8, e.getKey());
                put.addBatch();
            }
            drop.executeBatch();
            put.executeBatch();
        }
    }

    private static int userVersion(Statement sql) throws SQLException {
        try (var row = sql.executeQuery("PRAGMA user_version")) { row.next(); return row.getInt(1); }
    }

    private static boolean hasData(Statement sql) throws SQLException {
        try (var r = sql.executeQuery("SELECT (SELECT count(*) FROM game)+(SELECT count(*) FROM session)")) {
            return r.next() && r.getLong(1) > 0;
        }
    }

    /** Full copy (credential included, same protection as the database) before data-changing migrations. */
    private Path backupBeforeMigration(int fromVersion) throws SQLException {
        Path backup = file.resolveSibling("library-before-schema-v" + SCHEMA_VERSION + "-from-v" + fromVersion + "-"
                + TS.format(java.time.Instant.now()) + "-" + UUID.randomUUID().toString().substring(0, 8) + ".db");
        // Separate connection: VACUUM INTO cannot run while the loader's statements are open.
        try (Connection c = connect(); var vacuum = c.prepareStatement("VACUUM INTO ?")) {
            vacuum.setString(1, backup.toAbsolutePath().toString());
            vacuum.execute();
        }
        return backup;
    }

    /**
     * Opens the SteamGridDB key outside the library migrations. A key that cannot be opened is left
     * untouched on disk (never overwritten by a transient failure) and is empty in memory; a legacy
     * plaintext key is sealed in place when DPAPI works, otherwise kept in memory only.
     */
    private void loadCredential(Connection c, Map<String, String> settings) {
        String stored = settings.getOrDefault(KEY, "");
        credentialStatus = Credential.Status.OK;
        if (stored.startsWith(Credential.PREFIX)) {
            String plain = codec.unlock(stored);
            if (plain == null) credentialStatus = Credential.Status.UNLOCK_FAILED;
            settings.put(KEY, plain == null ? "" : plain);
        } else if (!stored.isEmpty() && (codec != Credential.DPAPI || com.sun.jna.Platform.isWindows())) {
            try (var seal = c.prepareStatement("UPDATE setting SET value=? WHERE name='" + KEY + "'")) {
                seal.setString(1, codec.protect(stored));
                seal.executeUpdate();
            } catch (IOException | SQLException e) {
                credentialStatus = Credential.Status.PROTECT_FAILED;
            }
        }
    }

    private static PreparedStatement gameWriter(Connection c) throws SQLException {
        // Upsert, never REPLACE: a REPLACE deletes the row first, which would cascade to collection
        // memberships and edited details (schema v3 foreign keys).
        return c.prepareStatement("INSERT INTO game VALUES(?,?,?,?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET name=excluded.name,"
                + "platform=excluded.platform,folder=excluded.folder,exe=excluded.exe,uri=excluded.uri,installed=excluded.installed,"
                + "monitor=excluded.monitor,seconds=excluded.seconds,favorite=excluded.favorite");
    }
    private static void bindGame(PreparedStatement p, Game g) throws SQLException {
        p.setString(1,g.id()); p.setString(2,g.name()); p.setString(3,g.platform()); p.setString(4,g.folder());
        p.setString(5,g.executable()); p.setString(6,g.launchUri()); p.setBoolean(7,g.installed());
        p.setString(8,g.monitorOverride()); p.setLong(9,g.seconds()); p.setBoolean(10,g.favorite()); p.addBatch();
    }

    /**
     * Saves library data in one transaction. The SteamGridDB key is sealed before the transaction;
     * if sealing fails the key row is skipped (no plaintext fallback, no overwrite of the stored
     * credential) and everything else is still committed.
     *
     * @return false when a pending key could not be protected and must stay in memory
     */
    boolean save(Collection<Game> games, Collection<String> removed, Collection<Session> sessions,
              Map<String,String> settings) throws IOException {
        return save(games, removed, sessions, settings, null, Map.of());
    }

    /**
     * @param collections every collection when they changed since the last save, or null when unchanged
     * @param metadata    edited details by game id (null or empty value = details removed)
     */
    boolean save(Collection<Game> games, Collection<String> removed, Collection<Session> sessions,
              Map<String,String> settings, Collection<GameCollection> collections,
              Map<String, GameMetadata> metadata) throws IOException {
        String sealedKey = null;
        boolean keyStored = true;
        if (settings.containsKey(KEY)) {
            try {
                sealedKey = codec.protect(settings.get(KEY));
            } catch (IOException e) {
                keyStored = false;
            }
            credentialStatus = keyStored ? Credential.Status.OK : Credential.Status.PROTECT_FAILED;
        }
        try (Connection c = connect()) {
            c.setAutoCommit(false);
            try (var game = gameWriter(c);
                 var drop = c.prepareStatement("DELETE FROM game WHERE id=?");
                 var history = c.prepareStatement("DELETE FROM session WHERE game_id=?");
                 var session = c.prepareStatement("INSERT OR REPLACE INTO session VALUES(?,?,?,?,?)");
                 var setting = c.prepareStatement("INSERT OR REPLACE INTO setting VALUES(?,?)")) {
                for (String id : removed) {
                    drop.setString(1,id); drop.addBatch();
                    history.setString(1,id); history.addBatch();
                }
                drop.executeBatch(); history.executeBatch();
                for (Game g : games) bindGame(game,g);
                game.executeBatch();
                for (Session s : sessions) {
                    session.setString(1,s.id()); session.setString(2,s.gameId()); session.setLong(3,s.start());
                    session.setLong(4,s.end()); session.setLong(5,s.seconds()); session.addBatch();
                }
                session.executeBatch();
                for (var entry : settings.entrySet()) {
                    String value = entry.getValue();
                    if (entry.getKey().equals(KEY)) {
                        if (!keyStored) continue;
                        value = sealedKey;
                    }
                    setting.setString(1,entry.getKey()); setting.setString(2,value); setting.addBatch();
                }
                setting.executeBatch();
                if (collections != null) writeCollections(c, collections);
                if (metadata != null && !metadata.isEmpty()) writeMetadata(c, metadata);
                c.commit();
            }
        } catch (SQLException e) { throw new UserMessageException("error.library.save", "Failed to save the library", e); }
        return keyStored;
    }
}
