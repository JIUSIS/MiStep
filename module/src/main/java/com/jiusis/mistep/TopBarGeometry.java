package com.jiusis.mistep;

/** Dense visible rows: 27dp floating toolbar capsule over a 38dp macOS-style dock. */
final class TopBarGeometry {
    /** 顶条与主区之间只留 6px：原来 10px 白白吃掉主控区高度。 */
    static final int MAIN_GAP_PX = 6;
    /** 工具栏胶囊与 Dock 的标称高度（dp）。 */
    static final float HEADER_DP = 27f, RAIL_DP = 38f;
    final int headerTop, headerHeight, railTop, railHeight;
    final int edge, buttonWidth, titleInset, titleSlot;
    final int blankTop, blankBottom;
    final int controlWidth;

    TopBarGeometry(int width, int height, int inset, float density) {
        this(width, height, inset, density, false);
    }

    TopBarGeometry(int width, int height, int inset, float density, boolean tablet) {
        this(width, height, inset, density, tablet, 0);
    }

    TopBarGeometry(int width, int height, int inset, float density, boolean tablet, int externalHeaderHeight) {
        density = density > 0f ? density : 1f;
        int usable = Math.max(3, height - MAIN_GAP_PX);
        float scale = Math.min(1f, usable / ((HEADER_DP + RAIL_DP + 4f) * density));
        railHeight = Math.max(1, Math.round(RAIL_DP * density * scale));
        // 工具栏与 Dock 之间留 4dp，两行不再贴在一起。
        int rowGap = Math.max(1, Math.round(4f * density * scale));
        headerHeight = Math.max(1, Math.min(usable - railHeight - rowGap,
                Math.round(HEADER_DP * density * scale)));
        railTop = height - MAIN_GAP_PX - railHeight;
        headerTop = railTop - rowGap - headerHeight;
        edge = Math.max(2, Math.round(8f * density * scale));
        // A compact physical-corner margin, independent of the status-bar band.
        int controlsLimit = (externalHeaderHeight > 0 ? railTop : headerTop)
                - Math.round((externalHeaderHeight > 0 ? 8f : 4f) * density * scale);
        int controlsTop = externalHeaderHeight > 0
                ? Math.min(Math.max(0, controlsLimit), externalHeaderHeight + edge)
                : Math.min(Math.max(0, headerTop - edge),
                        Math.max(1, Math.round(4f * density * scale)));
        int controlsBottom = Math.max(controlsTop, controlsLimit);
        // 顶条矮到放不下一条完整控制带时整块省略，避免留下一条细缝。
        if (controlsBottom - controlsTop < edge) {
            controlsTop = 0;
            controlsBottom = 0;
        }
        int controlsHeight = controlsBottom - controlsTop;
        if (tablet && controlsHeight > Math.round(160f * density)) {
            int extra = controlsHeight - Math.round(160f * density);
            controlsTop += extra / 2;
            controlsBottom -= extra - extra / 2;
        }
        blankTop = controlsTop;
        blankBottom = controlsBottom;
        controlWidth = Math.max(1, width - 2 * edge);
        // 动态标题预算（76dp）：按钮仍按这个弹性公式排布，窄屏不会被文字槽挤压。
        int titleBudget = Math.max(1, Math.round(76f * density * scale));
        buttonWidth = Math.max(1, Math.min(Math.round(36f * density * scale),
                (width - 2 * edge - titleBudget) / 8));
        titleInset = edge + 4 * buttonWidth;
        // 1200×661 / 3x：edge=24、四键 108px → 中央槽正好 288px（96dp）。
        titleSlot = Math.max(1, width - 2 * titleInset);
    }
}

