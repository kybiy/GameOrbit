package br.com.gameorbit;

import java.nio.file.Path;

/** Test-only child process: holds the GameOrbit instance lock until killed. */
public final class LockHolder {
    public static void main(String[] args) throws Exception {
        InstanceGuard guard = InstanceGuard.tryAcquire(Path.of(args[0]));
        System.out.println(guard == null ? "busy" : "locked");
        System.out.flush();
        Thread.sleep(60_000);
    }
}
