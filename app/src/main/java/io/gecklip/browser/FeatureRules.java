package io.gecklip.browser;

final class FeatureRules {
    static final long IDLE_MS = 15 * 60_000L;
    static boolean popup(int mode, boolean gesture) {
        return mode == 2 || (mode == 0 && gesture);
    }
    static boolean canSleep(boolean active, boolean playing, boolean loading, long elapsed) {
        return !active && !playing && !loading && elapsed >= IDLE_MS;
    }
    static boolean remember(double position, double duration) {
        return Double.isFinite(duration) && position >= 10 && position < duration - 10;
    }
    static double seek(double position, double duration, int direction) {
        return Math.max(0, Math.min(duration, position + direction * 10));
    }
    static int swipe(float dx, float dy) {
        return Math.abs(dx) >= 52 && Math.abs(dx) > 2 * Math.abs(dy) ? (dx < 0 ? 1 : -1) : 0;
    }
    static boolean dismissTab(float dx, float width) {
        return width > 0 && Math.abs(dx) >= width * 0.32f;
    }
}
