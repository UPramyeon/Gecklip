package io.gecklip.browser;

// Distances are in dp. Small reversals should not flicker the controls.
final class ScrollBars {
    private static final float HIDE_DP = 48f;
    private static final float SHOW_DP = 64f;

    private float travel;
    private boolean hidden;

    void reset() {
        travel = 0;
        hidden = false;
    }

    void clearTravel() {
        travel = 0;
    }

    boolean release() {
        if (hidden && travel <= -SHOW_DP) reset();
        return hidden;
    }

    boolean update(float delta, float position, boolean user, boolean touching) {
        if (position <= 0) {
            reset();
        } else if (!user) {
            travel = 0;
        } else if (delta == 0) {
            return hidden;
        } else if (hidden) {
            travel = delta < 0 ? travel + delta : 0;
            // Moving the page under an active drag changes GeckoView's touch coordinates.
            if (!touching) release();
        } else {
            travel = delta > 0 ? travel + delta : 0;
            if (position >= HIDE_DP && travel >= HIDE_DP) {
                hidden = true;
                travel = 0;
            }
        }
        return hidden;
    }
}
