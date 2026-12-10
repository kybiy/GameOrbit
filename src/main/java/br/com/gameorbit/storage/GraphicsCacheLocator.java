package br.com.gameorbit.storage;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Finds the graphics cache folders that exist on this computer. It only lists a handful of well-known
 * folders and, for Steam, the numeric per-game folders of {@code steamapps\shadercache}; it measures
 * nothing and never walks a tree.
 *
 * <p>Locations come from Windows environment variables ({@code LOCALAPPDATA}, {@code APPDATA}) and the
 * Steam libraries the library already knows, so there are no user names or drive letters in the code.
 * Only folders the vendors document are listed:
 * <ul>
 *   <li>NVIDIA: {@code %LOCALAPPDATA%\NVIDIA\DXCache} and {@code GLCache}, and the CUDA JIT cache
 *       {@code %APPDATA%\NVIDIA\ComputeCache} (default of {@code CUDA_CACHE_PATH});</li>
 *   <li>Microsoft: the Direct3D shader cache {@code %LOCALAPPDATA%\D3DSCache};</li>
 *   <li>AMD: {@code %LOCALAPPDATA%\AMD\DxCache}, {@code VkCache} and {@code GLCache};</li>
 *   <li>Intel: {@code ...\AppData\LocalLow\Intel\ShaderCache} (next to {@code LOCALAPPDATA});</li>
 *   <li>Steam: {@code <library>\steamapps\shadercache\<appid>} in every library.</li>
 * </ul>
 * A folder that is a link is resolved to its real path first, and a real path is listed once.
 */
public final class GraphicsCacheLocator {
    private static final Pattern APP_ID = Pattern.compile("\\d{1,10}");

    private GraphicsCacheLocator() {}

    /** @param env  environment lookup ({@code System::getenv} in production) */
    public static List<GraphicsCache> discover(Function<String, String> env, List<Path> steamLibraries) {
        Map<String, GraphicsCache> found = new LinkedHashMap<>();
        Path local = path(env, "LOCALAPPDATA");
        Path roaming = path(env, "APPDATA");
        if (local != null) {
            add(found, GraphicsCache.Vendor.NVIDIA, "DXCache", local.resolve("NVIDIA").resolve("DXCache"));
            add(found, GraphicsCache.Vendor.NVIDIA, "GLCache", local.resolve("NVIDIA").resolve("GLCache"));
            add(found, GraphicsCache.Vendor.MICROSOFT, "D3DSCache", local.resolve("D3DSCache"));
            add(found, GraphicsCache.Vendor.AMD, "DxCache", local.resolve("AMD").resolve("DxCache"));
            add(found, GraphicsCache.Vendor.AMD, "VkCache", local.resolve("AMD").resolve("VkCache"));
            add(found, GraphicsCache.Vendor.AMD, "GLCache", local.resolve("AMD").resolve("GLCache"));
            Path appData = local.getParent();
            if (appData != null) {
                add(found, GraphicsCache.Vendor.INTEL, "ShaderCache",
                        appData.resolve("LocalLow").resolve("Intel").resolve("ShaderCache"));
            }
        }
        if (roaming != null) {
            add(found, GraphicsCache.Vendor.NVIDIA, "ComputeCache", roaming.resolve("NVIDIA").resolve("ComputeCache"));
        }
        for (Path library : steamLibraries == null ? List.<Path>of() : steamLibraries) {
            addSteam(found, library);
        }
        return List.copyOf(found.values());
    }

    private static void addSteam(Map<String, GraphicsCache> found, Path library) {
        Path shader = library.resolve("steamapps").resolve("shadercache");
        if (!isDirectory(shader)) return;
        try (DirectoryStream<Path> children = Files.newDirectoryStream(shader)) {
            for (Path child : children) {
                String name = child.getFileName().toString();
                if (!APP_ID.matcher(name).matches() || !isDirectory(child)) continue;
                add(found, GraphicsCache.Vendor.STEAM, name, child, name);
            }
        } catch (IOException | RuntimeException ignored) {
            // an unreadable library is simply not listed
        }
    }

    private static void add(Map<String, GraphicsCache> found, GraphicsCache.Vendor vendor, String label, Path dir) {
        add(found, vendor, label, dir, "");
    }

    private static void add(Map<String, GraphicsCache> found, GraphicsCache.Vendor vendor, String label, Path dir, String appId) {
        if (!isDirectory(dir)) return;
        Path real;
        try {
            real = dir.toRealPath();
        } catch (IOException | RuntimeException e) {
            return;
        }
        GraphicsCache cache = GraphicsCache.of(vendor, label, real, appId);
        found.putIfAbsent(cache.id(), cache);
    }

    private static boolean isDirectory(Path p) {
        try {
            return Files.isDirectory(p);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static Path path(Function<String, String> env, String name) {
        String v = env.apply(name);
        if (v == null || v.isBlank()) return null;
        try {
            return Path.of(v.strip());
        } catch (RuntimeException e) {
            return null;
        }
    }

}
