package com.jiusis.mistep;

/**
 * 框选主窗的纯几何：选区裁切、最小尺寸、手柄命中和像素缩放上限。
 * 不依赖 Android，便于离线验证。
 */
final class MiStepCropPolicy {
    /** 手柄编号：0 无、1..4 四角（左上/右上/右下/左下）、5..8 四边（左/上/右/下）、9 选区内。 */
    static final int NONE = 0, INSIDE = 9;

    private MiStepCropPolicy() {}

    /** 把选区收进画面并保证不小于最小边；无法满足时返回 null。 */
    static int[] clamp(int[] rect, int width, int height, int minSide) {
        if (rect == null || rect.length != 4 || width < minSide || height < minSide || minSide < 1) return null;
        int left = Math.max(0, Math.min(rect[0], width - minSide));
        int top = Math.max(0, Math.min(rect[1], height - minSide));
        int right = Math.min(width, Math.max(rect[2], left + minSide));
        int bottom = Math.min(height, Math.max(rect[3], top + minSide));
        if (right - left < minSide || bottom - top < minSide) return null;
        return new int[]{left, top, right, bottom};
    }

    /** 命中手柄；tolerance 为手指容差，选区内返回 {@link #INSIDE}。 */
    static int handleAt(int[] rect, float x, float y, int tolerance) {
        if (rect == null || rect.length != 4) return NONE;
        boolean nearLeft = Math.abs(x - rect[0]) <= tolerance;
        boolean nearRight = Math.abs(x - rect[2]) <= tolerance;
        boolean nearTop = Math.abs(y - rect[1]) <= tolerance;
        boolean nearBottom = Math.abs(y - rect[3]) <= tolerance;
        if (nearLeft && nearTop) return 1;
        if (nearRight && nearTop) return 2;
        if (nearRight && nearBottom) return 3;
        if (nearLeft && nearBottom) return 4;
        if (nearLeft && y >= rect[1] && y <= rect[3]) return 5;
        if (nearTop && x >= rect[0] && x <= rect[2]) return 6;
        if (nearRight && y >= rect[1] && y <= rect[3]) return 7;
        if (nearBottom && x >= rect[0] && x <= rect[2]) return 8;
        return x > rect[0] && x < rect[2] && y > rect[1] && y < rect[3] ? INSIDE : NONE;
    }

    /** 按手柄拖动选区；始终保持最小边长并留在画面内。 */
    static int[] drag(int[] rect, int handle, float dx, float dy, int width, int height, int minSide) {
        if (rect == null || rect.length != 4 || handle <= 0) return rect;
        int left = rect[0], top = rect[1], right = rect[2], bottom = rect[3];
        int stepX = Math.round(dx), stepY = Math.round(dy);
        if (handle == INSIDE) {
            int moveX = Math.max(-left, Math.min(stepX, width - right));
            int moveY = Math.max(-top, Math.min(stepY, height - bottom));
            left += moveX; right += moveX; top += moveY; bottom += moveY;
            return new int[]{left, top, right, bottom};
        }
        boolean cornerLeft = handle == 1 || handle == 4;
        boolean cornerRight = handle == 2 || handle == 3;
        boolean cornerTop = handle == 1 || handle == 2;
        boolean cornerBottom = handle == 3 || handle == 4;
        boolean edgeLeft = handle == 5, edgeTop = handle == 6;
        boolean edgeRight = handle == 7, edgeBottom = handle == 8;
        if (cornerLeft || edgeLeft) left = Math.min(left + stepX, right - minSide);
        if (cornerRight || edgeRight) right = Math.max(right + stepX, left + minSide);
        if (cornerTop || edgeTop) top = Math.min(top + stepY, bottom - minSide);
        if (cornerBottom || edgeBottom) bottom = Math.max(bottom + stepY, top + minSide);
        left = Math.max(0, left);
        top = Math.max(0, top);
        right = Math.min(width, right);
        bottom = Math.min(height, bottom);
        return right - left < minSide || bottom - top < minSide ? rect : new int[]{left, top, right, bottom};
    }

    /** 选区相对画面的比例 [左, 上, 右, 下]，用于把视图坐标换算到位图坐标。 */
    static float[] ratio(int[] rect, int width, int height) {
        if (rect == null || width <= 0 || height <= 0) return null;
        return new float[]{rect[0] / (float) width, rect[1] / (float) height,
                rect[2] / (float) width, rect[3] / (float) height};
    }

    /** 视图比例 → 位图像素选区（裁到图像内并保证至少 1 像素）。 */
    static int[] toPixels(float[] ratio, int bitmapWidth, int bitmapHeight) {
        if (ratio == null || ratio.length != 4 || bitmapWidth <= 0 || bitmapHeight <= 0) return null;
        int left = Math.max(0, Math.min(bitmapWidth - 1, Math.round(ratio[0] * bitmapWidth)));
        int top = Math.max(0, Math.min(bitmapHeight - 1, Math.round(ratio[1] * bitmapHeight)));
        int right = Math.max(left + 1, Math.min(bitmapWidth, Math.round(ratio[2] * bitmapWidth)));
        int bottom = Math.max(top + 1, Math.min(bitmapHeight, Math.round(ratio[3] * bitmapHeight)));
        return new int[]{left, top, right, bottom};
    }

    /** 截图缩放上限：最长边不超过 maxEdge 时保持 1，否则按比例缩小。 */
    static float scale(int width, int height, int maxEdge) {
        if (width <= 0 || height <= 0 || maxEdge <= 0) return 1f;
        int longest = Math.max(width, height);
        return longest <= maxEdge ? 1f : maxEdge / (float) longest;
    }
}
