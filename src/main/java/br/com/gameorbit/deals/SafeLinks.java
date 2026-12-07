package br.com.gameorbit.deals;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Which URLs from the feed may be opened or downloaded. The feed is data from outside the app, so every
 * link is checked again here: https only, default port, no user-info, no control characters, and a host
 * of the provider that published it. Anything else is dropped (the button is simply not shown).
 */
public final class SafeLinks {
    private SafeLinks() {}

    static final int MAX_LENGTH = 2048;

    /** Pages that may open in the browser: the providers' own sites (GamerPower's /open/ links redirect to the store there). */
    static final Set<String> PAGE_HOSTS = Set.of("gg.deals", "www.gamerpower.com", "gamerpower.com");

    /** Hosts images may be downloaded from (GamerPower thumbnails). Steam artwork goes through {@code Artwork}. */
    static final Set<String> IMAGE_HOSTS = Set.of("www.gamerpower.com", "gamerpower.com");

    /** A provider page that is safe to open in the browser, or empty. */
    public static Optional<URI> page(String raw) {
        return check(raw, PAGE_HOSTS);
    }

    /** An image URL that is safe to download, or empty. */
    public static Optional<URI> image(String raw) {
        return check(raw, IMAGE_HOSTS);
    }

    /** The https feed address configured by the user; any host, still https only and without credentials. */
    public static Optional<URI> feed(String raw) {
        return check(raw, null);
    }

    private static Optional<URI> check(String raw, Set<String> hosts) {
        if (raw == null || raw.isEmpty() || raw.length() > MAX_LENGTH) return Optional.empty();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c <= ' ' || c == 0x7f || c == '\\') return Optional.empty();
        }
        try {
            URI uri = new URI(raw);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.isOpaque()) return Optional.empty();
            if (uri.getRawUserInfo() != null || uri.getHost() == null) return Optional.empty();
            if (uri.getPort() != -1 && uri.getPort() != 443) return Optional.empty();
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            if (hosts != null && !hosts.contains(host)) return Optional.empty();
            return Optional.of(uri);
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
    }
}
