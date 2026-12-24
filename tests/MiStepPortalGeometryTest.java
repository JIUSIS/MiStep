package com.jiusis.mistep;

/** 缩放主区的内容提取几何：屏幕直通、缩放映射、越界与双指容差边界。 */
public final class MiStepPortalGeometryTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    private static boolean same(int[] a, int[] b) {
        return a != null && b != null && a.length == 4 && b.length == 4
                && a[0] == b[0] && a[1] == b[1] && a[2] == b[2] && a[3] == b[3];
    }

    public static void main(String[] args) {
        final int[] leftPane = {0, 622, 807, 2460};
        final int[] rightPane = {273, 622, 1080, 2460};
        final float scale = 0.7465f;
        final int statusBar = 120;
        final float tolerance = 16f;

        // 1) 未缩放：屏幕坐标直通，原样返回。
        int[] plain = {100, 800, 300, 1000};
        float[] plainTouch = {200, 900};
        int[] plainHit = MiStepPortalGeometry.locate(plain, plainTouch, leftPane, 1f, statusBar,
                200, 900, tolerance);
        check(same(plainHit, plain), "unscaled rect passes through unchanged");

        // 2) 缩放：应用坐标映射到左侧主区屏幕坐标后命中。
        int[] appRect = {400, 300, 900, 800};
        float[] appTouch = {600, 500};
        int[] expectedLeft = {299, 846, 672, 1219};
        float leftX = leftPane[0] + appTouch[0] * scale;
        float leftY = leftPane[1] + appTouch[1] * scale;
        int[] mappedLeft = MiStepPortalGeometry.locate(appRect, appTouch, leftPane, scale, statusBar,
                leftX, leftY, tolerance);
        check(same(mappedLeft, expectedLeft), "app rect maps into the left main pane");
        check(mappedLeft[0] <= leftX && leftX <= mappedLeft[2]
                && mappedLeft[1] <= leftY && leftY <= mappedLeft[3],
                "mapped rect contains the mapped touch point");

        // 3) 主区在右：同一应用矩形平移到右主区。
        float rightX = rightPane[0] + appTouch[0] * scale;
        float rightY = rightPane[1] + appTouch[1] * scale;
        int[] mappedRight = MiStepPortalGeometry.locate(appRect, appTouch, rightPane, scale, statusBar,
                rightX, rightY, tolerance);
        check(same(mappedRight, new int[]{572, 846, 945, 1219}), "mapping follows a right-hand main pane");

        // 4) 已是屏幕坐标的回调：即使主区被缩放也按直通接受。
        int[] screenRect = {100, 700, 300, 900};
        check(same(MiStepPortalGeometry.locate(screenRect, new float[]{200, 800}, leftPane, scale,
                statusBar, 200, 800, tolerance), screenRect), "screen-space rect is not mapped twice");

        // 5) 越界拒绝：应用矩形完全在主区之外，或映射后触点落到主区外。
        check(MiStepPortalGeometry.locate(new int[]{2000, 3000, 3000, 4000}, appTouch, leftPane,
                scale, statusBar, leftX, leftY, tolerance) == null, "rect outside the pane is refused");
        check(MiStepPortalGeometry.mapRect(new int[]{2000, 3000, 3000, 4000}, leftPane, scale) == null,
                "mapping an off-pane rect yields null");
        check(MiStepPortalGeometry.mapPoint(new float[]{1600f, 200f}, leftPane, scale) == null,
                "mapped touch outside the pane is refused");

        // 6) 抖动超过容差拒绝，恰好等于容差仍接受。
        check(MiStepPortalGeometry.locate(appRect, appTouch, leftPane, scale, statusBar,
                leftX + tolerance + 1f, leftY, tolerance) == null, "drift beyond tolerance is refused");
        check(same(MiStepPortalGeometry.locate(appRect, appTouch, leftPane, scale, statusBar,
                leftX + tolerance, leftY, tolerance), expectedLeft), "drift at tolerance is accepted");

        // 7) 状态栏与空矩形边界。
        check(MiStepPortalGeometry.locate(new int[]{10, 0, 100, 100}, new float[]{50, 50}, leftPane,
                1f, statusBar, 50, 50, tolerance) == null, "rect above the status bar is refused");
        check(MiStepPortalGeometry.locate(new int[]{100, 700, 100, 900}, new float[]{100, 800},
                leftPane, 1f, statusBar, 100, 800, tolerance) == null, "empty rect is refused");
        check(MiStepPortalGeometry.locate(null, null, leftPane, scale, statusBar, 0, 0, tolerance) == null,
                "missing geometry is refused");

        // 8) 双指按住容差（2 * slop）：两指都在容差内才算按住。
        float hold = 32f;
        check(MiStepPortalGeometry.stillHeld(0, 0, 12, -29, hold), "both fingers inside tolerance");
        check(MiStepPortalGeometry.stillHeld(32, 0, 0, 32, hold), "exact tolerance still holds");
        check(!MiStepPortalGeometry.stillHeld(33, 0, 0, 0, hold), "first finger beyond tolerance cancels");
        check(!MiStepPortalGeometry.stillHeld(0, 0, 0, -33, hold), "second finger beyond tolerance cancels");

        // 9) 非法缩放比与非法边界拒绝，避免除零或溢出坐标。
        check(MiStepPortalGeometry.mapRect(appRect, leftPane, 0f) == null, "zero scale is refused");
        check(MiStepPortalGeometry.mapRect(appRect, leftPane, Float.NaN) == null, "NaN scale is refused");
        check(MiStepPortalGeometry.mapPoint(appTouch, leftPane, -1f) == null, "negative scale is refused");

        System.out.println("MiStepPortalGeometry: " + checks + " checks passed");
    }
}
