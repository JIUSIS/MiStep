package com.jiusis.mistep;

public final class ControlCenterTitleStyleTest {
    private static int checks;
    private static void check(boolean value) { checks++; if (!value) throw new AssertionError("check " + checks); }

    public static void main(String[] args) {
        check(ControlCenterTitleStyle.CLOCK_LETTER_SPACING == -.02f);
        int[] primaries = {0xff17181b, 0xfff5f6f8, 0xff000000, 0xffffffff, 0x80abcdef};
        for (int primary : primaries) {
            int tint = ControlCenterTitleStyle.modelTint(primary);
            int alpha = (tint >>> 24) & 0xff;
            check(alpha >= 0xa0 && alpha <= 0xa8);
            check((tint & 0x00ffffff) == (primary & 0x00ffffff));
        }
        check(ControlCenterTitleStyle.MODEL_ALPHA >= 0xa0 && ControlCenterTitleStyle.MODEL_ALPHA <= 0xa8);
        check(ControlCenterTitleStyle.modelTint(0xff17181b) == 0xa417181b);
        System.out.println("ControlCenterTitleStyle " + checks + " checks passed");
    }
}
