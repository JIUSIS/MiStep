package com.jiusis.mistep;

/**
 * 缩放主区下的内容提取几何：应用未缩放逻辑坐标与主区屏幕坐标的映射、命中校验。
 * 纯整数/浮点实现，不依赖 Android，便于离线验证。
 *
 * 约定：[left, top, right, bottom] 为矩形，[x, y] 为触点，bounds 为主区屏幕矩形。
 */
final class MiStepPortalGeometry {
    private MiStepPortalGeometry() {}

    /**
     * 选择本次 offer 可用的屏幕矩形。
     * 先按屏幕坐标直通（未缩放，或 ROM 直接给了屏幕坐标）；未命中再按主区缩放关系
     * （screen = bounds.left/top + app * scale）映射并裁切进主区。都未命中返回 null。
     */
    static int[] locate(int[] appRect, float[] appTouch, int[] bounds, float scale, int statusBar,
            float screenX, float screenY, float tolerance) {
        if (hit(appRect, appTouch, bounds, statusBar, screenX, screenY, tolerance))
            return new int[]{appRect[0], appRect[1], appRect[2], appRect[3]};
        int[] mapped = mapRect(appRect, bounds, scale);
        float[] touch = mapPoint(appTouch, bounds, scale);
        return hit(mapped, touch, bounds, statusBar, screenX, screenY, tolerance) ? mapped : null;
    }

    /** 应用矩形 → 主区屏幕矩形（裁切到 bounds）；无效或完全越界返回 null。 */
    static int[] mapRect(int[] app, int[] bounds, float scale) {
        if (app == null || app.length != 4 || bounds == null || bounds.length != 4
                || !(scale > 0f) || !finite(scale)) return null;
        if (app[2] <= app[0] || app[3] <= app[1]) return null;
        int left = Math.max(bounds[0], bounds[0] + Math.round(app[0] * scale));
        int top = Math.max(bounds[1], bounds[1] + Math.round(app[1] * scale));
        int right = Math.min(bounds[2], bounds[0] + Math.round(app[2] * scale));
        int bottom = Math.min(bounds[3], bounds[1] + Math.round(app[3] * scale));
        return right <= left || bottom <= top ? null : new int[]{left, top, right, bottom};
    }

    /** 应用触点 → 主区屏幕点；落在主区外返回 null。 */
    static float[] mapPoint(float[] app, int[] bounds, float scale) {
        if (app == null || app.length != 2 || bounds == null || bounds.length != 4
                || !(scale > 0f) || !finite(scale) || !finite(app[0]) || !finite(app[1])) return null;
        float x = bounds[0] + app[0] * scale;
        float y = bounds[1] + app[1] * scale;
        if (x < bounds[0] || x > bounds[2] || y < bounds[1] || y > bounds[3]) return null;
        return new float[]{x, y};
    }

    /** 双指按住判定：两指相对按下点的位移都不超过容差（通常为 2 * slop）。 */
    static boolean stillHeld(float firstDx, float firstDy, float secondDx, float secondDy,
            float tolerance) {
        return Math.hypot(firstDx, firstDy) <= tolerance && Math.hypot(secondDx, secondDy) <= tolerance;
    }

    /** 命中条件：矩形有效且完全在主区内、不高于状态栏，触点距手势点不超过容差。 */
    private static boolean hit(int[] rect, float[] touch, int[] bounds, int statusBar,
            float screenX, float screenY, float tolerance) {
        if (rect == null || rect.length != 4 || touch == null || touch.length != 2
                || bounds == null || bounds.length != 4) return false;
        if (rect[2] <= rect[0] || rect[3] <= rect[1]) return false;
        if (rect[0] < bounds[0] || rect[1] < bounds[1] || rect[2] > bounds[2] || rect[3] > bounds[3])
            return false;
        if (rect[1] < statusBar) return false;
        if (!finite(touch[0]) || !finite(touch[1]) || !finite(tolerance)) return false;
        return Math.hypot(touch[0] - screenX, touch[1] - screenY) <= tolerance;
    }

    private static boolean finite(float value) { return !Float.isNaN(value) && !Float.isInfinite(value); }
}
