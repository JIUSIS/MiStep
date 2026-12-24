package com.jiusis.mistep;

/** 手机竖屏两拍微叠（82% 起翻）· 立体长方体下翻 · 贴主屏直棱翻门纯几何单元测试。 */
public final class WorkspaceEntryCubeGeometryTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    private static void near(float actual, float expected, float tolerance, String name) {
        check(Math.abs(actual - expected) <= tolerance,
                name + " actual=" + actual + " expected=" + expected + " tol=" + tolerance);
    }

    public static void main(String[] args) {
        // 1) 状态门禁：平板横排与端点永不启用两拍矩阵。
        check(!WorkspaceEntryCubeGeometry.isCoupledCubeActive(true, 0.5f), "tablet stays native");
        check(!WorkspaceEntryCubeGeometry.isCoupledCubeActive(false, 0f), "u=0 steady");
        check(!WorkspaceEntryCubeGeometry.isCoupledCubeActive(false, 1f), "u=1 steady");
        check(WorkspaceEntryCubeGeometry.isCoupledCubeActive(false, 0.3f), "beat 1 active");
        check(WorkspaceEntryCubeGeometry.isCoupledCubeActive(false, 0.75f), "beat 2 active");

        // 2) 两拍时间轴与进退对称性：第 1 拍 [0, 0.64]，第 2 拍 [0.50, 1.00]。
        for (boolean enter : new boolean[]{true, false}) {
            near(WorkspaceEntryCubeGeometry.beat1Progress(0f, enter), 0f, 0.0001f, "p1 at 0");
            near(WorkspaceEntryCubeGeometry.beat1Progress(0.64f, enter), 1f, 0.0001f, "p1 done at 0.64");
            near(WorkspaceEntryCubeGeometry.beat1Progress(0.85f, enter), 1f, 0.0001f, "p1 stays 1 in beat 2");
            near(WorkspaceEntryCubeGeometry.beat2Progress(0f, enter), 0f, 0.0001f, "p2 at 0");
            near(WorkspaceEntryCubeGeometry.beat2Progress(0.50f, enter), 0f, 0.0001f, "p2 waits until 0.50");
            check(WorkspaceEntryCubeGeometry.beat2Progress(0.60f, enter) > 0f, "p2 overlaps at 0.60");
            near(WorkspaceEntryCubeGeometry.beat2Progress(1f, enter), 1f, 0.0001f, "p2 done at 1");
        }
        // 进场第 1 拍在 u=0.50（78% 第 1 拍时间）时主屏已缩过 80%（微叠 82% 起翻）。
        check(WorkspaceEntryCubeGeometry.beat1Progress(0.50f, true) > 0.80f, "main >80% when beat 2 starts");
        // 退场在 u ∈ (0.64, 1.0) 时 p1 保持 1（主屏不动，先折小窗）。
        near(WorkspaceEntryCubeGeometry.beat1Progress(0.80f, false), 1f, 0.0001f, "exit holds main while side folds");
        check(WorkspaceEntryCubeGeometry.beat2Progress(0.80f, false) < 1f, "exit folds side first");
        // 透明度门禁：第 1 拍前半段副窗全透明。
        near(WorkspaceEntryCubeGeometry.sideAlpha(0f), 0f, 0.0001f, "side hidden before beat 2");
        near(WorkspaceEntryCubeGeometry.sideAlpha(0.3f), 1f, 0.0001f, "side solid during door flip");
        near(WorkspaceEntryCubeGeometry.topAlpha(0.01f), 0f, 0.0001f, "top hidden at backface");
        near(WorkspaceEntryCubeGeometry.topAlpha(0.4f), 1f, 0.0001f, "top solid mid flip");

        // 3) 多分辨率 × 左右主区 × 进退场全量几何核验。
        int[][] screens = {
                {1080, 2460, 275}, // 11T Pro
                {1260, 2800, 325}, // 17 Pro Max
                {1440, 3200, 350}, // 2K 屏
        };
        float[] quad = new float[8];
        float[] side = new float[4];
        float[] origin = new float[2];
        int[] clip = new int[4];

        for (int[] spec : screens) {
            int w = spec[0], h = spec[1];
            float density = spec[2] / 100f;
            for (boolean right : new boolean[]{false, true}) {
                MiStepLayout layout = MiStepLayout.of(w, h, right, density, false);
                check(!layout.tabletLandscape, "phone layout");

                // 立体长方体下翻：过早背面被剔除，中段呈现底棱前凸（底宽 > 顶宽）的真实 3D 梯形，终点精确单位矩形。
                check(!WorkspaceEntryCubeGeometry.topQuad(quad, 0.02f, w, layout.topStrip, layout.mainOffsetY),
                        "backface culled near 90 deg");
                check(WorkspaceEntryCubeGeometry.topQuad(quad, 1f, w, layout.topStrip, layout.mainOffsetY),
                        "top quad at p1=1");
                near(quad[0], 0f, 0.01f, "top TL x at 1");
                near(quad[1], 0f, 0.01f, "top TL y at 1");
                near(quad[2], w, 0.01f, "top TR x at 1");
                near(quad[4], w, 0.01f, "top BR x at 1");
                near(quad[5], layout.topStrip, 0.01f, "top BR y at 1");
                near(quad[7], layout.topStrip, 0.01f, "top BL y at 1");

                for (int k = 1; k <= 10; k++) {
                    float p1 = 0.18f + 0.80f * (k - 1) / 9f;
                    check(WorkspaceEntryCubeGeometry.topQuad(quad, p1, w, layout.topStrip, layout.mainOffsetY),
                            "top front face valid p1=" + p1);
                    near(quad[1], quad[3], 0.01f, "top edge horizontal");
                    near(quad[5], quad[7], 0.01f, "bottom edge horizontal");
                    check(quad[5] > quad[1] + 2f, "front face positive height p1=" + p1);
                    float topWidth = quad[2] - quad[0];
                    float botWidth = quad[4] - quad[6];
                    // 立体下翻：底边迎面凸向观众，顶边退向屏幕深处，故底宽严格大于顶宽。
                    check(botWidth > topWidth, "bottom edge projects closer than top edge p1=" + p1);
                    near(quad[0] + quad[2], w, 0.1f, "top edge centered");
                    near(quad[6] + quad[4], w, 0.1f, "bottom edge centered");
                }

                // 终点副栏精确单位变换。
                WorkspaceEntryCubeGeometry.sideTransform(side, 1f, 1f, w, h, layout.topStrip,
                        layout.mainWidth, layout.sideWidth, right,
                        layout.mainScale, layout.mainOffsetX, layout.mainOffsetY);
                near(side[0], 1f, 0.0001f, "side sx=1 at end");
                near(side[1], 1f, 0.0001f, "side sy=1 at end");
                near(side[2], 0f, 0.0001f, "side tx=0 at end");
                near(side[3], 0f, 0.0001f, "side ty=0 at end");

                // 第 2 拍贴主屏直棱翻门：遍历进退场时间轴 u ∈ [0.52, 0.99]。
                for (boolean enter : new boolean[]{true, false}) {
                    for (int step = 1; step <= 12; step++) {
                        float u = 0.52f + 0.47f * (step - 1) / 11f;
                        float p1 = WorkspaceEntryCubeGeometry.beat1Progress(u, enter);
                        float p2 = WorkspaceEntryCubeGeometry.beat2Progress(u, enter);
                        float scale = 1f + (layout.mainScale - 1f) * p1;
                        float mx = layout.mainOffsetX * p1;
                        float my = layout.mainOffsetY * p1;
                        float mw = w * scale;
                        float mh = h * scale;
                        float hingeX = right ? mx : (mx + mw);
                        float gapW = right ? hingeX : (w - hingeX);
                        float cosFlip = (float) Math.cos((1d - p2) * Math.PI * 0.5d);

                        WorkspaceEntryCubeGeometry.sideTransform(side, p1, p2, w, h, layout.topStrip,
                                layout.mainWidth, layout.sideWidth, right,
                                layout.mainScale, layout.mainOffsetX, layout.mainOffsetY);
                        float sx = side[0], sy = side[1], tx = side[2], ty = side[3];
                        // 高度与主屏严格齐平。
                        near(sy * layout.topStrip + ty, my, 0.1f, "side top matches mainTop");
                        near(sy * h + ty, my + mh, 0.2f, "side bottom matches mainBottom");
                        // 内直边死死钉在主屏侧棱 hingeX 上，外边按 cosθ 向外甩出。
                        float innerX = right ? layout.sideWidth : layout.mainWidth;
                        float outerX = right ? 0f : w;
                        near(sx * innerX + tx, hingeX, 0.15f, "door inner edge anchored at main hinge");
                        float sweepW = Math.max(WorkspaceEntryCubeGeometry.MIN_SIDE_SCALE_X * layout.sideWidth,
                                gapW * cosFlip);
                        float expectedOuter = right ? (hingeX - sweepW) : (hingeX + sweepW);
                        near(sx * outerX + tx, expectedOuter, 0.2f, "door outer edge sweeps by cos(theta)");

                        // 裁剪框与全部真实槽绝不越入主屏。
                        WorkspaceEntryCubeGeometry.sideClipBounds(clip, p1, w, h, right,
                                layout.mainScale, layout.mainOffsetX, layout.mainOffsetY);
                        check(clip[0] <= clip[2] && clip[1] <= clip[3], "valid side clip");
                        for (int c = 0; c < layout.cellCount; c++) {
                            int[] cell = layout.cellBounds(c);
                            WorkspaceEntryCubeGeometry.slotOrigin(origin, side, cell[0], cell[1]);
                            float cellRight = origin[0] + sx * (cell[2] - cell[0]);
                            float cellBottom = origin[1] + sy * (cell[3] - cell[1]);
                            check(origin[1] >= my - 0.5f && cellBottom <= my + mh + 0.5f,
                                    "cell inside vertical main span");
                            if (right) {
                                check(origin[0] >= -0.5f && cellRight <= hingeX + 0.5f,
                                        "left-side door never crosses right main");
                            } else {
                                check(origin[0] >= hingeX - 0.5f && cellRight <= w + 0.5f,
                                        "right-side door never crosses left main");
                            }
                        }
                    }
                }
            }
        }

        System.out.println("WorkspaceEntryCubeGeometry: " + checks + " checks passed");
    }
}
