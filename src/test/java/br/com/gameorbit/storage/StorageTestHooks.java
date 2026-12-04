package br.com.gameorbit.storage;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** Hooks for tests outside this package (the window tests) that need a storage walk under their control. */
public final class StorageTestHooks {
    private StorageTestHooks() {}

    /**
     * A walk that never finishes on its own: every folder holds one small file and one subfolder, with a
     * short pause per listing. It only stops when the scheduler cancels it (pause or close).
     *
     * @param listings counts the folders listed, so a test can see whether walking is going on
     */
    public static Supplier<DirectorySizer> endlessWalk(AtomicInteger listings) {
        DirectoryLister endless = new DirectoryLister() {
            @Override public Listing list(String directory, Entries out) {
                listings.incrementAndGet();
                try {
                    Thread.sleep(5);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return Listing.FAILED;
                }
                out.entry("data.bin", false, false, 1024, -1, 0);
                out.entry("d", true, false, 0, -1, 0);
                return Listing.OK;
            }

            @Override public String child(String directory, String name) {
                return directory + "/" + name;
            }

            @Override public boolean reportsAllocation() { return false; }

            @Override public boolean reportsFileIds() { return false; }
        };
        return () -> new DirectorySizer(endless);
    }
}
