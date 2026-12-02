package br.com.gameorbit.directlaunch;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * In-memory snapshot of one element of a launcher's accessibility tree (MSAA roles and states).
 * Names can carry personal data (account, installation names): snapshots are never logged,
 * exported or kept after the attempt. {@code handle} is the bridge's reference used to press it.
 */
public record AccessibleNode(int role, String name, int state, String defaultAction, List<AccessibleNode> children, Object handle) {
    public static final int ROLE_ALERT = 8, ROLE_DIALOG = 18, ROLE_TAB = 37, ROLE_BUTTON = 43;
    public static final int STATE_UNAVAILABLE = 0x1, STATE_SELECTED = 0x2, STATE_INVISIBLE = 0x8000, STATE_OFFSCREEN = 0x10000;

    public AccessibleNode {
        name = name == null ? "" : name.strip();
        defaultAction = defaultAction == null ? "" : defaultAction;
        children = children == null ? List.of() : List.copyOf(children);
    }

    public boolean has(int flag) { return (state & flag) != 0; }
    public boolean visible() { return !has(STATE_INVISIBLE) && !has(STATE_OFFSCREEN); }

    /** Every node of this subtree (depth first) that matches. */
    public List<AccessibleNode> find(Predicate<AccessibleNode> test) {
        List<AccessibleNode> out = new ArrayList<>();
        collect(this, test, out);
        return out;
    }

    public int size() {
        int n = 1;
        for (AccessibleNode c : children) n += c.size();
        return n;
    }

    private static void collect(AccessibleNode node, Predicate<AccessibleNode> test, List<AccessibleNode> out) {
        if (test.test(node)) out.add(node);
        for (AccessibleNode c : node.children) collect(c, test, out);
    }

    @Override public String toString() { return "AccessibleNode[role=" + role + ", state=0x" + Integer.toHexString(state) + "]"; } // never the name
}
