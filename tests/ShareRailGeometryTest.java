package com.jiusis.mistep;

/**
 * 分享栏与副任务格的几何关系：平板横排四格、手机竖屏与折叠屏比例阈值。
 */
public final class ShareRailGeometryTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    private static boolean intersects(int[] rail, int[] cell) {
        return rail[0] < cell[2] && cell[0] < rail[2] && rail[1] < cell[3] && cell[1] < rail[3];
    }

    private static void geometry(String name, int width, int height, boolean right, float density,
            boolean tablet) {
        MiStepLayout layout = MiStepLayout.of(width, height, right, density, tablet);
        int railHeight = Math.round(56 * density);
        int[] rail = layout.shareRailBounds(railHeight);
        check(rail[0] == 0 && rail[2] == width, name + ": rail spans the display");
        check(rail[1] >= 0 && rail[3] <= height, name + ": rail stays inside the display");
        check(rail[3] > rail[1], name + ": rail keeps a usable height");
        check(rail[3] - rail[1] <= railHeight, name + ": rail never exceeds the requested band");
        for (int i = 0; i < layout.cellCount; i++) {
            int[] cell = layout.cellBounds(i);
            check(!intersects(rail, cell), name + ": rail is disjoint from cell " + i);
        }
        if (layout.tabletLandscape) {
            check(rail[3] <= layout.toolHeight, name + ": tablet rail stays in the toolbar band");
            check(layout.toolHeight >= Math.round(32 * density),
                    name + ": toolbar band still fits a 32dp rail");
        } else {
            check(rail[3] == layout.topStrip, name + ": portrait rail sits on the top strip edge");
            check(rail[1] >= 0, name + ": portrait rail above the main pane");
        }
    }

    public static void main(String[] args) {
        int[][] tablets = {{2560, 1600}, {2080, 1600}, {3000, 1920}, {1600, 1200}};
        float[] densities = {1f, 1.5f, 2f, 2.5f, 3f};
        for (int[] size : tablets)
            for (float density : densities)
                for (boolean right : new boolean[]{false, true})
                    geometry("tablet " + size[0] + "x" + size[1] + " d" + density + " right=" + right,
                            size[0], size[1], right, density, true);

        for (boolean right : new boolean[]{false, true})
            for (float density : densities)
                geometry("phone 1080x2460 d" + density + " right=" + right,
                        1080, 2460, right, density, false);

        // 竖屏平板：不是横排四格，分享栏仍不得压住三格。
        for (float density : densities) {
            geometry("tablet portrait d" + density, 1600, 2560, false, density, true);
            geometry("tablet portrait d" + density + " right", 1600, 2560, true, density, true);
        }

        // 近正方形的大折叠内屏不进入横排四格，避免侧边竖窗被压窄。
        MiStepLayout fold = MiStepLayout.of(2160, 1916, false, 2f, true);
        check(!fold.tabletLandscape, "near-square fold inner display keeps the portrait layout");
        check(fold.cellCount == MiStepLayout.CELL_COUNT, "near-square fold keeps three cells");
        MiStepLayout wideFold = MiStepLayout.of(2160, 1600, false, 2f, true);
        check(wideFold.tabletLandscape, "wide fold landscape keeps four cells");
        MiStepLayout threshold = MiStepLayout.of(2500, 2000, false, 2f, true);
        check(threshold.tabletLandscape, "1.25 ratio is admitted");
        MiStepLayout below = MiStepLayout.of(2490, 2000, false, 2f, true);
        check(!below.tabletLandscape, "ratio below 1.25 stays in the portrait layout");

        // 极小外屏不拉起工作区。
        check(MiStepEntryGuard.admitsDisplay(1080, 2460, 440), "phone display admitted");
        check(MiStepEntryGuard.admitsDisplay(2560, 1600, 320), "tablet display admitted");
        check(!MiStepEntryGuard.admitsDisplay(500, 900, 340), "small fold outer display rejected");
        check(!MiStepEntryGuard.admitsDisplay(1080, 700, 440), "short display rejected");
        check(!MiStepEntryGuard.admitsDisplay(0, 2460, 440), "zero width rejected");
        check(!MiStepEntryGuard.admitsDisplay(1080, 2460, 0), "zero density rejected");

        System.out.println("ShareRailGeometry: " + checks + " checks passed");
    }
}
