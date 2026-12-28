package br.com.gameorbit.localgames;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * A program that may be a game installed outside the supported launchers. Nothing is added to the library
 * until the user accepts it (or confirms automatic acceptance for {@link Confidence#HIGH} candidates).
 *
 * @param exe          executable that would be launched and monitored
 * @param installDir   folder of the installation
 * @param displayName  suggested name (the user can correct it)
 * @param confidence   how sure the detector is, from several independent signals
 * @param score        sum of the signal weights
 * @param reasons      signals that were seen, as stable codes (see {@link Signal})
 * @param sources      where the program was found
 * @param engine       recognised engine, if any
 * @param publisher    company name from the executable or the uninstall entry
 * @param alternatives other executables of the same folder, offered when the user corrects the choice
 * @param relinkGameId an unavailable manual game this one very likely is after a move or reinstall (same
 *                     executable name and product name); empty otherwise
 * @param launcher     the game's own launcher, when its shortcut opens that instead of {@code exe}: it is what
 *                     Play starts, while {@code exe} is what is monitored
 */
public record LocalCandidate(Path exe, Path installDir, String displayName, Confidence confidence, int score,
                             List<Signal> reasons, Set<Source> sources, Optional<GameEngine> engine, String publisher,
                             List<Path> alternatives, String relinkGameId, Optional<Path> launcher) {
    public enum Confidence { HIGH, MEDIUM, LOW }

    public enum Source { SHORTCUT, START_MENU, UNINSTALL_ENTRY, GAMES_FOLDER }

    /** Evidence seen for a candidate. Weights are in {@link LocalGameDetector}. */
    public enum Signal {
        ENGINE_LAYOUT, SHORTCUT, START_MENU_GAMES, UNINSTALL_ENTRY, GAMES_FOLDER, VERSION_INFO, NAME_MATCH, MIDDLEWARE, LARGE_EXECUTABLE,
        UTILITY_WORDS, NON_GAME_PUBLISHER
    }

    public LocalCandidate {
        reasons = List.copyOf(reasons);
        sources = Set.copyOf(sources);
        alternatives = List.copyOf(alternatives);
        relinkGameId = relinkGameId == null ? "" : relinkGameId;
    }

    /** Stable identity of the candidate (used to remember rejections). */
    public String identityKey() {
        return GameIdentity.key(exe);
    }

    public LocalCandidate withRelink(String gameId) {
        return new LocalCandidate(exe, installDir, displayName, confidence, score, reasons, sources, engine, publisher, alternatives, gameId, launcher);
    }
}
