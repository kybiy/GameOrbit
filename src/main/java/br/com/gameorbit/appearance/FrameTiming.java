package br.com.gameorbit.appearance;

/**
 * Frame-rate capping without changing speed: a frame is kept only when it starts at least
 * {@code minInterval} after the previous kept frame; a kept frame then lasts until the next kept one starts.
 * The total duration of one loop is unchanged, so a 60 fps GIF capped to 15 fps plays in the same time,
 * and a GIF slower than the cap keeps every frame (it is never sped up or given extra frames).
 */
final class FrameTiming {
    private FrameTiming() {}

    static boolean[] keep(int[] delays, int minInterval) {
        boolean[] keep = new boolean[delays.length];
        long start = 0, lastKept = Long.MIN_VALUE / 2;
        for (int i = 0; i < delays.length; i++) {
            if (i == 0 || start - lastKept >= minInterval) {
                keep[i] = true;
                lastKept = start;
            }
            start += delays[i];
        }
        return keep;
    }

    static int count(boolean[] keep) {
        int n = 0;
        for (boolean k : keep) if (k) n++;
        return n;
    }

    /** Delay of each kept frame: the time until the next kept frame (or the end of the loop). */
    static int[] mergedDelays(int[] delays, boolean[] keep) {
        int[] out = new int[count(keep)];
        int k = -1;
        for (int i = 0; i < delays.length; i++) {
            if (keep[i]) k++;
            if (k >= 0) out[k] += delays[i];
        }
        return out;
    }
}
