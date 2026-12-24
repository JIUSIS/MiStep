package com.jiusis.mistep;

/** 90° 长方体翻转纯几何：两面可见性、共享棱边对齐与投影端点边界。 */
public final class MiStepShareCubeGeometryTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    private static void near(float actual, float expected, String name) {
        check(Math.abs(actual - expected) < 0.01f,
                name + " actual=" + actual + " expected=" + expected);
    }

    public static void main(String[] args) {
        // 1) 可见性：起点只见快捷栏（share=false），终点只见分享栏（share=true），中段两面同时可见。
        check(MiStepShareCubeGeometry.visible(0f, 100f, 600f, false), "normal visible at 0");
        check(!MiStepShareCubeGeometry.visible(0f, 100f, 600f, true), "share hidden at 0");
        check(MiStepShareCubeGeometry.visible(0.5f, 100f, 600f, false), "normal visible at 0.5");
        check(MiStepShareCubeGeometry.visible(0.5f, 100f, 600f, true), "share visible at 0.5");
        check(MiStepShareCubeGeometry.visible(1f, 100f, 600f, true), "share visible at 1");
        check(!MiStepShareCubeGeometry.visible(1f, 100f, 600f, false), "normal hidden at 1");
        check(!MiStepShareCubeGeometry.visible(0.2f, 0f, 600f, false), "zero height never visible");
        check(!MiStepShareCubeGeometry.visible(0.2f, 100f, 0f, true), "zero camera never visible");

        // 2) 端点投影：起点快捷栏完全平贴，终点分享栏完全平贴。
        float[] normal = new float[8];
        float[] share = new float[8];
        MiStepShareCubeGeometry.project(normal, 0f, 400f, 100f, 600f, false);
        near(normal[0], 0f, "normal top-left x at 0");
        near(normal[1], 0f, "normal top-left y at 0");
        near(normal[2], 400f, "normal top-right x at 0");
        near(normal[5], 100f, "normal bottom-right y at 0");

        MiStepShareCubeGeometry.project(share, 1f, 400f, 100f, 600f, true);
        near(share[0], 0f, "share top-left x at 1");
        near(share[1], 0f, "share top-left y at 1");
        near(share[2], 400f, "share top-right x at 1");
        near(share[5], 100f, "share bottom-right y at 1");

        // 3) 90° 长方体共享棱边：任意中段进度，快捷栏顶边 (i=0,1) 与分享栏底边 (i=3,2) 精确重合。
        MiStepShareCubeGeometry.project(normal, 0.5f, 400f, 100f, 600f, false);
        MiStepShareCubeGeometry.project(share, 0.5f, 400f, 100f, 600f, true);
        near(normal[0], share[6], "shared hinge left x");
        near(normal[1], share[7], "shared hinge left y");
        near(normal[2], share[4], "shared hinge right x");
        near(normal[3], share[5], "shared hinge right y");
        // 中点凸向镜头，棱边水平宽度略大于原宽，呈现真实长方体立体透视。
        check(normal[2] - normal[0] > 400f, "hinge projects closer to camera at 0.5");
        check(share[1] < normal[1] && normal[5] > normal[1], "share sits above hinge and normal below");

        // 4) 越界进度按 0/1 处理，非法 out 数组安全忽略。
        MiStepShareCubeGeometry.project(normal, -1f, 400f, 100f, 600f, false);
        near(normal[1], 0f, "negative progress clamps to 0");
        MiStepShareCubeGeometry.project(share, 2f, 400f, 100f, 600f, true);
        near(share[5], 100f, "overflow progress clamps to 1");
        MiStepShareCubeGeometry.project(new float[4], 0.3f, 10f, 10f, 10f, true);
        check(true, "short output array is ignored safely");

        System.out.println("MiStepShareCubeGeometry: " + checks + " checks passed");
    }
}
