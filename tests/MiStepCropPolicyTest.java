package com.jiusis.mistep;

/** 框选主窗的纯几何：裁切边界、最小尺寸、手柄命中、拖动与像素缩放。 */
public final class MiStepCropPolicyTest {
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
        // 1) 收进画面：越界部分按边界裁切。
        check(same(MiStepCropPolicy.clamp(new int[]{-20, -10, 300, 400}, 200, 300, 24),
                new int[]{0, 0, 200, 300}), "clamp keeps the selection inside the screen");
        check(same(MiStepCropPolicy.clamp(new int[]{50, 60, 400, 500}, 200, 300, 24),
                new int[]{50, 60, 200, 300}), "clamp trims the far edges");

        // 2) 最小尺寸：不足时向边界方向扩展，无法满足返回 null。
        check(same(MiStepCropPolicy.clamp(new int[]{10, 10, 20, 20}, 200, 300, 24),
                new int[]{10, 10, 34, 34}), "clamp grows a too-small selection");
        check(MiStepCropPolicy.clamp(new int[]{0, 0, 10, 10}, 10, 10, 24) == null,
                "image smaller than the minimum is refused");
        check(MiStepCropPolicy.clamp(null, 200, 300, 24) == null, "missing selection is refused");

        // 3) 手柄命中：四角、四边与内部。
        int[] rect = {40, 60, 240, 260};
        check(MiStepCropPolicy.handleAt(rect, 41, 61, 12) == 1, "top-left corner");
        check(MiStepCropPolicy.handleAt(rect, 239, 61, 12) == 2, "top-right corner");
        check(MiStepCropPolicy.handleAt(rect, 239, 259, 12) == 3, "bottom-right corner");
        check(MiStepCropPolicy.handleAt(rect, 41, 259, 12) == 4, "bottom-left corner");
        check(MiStepCropPolicy.handleAt(rect, 41, 160, 12) == 5, "left edge");
        check(MiStepCropPolicy.handleAt(rect, 140, 61, 12) == 6, "top edge");
        check(MiStepCropPolicy.handleAt(rect, 239, 160, 12) == 7, "right edge");
        check(MiStepCropPolicy.handleAt(rect, 140, 259, 12) == 8, "bottom edge");
        check(MiStepCropPolicy.handleAt(rect, 140, 160, 12) == MiStepCropPolicy.INSIDE, "inside");
        check(MiStepCropPolicy.handleAt(rect, 400, 400, 12) == MiStepCropPolicy.NONE, "outside");

        // 4) 拖动：整体移动被限制在画面内，拖边不会小于最小尺寸。
        check(same(MiStepCropPolicy.drag(rect, MiStepCropPolicy.INSIDE, 10, 20, 300, 400, 40),
                new int[]{50, 80, 250, 280}), "inside drag moves the whole selection");
        check(same(MiStepCropPolicy.drag(rect, MiStepCropPolicy.INSIDE, -500, -500, 300, 400, 40),
                new int[]{0, 0, 200, 200}), "inside drag stops at the screen edge");
        check(same(MiStepCropPolicy.drag(rect, 1, -100, -100, 300, 400, 40),
                new int[]{0, 0, 240, 260}), "corner drag keeps the opposite corner fixed");
        int[] shrunk = MiStepCropPolicy.drag(rect, 7, -400, 0, 300, 400, 40);
        check(shrunk[2] - shrunk[0] >= 40, "edge drag never goes below the minimum size");
        check(MiStepCropPolicy.drag(rect, 0, 10, 10, 300, 400, 40) == rect,
                "no handle leaves the selection untouched");

        // 5) 视图比例 → 位图像素。
        float[] ratio = MiStepCropPolicy.ratio(rect, 400, 400);
        check(ratio != null && Math.abs(ratio[0] - 0.1f) < 1e-4 && Math.abs(ratio[3] - 0.65f) < 1e-4,
                "ratio reflects the view geometry");
        check(same(MiStepCropPolicy.toPixels(ratio, 1080, 2400),
                new int[]{108, 360, 648, 1560}), "ratio maps onto bitmap pixels");
        check(MiStepCropPolicy.toPixels(new float[]{1f, 1f, 1f, 1f}, 1080, 2400)[2] == 1080,
                "pixel selection stays inside the bitmap");
        check(MiStepCropPolicy.ratio(null, 10, 10) == null, "missing rect has no ratio");

        // 6) 截图缩放上限。
        check(MiStepCropPolicy.scale(1000, 800, 1600) == 1f, "small capture is not scaled");
        check(Math.abs(MiStepCropPolicy.scale(3200, 1600, 1600) - 0.5f) < 1e-4,
                "long edge is limited to the maximum");
        check(MiStepCropPolicy.scale(0, 100, 1600) == 1f, "invalid size falls back to 1");

        System.out.println("MiStepCropPolicy: " + checks + " checks passed");
    }
}
