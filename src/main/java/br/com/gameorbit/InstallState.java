package br.com.gameorbit;

/**
 * Whether a library game can be played from this computer right now. The library keeps every game it
 * has ever seen (hours, sessions, favorites, artwork); this state only says whether a usable installation
 * exists. It is computed while the app runs ({@link Library#state(Game)}) and never stored, so a drive
 * that comes back restores the game without touching its history.
 */
public enum InstallState {
    /** A known installation is present (or the game is launcher-managed and was last detected). */
    INSTALLED,
    /**
     * The last known installation is on a drive, network share or library folder that is not reachable
     * now (disconnected or removed SSD, changed drive letter). Not counted as installed, never deleted.
     */
    UNAVAILABLE,
    /** No installation: the launcher no longer lists it, or a manual game's file or shortcut target is gone. */
    NOT_INSTALLED,
    /**
     * The last scan could not confirm it (launcher data unreadable, access denied, scan incomplete).
     * Kept with the installed games: a failed check is never treated as an uninstall.
     */
    UNKNOWN;

    /** Counted and shown with the installed games, and playable. */
    public boolean available() {
        return this == INSTALLED || this == UNKNOWN;
    }
}
