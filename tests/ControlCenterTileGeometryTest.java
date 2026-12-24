package com.jiusis.mistep;

public final class ControlCenterTileGeometryTest {
    private static int checks;
    private static void check(boolean value) {
        checks++;
        if (!value) throw new AssertionError("check " + checks);
    }
    public static void main(String[] args) {
        for (int widthDp : new int[]{280, 320, 360, 393, 444, 600})
            for (float density : new float[]{1f, 2.75f, 3f, 3.5f}) {
                ControlCenterGeometry parent = new ControlCenterGeometry(
                        Math.round(widthDp * density), Math.round(160 * density),
                        3f, 0);
                int preferred = Math.round(32 * density);
                float size = ControlCenterTileGeometry.iconSize(parent.tileWidth(0), parent.tileHeight(0), preferred);
                check(size > 0 && size <= preferred);
                check(size < parent.tileWidth(0) && size < parent.tileHeight(0));
                check(size == ControlCenterTileGeometry.iconSize(parent.tileHeight(0), parent.tileWidth(0), preferred));
            }
        check(ControlCenterTileGeometry.iconSize(48, 64, 32) == 32f);
        check(ControlCenterTileGeometry.iconSize(0, 64, 32) == 0f);
        for (int width = 1; width <= 55; width++) for (int height = 1; height <= 70; height++) {
            float size = ControlCenterTileGeometry.iconSize(width, height, 32);
            check(size > 0 && size <= 32 && size < width && size < height);
        }
        System.out.println("ControlCenterTileGeometry " + checks + " checks passed");
    }
}
