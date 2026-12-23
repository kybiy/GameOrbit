package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.sql.DriverManager;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Beta 6 collections and edited details: schema v3 migration, persistence and integrity. */
final class CollectionsTest {
    @TempDir Path dir;

    private Path legacy() { return dir.resolve("library.properties"); }
    private Library open() throws Exception { return new Library(legacy(), new StorageReliabilityTest.FakeCodec()); }

    /** A realistic Beta 5 (schema v2) database written with plain SQL, as Beta 5 left it on disk. */
    private void beta5Database() throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("library.db")); var st = c.createStatement()) {
            st.execute("CREATE TABLE game(id TEXT PRIMARY KEY,name TEXT,platform TEXT,folder TEXT,exe TEXT,uri TEXT,installed INTEGER,monitor TEXT,seconds INTEGER,favorite INTEGER)");
            st.execute("CREATE TABLE session(id TEXT PRIMARY KEY,game_id TEXT,start INTEGER,end INTEGER,seconds INTEGER)");
            st.execute("CREATE INDEX session_game ON session(game_id,start)");
            st.execute("CREATE TABLE setting(name TEXT PRIMARY KEY,value TEXT)");
            st.execute("INSERT INTO game VALUES('steam:10','Portal','Steam','C:/Games/Portal','C:/Games/Portal/portal.exe','steam://rungameid/10',1,'',7200,1)");
            // Installed on a drive that is not mounted now (removed-drive history): hours and favorite must survive.
            st.execute("INSERT INTO game VALUES('steam:20','Half-Life','Steam','Q:/SteamLibrary/hl','Q:/SteamLibrary/hl/hl.exe','steam://rungameid/20',1,'',3600,0)");
            st.execute("INSERT INTO game VALUES('local:abc','Indie','Local','D:/Indie','D:/Indie/indie.exe','',0,'',60,0)");
            st.execute("INSERT INTO session VALUES('s1','steam:10',1700000000,1700003600,3600)");
            st.execute("INSERT INTO session VALUES('s2','steam:10',1700100000,1700103600,3600)");
            st.execute("INSERT INTO session VALUES('s3','steam:20',1700200000,1700203600,3600)");
            st.execute("INSERT INTO setting VALUES('migration.v1','1')");
            st.execute("INSERT INTO setting VALUES('cover.steam:10','C:/Art/portal.png')");
            st.execute("INSERT INTO setting VALUES('accent','#63b7aa')");
            st.execute("INSERT INTO setting VALUES('light','true')");
            st.execute("INSERT INTO setting VALUES('gridDbKey','" + new StorageReliabilityTest.FakeCodec().protect("dummy-test-key") + "')");
            st.execute("PRAGMA user_version=2");
        }
    }

    @Test void beta5DatabaseMigratesToV3WithEveryRowKept() throws Exception {
        beta5Database();
        Library lib = open();
        assertEquals("v3", lib.schemaVersion());
        assertNotNull(lib.lastMigrationBackup(), "full copy before the migration");
        assertTrue(Files.isRegularFile(lib.lastMigrationBackup()));
        assertEquals(3, lib.snapshot().size());
        assertEquals(7200, lib.get("steam:10").seconds());
        assertTrue(lib.get("steam:10").favorite());
        assertEquals(3600, lib.get("steam:20").seconds());
        assertEquals(3, lib.sessionsCount());
        assertEquals("C:/Art/portal.png", lib.setting("cover.steam:10", ""));
        assertEquals("#63b7aa", lib.setting("accent", ""));
        assertEquals("dummy-test-key", lib.setting("gridDbKey", ""), "credential opened with the same protection");
        assertTrue(lib.collections().isEmpty());
        // Reopening runs no migration again (idempotent) and makes no second copy.
        Library again = open();
        assertNull(again.lastMigrationBackup());
        assertEquals(3, again.sessionsCount());
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("library.db")); var st = c.createStatement();
             var r = st.executeQuery("PRAGMA foreign_key_check")) {
            assertFalse(r.next(), "no foreign key violations after migration");
        }
    }

    @Test void collectionsPersistAcrossRestartsRescansRenamesAndMissingDrives() throws Exception {
        beta5Database();
        Library lib = open();
        var story = lib.createCollection("Story games", GameCollection.Kind.MANUAL, "heart", "#da98c1", "");
        var backlog = lib.createCollection("Backlog", GameCollection.Kind.MANUAL, null, null, "");
        assertEquals(2, lib.addToCollection(story.id(), List.of("steam:10", "steam:20", "unknown:id")), "unknown ids are ignored");
        assertEquals(0, lib.addToCollection(story.id(), List.of("steam:10")), "no duplicate membership");
        assertEquals(1, lib.addToCollection(backlog.id(), List.of("steam:10")), "a game can be in several collections");
        lib.pinCollection(backlog.id(), true);
        lib.save();

        Library reopened = open();
        assertEquals(List.of("Backlog", "Story games"), reopened.collections().stream().map(GameCollection::name).toList(), "pinned first");
        assertEquals(List.of("steam:10", "steam:20"), reopened.collection(story.id()).members());
        assertEquals(Set.of(story.id(), backlog.id()), reopened.collectionsOf("steam:10"));

        // A rescan that renames a game and does not see the game on the missing drive keeps both memberships.
        Game renamed = new Game("steam:10", "Portal (Renamed)", "Steam", "C:/Games/Portal", "C:/Games/Portal/portal.exe", "steam://rungameid/10", true, "", 0, false);
        reopened.merge(new Detector.Result(List.of(renamed), List.of(), Set.of("Steam"), Set.of(Path.of("Q:/")), Set.of()), p -> !p.toString().startsWith("Q:"));
        reopened.settingValue("cover.steam:10", "C:/Art/portal-new.png"); // artwork replaced
        reopened.save();
        Library third = open();
        assertEquals(List.of("steam:10", "steam:20"), third.collection(story.id()).members());
        assertEquals("Portal (Renamed)", third.get("steam:10").name());
        assertEquals(7200, third.get("steam:10").seconds(), "hours preserved by the merge");
        assertTrue(third.get("steam:20").installed(), "game on the missing drive kept as it was");
    }

    @Test void deletingACollectionNeverTouchesGamesOrPlaytime() throws Exception {
        beta5Database();
        Library lib = open();
        var k = lib.createCollection("Competitive", GameCollection.Kind.MANUAL, null, null, "");
        lib.addToCollection(k.id(), List.of("steam:10", "steam:20"));
        lib.save();
        assertTrue(lib.deleteCollection(k.id()));
        lib.save();
        Library reopened = open();
        assertTrue(reopened.collections().isEmpty());
        assertEquals(3, reopened.snapshot().size());
        assertEquals(3, reopened.sessionsCount());
        assertEquals(7200, reopened.get("steam:10").seconds());
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("library.db")); var st = c.createStatement();
             var r = st.executeQuery("SELECT count(*) FROM collection_game")) {
            assertEquals(0, r.getInt(1), "member rows removed with the collection");
        }
    }

    @Test void removingAGameFromTheLibraryDropsItsMembershipsAndDetails() throws Exception {
        beta5Database();
        Library lib = open();
        var k = lib.createCollection("Co-op", GameCollection.Kind.MANUAL, null, null, "");
        lib.addToCollection(k.id(), List.of("local:abc", "steam:10"));
        lib.setMetadata(new GameMetadata("local:abc", "Indie Deluxe", "Puzzle", "", "", "", 2020));
        lib.save();
        lib.remove("local:abc");
        lib.save();
        Library reopened = open();
        assertEquals(List.of("steam:10"), reopened.collection(k.id()).members());
        assertTrue(reopened.metadata("local:abc").isEmpty());
    }

    @Test void reorderRenameDuplicateAndStyle() throws Exception {
        Library lib = open();
        var a = lib.createCollection("A", GameCollection.Kind.MANUAL, null, null, "");
        var b = lib.createCollection("B", GameCollection.Kind.MANUAL, null, null, "");
        var c = lib.createCollection("C", GameCollection.Kind.MANUAL, null, null, "");
        assertTrue(lib.moveCollection(c.id(), 0));
        assertEquals(List.of("C", "A", "B"), names(lib));
        assertFalse(lib.moveCollection(c.id(), 0), "already there");
        lib.renameCollection(a.id(), "  Story\n games  ");
        assertEquals("Story games", lib.collection(a.id()).name(), "single line, trimmed");
        lib.renameCollection(b.id(), "x".repeat(200));
        assertEquals(GameCollection.MAX_NAME, lib.collection(b.id()).name().length());
        lib.styleCollection(a.id(), "game", "#ABCDEF");
        assertEquals("game", lib.collection(a.id()).icon());
        assertEquals("#abcdef", lib.collection(a.id()).color());
        lib.styleCollection(a.id(), "../../evil", "red");
        assertEquals("folder", lib.collection(a.id()).icon(), "unknown icon falls back");
        assertEquals(GameCollection.COLORS.getFirst(), lib.collection(a.id()).color(), "invalid color falls back");
        var copy = lib.duplicateCollection(c.id(), "C (copy)");
        assertEquals(List.of("C", "C (copy)", "Story games", "x".repeat(GameCollection.MAX_NAME)), names(lib));
        assertNotEquals(c.id(), copy.id());
        lib.save();
        assertEquals(names(lib), names(open()));
    }

    @Test void undoOfAccidentalRemovalRestoresMembers() throws Exception {
        beta5Database();
        Library lib = open();
        var k = lib.createCollection("Backlog", GameCollection.Kind.MANUAL, null, null, "");
        lib.addToCollection(k.id(), List.of("steam:10", "steam:20", "local:abc"));
        List<String> removed = lib.removeFromCollection(k.id(), List.of("steam:20", "local:abc", "not-a-member"));
        assertEquals(List.of("steam:20", "local:abc"), removed);
        assertEquals(List.of("steam:10"), lib.collection(k.id()).members());
        lib.addToCollection(k.id(), removed);
        assertEquals(List.of("steam:10", "steam:20", "local:abc"), lib.collection(k.id()).members());
    }

    @Test void editedDetailsSurviveRescansAndDoNotChangeTheDetectedRecord() throws Exception {
        beta5Database();
        Library lib = open();
        lib.setMetadata(new GameMetadata("steam:10", "Portal: Still Alive", "Puzzle", "Desc", "Valve", "Valve", 2007));
        lib.save();
        Library reopened = open();
        Game detected = new Game("steam:10", "Portal", "Steam", "C:/Games/Portal", "C:/Games/Portal/portal.exe", "steam://rungameid/10", true, "", 0, false);
        reopened.merge(List.of(detected), false);
        reopened.save();
        Library third = open();
        assertEquals("Portal", third.get("steam:10").name(), "the detected name is untouched");
        assertEquals("Portal: Still Alive", third.title(third.get("steam:10")));
        assertEquals(2007, third.metadata("steam:10").releaseYear());
        third.setMetadata(GameMetadata.empty("steam:10"));
        third.save();
        assertEquals("Portal", open().title(open().get("steam:10")), "restore original name");
    }

    @Test void backupRestoreCarriesCollectionsAndAnOldBackupClearsThem() throws Exception {
        beta5Database();
        Path oldBackup = dir.resolve("beta5-copy.db");
        Files.copy(dir.resolve("library.db"), oldBackup);
        Library lib = open();
        var k = lib.createCollection("Favorites of the month", GameCollection.Kind.MANUAL, null, null, "");
        lib.addToCollection(k.id(), List.of("steam:10"));
        Path backup = dir.resolve("out").resolve("library.db");
        Files.createDirectories(backup.getParent());
        lib.backup(backup);
        lib.deleteCollection(k.id());
        lib.save();
        lib.restore(backup);
        assertEquals(List.of("steam:10"), lib.collection(k.id()).members(), "v3 backup restores collections");
        lib.restore(oldBackup);
        assertTrue(lib.collections().isEmpty(), "a Beta 5 backup had no collections");
        assertEquals(7200, lib.get("steam:10").seconds());
    }

    @Test void largeLibraryWithManyCollections() throws Exception {
        Library lib = open();
        for (int i = 0; i < 3000; i++) lib.add(new Game("local:" + i, "Game " + i, "Local", "", "", "", true, "", i, i % 7 == 0));
        List<String> ids = lib.snapshot().stream().map(Game::id).toList();
        for (int c = 0; c < 60; c++) {
            var k = lib.createCollection("Collection " + c, GameCollection.Kind.MANUAL, null, null, "");
            lib.addToCollection(k.id(), ids.subList(c * 10, c * 10 + 500));
        }
        long t0 = System.nanoTime();
        lib.save();
        long saveMs = (System.nanoTime() - t0) / 1_000_000;
        Library reopened = open();
        assertEquals(60, reopened.collections().size());
        assertEquals(500, reopened.collections().get(10).members().size());
        assertTrue(saveMs < 20_000, "saving 30k memberships took " + saveMs + " ms");
    }

    @Test void collectionCacheInvalidatesAcrossMembershipEditsSessionsAndSmartRules() throws Exception {
        Library lib = open();
        lib.add(new Game("steam:1", "Portal", "Steam", "", "", "", true, "", 0, false));
        lib.add(new Game("steam:2", "Hades", "Steam", "", "", "", true, "", 7200, true));
        lib.add(new Game("epic:3", "Control", "Epic", "", "", "", false, "", 1800, false));

        var manual = lib.createCollection("Co-op", GameCollection.Kind.MANUAL, null, null, "");
        assertEquals(List.of(), lib.manualCollectionGames(manual));
        assertFalse(lib.collectionContainsAll(manual.id(), List.of("steam:1")));

        lib.addToCollection(manual.id(), List.of("steam:1", "steam:2"));
        assertEquals(List.of("steam:1", "steam:2"), lib.manualCollectionGames(lib.collection(manual.id())).stream().map(Game::id).toList());
        assertTrue(lib.collectionContainsAll(manual.id(), List.of("steam:1", "steam:2")));

        lib.removeFromCollection(manual.id(), List.of("steam:1"));
        assertEquals(List.of("steam:2"), lib.manualCollectionGames(lib.collection(manual.id())).stream().map(Game::id).toList());
        assertFalse(lib.collectionContainsAll(manual.id(), List.of("steam:1", "steam:2")));
        assertTrue(lib.collectionContainsAll(manual.id(), List.of("steam:2")));

        lib.renameCollection(manual.id(), "Favorites");
        assertEquals(List.of("steam:2"), lib.manualCollectionGames(lib.collection(manual.id())).stream().map(Game::id).toList());

        Instant now = Instant.parse("2026-12-14T15:00:00Z");
        ZoneId zone = ZoneId.of("UTC");
        String rules1 = SmartRules.of(true, SmartRules.Sort.NAME, "30", 0,
                new SmartRules.Rule(SmartRules.Field.HOURS, "gt", "1")).encode();
        var smart = lib.createCollection("Long", GameCollection.Kind.SMART, null, null, rules1);
        assertEquals(List.of("steam:2"), lib.collectionGames(smart, now, zone).stream().map(Game::id).toList());
        assertSame(lib.collectionGames(smart, now, zone), lib.collectionGames(smart, now, zone), "per-minute smart cache hit");

        // Adding a qualifying game invalidates smart cache.
        lib.add(new Game("steam:4", "Elden Ring", "Steam", "", "", "", true, "", 10_000, false));
        assertEquals(List.of("steam:4", "steam:2"),
                lib.collectionGames(smart, now, zone).stream().map(Game::id).toList());

        // Recording a session pushes "steam:1" above 1h and invalidates cache.
        long end = now.minusSeconds(600).getEpochSecond();
        lib.checkpoint(new Session("sess-1", "steam:1", end - 5000, end, 5000), 5000);
        assertEquals(List.of("steam:4", "steam:2", "steam:1"),
                lib.collectionGames(smart, now, zone).stream().map(Game::id).toList());

        // Editing metadata invalidates display-title ordering inside smart evaluation.
        lib.setMetadata(new GameMetadata("steam:1", "AAA Portal", "", "", "", "", 0));
        assertEquals(List.of("steam:1", "steam:4", "steam:2"),
                lib.collectionGames(smart, now, zone).stream().map(Game::id).toList());

        // Editing smart rules invalidates previous smart cache entry.
        String rules2 = SmartRules.of(true, SmartRules.Sort.NAME, "30", 0,
                new SmartRules.Rule(SmartRules.Field.FAVORITE, "is", "true")).encode();
        lib.setCollectionRules(smart.id(), rules2);
        assertEquals(List.of("steam:2"),
                lib.collectionGames(lib.collection(smart.id()), now, zone).stream().map(Game::id).toList());

        // Deleting a game updates both manual membership views and smart results.
        lib.remove("steam:2");
        assertEquals(List.of(), lib.manualCollectionGames(lib.collection(manual.id())));
        assertEquals(List.of(), lib.collectionGames(lib.collection(smart.id()), now, zone));
        assertTrue(lib.collectionsOf("steam:2").isEmpty());
        assertTrue(lib.deleteCollection(manual.id()));
    }

    @Test void scalingAcrossLibrarySizesAndDatabaseIntegrity() throws Exception {
        int[][] cases = { {50, 5}, {500, 15}, {2000, 40}, {5000, 100} };
        Instant now = Instant.parse("2026-12-14T15:00:00Z");
        ZoneId zone = ZoneId.of("UTC");
        for (int[] c : cases) {
            int nGames = c[0], nManual = c[1];
            Path subDir = Files.createTempDirectory(dir, "scale-" + nGames);
            Library lib = new Library(subDir.resolve("library.properties"), new StorageReliabilityTest.FakeCodec());
            List<String> allIds = new ArrayList<>(nGames);
            for (int i = 0; i < nGames; i++) {
                String id = "steam:" + i;
                allIds.add(id);
                lib.add(new Game(id, "Game " + String.format("%04d", i), i % 3 == 0 ? "Steam" : "Epic",
                        "", "", "", i % 2 == 0, "", i * 120L, i % 10 == 0));
            }
            for (int k = 0; k < nManual; k++) {
                var col = lib.createCollection("Manual " + k, GameCollection.Kind.MANUAL, null, null, "");
                int start = (k * 37) % nGames;
                int len = Math.min(80, nGames - start);
                lib.addToCollection(col.id(), allIds.subList(start, start + len));
            }
            for (int s = 0; s < 5; s++) {
                String enc = SmartRules.of(true, SmartRules.Sort.PLAYTIME, "30", 50,
                        new SmartRules.Rule(SmartRules.Field.INSTALL, "is", "installed")).encode();
                lib.createCollection("Smart " + s, GameCollection.Kind.SMART, null, null, enc);
            }
            long t0 = System.nanoTime();
            int totalMatched = 0;
            for (GameCollection k : lib.collections()) {
                totalMatched += k.smart() ? lib.collectionGames(k, now, zone).size() : lib.manualCollectionGames(k).size();
            }
            long evalMs = (System.nanoTime() - t0) / 1_000_000;
            assertTrue(totalMatched > 0, "matched games for n=" + nGames);
            assertTrue(evalMs < 5_000, "collection lookup+smart eval too slow for " + nGames + " games: " + evalMs + " ms");

            lib.save();
            Library reopened = new Library(subDir.resolve("library.properties"), new StorageReliabilityTest.FakeCodec());
            assertEquals(nGames, reopened.snapshot().size());
            assertEquals(nManual + 5, reopened.collections().size());
            try (var conn = DriverManager.getConnection("jdbc:sqlite:" + subDir.resolve("library.db"));
                 var st = conn.createStatement()) {
                try (var fk = st.executeQuery("PRAGMA foreign_key_check")) {
                    assertFalse(fk.next(), "no FK violations for scale " + nGames);
                }
                try (var ic = st.executeQuery("PRAGMA integrity_check")) {
                    assertTrue(ic.next());
                    assertEquals("ok", ic.getString(1));
                }
            }
        }
    }

    private static List<String> names(Library lib) { return lib.collections().stream().map(GameCollection::name).toList(); }
}
