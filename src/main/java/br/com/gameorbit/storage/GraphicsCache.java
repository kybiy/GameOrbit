package br.com.gameorbit.storage;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;

/**
 * A graphics (shader) cache folder found on this computer. Read only: GameOrbit measures these folders
 * and shows them, it never deletes or edits them.
 *
 * @param id          stable key, {@code cache:<lower-case real path>} (also the measurement cache key)
 * @param vendor      who writes the cache
 * @param label       short name shown to the user, e.g. {@code DXCache}
 * @param directory   real path of the folder
 * @param steamAppId  Steam AppID for a per-game Steam shader cache, otherwise empty
 */
public record GraphicsCache(String id, Vendor vendor, String label, Path directory, String steamAppId) {
    public static final String ID_PREFIX = "cache:";

    public enum Vendor { NVIDIA, MICROSOFT, STEAM, AMD, INTEL }

    public GraphicsCache {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(vendor, "vendor");
        Objects.requireNonNull(directory, "directory");
        label = label == null ? "" : label;
        steamAppId = steamAppId == null ? "" : steamAppId;
    }

    public static GraphicsCache of(Vendor vendor, String label, Path realDirectory, String steamAppId) {
        String key = realDirectory.toString().replace('/', '\\').toLowerCase(Locale.ROOT);
        return new GraphicsCache(ID_PREFIX + key, vendor, label, realDirectory, steamAppId);
    }

    public static boolean isCacheId(String id) {
        return id != null && id.startsWith(ID_PREFIX);
    }

    /** Library id of the Steam game this cache belongs to ({@code steam:<appid>}), or empty. */
    public String steamGameId() {
        return steamAppId.isEmpty() ? "" : "steam:" + steamAppId;
    }
}
