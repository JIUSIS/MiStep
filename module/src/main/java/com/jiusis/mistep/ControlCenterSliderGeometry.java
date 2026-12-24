package com.jiusis.mistep;

/**
 * 竖向滑杆的一条进度轴：液柱顶缘、手指映射、命中判定和文字反色全部共用它。
 * 标称 48×108dp、圆角 19dp。
 */
final class ControlCenterSliderGeometry {
    private ControlCenterSliderGeometry() {}

    static final float REFERENCE_WIDTH_DP = 48f;
    static final float REFERENCE_HEIGHT_DP = 108f;
    /** 拖动时整颗玻璃轻放大；布局与命中判定不跟着变。 */
    static final float PRESSED_SCALE = 1.03f;

    static float fraction(int progress, int max) {
        return Math.max(0f, Math.min(1f, progress / (float) Math.max(1, max)));
    }

    static float percent(int progress, int max) {
        return fraction(progress, max) * 100f;
    }

    static int progressAtPercent(float percent, int max) {
        return (int) Math.round(percent * (double) max / 100);
    }

    static int progressAfterStep(int current, int max, boolean forward) {
        int step = Math.max(1, progressAtPercent(5f, max));
        return forward ? current + Math.min(step, max - current) : Math.max(0, current - step);
    }

    /** 液面顶缘：0% 落在底边，100% 落在顶边。 */
    static float liquidTop(float top, float height, int progress, int max) {
        return top + Math.max(0f, height) * (1f - fraction(progress, max));
    }

    static float liquidHeight(float top, float height, int progress, int max) {
        return Math.max(0f, height) * fraction(progress, max);
    }

    /** 从当前值随纵向位移增减，向上为正，越界钳到端点。 */
    static int progressAfterDrag(int start, float upwardDistance, float height, int max) {
        float progress = start + upwardDistance * max / Math.max(1f, height);
        return Math.round(Math.max(0f, Math.min(max, progress)));
    }

    /** 液面高过这条基线时前景反成亮色，否则保持主题色。 */
    static int inkAt(float liquidTop, float baseline, int onLiquid, int offLiquid) {
        return liquidTop <= baseline ? onLiquid : offLiquid;
    }

    /** 圆角内才算滑杆：透明圆角属于父层切页手势。 */
    static boolean owns(float left, float top, float right, float bottom, float radius,
            float x, float y) {
        if (!(right > left && bottom > top)) return false;
        if (x < left || x >= right || y < top || y >= bottom) return false;
        if (radius <= 0f) return true;
        float r = Math.min(radius, Math.min(right - left, bottom - top) * .5f);
        float cx = Math.min(Math.max(x, left + r), right - r);
        float cy = Math.min(Math.max(y, top + r), bottom - r);
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= r * r;
    }

    static boolean owns(float left, float top, float right, float bottom, float x, float y) {
        return owns(left, top, right, bottom, 0f, x, y);
    }

    /** 可见玻璃面：控件矩形内缩 inset 后按真实圆角判定（父层与子控件共用）。 */
    static boolean ownsInset(float left, float top, float right, float bottom, float inset,
            float radius, float x, float y) {
        float l = left + Math.max(0f, inset);
        float t = top + Math.max(0f, inset);
        float r = right - Math.max(0f, inset);
        float b = bottom - Math.max(0f, inset);
        if (!(r > l && b > t)) return false;
        return owns(l, t, r, b, radius, x, y);
    }

    static float pressedScale(boolean pressed) { return pressed ? PRESSED_SCALE : 1f; }
}
