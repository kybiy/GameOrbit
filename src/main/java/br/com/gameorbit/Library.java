package br.com.gameorbit;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class Library {
    private final Map<String,Game> games = new LinkedHashMap<>();
    private final Map<String,Session> sessions = new LinkedHashMap<>();
    private final Map<String,String> settings = new HashMap<>();
    private final Set<String> changed = new HashSet<>(), removed = new HashSet<>();
    private final Map<String,Session> checkpoints = new HashMap<>();
    private final Map<String,String> preferences = new HashMap<>();
    /** Beta 6: collections by id and details typed by the user; both saved with the library (schema v3). */
    private final Map<String,GameCollection> collections = new LinkedHashMap<>();
    private final Map<String,GameMetadata> metadata = new HashMap<>();
    private final Map<String,GameMetadata> metadataChanges = new HashMap<>();
    private boolean collectionsDirty;
    private long collectionsVersion;
    private final GameDatabase database;
    private long catalogVersion;
    public synchronized long catalogVersion() { return catalogVersion; }
    private volatile Instant lastSavedAt;
    private volatile Boolean lastSaveOk;
    private volatile String lastSaveError = "";

    private volatile Credential.Status credentialStatus = Credential.Status.OK;
    private volatile long credentialStatusVersion;
    private volatile List<Game> gamesListSnapshot;
    private volatile Map<String, Game> gamesMapSnapshot;
    private volatile Map<String, String> displayTitles = Map.of();
    private volatile Set<String> playedSessionGameIds = Set.of();
    private volatile Map<String, Long> addedTimestamps = Map.of();
    private volatile Map<String, Set<String>> memberSets;
    private volatile SmartEvalCache smartEvalCache;

    private record SmartEvalCache(long collectionsVersion, long catalogVersion, int sessionsCount,
                                  long epochMinute, java.time.ZoneId zone, SmartRules.Context ctx,
                                  SmartRules.History history, Map<String, List<Game>> results) {}

    public Library(Path legacy) throws IOException { this(legacy, Credential.DPAPI); }
    Library(Path legacy, Credential.Codec codec) throws IOException {
        database = new GameDatabase(legacy.resolveSibling("library.db"), codec);
        var extras = new GameDatabase.Extras();
        database.load(games,sessions,settings,legacy,extras);
        collections.putAll(extras.collections);
        metadata.putAll(extras.metadata);
        rebuildDisplayTitles();
        rebuildPlayedSessionIds();
        rebuildAddedTimestamps();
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
    public List<Game> snapshot() {
        List<Game> cached = gamesListSnapshot;
        if (cached != null) return cached;
        synchronized (this) {
            if (gamesListSnapshot == null) gamesListSnapshot = List.copyOf(games.values());
            return gamesListSnapshot;
        }
    }
    public Game get(String id) {
        if (id == null) return null;
        Map<String, Game> map = gamesMapSnapshot;
        if (map != null) return map.get(id);
        synchronized (this) {
            if (gamesMapSnapshot == null) gamesMapSnapshot = Map.copyOf(games);
            return gamesMapSnapshot.get(id);
        }
    }
    public synchronized List<Session> history(String gameId) {
        return sessions.values().stream().filter(s -> gameId == null || s.gameId().equals(gameId))
            .sorted(Comparator.comparingLong(Session::start).reversed()).toList();
    }
    public synchronized String setting(String key,String fallback) { return settings.getOrDefault(key,fallback); }
    public synchronized void settingValue(String key,String value) {
        if (!Objects.equals(settings.put(key, value), value)) {
            preferences.put(key, value);
            if (key != null && key.startsWith("added.")) {
                Map<String, Long> next = new HashMap<>(addedTimestamps);
                try { next.put(key.substring(6), Long.parseLong(value)); }
                catch (NumberFormatException ignored) { next.remove(key.substring(6)); }
                addedTimestamps = Map.copyOf(next);
            }
        }
    }
    public synchronized void add(Game g) {
        if (!games.containsKey(g.id())) settingValue("added."+g.id(),Long.toString(Instant.now().getEpochSecond()));
        if (!g.equals(games.put(g.id(),g))) {
            changed.add(g.id());
            catalogVersion++;
            invalidateGameSnapshots();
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
    private volatile InstallAvailability.Snapshot availability = InstallAvailability.Snapshot.EMPTY;
    private volatile InstallAvailability.Evidence evidence = InstallAvailability.Evidence.NONE;
    private volatile long availabilityVersion;

    /** Whether this game can be played from this computer now; history and favorites never depend on it. */
    public InstallState state(Game g) {
        return availability.of(g);
    }

    /** Changes whenever a reconciliation changed some game's {@link InstallState}. */
    public long availabilityVersion() {
        return availabilityVersion;
    }

    /**
     * Applies a finished scan ({@link #merge(Detector.Result)}) and recomputes availability. Games on a
     * drive that is not mounted are never marked uninstalled: their stored state stays and they are shown
     * as {@link InstallState#UNAVAILABLE} until the drive returns or a launcher reports them elsewhere.
     */
    public void reconcile(Detector.Result scan) {
        reconcile(scan, Detector::isDriveRootAvailable, WindowsShortcut.SHELL);
    }

    void reconcile(Detector.Result scan, java.util.function.Predicate<Path> driveAvailable, WindowsShortcut.Resolver shortcuts) {
        Set<String> uncertain;
        synchronized (this) {
            merge(scan, driveAvailable);
            uncertain = new HashSet<>(scan.uncertainGameIds() == null ? Set.of() : scan.uncertainGameIds());
            Set<String> healthy = scan.healthyPlatforms() == null ? Set.of() : scan.healthyPlatforms();
            Set<String> found = new HashSet<>();
            for (Game g : scan.games()) found.add(g.id());
            uncertain.removeAll(found); // another reachable installation was found: nothing uncertain about it
            for (Game g : games.values()) {
                // A platform that could not be read confirms nothing about its games.
                if (g.installed() && !g.manual() && !found.contains(g.id()) && !healthy.contains(g.robloxPlayer() ? "Roblox" : g.platform()))
                    uncertain.add(g.id());
            }
        }
        evidence = new InstallAvailability.Evidence(uncertain, scan.unavailableRoots() == null ? Set.of() : scan.unavailableRoots(),
                scan.healthyPlatforms() == null ? Set.of() : scan.healthyPlatforms());
        refreshAvailability(driveAvailable, shortcuts);
    }

    /** Recomputes availability from the drives mounted now and the last scan's evidence (no launcher scan). */
    public void refreshAvailability() {
        refreshAvailability(Detector::isDriveRootAvailable, WindowsShortcut.SHELL);
    }

    void refreshAvailability(java.util.function.Predicate<Path> driveAvailable, WindowsShortcut.Resolver shortcuts) {
        // File system checks run without holding this monitor (the UI reads the library meanwhile).
        List<Game> current;
        Map<String, String> arguments = new HashMap<>();
        synchronized (this) {
            current = List.copyOf(games.values());
            for (Game g : current) if (g.manual()) arguments.put(g.id(), settings.getOrDefault("args." + g.id(), ""));
        }
        InstallAvailability.Snapshot next = InstallAvailability.compute(current, evidence, driveAvailable, shortcuts,
                id -> arguments.getOrDefault(id, ""));
        synchronized (this) {
            if (!next.equals(availability)) {
                availability = next;
                availabilityVersion++;
                catalogVersion++;
                smartEvalCache = null;
            }
        }
    }

    /**
     * The library as Storage sees it: a game whose installation is not available now is listed with
     * {@code installed} false, so Storage and the library count the same games. Nothing is stored.
     */
    public synchronized List<Game> availabilityView() {
        List<Game> out = new ArrayList<>(games.size());
        for (Game g : games.values()) out.add(g.installed() && !state(g).available() ? g.withInstalled(false) : g);
        return out;
    }

    /**
     * Whether this game was ever played: stored playtime or a recorded session with any duration (a
     * three-second session counts, even though it rounds to "0 min" on screen).
     */
    public boolean played(Game g) {
        return g != null && (g.seconds() > 0 || playedSessionGameIds.contains(g.id()));
    }

    /**
     * Whether the game is shown in the user-facing library: installed (or not verifiable right now), or
     * gone but played, so its history stays reachable. A game that is gone and was never played is only
     * hidden: its record, favorite and artwork stay and it returns as soon as it is installed again.
     */
    public boolean listed(Game g) {
        return g != null && (state(g).available() || played(g));
    }

    /** Stored games by state, for diagnostics and counts. */
    public synchronized Map<InstallState, Integer> stateCounts() {
        Map<InstallState, Integer> out = new EnumMap<>(InstallState.class);
        for (Game g : games.values()) out.merge(state(g), 1, Integer::sum);
        return out;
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
            invalidateGameSnapshots();
        }
        if (!session.equals(sessions.put(session.id(), session))) {
            checkpoints.put(session.id(),session);
            if (session.seconds() > 0 || session.end() > session.start()) {
                if (!playedSessionGameIds.contains(session.gameId())) {
                    Set<String> next = new HashSet<>(playedSessionGameIds);
                    next.add(session.gameId());
                    playedSessionGameIds = Set.copyOf(next);
                }
            }
            smartEvalCache = null;
        }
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

    public synchronized void favorite(String id) { Game g=games.get(id); if(g!=null)add(g.withFavorite(!g.favorite())); }
    public synchronized void monitor(String id,String exe) { Game g=games.get(id); if(g!=null)add(g.withMonitor(exe)); }
    public synchronized void remove(String id) {
        if (games.remove(id) != null) { catalogVersion++; invalidateGameSnapshots(); }
        changed.remove(id); removed.add(id);
        sessions.values().removeIf(s -> s.gameId().equals(id));
        checkpoints.values().removeIf(s -> s.gameId().equals(id));
        rebuildPlayedSessionIds();
        // The database removes member rows and details with the game (foreign keys); memory follows.
        Map<String, Set<String>> sets = memberSetMap();
        for (GameCollection k : List.copyOf(collections.values())) {
            Set<String> mset = sets.get(k.id());
            if (mset != null && mset.contains(id)) {
                collections.put(k.id(), k.withMembers(k.members().stream().filter(m -> !m.equals(id)).toList()));
            }
        }
        metadata.remove(id);
        metadataChanges.remove(id);
        rebuildDisplayTitles();
        collectionsVersion++;
        memberSets = null;
        smartEvalCache = null;
    }
    // ---- Collections (Beta 6) ------------------------------------------------------------------
    // Only stable game ids are referenced. Nothing here touches games, sessions, artwork or files.

    /** Changes on every collection or detail change (sidebar counts and collection pages follow it). */
    public synchronized long collectionsVersion() { return collectionsVersion; }

    /** Display order: pinned first, then by position. */
    public synchronized List<GameCollection> collections() {
        return collections.values().stream()
                .sorted(Comparator.comparing((GameCollection k) -> !k.pinned()).thenComparingInt(GameCollection::position).thenComparing(GameCollection::id))
                .toList();
    }

    public synchronized GameCollection collection(String id) { return id == null ? null : collections.get(id); }

    private void touchCollections() { collectionsDirty = true; collectionsVersion++; memberSets = null; smartEvalCache = null; }

    public synchronized GameCollection createCollection(String name, GameCollection.Kind kind, String icon, String color, String rules) {
        int next = collections.values().stream().mapToInt(GameCollection::position).max().orElse(-1) + 1;
        String id = "c-" + UUID.randomUUID();
        GameCollection k = new GameCollection(id, name, kind, icon, color, next, false, rules, Instant.now().getEpochSecond(), List.of());
        collections.put(id, k);
        touchCollections();
        return k;
    }

    private synchronized boolean update(String id, java.util.function.UnaryOperator<GameCollection> change) {
        GameCollection k = collections.get(id);
        if (k == null) return false;
        GameCollection next = change.apply(k);
        if (next.equals(k)) return false;
        collections.put(id, next);
        touchCollections();
        return true;
    }

    public boolean renameCollection(String id, String name) { return update(id, k -> k.withName(name)); }
    public boolean styleCollection(String id, String icon, String color) { return update(id, k -> k.withStyle(icon, color)); }
    public boolean pinCollection(String id, boolean pinned) { return update(id, k -> k.withPinned(pinned)); }
    public boolean setCollectionRules(String id, String rules) { return update(id, k -> k.smart() ? k.withRules(rules) : k); }

    /** Deletes only the collection and its member list: games, files, sessions and playtime stay. */
    public synchronized boolean deleteCollection(String id) {
        if (collections.remove(id) == null) return false;
        touchCollections();
        return true;
    }

    /** A copy right after the original, with the same members or rules. */
    public synchronized GameCollection duplicateCollection(String id, String name) {
        GameCollection k = collections.get(id);
        if (k == null) return null;
        GameCollection copy = createCollection(name, k.kind(), k.icon(), k.color(), k.rules()).withMembers(k.members());
        collections.put(copy.id(), copy);
        List<GameCollection> order = new ArrayList<>(collections());
        order.remove(copy);
        order.add(order.indexOf(k) + 1, copy);
        renumber(order);
        return collections.get(copy.id());
    }

    /** Moves a collection to {@code index} of the display order ({@link #collections()}); pinned ones stay first. */
    public synchronized boolean moveCollection(String id, int index) {
        GameCollection k = collections.get(id);
        if (k == null) return false;
        List<GameCollection> order = new ArrayList<>(collections());
        int from = order.indexOf(k);
        order.remove(from);
        int to = Math.clamp(index, 0, order.size());
        order.add(to, k);
        if (from == to) return false;
        renumber(order);
        return true;
    }

    private void renumber(List<GameCollection> order) {
        for (int i = 0; i < order.size(); i++) collections.put(order.get(i).id(), collections.get(order.get(i).id()).withPosition(i));
        touchCollections();
    }

    /** Adds known games to a manual collection; a game already there is not added twice. @return how many were added */
    public synchronized int addToCollection(String id, Collection<String> gameIds) {
        GameCollection k = collections.get(id);
        if (k == null || k.smart()) return 0;
        LinkedHashSet<String> members = new LinkedHashSet<>(k.members());
        int before = members.size();
        for (String g : gameIds) if (games.containsKey(g)) members.add(g);
        if (members.size() == before) return 0;
        collections.put(id, k.withMembers(List.copyOf(members)));
        touchCollections();
        return members.size() - before;
    }

    /** @return the ids that were members and were removed (for undo) */
    public synchronized List<String> removeFromCollection(String id, Collection<String> gameIds) {
        GameCollection k = collections.get(id);
        if (k == null || k.smart()) return List.of();
        Set<String> drop = new HashSet<>(gameIds);
        List<String> removedIds = k.members().stream().filter(drop::contains).toList();
        if (removedIds.isEmpty()) return List.of();
        collections.put(id, k.withMembers(k.members().stream().filter(m -> !drop.contains(m)).toList()));
        touchCollections();
        return removedIds;
    }

    /** Replaces the member list (undo of a removal, keeps the given order); unknown and repeated ids are dropped. */
    public synchronized boolean setCollectionMembers(String id, List<String> gameIds) {
        GameCollection k = collections.get(id);
        if (k == null || k.smart()) return false;
        List<String> clean = gameIds.stream().filter(games::containsKey).distinct().toList();
        if (clean.equals(k.members())) return false;
        collections.put(id, k.withMembers(clean));
        touchCollections();
        return true;
    }

    /**
     * Moves members of a manual collection so they come right before {@code beforeId} (null: to the end),
     * keeping their relative order (drag to reorder).
     */
    public synchronized boolean moveMembers(String id, Collection<String> moving, String beforeId) {
        GameCollection k = collections.get(id);
        if (k == null || k.smart()) return false;
        Set<String> set = new LinkedHashSet<>(moving);
        List<String> kept = new ArrayList<>(k.members().stream().filter(m -> !set.contains(m)).toList());
        List<String> moved = k.members().stream().filter(set::contains).toList();
        if (moved.isEmpty() || (beforeId != null && set.contains(beforeId))) return false; // dropped on itself
        int at = beforeId == null ? -1 : kept.indexOf(beforeId);
        kept.addAll(at < 0 ? kept.size() : at, moved);
        return setCollectionMembers(id, kept);
    }

    /** Lock-free lookup of when a game was added (epoch seconds), or 0 if unknown. */
    public long addedAt(String gameId) {
        if (gameId == null) return 0L;
        return addedTimestamps.getOrDefault(gameId, 0L);
    }

    /** What smart rules read, from the in-memory library (no disk access). */
    public SmartRules.Context smartContext(Instant now, java.time.ZoneId zone) {
        return new SmartRules.Context(snapshot(), sessions(), this::state,
                this::addedAt, this::metadata, this::title, now, zone);
    }

    /** Games of a manual collection in membership order, without building a full-library smart context. */
    public List<Game> manualCollectionGames(GameCollection k) {
        if (k == null || k.smart()) return List.of();
        List<String> members = k.members();
        if (members.isEmpty()) return List.of();
        Map<String, Game> map = gamesMapSnapshot;
        if (map == null) {
            synchronized (this) {
                if (gamesMapSnapshot == null) gamesMapSnapshot = Map.copyOf(games);
                map = gamesMapSnapshot;
            }
        }
        List<Game> out = new ArrayList<>(members.size());
        for (String id : members) {
            Game g = map.get(id);
            if (g != null) out.add(g);
        }
        return out;
    }

    /**
     * Evaluates a collection using cached smart-rule results for the current library/session state and minute.
     * Callers on the UI thread (sidebar and collection page) share the same cache without background polling.
     */
    public List<Game> collectionGames(GameCollection k, Instant now, java.time.ZoneId zone) {
        if (k == null) return List.of();
        if (!k.smart()) return manualCollectionGames(k);
        long cv = collectionsVersion;
        long cat = catalogVersion;
        int sc = sessionsCount();
        long min = now.getEpochSecond() / 60L;
        SmartEvalCache cache = smartEvalCache;
        if (cache == null || cache.collectionsVersion != cv || cache.catalogVersion != cat
                || cache.sessionsCount != sc || cache.epochMinute != min || !cache.zone.equals(zone)) {
            SmartRules.Context ctx = smartContext(now, zone);
            SmartRules.History hist = new SmartRules.History(ctx);
            cache = new SmartEvalCache(cv, cat, sc, min, zone, ctx, hist, new ConcurrentHashMap<>());
            smartEvalCache = cache;
        }
        final SmartEvalCache activeCache = cache;
        return activeCache.results.computeIfAbsent(k.id(),
                id -> SmartRules.parseCached(k.rules()).evaluate(activeCache.ctx, activeCache.history));
    }

    /** The games of a collection in its own order: members for a manual one, the rules' result for a smart one. */
    public List<Game> collectionGames(GameCollection k, SmartRules.Context ctx, SmartRules.History history) {
        if (k == null) return List.of();
        if (k.smart()) return SmartRules.parseCached(k.rules()).evaluate(ctx, history);
        return manualCollectionGames(k);
    }

    /** Fast check for whether every game id in {@code gameIds} belongs to manual collection {@code collectionId}. */
    public boolean collectionContainsAll(String collectionId, Collection<String> gameIds) {
        if (gameIds == null || gameIds.isEmpty()) return true;
        Set<String> set = memberSetMap().get(collectionId);
        return set != null && set.containsAll(gameIds);
    }

    /** Manual collections that contain this game. */
    public synchronized Set<String> collectionsOf(String gameId) {
        Set<String> out = new LinkedHashSet<>();
        Map<String, Set<String>> sets = memberSetMap();
        for (GameCollection k : collections()) {
            Set<String> mset = sets.get(k.id());
            if (mset != null && mset.contains(gameId)) out.add(k.id());
        }
        return out;
    }

    /** Every recorded session, oldest first (smart collections read history without copying it twice per game). */
    public synchronized List<Session> sessions() { return List.copyOf(sessions.values()); }

    // ---- Edited details (Beta 6) ---------------------------------------------------------------

    public synchronized GameMetadata metadata(String gameId) {
        GameMetadata m = metadata.get(gameId);
        return m == null ? GameMetadata.empty(gameId) : m;
    }

    /** Stores what the user typed; an empty record removes the details. Never changes the detected game. */
    public synchronized void setMetadata(GameMetadata m) {
        if (m == null || !games.containsKey(m.gameId())) return;
        GameMetadata old = metadata.get(m.gameId());
        if (m.isEmpty()) {
            if (old == null) return;
            metadata.remove(m.gameId());
        } else {
            if (m.equals(old)) return;
            metadata.put(m.gameId(), m);
        }
        metadataChanges.put(m.gameId(), m);
        rebuildDisplayTitles();
        collectionsVersion++;
        catalogVersion++;
        smartEvalCache = null;
    }

    public boolean hasEditedTitles() {
        return !displayTitles.isEmpty();
    }

    /** The name shown to the user: the edited display name when there is one, otherwise the detected name. */
    public String title(Game g) {
        if (g == null) return "";
        Map<String, String> map = displayTitles;
        if (map.isEmpty()) return g.name();
        String d = map.get(g.id());
        return d == null ? g.name() : d;
    }

    private void invalidateGameSnapshots() {
        gamesListSnapshot = null;
        gamesMapSnapshot = null;
        smartEvalCache = null;
    }

    private void rebuildDisplayTitles() {
        if (metadata.isEmpty()) { displayTitles = Map.of(); return; }
        Map<String, String> next = new HashMap<>();
        for (var e : metadata.entrySet()) {
            String dn = e.getValue().displayName();
            if (dn != null && !dn.isEmpty()) next.put(e.getKey(), dn);
        }
        displayTitles = next.isEmpty() ? Map.of() : Map.copyOf(next);
    }

    private void rebuildPlayedSessionIds() {
        if (sessions.isEmpty()) { playedSessionGameIds = Set.of(); return; }
        Set<String> next = new HashSet<>();
        for (Session s : sessions.values()) {
            if (s.seconds() > 0 || s.end() > s.start()) next.add(s.gameId());
        }
        playedSessionGameIds = next.isEmpty() ? Set.of() : Set.copyOf(next);
    }

    private void rebuildAddedTimestamps() {
        Map<String, Long> next = new HashMap<>();
        for (var e : settings.entrySet()) {
            if (e.getKey().startsWith("added.")) {
                try { next.put(e.getKey().substring(6), Long.parseLong(e.getValue())); }
                catch (NumberFormatException ignored) {}
            }
        }
        addedTimestamps = next.isEmpty() ? Map.of() : Map.copyOf(next);
    }

    private Map<String, Set<String>> memberSetMap() {
        Map<String, Set<String>> cached = memberSets;
        if (cached != null) return cached;
        synchronized (this) {
            if (memberSets == null) {
                Map<String, Set<String>> next = new HashMap<>(collections.size() * 2 + 1);
                for (GameCollection k : collections.values()) {
                    if (!k.smart() && !k.members().isEmpty()) next.put(k.id(), Set.copyOf(k.members()));
                }
                memberSets = Map.copyOf(next);
            }
            return memberSets;
        }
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
            var nextExtras=new GameDatabase.Extras();
            try {
                database.load(nextGames,nextSessions,nextSettings,database.file.resolveSibling("library.properties"),nextExtras);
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
                collections.clear();collections.putAll(nextExtras.collections);
                metadata.clear();metadata.putAll(nextExtras.metadata);
                metadataChanges.clear();collectionsDirty=false;collectionsVersion++;
                for(Session s:active){
                    Game g=games.get(s.gameId());
                    if(g==null)continue; // not in the backup: cannot be attributed, never invented
                    Session saved=sessions.get(s.id());
                    long missing=s.seconds()-(saved==null?0:saved.seconds());
                    if(missing>0){games.put(g.id(),g.withSeconds(g.seconds()+missing));changed.add(g.id());}
                    sessions.put(s.id(),s);checkpoints.put(s.id(),s);
                }
                catalogVersion++;
                invalidateGameSnapshots();
                rebuildDisplayTitles();
                rebuildPlayedSessionIds();
                rebuildAddedTimestamps();
                memberSets = null;
            }
            refreshAvailability();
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
            List<GameCollection> shelves;
            Map<String,GameMetadata> details;
            synchronized(this) {
                if(changed.isEmpty()&&removed.isEmpty()&&checkpoints.isEmpty()&&preferences.isEmpty()&&!collectionsDirty&&metadataChanges.isEmpty())return;
                updates=changed.stream().map(games::get).toList();deletes=Set.copyOf(removed);
                history=Map.copyOf(checkpoints);config=Map.copyOf(preferences);
                shelves=collectionsDirty?List.copyOf(collections.values()):null;
                details=new HashMap<>(metadataChanges);
                changed.clear();removed.clear();checkpoints.clear();preferences.clear();
                collectionsDirty=false;metadataChanges.clear();
            }
            try {
                boolean keyStored=database.save(updates,deletes,history.values(),config,shelves,details);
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
                    if(shelves!=null)collectionsDirty=true;
                    details.forEach(metadataChanges::putIfAbsent);
                }
                throw e;
            }
        }
    }
}
