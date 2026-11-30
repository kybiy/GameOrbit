package net.minecraft.client.main;

/**
 * Test-only stand-in with the vanilla client's entry-point name. MinecraftJavaTest starts it in a
 * child JVM with launcher-style arguments to exercise real Windows process identification; it
 * only sleeps and is destroyed by the test. No game is started.
 */
public final class Main {
    public static void main(String[] args) throws InterruptedException {
        Thread.sleep(60_000);
    }
}
