package br.com.gameshelf;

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

    public Library(Path legacy) throws IOException {
        database = new GameDatabase(legacy.resolveSibling("library.db"));
        database.load(games,sessions,settings,legacy);
    }
    public Path databaseFile() { return database.file; }
    public String schemaVersion() { return "v1"; }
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
    public synchronized void favorite(String id) { Game g=get(id); if(g!=null)add(g.withFavorite(!g.favorite())); }
    public synchronized void monitor(String id,String exe) { Game g=get(id); if(g!=null)add(g.withMonitor(exe)); }
    public synchronized void remove(String id) {
        if (games.remove(id) != null) catalogVersion++;
        changed.remove(id); removed.add(id);
        sessions.values().removeIf(s -> s.gameId().equals(id));
        checkpoints.values().removeIf(s -> s.gameId().equals(id));
    }
    public Path restore(Path source)throws IOException{
        synchronized(database){synchronized(this){
            save();
            Path safety=database.file.resolveSibling("before-restore-"+UUID.randomUUID()+".db");
            database.restore(source,safety);
            games.clear();sessions.clear();settings.clear();
            database.load(games,sessions,settings,database.file.resolveSibling("library.properties"));
            catalogVersion++;
            return safety;
        }}
    }
    public void backup(Path destination) throws IOException {
        synchronized(database) {copyBackup(destination);}
    }
    private void copyBackup(Path destination) throws IOException {
        if (Files.exists(destination) && Files.isSameFile(database.file,destination))
            throw new IOException("Escolha outro arquivo para o backup.");
        save();
        Path tmp=Files.createTempFile(destination.toAbsolutePath().getParent(),"gameshelf-backup-",".tmp");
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
            try {database.save(updates,deletes,history.values(),config);lastSavedAt=Instant.now();lastSaveOk=true;lastSaveError="";}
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
