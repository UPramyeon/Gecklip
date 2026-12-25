package io.gecklip.browser;
final class ScrollCheck {
    public static void main(String[] args) {
        ScrollBars bars = new ScrollBars();
        assert !bars.update(150, 150, false, false);
        assert !bars.update(20, 170, true, false);
        assert !bars.update(-3, 167, true, false);
        assert !bars.update(45, 212, true, false);
        assert bars.update(3, 215, true, false);
        assert bars.update(-15, 200, true, false);
        assert bars.update(-12, 188, true, false);
        assert bars.update(-1, 187, true, false);
        assert bars.update(-35, 152, true, true);
        assert bars.release();
        assert bars.update(-1, 151, true, true);
        assert !bars.release();
        assert bars.update(80, 231, true, false);
        assert !bars.update(-64, 167, true, false);
        assert bars.update(65, 232, true, false);
        assert bars.update(-64, 168, true, true);
        assert bars.update(2, 170, true, true);
        assert bars.release();
        assert !bars.update(-170, 0, true, true);
        assert bars.update(48, 48, true, false);
        assert !bars.update(-48, 0, true, true);
        assert bars.update(50, 237, true, false);
        assert bars.update(-20, 217, true, false);
        bars.clearTravel();
        assert bars.update(-15, 202, true, false);
        assert !bars.update(-202, 0, false, false);
        assert bars.update(70, 70, true, false);
        bars.reset();
        assert !bars.update(1, 71, true, false);
        System.out.println("Scroll controls passed");
    }
}
