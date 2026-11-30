package br.com.gameorbit.ui;

import br.com.gameorbit.Game;
import br.com.gameorbit.GridDb;
import br.com.gameorbit.ManifestParser;
import br.com.gameorbit.NetworkPolicy;
import br.com.gameorbit.service.update.AppVersion;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.scene.image.Image;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

import br.com.gameorbit.ui.Artwork.HttpPayload;

/**
 * Downloads images for {@link Artwork} and validates them before they are decoded or cached.
 *
 * <p>Only HTTPS on an allow-list of Steam/SteamGridDB hosts is accepted, also after redirects (at
 * most 3); timeouts are 5 s to connect and 10 s to read; bodies above 12 MB are discarded.
 */
final class ArtworkHttp {
    private ArtworkHttp() {}

    static final int CONNECT_TIMEOUT_MS = 5000;
    static final int READ_TIMEOUT_MS = 10000;
    static final int MAX_REDIRECTS = 3;
    static final int MAX_IMAGE_BYTES = 12 * 1024 * 1024;

    static final Set<String> ALLOWED_HOSTS = Set.of(
            "cdn.steamgriddb.com",
            "cdn2.steamgriddb.com",
            "www.steamgriddb.com",
            "shared.fastly.steamstatic.com",
            "shared.akamai.steamstatic.com",
            "cdn.akamai.steamstatic.com",
            "cdn.cloudflare.steamstatic.com",
            "steamcdn-a.akamaihd.net",
            "store.steampowered.com"
    );

    static HttpPayload get(String initialUrl) throws IOException {
        String current = initialUrl;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            URI uri = URI.create(current);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || !isAllowedHost(uri.getHost())) {
                throw new IOException("Disallowed artwork URL host");
            }
            HttpURLConnection conn = (HttpURLConnection) uri.toURL().openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", "GameOrbit/" + AppVersion.CURRENT);
            try {
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String location = conn.getHeaderField("Location");
                    if (location == null || location.isBlank()) {
                        return new HttpPayload(code, conn.getContentType(), new byte[0]);
                    }
                    URI resolved = uri.resolve(location);
                    if (!"https".equalsIgnoreCase(resolved.getScheme()) || !isAllowedHost(resolved.getHost())) {
                        throw new IOException("Disallowed redirect host");
                    }
                    current = resolved.toString();
                    continue;
                }
                if (code != 200) {
                    return new HttpPayload(code, conn.getContentType(), new byte[0]);
                }
                try (InputStream in = conn.getInputStream()) {
                    byte[] body = in.readNBytes(MAX_IMAGE_BYTES + 1);
                    if (body.length > MAX_IMAGE_BYTES) {
                        return new HttpPayload(code, conn.getContentType(), new byte[0]);
                    }
                    return new HttpPayload(code, conn.getContentType(), body);
                }
            } finally {
                conn.disconnect();
            }
        }
        throw new IOException("Too many redirects");
    }

    static boolean isAllowedHost(String host) {
        if (host == null) return false;
        String lower = host.toLowerCase(Locale.ROOT);
        return ALLOWED_HOSTS.contains(lower) || lower.endsWith(".steamstatic.com");
    }

    static boolean hasMinimumDimensions(byte[] bytes, int minW, int minH) {
        try (var input = new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = javax.imageio.ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return false;
            var reader = readers.next();
            try {
                reader.setInput(input);
                return reader.getWidth(0) >= minW && reader.getHeight(0) >= minH;
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            return false;
        }
    }
}
