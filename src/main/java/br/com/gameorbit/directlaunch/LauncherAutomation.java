package br.com.gameorbit.directlaunch;

/**
 * One launcher integration: which window to read and how to decide, from a snapshot, whether the
 * correct Play button can be pressed. Implementations never press anything themselves and never
 * choose for the user (profiles, versions, modpacks, accounts stay as the user left them).
 */
public interface LauncherAutomation {

    /** GameOrbit game id this integration starts (its card and playtime history stay the same). */
    String gameId();

    AccessibilityBridge.WindowQuery window();

    Decision inspect(AccessibleNode root);

    /** What to do with the current snapshot. Reasons are short codes, safe to log. */
    sealed interface Decision {
        /**
         * Not ready yet (window, content or button still missing): look again later. When
         * {@code conclusiveAfter} is positive, the same reason seen in that many consecutive reads is
         * treated as final (the page is fully shown but cannot be handled) instead of waiting for the
         * timeout.
         */
        record Wait(String reason, int conclusiveAfter) implements Decision {
            public Wait(String reason) { this(reason, 0); }
        }
        /** The correct, enabled Play button. */
        record Press(AccessibleNode button) implements Decision {}
        /** Something needs the user (dialog, other page, ambiguity): stop and leave it manual. */
        record Stop(String reason) implements Decision {}
    }
}
