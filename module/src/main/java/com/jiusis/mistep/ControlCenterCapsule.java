package com.jiusis.mistep;

/**
 * Capsule chrome geometry shared by the glass material and the floating title slot.
 * A capsule's corner is always half of its painted height; 96×28dp is the reference.
 */
final class ControlCenterCapsule {
    private ControlCenterCapsule() {}

    static final float REFERENCE_WIDTH_DP = 96f;
    static final float REFERENCE_HEIGHT_DP = 28f;

    /** Keeps a capsule floating inside its row instead of touching the edges. */
    static float verticalInset(int height, float density) {
        return Math.min(Math.max(0f, density), Math.max(0, height) * .06f);
    }

    /** 28dp of pill height gives the 14dp corner of the reference capsule. */
    static float radius(float height) { return Math.max(0f, height / 2f); }

    /** 通栏玻璃：左右对齐 edge，上下用满整行，圆角取可见高度的一半。 */
    static int barLeft(int edge) { return Math.max(0, edge); }

    static int barRight(int edge, int width) {
        return Math.max(barLeft(edge), Math.max(0, width) - Math.max(0, edge));
    }

    /** 中央文字槽（参考 96dp），始终居中且不越过左右工具键。 */
    static int titleSlot(int width, int edge, int slot) {
        int available = Math.max(1, width - 2 * Math.max(0, edge));
        return Math.max(1, Math.min(Math.max(1, slot), available));
    }

    /** The live title slot doubles as the title capsule span; a collapsed slot stays inside. */
    static int left(int titleInset, int width) {
        return Math.max(0, Math.min(titleInset, Math.max(0, width) / 2));
    }

    static int right(int titleInset, int width) {
        return Math.max(left(titleInset, width), Math.max(0, width) - left(titleInset, width));
    }
}
