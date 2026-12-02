package br.com.gameorbit;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

public final class Library {
    private final Map<String,Game> games = new LinkedHashMap<>();
    private final Map<String,Session> sessions = new LinkedHashMap<>();
    private final Map<String,String> settings = new HashMap<>();
    private final Set<String> changed = new HashSet<>(), removed = new HashSet<>();
    private final Map<String,Session> checkpoints = new HashMap<>();
    private final Map<String,String> preferences = new HashMap<>();
    private final GameDatabase database;
    private long catalogVersion;
    public synchronized long catalogVersion() { return catalogVersion; }
    private volatile Instant lastSavedAt;
    private volatile Boolean lastSaveOk;
    private volatile String lastSaveError = "";

    private volatile Credential.Status credentialStatus = Credential.Status.OK;
    private volatile long credentialStatusVersion;

    public Library(Path legacy) throws IOException { this(legacy, Credential.DPAPI); }
    Library(Path legacy, Credential.Codec codec) throws IOException {
        database = new GameDatabase(legacy.resolveSibling("library.db"), codec);
        database.load(games,sessions,settings,legacy);
        // A legacy plaintext key that could not be sealed yet is retried on save, never re-written in plaintext.
        if (database.credentialStatus() == Credential.Status.PROTECT_FAILED && !settings.getOrDefault(GameDatabase.KEY, "").isEmpty())
            preferences.put(GameDatabase.KEY, settings.get(GameDatabase.KEY));
        updateCredentialStatus();
    }
    public Path databaseFile() { return database.file; }
    public String schemaVersion() { return "v" + database.schemaVersion(); }
    Path lastMigrationBackup() { return database.lastMigrationBackup(); }
    Credential.Status credentialStatus() { return credentialStatus; }
    /** Changes only when the credential status changes, so the UI can notify once per change. */
    long credentialStatusVersion() { return credentialStatusVersion; }
    private void updateCredentialStatus() {
        Credential.Status now = database.credentialStatus();
        if (now != credentialStatus) { credentialStatus = now; credentialStatusVersion++; }
    }
    public String checkDatabaseIntegrity() { synchronized (database) { return database.checkIntegrity(); } }
    public Instant lastSavedAt() { return lastSavedAt; }
    public Boolean lastSaveOk() { return lastSaveOk; }
    public String lastSaveError() { return lastSaveError; }
    public synchronized int sessionsCount() { return sessions.size(); }
    public synchronized List<Game> snapshot() { return List.copyOf(games.values()); }
    public synchronized Game get(String id) { return games.get(id); }
    public synchronized List<Session> history(String gameId) {
        return sessions.values().stream().filter(s -> gameId == null || s.gameId().equals(gameId))
            .sorted(Comparator.comparingLong(Session::start).reversed()).toList();
    }
    public synchronized String setting(String key,String fallback) { return settings.getOrDefault(key,fallback); }
    public synchronized void settingValue(String key,String value) {
        if (!Objects.equals(settings.put(key, value), value)) preferences.put(key, value);
    }
    public synchronized void add(Game g) {
        if (!games.containsKey(g.id())) settingValue("added."+g.id(),Long.toString(Instant.now().getEpochSecond()));
        if (!g.equals(games.put(g.id(),g))) {
            changed.add(g.id());
            catalogVersion++;
        }
    }
    public synchronized void merge(List<Game> found,boolean complete) {
        if (complete) {
            merge(new Detector.Result(found, List.of(), Detector.ALL_DETECTED_PLATFORMS, Set.of(), Set.of()), Detector::isDriveRootAvailable);
        } else {
            merge(new Detector.Result(found, List.of("incomplete"), Set.of(), Set.of(), Set.of()), Detector::isDriveRootAvailable);
        }
    }
    public synchronized void merge(Detector.Result scan) {
        merge(scan, Detector::isDriveRootAvailable);
    }
    synchronized void merge(Detector.Result scan, java.util.function.Predicate<Path> driveAvailable) {
        Set<String> ids = new HashSet<>();
        for (Game game : scan.games()) {
            ids.add(game.id());
            Game old = games.get(game.id());
            add(old == null ? game : game.preserve(old));
        }
        Set<String> healthy = scan.healthyPlatforms() == null ? Set.of() : scan.healthyPlatforms();
        Set<Path> unavailableRoots = scan.unavailableRoots() == null ? Set.of() : scan.unavailableRoots();
        Set<String> uncertain = scan.uncertainGameIds() == null ? Set.of() : scan.uncertainGameIds();
        for (Game g : snapshot()) {
            if (ids.contains(g.id())) continue;
            if (g.manual()) {
                // Preserve manual entries; only update installation state if a non-blank executable resides on a mounted drive.
                if (g.executable().isBlank()) continue;
                if (!isPathVerifiable(g.executable(), unavailableRoots, driveAvailable)) continue;
                try {
                    add(g.withInstalled(Files.isRegularFile(Path.of(g.executable()))));
                } catch (InvalidPathException ignored) {}
                continue;
            }
            if (uncertain.contains(g.id())) continue;
            String detectorKey = g.robloxPlayer() ? "Roblox" : g.platform();
            if (!healthy.contains(detectorKey)) continue;
            if (!g.folder().isBlank() && !isPathVerifiable(g.folder(), unavailableRoots, driveAvailable)) continue;
            if (!g.executable().isBlank() && !isPathVerifiable(g.executable(), unavailableRoots, driveAvailable)) continue;
            add(g.withInstalled(false));
        }
    }
    private static boolean isPathVerifiable(String rawPath, Set<Path> unavailableRoots, java.util.function.Predicate<Path> driveAvailable) {
        if (rawPath == null || rawPath.isBlank()) return true;
        try {
            Path norm = Path.of(rawPath).toAbsolutePath().normalize();
            for (Path u : unavailableRoots) {
                if (u != null && norm.startsWith(u.toAbsolutePath().normalize())) return false;
            }
            return driveAvailable == null || driveAvailable.test(norm);
        } catch (Exception e) {
            return true;
        }
    }
    public synchronized void checkpoint(Session session,long delta) {
        Game g = games.get(session.gameId());
        if (g == null) return;
        if (delta > 0) {
            games.put(g.id(), g.withSeconds(g.seconds() + delta));
            changed.add(g.id());
        }
        if (!session.equals(sessions.put(session.id(), session))) checkpoints.put(session.id(),session);
    }
    /**
     * Points a manual game at its executable's new location (folder moved, drive letter changed).
     * Only paths change: id, hours, sessions, favorite and cover/banner settings stay. The install
     * folder, working directory, monitored executable and custom images that lived under the old
     * folder are moved along with it.
     *
     * @return the updated game, or null when the id is not a manual game or the file does not exist
     */
    public synchronized Game relinkExecutable(String id, Path newExecutable) {
        Game g = games.get(id);
        if (g == null || !g.manual() || newExecutable == null || !Files.isRegularFile(newExecutable)) return null;
        Path newExe = newExecutable.toAbsolutePath().normalize();
        String oldExe = g.executable(), oldFolder = g.folder();
        String newFolder = relocatedFolder(oldFolder, oldExe, newExe);
        String monitor = g.monitorOverride().isBlank() ? ""
                : samePath(g.monitorOverride(), oldExe) ? newExe.toString() : remap(g.monitorOverride(), oldFolder, newFolder);
        add(new Game(g.id(), g.name(), g.platform(), newFolder, newExe.toString(), g.launchUri(), true, monitor, g.seconds(), g.favorite()));
        for (String key : List.of("work." + id, "cover." + id, "banner." + id)) {
            String value = settings.get(key);
            if (value != null && !value.isBlank()) {
                String moved = remap(value, oldFolder, newFolder);
                if (!moved.equals(value) && (key.startsWith("work.") ? Files.isDirectory(Path.of(moved)) : Files.isRegularFile(Path.of(moved))))
                    settingValue(key, moved);
            }
        }
        return games.get(id);
    }

