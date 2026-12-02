package br.com.gameorbit.directlaunch;

/**
 * Reads a launcher window's accessibility tree and performs an element's default accessibility
 * action. No mouse, keyboard, focus or window changes: the action is executed by the launcher's own
 * accessibility implementation. One instance per attempt, used from a single thread, then closed.
 */
public interface AccessibilityBridge extends AutoCloseable {

    /** Which top-level window to read: executable file name and window class (both exact, case-insensitive). */
    record WindowQuery(String executableName, String windowClass) {}

    /** Snapshot of the window's tree, or null while the window or its content does not exist yet. */
    AccessibleNode read(WindowQuery window) throws AccessibilityException;

    /** Runs the default action ("press") of a node from the latest snapshot. */
    void press(AccessibleNode node) throws AccessibilityException;

    @Override void close();

    final class AccessibilityException extends Exception {
        public AccessibilityException(String message) { super(message); }
        public AccessibilityException(String message, Throwable cause) { super(message, cause); }
    }
}
