package com.jiusis.mistep;

/**
 * 主控区几何（纯整数运算，便于离线验证）：横向 100% 铺满给定宽度，
 * 左 2×2 方岛 + 中 3+3 双横胶囊 + 右双竖滑块；高度独立适配，绝不因为高度不足而把宽度缩窄。
 *
 * <p>标称比例取自 400×228dp 基准：方岛 104、胶囊 160、两根滑块各 48，三处缝隙 8dp。
 * 标题行只占 20dp + 4dp 行距，剩下的纵向空间全部给主控区（≈110–116dp）。
 */
final class ControlCenterGeometry {
    /** 三处横向缝隙的标称值与窄屏保底值（dp）。 */
    static final float GAP_DP = 8f, GAP_MIN_DP = 6f;
    /** 标称宽度基准：104 + 8 + 160 + 8 + 48 + 8 + 48 = 384，按 360 的可分配宽度取比例。 */
    static final float MAIN_WIDTH_DP = 384f;
    static final float ISLAND_SHARE = 104f / 360f, CAPSULE_SHARE = 160f / 360f;
    static final float ISLAND_ASPECT = 108f / 104f;
    static final float ISLAND_RADIUS_DP = 22f, CAPSULE_RADIUS_DP = 19f, SLIDER_RADIUS_DP = 19f;
    static final float KEY_RADIUS_DP = 13f;
    /** 标题行最少 20dp 高，行距 4dp：不再用 8dp 块间距把 firstRow 顶到 54dp。 */
    static final float TITLE_MIN_DP = 20f, TITLE_GAP_DP = 4f;
    /** 方岛内边距 7dp / 键距 6dp；胶囊横向 8dp、纵向只留 5dp，让中排按键饱满。 */
    static final float PLATE_PADDING_DP = 7f, KEY_GAP_DP = 6f;
    static final float CAPSULE_PAD_H_DP = 8f, CAPSULE_PAD_V_DP = 5f;
    /** 0 亮度（左），1 音量（右）。 */
    static final int SLIDER_COUNT = 2;

    final int gap, blockGap, titleHeight, titleGap, firstRow;
    final int islandLeft, islandTop, islandWidth, islandHeight, islandRadius;
    final int keySize, keyRadius;
    final int capsuleLeft, capsuleTop, capsuleBottom, capsuleWidth, capsuleHeight,
            capsuleHeightLower, capsuleRowGap, capsuleRadius;
    final int middleKeySize, middleKeyGap;
    final int sliderTop, sliderWidth, sliderHeight, sliderRadius;
    private final int[] sliderLefts = new int[SLIDER_COUNT];
    private final int[] sliderWidths = new int[SLIDER_COUNT];
    private final int[] tileLefts, tileTops;

    static boolean combined(boolean tablet, int screenWidthDp, int screenHeightDp) {
        return tablet && screenWidthDp > screenHeightDp;
    }

