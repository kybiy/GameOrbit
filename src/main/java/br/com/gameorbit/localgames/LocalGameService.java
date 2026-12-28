package br.com.gameorbit.localgames;

import br.com.gameorbit.Game;
import br.com.gameorbit.InstallState;
import br.com.gameorbit.Library;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Local game detection tied to the library: scan, suggest, accept, reject and relink.
 *
 * <p>Detection never changes the library by itself except in {@link Mode#AUTO_HIGH}, which adds only
 * {@link LocalCandidate.Confidence#HIGH} candidates (several independent signals) and only after an
 * explicit scan. A candidate that very likely is a manual game whose files moved (same executable name and
 * same recorded product name, game currently unavailable) is offered as a relink, which keeps the game's id,
 * hours, favorite and artwork ({@link Library#relinkExecutable}).
 */
public final class LocalGameService {
    public enum Mode {
        OFF, REVIEW, AUTO_HIGH;

        public static Mode parse(String value) {
            if (value == null) return REVIEW;
            return switch (value.strip().toLowerCase(Locale.ROOT)) {
                case "off" -> OFF;
                case "auto", "auto-high", "auto_high" -> AUTO_HIGH;
                default -> REVIEW;
            };
        }

        public String code() {
            return this == AUTO_HIGH ? "auto" : name().toLowerCase(Locale.ROOT);
        }
    }

    public static final String MODE_SETTING = "local.detect.mode";
    private static final String PRODUCT_PREFIX = "local.product.";

    private final Library library;
    private final LocalGameSources sources;
    private final ExecutableMetadata.Reader metadata;
    private final RejectedCandidates rejected;
    private final LocalGameDetector.Config config;

    public LocalGameService(Library library, LocalGameSources sources, ExecutableMetadata.Reader metadata) {
        this(library, sources, metadata, LocalGameDetector.Config.system());
    }

    public LocalGameService(Library library, LocalGameSources sources, ExecutableMetadata.Reader metadata, LocalGameDetector.Config config) {
        this.config = config;
        this.library = library;
        this.sources = sources;
        this.metadata = metadata;
        this.rejected = new RejectedCandidates(k -> library.setting(k, ""), library::settingValue);
    }

    public Mode mode() {
        return Mode.parse(library.setting(MODE_SETTING, "review"));
    }

    public void mode(Mode mode) {
        library.settingValue(MODE_SETTING, mode.code());
    }

    public RejectedCandidates rejected() {
        return rejected;
    }

    /** Scans now (call off the JavaFX thread). Returns nothing when detection is off. */
    public LocalGameDetector.Result scan(BooleanSupplier cancelled) {
        if (mode() == Mode.OFF) {
            return new LocalGameDetector.Result(List.of(), new LocalGameDetector.Stats(0, 0, 0, 0, 0, 0, 0, false));
        }
        GameIdentity.Index index = new GameIdentity.Index(library.snapshot());
        LocalGameDetector detector = new LocalGameDetector(sources, metadata, config);
        LocalGameDetector.Result raw = detector.scan(index, rejected::contains, cancelled);
        List<LocalCandidate> withRelinks = new ArrayList<>();
        for (LocalCandidate c : raw.candidates()) withRelinks.add(relinkSuggestion(c));
        return new LocalGameDetector.Result(List.copyOf(withRelinks), raw.stats());
    }

    /** Adds the HIGH-confidence new candidates when the mode is {@link Mode#AUTO_HIGH}; returns the games added. */
    public List<Game> autoAccept(LocalGameDetector.Result result) {
        List<Game> added = new ArrayList<>();
        if (mode() != Mode.AUTO_HIGH) return added;
        for (LocalCandidate c : result.candidates()) {
            if (c.confidence() == LocalCandidate.Confidence.HIGH && c.relinkGameId().isEmpty()) {
                added.add(accept(c, c.displayName(), c.exe()));
            }
        }
        return added;
    }

    /**
     * Adds the candidate to the library as a manual game ("Local"). The user may correct the name and the
     * executable (any executable of the same folder). When the game has its own launcher and the suggested executable
     * is kept, Play opens the launcher and the executable is monitored. Elevation is never enabled here.
     */
    public Game accept(LocalCandidate candidate, String name, Path exe) {
        Path chosen = exe == null ? candidate.exe() : exe;
        String title = name == null || name.isBlank() ? candidate.displayName() : name.strip();
        String id = "local:" + UUID.randomUUID();
        Path launcher = chosen.equals(candidate.exe()) ? candidate.launcher().orElse(null) : null;
        Game game = new Game(id, title, "Local", candidate.installDir().toString(), (launcher == null ? chosen : launcher).toString(), "", true,
                launcher == null ? "" : chosen.toString(), 0, false);
        library.add(game);
        recordProduct(id, chosen);
        return game;
    }

    /** Points an existing manual game at the candidate's executable (moved or reinstalled), keeping its history. */
    public Game relink(LocalCandidate candidate) {
        if (candidate.relinkGameId().isEmpty()) throw new IllegalArgumentException("no relink suggestion");
        Game relinked = library.relinkExecutable(candidate.relinkGameId(), candidate.exe());
        if (relinked != null) recordProduct(relinked.id(), candidate.exe());
        return relinked;
    }

    public void reject(LocalCandidate candidate) {
        rejected.reject(candidate.identityKey());
    }

    private void recordProduct(String gameId, Path exe) {
        ExecutableMetadata m = metadata.read(exe);
        if (!m.productName().isBlank()) library.settingValue(PRODUCT_PREFIX + gameId, m.productName());
    }

    private LocalCandidate relinkSuggestion(LocalCandidate c) {
        ExecutableMetadata meta = metadata.read(c.exe());
        if (meta.productName().isBlank()) return c;
        String file = c.exe().getFileName().toString();
        String match = "";
        for (Game g : library.snapshot()) {
            if (!g.manual() || library.state(g) == InstallState.INSTALLED || g.executable() == null || g.executable().isBlank()) continue;
            Path old = Path.of(g.executable());
            if (old.getFileName() == null || !old.getFileName().toString().equalsIgnoreCase(file)) continue;
            if (Files.exists(old)) continue;
            String product = library.setting(PRODUCT_PREFIX + g.id(), "");
            if (product.isBlank() || !product.equalsIgnoreCase(meta.productName())) continue;
            if (!match.isEmpty()) return c; // two possible targets: never guess
            match = g.id();
        }
        return match.isEmpty() ? c : c.withRelink(match);
    }
}
