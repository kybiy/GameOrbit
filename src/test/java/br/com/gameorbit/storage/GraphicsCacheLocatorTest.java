package br.com.gameorbit.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Discovery of graphics cache folders on synthetic profile folders. NVIDIA, Microsoft and Steam layouts
 * mirror this computer's real ones; AMD and Intel are SIMULATED (no such hardware was available), so they
 * only prove the paths are looked up under the documented locations, not that a driver writes there.
 */
class GraphicsCacheLocatorTest {
    @TempDir Path dir;

    private Path local() { return dir.resolve("Users/someone/AppData/Local"); }
    private Path roaming() { return dir.resolve("Users/someone/AppData/Roaming"); }

    private Map<String, String> env() {
        return Map.of("LOCALAPPDATA", local().toString(), "APPDATA", roaming().toString());
    }

    private static Path make(Path p) throws IOException {
        Files.createDirectories(p);
        Files.writeString(p.resolve("x.bin"), "x");
        return p;
    }

    private static List<String> labels(List<GraphicsCache> found, GraphicsCache.Vendor v) {
        return found.stream().filter(c -> c.vendor() == v).map(GraphicsCache::label).sorted().collect(Collectors.toList());
    }

    @Test
    void nvidiaAndMicrosoftCachesAreFoundFromEnvironmentVariables() throws Exception {
        make(local().resolve("NVIDIA/DXCache"));
        make(local().resolve("NVIDIA/GLCache"));
        make(roaming().resolve("NVIDIA/ComputeCache"));
        make(local().resolve("D3DSCache"));
        var found = GraphicsCacheLocator.discover(env()::get, List.of());
        assertEquals(List.of("ComputeCache", "DXCache", "GLCache"), labels(found, GraphicsCache.Vendor.NVIDIA));
        assertEquals(List.of("D3DSCache"), labels(found, GraphicsCache.Vendor.MICROSOFT));
        assertTrue(found.stream().allMatch(c -> GraphicsCache.isCacheId(c.id())));
        assertEquals(found.size(), found.stream().map(GraphicsCache::id).distinct().count());
    }

    @Test
    void simulatedAmdAndIntelLayoutsAreDiscoveredWithoutHardware() throws Exception {
        make(local().resolve("AMD/DxCache"));
        make(local().resolve("AMD/VkCache"));
        make(local().resolve("AMD/GLCache"));
        make(dir.resolve("Users/someone/AppData/LocalLow/Intel/ShaderCache")); // LocalLow is a sibling of Local
        var found = GraphicsCacheLocator.discover(env()::get, List.of());
        assertEquals(List.of("DxCache", "GLCache", "VkCache"), labels(found, GraphicsCache.Vendor.AMD));
        assertEquals(List.of("ShaderCache"), labels(found, GraphicsCache.Vendor.INTEL));
        assertTrue(labels(found, GraphicsCache.Vendor.NVIDIA).isEmpty(), "no NVIDIA folder, none listed");
    }

    @Test
    void missingFoldersAndMissingVariablesListNothing() {
        assertTrue(GraphicsCacheLocator.discover(env()::get, List.of()).isEmpty());
        assertTrue(GraphicsCacheLocator.discover(k -> null, List.of()).isEmpty());
        assertTrue(GraphicsCacheLocator.discover(k -> "  ", null).isEmpty());
    }

    @Test
    void steamShaderCachesAreFoundInEveryLibraryAndTiedToTheirAppId() throws Exception {
        Path libA = dir.resolve("Steam");
        Path libB = dir.resolve("Games/SteamLibrary");
        make(libA.resolve("steamapps/shadercache/1245620"));
        make(libA.resolve("steamapps/shadercache/730"));
        make(libB.resolve("steamapps/shadercache/1091500"));
        make(libB.resolve("steamapps/shadercache/not-an-app"));  // not a numeric AppID: ignored
        Files.writeString(libB.resolve("steamapps/shadercache/loose.txt"), "x"); // a file: ignored
        var steam = GraphicsCacheLocator.discover(k -> null, List.of(libA, libB, dir.resolve("DisconnectedLibrary")));
        assertEquals(List.of("1091500", "1245620", "730"), labels(steam, GraphicsCache.Vendor.STEAM));
        GraphicsCache elden = steam.stream().filter(c -> c.steamAppId().equals("1245620")).findFirst().orElseThrow();
        assertEquals("steam:1245620", elden.steamGameId());
        assertTrue(elden.directory().endsWith(Path.of("steamapps", "shadercache", "1245620")));
        assertEquals("", GraphicsCache.of(GraphicsCache.Vendor.NVIDIA, "DXCache", dir, "").steamGameId());
    }

    private static void junction(Path link, Path target) throws Exception {
        Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString()).redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        org.junit.jupiter.api.Assumptions.assumeTrue(p.waitFor() == 0 && Files.isDirectory(link), "cannot create a link on this machine");
    }

    @Test
    void aLinkedCacheIsListedOnceUnderItsRealPath() throws Exception {
        Path realTarget = make(dir.resolve("Elsewhere/DXCacheMoved"));
        Path link = local().resolve("NVIDIA/DXCache");
        Files.createDirectories(link.getParent());
        try {
            Files.createSymbolicLink(link, realTarget);
        } catch (IOException | UnsupportedOperationException e) {
            junction(link, realTarget); // junctions need no privilege on Windows
        }
        try {
            make(local().resolve("NVIDIA/GLCache"));
            var found = GraphicsCacheLocator.discover(env()::get, List.of(dir.resolve("Steam")));
            GraphicsCache dx = found.stream().filter(c -> c.label().equals("DXCache")).findFirst().orElseThrow();
            assertEquals(realTarget.toRealPath(), dx.directory(), "measured where the files really are");
            assertEquals(2, found.size());
        } finally {
            Files.deleteIfExists(link); // removes only the link, so the temp folder can be cleaned up
        }
    }
}
