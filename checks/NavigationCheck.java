package io.gecklip.browser;

import java.util.List;
import static io.gecklip.browser.TabNavigation.*;
import static io.gecklip.browser.TabNavigation.Action.*;

class NavigationCheck {
    public static void main(String[] args) {
        assert showStartPage("about:blank", false);
        assert !showStartPage("about:blank", true);
        assert !showStartPage("https://example.org", false);
        assert back(true, true, true, true, 3) == FULLSCREEN;
        assert back(false, true, true, true, 3) == EDIT;
        assert back(false, false, true, true, 3) == HISTORY;
        assert back(false, false, false, false, 3) == CLOSE;
        assert back(false, false, false, false, 1) == EXIT;
        // A search from the start screen goes home before closing the tab or exiting.
        assert back(false, false, false, true, 1) == HOME;
        assert back(false, false, false, true, 3) == HOME;
        // A opened B and C. Closing C should return to A, even with B adjacent.
        assert afterClose(List.of(1L, 2L), 3, 1, 2) == 0;
        // A -> B -> C
        assert afterClose(List.of(1L, 2L), 3, 2, 2) == 1;
        assert afterClose(List.of(1L), 2, 1, 1) == 0;
        // Background removal and legacy sessions without opener IDs.
        assert afterClose(List.of(2L, 3L), 3, 0, 0) == 1;
        assert afterClose(List.of(1L, 2L), 3, 0, 2) == 1;
        assert afterClose(List.of(2L), 1, 0, 0) == 0;
        System.out.println("Navigation checks passed");
    }
}
