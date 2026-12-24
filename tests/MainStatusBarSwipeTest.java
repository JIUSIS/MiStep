package com.jiusis.mistep;

public final class MainStatusBarSwipeTest {
    private static int checks;

    private static boolean swipe(float left, float x0, float y0, float x, float y, long elapsed) {
        return MainStatusBarSwipe.matches(left, 622, .7471545f, 1080, 113, 66,
                x0, y0, x, y, elapsed, 500);
    }

    private static void check(boolean condition, String what) {
        checks++;
        if (!condition) throw new AssertionError(what);
    }

    public static void main(String[] args) {
        check(swipe(0, 370, 629, 372, 816, 250), "left main edge");
        check(swipe(273, 952, 629, 943, 816, 250), "right main edge");
        check(!swipe(273, 172, 629, 173, 816, 250), "left side task");
        check(!swipe(0, 952, 629, 953, 816, 250), "right side task");
        check(!swipe(0, 370, 4, 372, 191, 250), "physical top is outside the projected edge");
        check(MainStatusBarSwipe.startsAboveMain(622, 113, 4), "physical top above the projected main pane");
        check(MainStatusBarSwipe.startsAboveMain(622, 113, 113), "native physical edge band is inclusive");
        check(!MainStatusBarSwipe.startsAboveMain(622, 113, 114), "only the native physical edge band");
        check(!MainStatusBarSwipe.startsAboveMain(80, 113, 80), "main edge wins if both bands overlap");
        check(!MainStatusBarSwipe.startsAboveMain(0, 113, 4), "an unshifted display keeps its original top");
        check(!swipe(0, 370, 620, 372, 816, 250), "strip above main");
        check(!swipe(0, 370, 710, 372, 880, 250), "content below edge band");
        check(!swipe(0, 370, 629, 372, 675, 140), "distance below projected threshold");
        check(!swipe(0, 370, 629, 372, 541, 140), "upward");
        check(!swipe(0, 370, 629, 545, 689, 140), "horizontal gesture");
        check(!swipe(0, 790, 629, 816, 816, 140), "leaves main pane");
        check(!swipe(0, 370, 629, 372, 816, 500), "expired");
        check(!swipe(0, 370, 629, 372, 816, -1), "sample before down");
        check(!MainStatusBarSwipe.matches(0, 0, 1, 1080, 113, 66,
                300, 6, 301, 170, 200, 500), "unscaled display");
        check(!MainStatusBarSwipe.matches(273, 622, .7471545f, 1080, 113, 66,
                952, 629, 943, 816, 250, 220), "honor the device timeout");
        System.out.println("MainStatusBarSwipe: " + checks + " checks passed");
    }
}
