package com.jiusis.mistep;

public final class ControlCenterGeometryTest {
    private static int checks;
    private static void check(boolean value, String why) {
        checks++;
        if (!value) throw new AssertionError(why + " (check " + checks + ")");
    }

    public static void main(String[] args) {
        int[][] screens = {{1200, 600}, {1080, 520}, {720, 400}, {2560, 900}, {240, 96}};
        for (int[] screen : screens) for (float density : new float[]{1f, 2.75f, 3f}) {
            int width = screen[0], height = screen[1];
            ControlCenterGeometry g = new ControlCenterGeometry(width, height, density, 0);
            // 横向 100% 铺满：左贴边、右吃净尾差、不再居中缩排。
            check(g.islandPlateLeft() == 0, "the block starts at the left edge");
            check(g.sliderRight() == width, "the block ends exactly at the right edge");
            check(g.capsuleLeft == g.islandPlateWidth() + g.blockGap,
                    "island → capsule keeps one block gap");
            check(g.sliderLeft(0) == g.capsuleLeft + g.capsuleWidth + g.blockGap,
                    "capsule → first slider keeps one block gap");
            check(g.sliderLeft(1) == g.sliderLeft(0) + g.sliderWidth(0) + g.blockGap,
                    "the two sliders keep one block gap");
            check(g.blockGap >= Math.round(ControlCenterGeometry.GAP_MIN_DP * density)
                            && g.blockGap <= Math.round(ControlCenterGeometry.GAP_DP * density),
                    "the block gap stays inside the 6–8dp band");
            // 高度只受可用高度约束，宽度绝不因此缩窄。
            check(g.islandPlateHeight() <= Math.max(1, height - g.firstRow),
                    "the block never exceeds the available height");
            check(g.islandPlateHeight() == Math.min(height - g.firstRow,
                            Math.round(g.islandPlateWidth() * ControlCenterGeometry.ISLAND_ASPECT)),
                    "the height is the ideal aspect clipped by available space");
            // 10 颗按键严格 1:1，且落在各自胶囊里。
            for (int slot = 0; slot < ControlCenterTiles.COUNT; slot++) {
                check(g.tileWidth(slot) == g.tileHeight(slot), "slot " + slot + " stays square");
                check(g.tileTop(slot) + g.tileHeight(slot) <= height, "slot " + slot + " fits the panel");
            }
            for (int slot = 0; slot < 4; slot++) {
                check(g.tileLeft(slot) >= g.islandPlateLeft()
                                && g.tileLeft(slot) + g.tileWidth(slot)
                                <= g.islandPlateLeft() + g.islandPlateWidth(),
                        "island key " + slot + " sits inside its plate");
                check(g.tileTop(slot) >= g.islandPlateTop()
                                && g.tileTop(slot) + g.tileHeight(slot)
                                <= g.islandPlateTop() + g.islandPlateHeight(),
                        "island key " + slot + " fits the plate vertically");
            }
            for (int slot = 4; slot < 7; slot++)
                check(g.tileLeft(slot) >= g.capsuleLeft
                                && g.tileLeft(slot) + g.tileWidth(slot)
                                <= g.capsuleLeft + g.capsuleWidth,
                        "upper key " + slot + " sits inside the capsule");
            for (int slot = 7; slot < 10; slot++)
                check(g.tileLeft(slot) >= g.capsuleLeft
                                && g.tileLeft(slot) + g.tileWidth(slot)
                                <= g.capsuleLeft + g.capsuleWidth,
                        "lower key " + slot + " sits inside the capsule");
            check(g.tileTop(7) > g.tileTop(4), "the lower capsule sits below the upper one");
            check(g.capsulePlateHeight(0) + g.capsuleRowGap + g.capsulePlateHeight(1)
                            == g.islandPlateHeight(),
                    "the two capsules plus the row gap fill the island height");
            check(g.tileTop(9) + g.tileHeight(9)
                            <= g.capsulePlateTop(1) + g.capsulePlateHeight(1),
                    "the lower row stays inside the lower capsule");
        }

        // 17PM 收紧顶栏后的实际面板：1200×424px @3x。
        ControlCenterGeometry phone = new ControlCenterGeometry(1200, 424, 3f, 0);
        check(phone.titleHeight == 60 && phone.titleGap == 12 && phone.firstRow == 72,
                "the title row only takes 20dp + a 4dp gap");
        check(phone.islandPlateHeight() >= Math.round(110 * 3),
                "the block grows back to at least 110dp tall");
        check(phone.keySize >= Math.round(42 * 3), "island keys reach 42-44dp");
        check(phone.middleKeySize >= Math.round(40 * 3),
                "capsule keys stay optically as big as the island keys");
        check(phone.middleKeyGap > 0, "the three capsule keys are spread out");
        int leftMargin = phone.tileLeft(4) - phone.capsuleLeft;
        int rightMargin = phone.capsuleLeft + phone.capsuleWidth
                - (phone.tileLeft(6) + phone.middleKeySize);
        check(Math.abs(leftMargin - rightMargin) <= 1,
                "the capsule keys sit symmetrically (space-between)");
        check(phone.middleKeySize <= phone.capsuleHeight - 2 * Math.round(5 * 3),
                "capsule keys keep the 5dp vertical padding");
        check(phone.blockGap == 24 && phone.islandPlateWidth() == 326,
                "1200px at density 3 gives a 104/360 island");
        check(phone.capsuleWidth == 501 && phone.sliderLeft(0) == 875
                        && phone.sliderWidth(0) == 150 && phone.sliderWidth(1) == 151,
                "capsule and sliders share the remaining width exactly");
        check(phone.sliderRight() == 1200, "the block touches the right edge");
        check(phone.tileWidth(0) == phone.tileHeight(0) && phone.tileWidth(0) >= Math.round(40 * 3),
                "island keys stay square and big enough for a 26dp icon");
        check(phone.tileWidth(4) == phone.tileHeight(4), "capsule keys stay square");
        check(phone.islandPlateRadius() == 66 && phone.capsuleRadius == 57,
                "22dp island / 19dp capsule corners at density 3");
        check(phone.keyRadius == 39, "13dp key corners at density 3");
        check(phone.firstRow >= phone.titleHeight, "the title row leads the block");

        ControlCenterGeometry shortPanel = new ControlCenterGeometry(1200, 260, 3f, 0);
        check(shortPanel.sliderRight() == 1200,
                "a short panel keeps the full width instead of shrinking sideways");
        check(shortPanel.islandPlateHeight() < Math.round(shortPanel.islandPlateWidth()
                * ControlCenterGeometry.ISLAND_ASPECT), "a short panel only loses height");

        ControlCenterGeometry hole = new ControlCenterGeometry(1152, 400, 3f, 234);
        check(hole.firstRow >= 234, "a display cutout pushes the whole block down");

        for (int width : new int[]{720, 1034, 1152, 1500}) {
            for (int height : new int[]{235, 350, 410}) {
                ControlCenterGeometry controls = new ControlCenterGeometry(width, height, 2.75f, 25);
                int top = controls.islandTop, bottom = top + controls.islandHeight;
                int cardHeight = Math.min(282, controls.islandHeight);
                int cardTop = ControlCenterGeometry.codeMenuTop(top, bottom, cardHeight);
                check(Math.abs(cardTop * 2 + cardHeight - top - bottom) <= 1,
                        "the code card shares the vertical center of the controls");
                check(cardTop >= top && cardTop + cardHeight <= bottom,
                        "the code card stays inside the controls");
            }
        }

        check(ControlCenterGeometry.combined(true, 2560, 1600), "a wide tablet combines both pages");
        check(!ControlCenterGeometry.combined(true, 1600, 2560), "a portrait tablet keeps paging");
        check(!ControlCenterGeometry.combined(false, 2460, 1080), "phones never combine");
        check(!ControlCenterGeometry.combined(true, 1600, 1600), "a square tablet keeps paging");

        TopBarGeometry noInset = new TopBarGeometry(1200, 661, 0, 3f);
        TopBarGeometry hugeInset = new TopBarGeometry(1200, 661, 144, 3f);
        check(hugeInset.blankTop == 12 && hugeInset.blankBottom == noInset.blankBottom,
                "the status bar pushes the control band down");
        check(hugeInset.headerTop == noInset.headerTop && hugeInset.railTop == noInset.railTop,
                "the toolbar and dock rows are independent of the inset");
        System.out.println("ControlCenterGeometry " + checks + " checks passed");
    }
}