    ControlCenterGeometry(int width, int height, float density, int cutoutBottom) {
        width = Math.max(0, width);
        height = Math.max(0, height);
        float unit = density > 0f ? density : 1f;
        int slots = ControlCenterTiles.COUNT;
        tileLefts = new int[slots];
        tileTops = new int[slots];

        // 缝隙只跟宽度走：宽屏 8dp，窄屏保底 6dp。
        int preferredGap = Math.max(1, Math.round(GAP_DP * unit));
        int minimumGap = Math.max(1, Math.round(GAP_MIN_DP * unit));
        blockGap = Math.max(minimumGap, Math.min(preferredGap, Math.max(1, width / 40)));
        gap = blockGap;

        // 横向铺满：只按比例切分可分配宽度，吃净尾差贴右缘。
        int usableW = Math.max(3, width - 3 * blockGap);
        islandLeft = 0;
        islandWidth = Math.max(1, Math.round(usableW * ISLAND_SHARE));
        capsuleWidth = Math.max(1, Math.round(usableW * CAPSULE_SHARE));
        capsuleLeft = islandLeft + islandWidth + blockGap;
        int rest = Math.max(2, usableW - islandWidth - capsuleWidth);
        sliderLefts[0] = capsuleLeft + capsuleWidth + blockGap;
        int half = rest / 2;
        sliderWidths[0] = Math.max(1, half);
        sliderWidths[1] = Math.max(1, rest - half);
        sliderWidth = sliderWidths[0];
        sliderLefts[1] = sliderLefts[0] + sliderWidths[0] + blockGap;

        // 标题行只占最小高度：挖孔优先，其余纵向空间全给主控区。
        titleGap = Math.max(1, Math.round(TITLE_GAP_DP * unit));
        int clearance = Math.max(0, cutoutBottom);
        titleHeight = Math.min(height, Math.max(Math.round(TITLE_MIN_DP * unit), clearance));
        firstRow = Math.min(height, titleHeight + titleGap);

        int idealMain = Math.max(1, Math.round(islandWidth * ISLAND_ASPECT));
        int available = Math.max(1, height - firstRow);
        int mainHeight = Math.max(1, Math.min(available, idealMain));
        islandTop = firstRow;
        islandHeight = mainHeight;
        islandRadius = Math.max(1, Math.min(Math.round(ISLAND_RADIUS_DP * unit),
                Math.min(islandWidth, islandHeight) / 2));
        capsuleRadius = Math.max(1, Math.round(CAPSULE_RADIUS_DP * unit));
        // 极矮面板时行距要让位，否则两条胶囊会顶出可用高度。
        capsuleRowGap = Math.min(blockGap, Math.max(1, (mainHeight - 2) / 2));
        capsuleHeight = Math.max(1, (mainHeight - capsuleRowGap) / 2);
        capsuleHeightLower = Math.max(1, mainHeight - capsuleRowGap - capsuleHeight);
        capsuleTop = firstRow;
        capsuleBottom = capsuleTop + capsuleHeight + capsuleRowGap;
        sliderTop = firstRow;
        sliderHeight = mainHeight;
        sliderRadius = Math.max(1, Math.min(Math.round(SLIDER_RADIUS_DP * unit),
                Math.min(sliderWidths[0], sliderHeight) / 2));

        keyRadius = Math.max(1, Math.round(KEY_RADIUS_DP * unit));
        int islandPad = Math.max(1, Math.min(Math.round(PLATE_PADDING_DP * unit),
                Math.min(islandWidth, islandHeight) / 5));
        // 键距不能在极矮面板里把 2×2 顶出方岛：按可见高度再夹一次。
        int islandGap = Math.max(1, Math.min(Math.round(KEY_GAP_DP * unit),
                Math.max(1, (Math.min(islandWidth, islandHeight) - 2 * islandPad) / 3)));
        // 岛内四颗 1:1 方键，光学居中。
        keySize = Math.max(1, Math.min(
                (islandWidth - 2 * islandPad - islandGap) / 2,
                (islandHeight - 2 * islandPad - islandGap) / 2));
        int blockWidth = 2 * keySize + islandGap;
        int blockHeight = 2 * keySize + islandGap;
        int keyOriginX = islandLeft + Math.max(0, (islandWidth - blockWidth) / 2);
        int keyOriginY = islandTop + Math.max(0, (islandHeight - blockHeight) / 2);
        for (int slot = 0; slot < 4; slot++) {
            tileLefts[slot] = keyOriginX + (slot % 2) * (keySize + islandGap);
            tileTops[slot] = keyOriginY + (slot / 2) * (keySize + islandGap);
        }
        // 中排两条胶囊各 3 颗方键：纵向只留 5dp，横向 8dp 且左右均匀分布。
        int padV = Math.max(1, Math.min(Math.round(CAPSULE_PAD_V_DP * unit),
                Math.max(1, capsuleHeight / 4)));
        int padH = Math.max(1, Math.min(Math.round(CAPSULE_PAD_H_DP * unit),
                Math.max(1, capsuleWidth / 8)));
        middleKeySize = Math.max(1, Math.min(
                Math.max(1, capsuleHeight - 2 * padV),
                Math.max(1, (capsuleWidth - 2 * padH) / 3)));
        middleKeyGap = Math.max(0, (capsuleWidth - 2 * padH - 3 * middleKeySize) / 2);
        int midUsed = 3 * middleKeySize + 2 * middleKeyGap;
        int midOriginX = capsuleLeft + Math.max(padH,
                (capsuleWidth - midUsed) / 2);
        for (int slot = 4; slot < 7; slot++) {
            tileLefts[slot] = midOriginX + (slot - 4) * (middleKeySize + middleKeyGap);
            tileTops[slot] = capsuleTop + Math.max(0, (capsuleHeight - middleKeySize) / 2);
        }
        for (int slot = 7; slot < 10; slot++) {
            tileLefts[slot] = midOriginX + (slot - 7) * (middleKeySize + middleKeyGap);
            tileTops[slot] = capsuleBottom + Math.max(0, (capsuleHeightLower - middleKeySize) / 2);
        }
    }

    int tileLeft(int slot) { return tileLefts[Math.max(0, Math.min(tileLefts.length - 1, slot))]; }
    int tileTop(int slot) { return tileTops[Math.max(0, Math.min(tileTops.length - 1, slot))]; }
    int tileWidth(int slot) { return slot < 4 ? keySize : middleKeySize; }
    int tileHeight(int slot) { return slot < 4 ? keySize : middleKeySize; }

    static int codeMenuTop(int controlsTop, int controlsBottom, int cardHeight) {
        return controlsTop + Math.max(0, (controlsBottom - controlsTop - cardHeight) / 2);
    }

    static boolean isIsland(int slot) { return slot >= 0 && slot < 4; }

    /** 方岛底板（四颗方键共用一块圆角玻璃）。 */
    int islandPlateLeft() { return islandLeft; }
    int islandPlateTop() { return islandTop; }
    int islandPlateWidth() { return islandWidth; }
    int islandPlateHeight() { return islandHeight; }
    int islandPlateRadius() { return islandRadius; }

    /** 中排胶囊底板：0 上排（三码），1 下排（勿扰／方向锁定／+）。 */
    int capsulePlateTop(int row) { return row == 0 ? capsuleTop : capsuleBottom; }

    int capsulePlateHeight(int row) { return row == 0 ? capsuleHeight : capsuleHeightLower; }

    int sliderLeft(int index) {
        return sliderLefts[Math.max(0, Math.min(SLIDER_COUNT - 1, index))];
    }

    int sliderWidth(int index) {
        return sliderWidths[Math.max(0, Math.min(SLIDER_COUNT - 1, index))];
    }

    /** 主控区右缘：吃净尾差后应等于给定宽度。 */
    int sliderRight() { return sliderLefts[SLIDER_COUNT - 1] + sliderWidths[SLIDER_COUNT - 1]; }
}
