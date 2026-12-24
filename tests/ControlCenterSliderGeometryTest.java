package com.jiusis.mistep;

public final class ControlCenterSliderGeometryTest {
    private static int checks;
    private static void check(boolean value) {
        checks++;
        if (!value) throw new AssertionError("check " + checks + " line "
                + Thread.currentThread().getStackTrace()[2].getLineNumber());
    }

    public static void main(String[] args) {
        // 48×108dp、3x：144×324px 的竖向胶囊。
        final float top = 300f, height = 324f;
        check(Math.abs(ControlCenterSliderGeometry.fraction(0, 15)) < 1e-6f);
        check(Math.abs(ControlCenterSliderGeometry.fraction(15, 15) - 1f) < 1e-6f);
        check(Math.abs(ControlCenterSliderGeometry.fraction(8, 16) - .5f) < 1e-6f);
        check(ControlCenterSliderGeometry.fraction(-4, 15) == 0f);
        check(ControlCenterSliderGeometry.fraction(30, 15) == 1f);
        check(ControlCenterSliderGeometry.fraction(0, 0) == 0f);
        check(ControlCenterSliderGeometry.percent(8, 16) == 50f);
        check(ControlCenterSliderGeometry.progressAtPercent(50f, 16383) == 8192);
        check(ControlCenterSliderGeometry.progressAtPercent(100f, 16383) == 16383);
        check(ControlCenterSliderGeometry.progressAfterStep(8192, 16383, true) == 9011);
        check(ControlCenterSliderGeometry.progressAfterStep(8192, 16383, false) == 7373);
        check(ControlCenterSliderGeometry.progressAfterStep(2, 15, true) == 3);
        check(ControlCenterSliderGeometry.progressAfterStep(0, 15, false) == 0);
        check(ControlCenterSliderGeometry.progressAfterStep(16380, 16383, true) == 16383);
        check(ControlCenterSliderGeometry.progressAfterStep(16383, 16383, true) == 16383);

        // 0% 液面落在底边，100% 落在顶边：液柱向上长。
        check(ControlCenterSliderGeometry.liquidTop(top, height, 0, 15) == top + height);
        check(ControlCenterSliderGeometry.liquidTop(top, height, 15, 15) == top);
        check(Math.abs(ControlCenterSliderGeometry.liquidTop(top, height, 5, 10) - (top + height / 2)) < 1e-4f);
        check(ControlCenterSliderGeometry.liquidTop(top, 0, 7, 15) == top);
        check(ControlCenterSliderGeometry.liquidHeight(top, height, 0, 15) == 0f);
        check(ControlCenterSliderGeometry.liquidHeight(top, height, 15, 15) == height);

        // 从已有进度增减；整段可见高度对应整个量程。
        check(ControlCenterSliderGeometry.progressAfterDrag(5, 0, height, 15) == 5);
        check(ControlCenterSliderGeometry.progressAfterDrag(5, height * .2f, height, 15) == 8);
        check(ControlCenterSliderGeometry.progressAfterDrag(5, -height * .2f, height, 15) == 2);
        check(ControlCenterSliderGeometry.progressAfterDrag(5, height * 2, height, 15) == 15);
        check(ControlCenterSliderGeometry.progressAfterDrag(5, -height * 2, height, 15) == 0);
        float startY = ControlCenterSliderGeometry.liquidTop(top, height, 5, 15);
        for (int progress = 0; progress <= 15; progress++) {
            float y = ControlCenterSliderGeometry.liquidTop(top, height, progress, 15);
            check(ControlCenterSliderGeometry.progressAfterDrag(5, startY - y, height, 15) == progress);
        }

        // 反色：液面盖过这条基线才把前景换成亮色。
        check(ControlCenterSliderGeometry.inkAt(top + 100, top + 200, 0xffffffff, 0xff000000) == 0xffffffff);
        check(ControlCenterSliderGeometry.inkAt(top + 100, top + 50, 0xffffffff, 0xff000000) == 0xff000000);
        check(ControlCenterSliderGeometry.inkAt(top + 100, top + 100, 0xffffffff, 0xff000000) == 0xffffffff);

        // 圆角 19dp（3x=57px）：透明圆角不属于滑杆，内部整段都属于它。
        final float left = 100f, width = 144f, radius = 57f;
        float right = left + width, bottom = top + height;
        check(!ControlCenterSliderGeometry.owns(left, top, right, bottom, radius, left, top));
        check(!ControlCenterSliderGeometry.owns(left, top, right, bottom, radius, left + 1, top + 1));
        check(ControlCenterSliderGeometry.owns(left, top, right, bottom, radius,
                left + width / 2, top + 4));
        check(ControlCenterSliderGeometry.owns(left, top, right, bottom, radius,
                left + width / 2, bottom - 4));
        check(ControlCenterSliderGeometry.owns(left, top, right, bottom, radius, left + 60, top + 160));
        check(!ControlCenterSliderGeometry.owns(left, top, right, bottom, radius, right, bottom - 1));
        check(!ControlCenterSliderGeometry.owns(left, top, right, bottom, radius, left, bottom));
        check(!ControlCenterSliderGeometry.owns(left, top, right, bottom, radius, left - 1, top + 100));
        check(!ControlCenterSliderGeometry.owns(left, top, left, bottom, radius, left, top));
        check(ControlCenterSliderGeometry.owns(left, top, right, bottom, left + 60, top + 160));

        int inside = 0, total = 0;
        for (int dy = 0; dy < Math.round(height); dy += 3)
            for (int dx = 0; dx < Math.round(width); dx += 3) {
                total++;
                if (ControlCenterSliderGeometry.owns(left, top, right, bottom, radius,
                        left + dx, top + dy)) inside++;
            }
        check(inside > total * .92f && inside < total);

        // 可见玻璃面内缩 0.3dp（3x≈0.9px）。
        final float inset = .9f;
        check(!ControlCenterSliderGeometry.ownsInset(0, 0, 144, 324, inset, 57f, 72f, .4f));
        check(ControlCenterSliderGeometry.ownsInset(0, 0, 144, 324, inset, 57f, 72f, .95f));
        check(ControlCenterSliderGeometry.ownsInset(0, 0, 144, 324, inset, 57f, 72f, 162f));
        check(!ControlCenterSliderGeometry.ownsInset(0, 0, 144, 324, inset, 57f, .4f, 162f));
        check(!ControlCenterSliderGeometry.ownsInset(0, 0, 144, 324, inset, 57f, 143.5f, 162f));
        check(!ControlCenterSliderGeometry.ownsInset(0, 0, 144, 324, inset, 57f, 1f, 1f));
        check(!ControlCenterSliderGeometry.ownsInset(0, 0, 1, 1, 2f, 1f, .5f, .5f));

        check(ControlCenterSliderGeometry.pressedScale(true) == ControlCenterSliderGeometry.PRESSED_SCALE);
        check(ControlCenterSliderGeometry.PRESSED_SCALE == 1.03f);
        check(ControlCenterSliderGeometry.pressedScale(false) == 1f);
        check(ControlCenterSliderGeometry.REFERENCE_WIDTH_DP == 48f);
        check(ControlCenterSliderGeometry.REFERENCE_HEIGHT_DP == 108f);
        System.out.println("ControlCenterSliderGeometry " + checks + " checks passed");
    }
}
