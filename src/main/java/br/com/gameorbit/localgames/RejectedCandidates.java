package br.com.gameorbit.localgames;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Candidates the user rejected, remembered by canonical executable path so they are not suggested again.
 * Stored as one library setting (bounded to {@value #MAX}; the oldest entries are dropped).
 */
public final class RejectedCandidates {
    static final String SETTING = "local.rejected";
    static final int MAX = 2000;

    private final Function<String, String> read;
    private final BiConsumer<String, String> write;

    public RejectedCandidates(Function<String, String> read, BiConsumer<String, String> write) {
        this.read = read;
        this.write = write;
    }

    private synchronized Set<String> load() {
        Set<String> out = new LinkedHashSet<>();
        String raw = read.apply(SETTING);
        if (raw != null) for (String line : raw.split("\n")) if (!line.isBlank()) out.add(line.strip());
        return out;
    }

    public boolean contains(String identityKey) {
        return load().contains(identityKey);
    }

    public synchronized void reject(String identityKey) {
        if (identityKey == null || identityKey.isBlank() || identityKey.contains("\n")) return;
        Set<String> all = load();
        all.remove(identityKey);
        all.add(identityKey);
        List<String> list = new ArrayList<>(all);
        while (list.size() > MAX) list.remove(0);
        write.accept(SETTING, String.join("\n", list));
    }

    /** The user changed their mind: suggest it again. */
    public synchronized void forget(String identityKey) {
        Set<String> all = load();
        if (all.remove(identityKey)) write.accept(SETTING, String.join("\n", all));
    }

    public int size() {
        return load().size();
    }
}