    /** Keeps the folder's relation to the executable: D:\Games\X + Bin\x.exe moved to E:\...\X\Bin\x.exe → E:\...\X. */
    private static String relocatedFolder(String oldFolder, String oldExe, Path newExe) {
        Path parent = newExe.getParent();
        if (oldFolder == null || oldFolder.isBlank() || oldExe == null || oldExe.isBlank()) return parent == null ? "" : parent.toString();
        try {
            Path folder = Path.of(oldFolder).toAbsolutePath().normalize(), exe = Path.of(oldExe).toAbsolutePath().normalize();
            if (startsWithIgnoreCase(exe, folder)) {
                Path rel = folder.relativize(exe);
                if (newExe.getNameCount() > rel.getNameCount()
                        && newExe.subpath(newExe.getNameCount() - rel.getNameCount(), newExe.getNameCount()).toString().equalsIgnoreCase(rel.toString())) {
                    Path root = newExe.getRoot();
                    Path base = newExe.subpath(0, newExe.getNameCount() - rel.getNameCount());
                    return (root == null ? base : root.resolve(base)).toString();
                }
            }
        } catch (RuntimeException ignored) { /* invalid stored path: fall back to the executable's folder */ }
        return parent == null ? "" : parent.toString();
    }

    private static boolean startsWithIgnoreCase(Path path, Path prefix) {
        String p = path.toString().replace('\\', '/').toLowerCase(Locale.ROOT), q = prefix.toString().replace('\\', '/').toLowerCase(Locale.ROOT);
        return p.equals(q) || p.startsWith(q.endsWith("/") ? q : q + "/");
    }

