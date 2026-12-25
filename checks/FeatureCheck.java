package io.gecklip.browser;

final class FeatureCheck {
    public static void main(String[] args) {
        assert FeatureRules.popup(0, true);
        assert !FeatureRules.popup(0, false);
        assert !FeatureRules.popup(1, true);
        assert !FeatureRules.popup(1, false);
        assert FeatureRules.popup(2, false);
        assert FeatureRules.popup(2, true);
        assert FeatureRules.swipe(-60, 5) == 1;
        assert FeatureRules.swipe(60, -4) == -1;
        assert FeatureRules.swipe(-50, 0) == 0;
        assert FeatureRules.swipe(60, 40) == 0;
        assert FeatureRules.seek(5, 100, -1) == 0;
        assert FeatureRules.seek(97, 100, 1) == 100;
        assert FeatureRules.seek(40.5, 100, 1) == 50.5;
        assert !FeatureRules.remember(9, 200);
        assert FeatureRules.remember(11, 200);
        assert !FeatureRules.remember(190, 200);
        assert !FeatureRules.remember(20, Double.POSITIVE_INFINITY);
        assert !FeatureRules.canSleep(false, false, false, 899999);
        assert FeatureRules.canSleep(false, false, false, 900000);
        assert !FeatureRules.canSleep(true, false, false, 900000);
        assert !FeatureRules.canSleep(false, true, false, 900000);
        assert !FeatureRules.canSleep(false, false, true, 900000);
        assert FeatureRules.dismissTab(128, 400);
        assert FeatureRules.dismissTab(-150, 400);
        assert !FeatureRules.dismissTab(120, 400);
        assert !FeatureRules.dismissTab(100, 0);
        System.out.println("Feature checks passed");
    }
}
