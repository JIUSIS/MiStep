package com.jiusis.mistep;

/**
 * 外部放大重置防护（纯逻辑）。
 * 无障碍服务绑定/解绑、截图等会向 Display 0 下发 1.0 或 null 的 applyMagnificationSpec，
 * 把 MiStep 的主区缩放抹掉；这里集中判定「该不该拦」与「真实 spec 是否已漂移」。
 */
final class ExternalMagnificationGuardPolicy {
    private static final float RESET_EPSILON = 0.0005f;
    private static final float SCALE_EPSILON = 0.001f;
    private static final float OFFSET_EPSILON = 0.5f;

    private ExternalMagnificationGuardPolicy() {}

    /**
     * 只拦「工作区正缩放中 + 同一个屏 + 不是自己下发 + 目标为 null 或 1.0」的外部重置；
     * 真实的系统放大镜（scale 明显大于 1）与 MiStep 自身调用一律放行。
     */
    static boolean shouldBlockExternalReset(boolean workspaceZoomed, boolean sameDisplay,
            boolean ownCall, boolean specNull, float specScale) {
        if (!workspaceZoomed || !sameDisplay || ownCall) return false;
        return specNull || Math.abs(specScale - 1f) < RESET_EPSILON;
    }

    /**
     * 期望缩放为 0~1 的缩小状态时，真实 spec 被抹空或 scale/offset 偏差超阈值即视为漂移。
     */
    static boolean specDrifted(boolean workspaceZoomed, float expectedScale, float expectedX,
            float expectedY, boolean actualNull, float actualScale, float actualX, float actualY) {
        if (!workspaceZoomed || !(expectedScale > 0f) || expectedScale >= 1f) return false;
        if (actualNull) return true;
        return Math.abs(actualScale - expectedScale) > SCALE_EPSILON
                || Math.abs(actualX - expectedX) > OFFSET_EPSILON
                || Math.abs(actualY - expectedY) > OFFSET_EPSILON;
    }
}