    private static boolean samePath(String a, String b) {
        return a != null && b != null && a.replace('\\', '/').equalsIgnoreCase(b.replace('\\', '/'));
    }

    private static String remap(String value, String oldRoot, String newRoot) {
        if (oldRoot == null || oldRoot.isBlank() || newRoot == null || newRoot.isBlank()) return value;
        try {
            Path v = Path.of(value).toAbsolutePath().normalize(), from = Path.of(oldRoot).toAbsolutePath().normalize();
            if (!startsWithIgnoreCase(v, from)) return value;
            return Path.of(newRoot).resolve(from.relativize(v)).toString();
        } catch (RuntimeException e) {
            return value;
        }
    }

    public synchronized void favorite(String id) { Game g=get(id); if(g!=null)add(g.withFavorite(!g.favorite())); }
    public synchronized void monitor(String id,String exe) { Game g=get(id); if(g!=null)add(g.withMonitor(exe)); }
    public synchronized void remove(String id) {
        if (games.remove(id) != null) catalogVersion++;
        changed.remove(id); removed.add(id);
        sessions.values().removeIf(s -> s.gameId().equals(id));
        checkpoints.values().removeIf(s -> s.gameId().equals(id));
    }
    public Path restore(Path source)throws IOException{ return restore(source,List.of()); }

    /** Test hook: runs after the restored data is loaded and before it replaces the live state. */
    volatile Runnable beforeRestoreSwap = () -> {};

