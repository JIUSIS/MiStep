package com.jiusis.mistep;

/**
 * 平板横屏 TOP 竖窗作为跨应用拖拽目标的准入判定（纯逻辑，便于离线验证）。
 */
final class TabletTopDragPolicy {
    private TabletTopDragPolicy() {}

    /** 已可见、绑定有效且仍为自由窗口的 TOP 竖窗才允许投递。 */
    static boolean accepts(boolean tabletLandscape, boolean occupied, boolean parked, boolean frozen,
            boolean carrier, boolean closing, boolean promoting, boolean launching,
            boolean nativeReleasePending, boolean taskVisible, int windowMode,
            boolean hasController, boolean hasToken) {
        return tabletLandscape && occupied && !parked && !frozen && !carrier && !closing
                && !promoting && !launching && !nativeReleasePending && taskVisible
                && windowMode == 6 && hasController && hasToken;
    }

    /** 命中测试：矩形为 [左, 上, 右, 下]，右下边界开区间（与触摸判定一致）。 */
    static boolean contains(int[] rect, float x, float y) {
        return rect != null && rect.length == 4
                && x >= rect[0] && x < rect[2] && y >= rect[1] && y < rect[3];
    }
}
