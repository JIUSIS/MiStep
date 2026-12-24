package com.jiusis.mistep;

/** 外部放大重置防护：拦截判定与漂移检测的纯逻辑边界。 */
public final class ExternalMagnificationGuardPolicyTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        // 1) 拦截判定：自身调用、未激活工作区、副屏都放行。
        check(!ExternalMagnificationGuardPolicy.shouldBlockExternalReset(
                true, true, true, true, 1f), "own call is never blocked");
        check(!ExternalMagnificationGuardPolicy.shouldBlockExternalReset(
                false, true, false, true, 1f), "idle workspace is never blocked");
        check(!ExternalMagnificationGuardPolicy.shouldBlockExternalReset(
                true, false, false, true, 1f), "other displays are never blocked");

        // 2) 外部 null / 1.0 重置在工作区内要拦。
        check(ExternalMagnificationGuardPolicy.shouldBlockExternalReset(
                true, true, false, true, 1f), "external null reset is blocked");
        check(ExternalMagnificationGuardPolicy.shouldBlockExternalReset(
                true, true, false, false, 1f), "external 1.0 reset is blocked");
        check(ExternalMagnificationGuardPolicy.shouldBlockExternalReset(
                true, true, false, false, 1.0004f), "near-1.0 reset is blocked");
        check(!ExternalMagnificationGuardPolicy.shouldBlockExternalReset(
                true, true, false, false, 1.0006f), "just above the reset window passes");

        // 3) 系统无障碍真实放大必须放行。
        check(!ExternalMagnificationGuardPolicy.shouldBlockExternalReset(
                true, true, false, false, 2f), "real magnifier scale passes");
        check(!ExternalMagnificationGuardPolicy.shouldBlockExternalReset(
                true, true, false, false, 1.25f), "moderate magnifier scale passes");

        // 4) 漂移检测：spec 被抹空即漂移。
        check(ExternalMagnificationGuardPolicy.specDrifted(
                true, 0.7465f, 661f, 0f, true, 1f, 0f, 0f), "null spec is drift");

        // 5) scale / x / y 偏差超阈值是漂移，容差内不误报。
        check(ExternalMagnificationGuardPolicy.specDrifted(
                true, 0.7465f, 661f, 0f, false, 1f, 661f, 0f), "scale drift detected");
        check(ExternalMagnificationGuardPolicy.specDrifted(
                true, 0.7465f, 661f, 0f, false, 0.7465f, 700f, 0f), "x drift detected");
        check(ExternalMagnificationGuardPolicy.specDrifted(
                true, 0.7465f, 661f, 0f, false, 0.7465f, 661f, 40f), "y drift detected");
        check(!ExternalMagnificationGuardPolicy.specDrifted(
                true, 0.7465f, 661f, 0f, false, 0.7466f, 661.2f, 0.3f),
                "small jitter inside tolerance is not drift");

        // 6) 非缩小状态或未激活工作区不报漂移。
        check(!ExternalMagnificationGuardPolicy.specDrifted(
                true, 1f, 0f, 0f, true, 1f, 0f, 0f), "no drift check when not zoomed out");
        check(!ExternalMagnificationGuardPolicy.specDrifted(
                false, 0.7465f, 661f, 0f, true, 1f, 0f, 0f), "idle workspace never drifts");

        System.out.println("ExternalMagnificationGuardPolicy: " + checks + " checks passed");
    }
}