    /**
     * Restores a backup without holding this monitor during I/O: readers (UI, playtime) keep using
     * the current state while the database is replaced and reloaded into new maps, which are then
     * swapped in atomically. The database monitor is held throughout, so no concurrent save can
     * write old state over the restored database.
     *
     * @param active sessions still running (monitoring is paused by the caller); those whose game
     *               exists in the backup continue with the same id and their unsaved time is kept
     */
    Path restore(Path source, Collection<Session> active)throws IOException{
        synchronized(database){
            save();
            Path safety=database.file.resolveSibling("before-restore-"+UUID.randomUUID()+".db");
            database.restore(source,safety,Backups.ROUTINE_MARK);
            Map<String,Game> nextGames=new LinkedHashMap<>();
            Map<String,Session> nextSessions=new LinkedHashMap<>();
            Map<String,String> nextSettings=new HashMap<>();
            try {
                database.load(nextGames,nextSessions,nextSettings,database.file.resolveSibling("library.properties"));
            } catch(IOException failed) {
                // The restored file could not be read back: put the pre-restore copy back.
                try { database.restore(safety,database.file.resolveSibling("failed-restore-"+UUID.randomUUID()+".db"),Backups.RECOVERY_MARK); }
                catch(IOException rollback) { failed.addSuppressed(rollback); }
                throw failed;
            }
            beforeRestoreSwap.run();
            synchronized(this){
                games.clear();games.putAll(nextGames);
                sessions.clear();sessions.putAll(nextSessions);
                settings.clear();settings.putAll(nextSettings);
                changed.clear();removed.clear();checkpoints.clear();preferences.clear();
                for(Session s:active){
                    Game g=games.get(s.gameId());
                    if(g==null)continue; // not in the backup: cannot be attributed, never invented
                    Session saved=sessions.get(s.id());
                    long missing=s.seconds()-(saved==null?0:saved.seconds());
                    if(missing>0){games.put(g.id(),g.withSeconds(g.seconds()+missing));changed.add(g.id());}
                    sessions.put(s.id(),s);checkpoints.put(s.id(),s);
                }
                catalogVersion++;
            }
            updateCredentialStatus();
            return safety;
        }
    }
    /**
     * Backups next to the database ({@link Backups}). Listing and cleanup take the database monitor,
     * which {@link #restore} holds from start to end and migrations run before this object exists,
     * so a cleanup never overlaps a restore or a migration.
     */
    Backups.Summary backups() throws IOException {
        synchronized(database) { return Backups.scan(database.file, Backups.KEEP_ROUTINE); }
    }
    /** Removes the automatic pre-restore copies beyond the {@value Backups#KEEP_ROUTINE} most recent. */
    Backups.Cleanup pruneBackups() throws IOException {
        synchronized(database) { return Backups.prune(Backups.scan(database.file, Backups.KEEP_ROUTINE)); }
    }
    public void backup(Path destination) throws IOException {
        synchronized(database) {copyBackup(destination);}
    }
    private void copyBackup(Path destination) throws IOException {
        if (Files.exists(destination) && Files.isSameFile(database.file,destination))
            throw new UserMessageException("error.backup.sameFile", "Backup destination is the live database");
        save();
        Path tmp=Files.createTempFile(destination.toAbsolutePath().getParent(),"gameorbit-backup-",".tmp");
        try {
            database.export(tmp);
            Files.move(tmp,destination,StandardCopyOption.REPLACE_EXISTING);
        } finally {Files.deleteIfExists(tmp);}
    }
    public void save() throws IOException {
        synchronized(database) {
            List<Game> updates;
            Set<String> deletes;
            Map<String,Session> history;
            Map<String,String> config;
            synchronized(this) {
                if(changed.isEmpty()&&removed.isEmpty()&&checkpoints.isEmpty()&&preferences.isEmpty())return;
                updates=changed.stream().map(games::get).toList();deletes=Set.copyOf(removed);
                history=Map.copyOf(checkpoints);config=Map.copyOf(preferences);
                changed.clear();removed.clear();checkpoints.clear();preferences.clear();
            }
            try {
                boolean keyStored=database.save(updates,deletes,history.values(),config);
                lastSavedAt=Instant.now();lastSaveOk=true;lastSaveError="";
                // Hours, sessions and settings were committed; an unprotectable key stays in memory
                // only and is retried silently on later saves (a newer user value takes precedence).
                if(!keyStored)synchronized(this){preferences.putIfAbsent(GameDatabase.KEY,config.get(GameDatabase.KEY));}
                updateCredentialStatus();
            }
            catch(IOException e){
                lastSaveOk=false;lastSaveError=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();
                synchronized(this){
                    for(Game g:updates)if(games.containsKey(g.id()))changed.add(g.id());
                    removed.addAll(deletes);
                    history.forEach((key,value)->{if(sessions.containsKey(key))checkpoints.putIfAbsent(key,value);});
                    config.forEach(preferences::putIfAbsent);
                }
                throw e;
            }
        }
    }
}
