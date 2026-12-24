package com.jiusis.mistep;

/** Center a single glyph inside the allocated tile. */
final class ControlCenterTileGeometry {
    private ControlCenterTileGeometry() {}

    static float iconSize(int width, int height, int preferredIcon) {
        return Math.max(0f, Math.min(preferredIcon, Math.min(width, height) * .72f));
    }
}
