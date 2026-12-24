package com.jiusis.mistep;

/**
 * macOS 分区 Dock 的纯几何：整体标称 40dp 高、圆角 15.5dp；
 * 图标 30dp、槽宽 38dp（净间距 8dp）、左右内边距 8dp，384dp 宽的底座一屏约 9 颗图标。
 * 左侧固定区最多 3 颗，之后是 1dp×18dp 玻璃竖线，再往后是可横滑的最近应用。
 */
final class DockGeometry {
    private DockGeometry() {}

    static final float HEIGHT_DP = 40f;
    static final float RADIUS_DP = 15.5f;
    static final float ICON_DP = 30f;
    static final float TILE_DP = 38f;
    static final float PADDING_DP = 8f;
    static final float DIVIDER_HEIGHT_DP = 18f;
    /** 1dp 竖线左右各留 4dp：dividerX 前 4dp，线后 4dp（即 rightStart = 线 + 5dp）。 */
    static final float DIVIDER_GAP_DP = 5f;
    static final float DOT_RADIUS_DP = 1.75f;
    static final float FADE_DP = 14f;
    static final int FIXED_MAX = 3;

    static int fixedCount(int apps) { return apps > FIXED_MAX ? FIXED_MAX : Math.max(0, apps); }

    static boolean hasDivider(int apps) { return apps > FIXED_MAX; }

    static int indexAt(float x, float width, float padding, float tileWidth, float rightStart,
            float scrollOffset, int apps) {
        if (apps <= 0 || x < padding || x >= width) return -1;
        int fixed = fixedCount(apps);
        float fixedEnd = padding + fixed * tileWidth;
        if (x < fixedEnd) return (int) ((x - padding) / tileWidth);
        if (x < rightStart || !hasDivider(apps)) return -1;
        int index = fixed + (int) ((x - rightStart + scrollOffset) / tileWidth);
        return index < apps ? index : -1;
    }

    static boolean sameZone(int from, int to, int fixed) {
        return (from < fixed) == (to < fixed);
    }

    /** 给定底座宽度能紧密容纳的图标数（含左右内边距与 1dp 分隔线）。 */
    static int fitCount(int widthPx, float density) {
        float padding = PADDING_DP * density;
        float tile = TILE_DP * density;
        float usable = Math.max(0f, widthPx - 2f * padding - density);
        return Math.max(0, (int) Math.floor(usable / tile));
    }
}
