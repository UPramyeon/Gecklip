package io.gecklip.browser;

import java.util.List;

public final class TabNavigation {
    private TabNavigation() {}

    // A WebView created for window.open starts blank while waiting for its destination.
    public static boolean showStartPage(String url, boolean popup) {
        return !popup && "about:blank".equals(url);
    }

    public enum Action { FULLSCREEN, EDIT, HISTORY, HOME, CLOSE, EXIT }

    public static Action back(boolean fullscreen, boolean editing, boolean history, boolean canReturnHome, int count) {
        if (fullscreen) return Action.FULLSCREEN;
        if (editing) return Action.EDIT;
        if (history) return Action.HISTORY;
        if (canReturnHome) return Action.HOME;
        return count > 1 ? Action.CLOSE : Action.EXIT;
    }

    // IDs stay stable as background tabs disappear. Only use position as a fallback.
    public static int afterClose(List<Long> remaining, long active, long opener, int removedIndex) {
        int current = remaining.indexOf(active);
        if (current >= 0) return current;
        int parent = remaining.indexOf(opener);
        if (parent >= 0) return parent;
        return Math.min(Math.max(0, removedIndex - 1), remaining.size() - 1);
    }
}
