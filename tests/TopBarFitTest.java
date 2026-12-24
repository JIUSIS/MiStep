package com.jiusis.mistep;

public final class TopBarFitTest {
    private static int checks;
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
        checks++;
    }
    public static void main(String[] args) {
        int[][] screens = {{1200,2608,144}, {1080,2460,122}, {1440,3200,144},
                {1080,1920,96}, {2608,1200,96}, {720,1600,72}, {240,640,20}};
        for (int[] screen : screens) for (float density : new float[]{1f,2f,2.75f,3f,4f}) {
            MiStepLayout layout = MiStepLayout.of(screen[0], screen[1], false, density);
            TopBarGeometry g = new TopBarGeometry(screen[0], layout.topStrip, screen[2], density);
            check(layout.topStrip - (g.railTop + g.railHeight) == 6, "main-to-rail gap is 6 physical pixels");
            int rowGap = g.railTop - (g.headerTop + g.headerHeight);
            check(rowGap > 0 && rowGap <= Math.max(1, Math.round(4f * density)), "rows keep a 4dp gap");
            float iconGap = rowGap + Math.max(0f, g.headerHeight - 17.5f * density) / 2f
                    + Math.max(0f, g.railHeight - 31f * density) / 2f;
            check(iconGap <= 13f * density, "visible icons stay close, including internal row whitespace");
            check(g.headerTop >= 0, "header stays inside top strip");
            check(g.headerHeight > 0 && g.railHeight > 0, "positive visible header and rail");
            check(2 * g.titleInset < screen[0], "title stays visible between the groups");
            check(g.edge + 4 * g.buttonWidth == g.titleInset,
                    "four controls remain clear of the centered title");
            check(g.titleSlot == screen[0] - 2 * g.titleInset,
                    "the central text slot is whatever the dynamic tool layout leaves");
            check(2 * g.edge + 8 * g.buttonWidth + g.titleSlot <= screen[0],
                    "eight tools plus the title slot share one capsule");
            check(g.blankTop >= 0 && g.blankBottom >= g.blankTop
                            && (g.blankBottom == 0 || g.blankTop > 0),
                    "visible controls leave a physical-corner margin; tiny strips may omit controls");
            check(g.blankBottom <= g.headerTop || g.blankBottom == g.blankTop,
                    "clipboard cannot cover header or rail");
        }
        TopBarGeometry target = new TopBarGeometry(1200, 661, 144, 3f);
        check(target.buttonWidth < 48 * 3, "button pitch is tighter than 56 baseline");
        check(target.titleSlot == 288, "1200px at density 3 reserves the 96dp title slot");
        check(target.edge == 24 && target.headerHeight == 81,
                "1200px at density 3 gives a 24..1176px, 81px-tall toolbar glass");
        check(target.railHeight == 114, "the dock tightens to 38dp");
        check(target.blankTop == 12, "the control band starts 4dp under the status band");
        check(target.blankBottom == 436 && target.blankBottom - target.blankTop == 424,
                "the control band gains the reclaimed height");
        check(target.headerTop + target.headerHeight < target.railTop,
                "the 27dp toolbar capsule floats above the dock");
        TopBarGeometry narrow = new TopBarGeometry(1080, 600, 0, 3f);
        check(narrow.buttonWidth == 100, "1080px at density 3 restores the 100px tool keys");
        check(narrow.edge + 4 * narrow.buttonWidth == narrow.titleInset,
                "narrow screens keep the original four-per-side layout");
        check(target.headerTop + target.headerHeight < target.railTop, "no toolbar overlap on 17PM");
        for (int[] screen : new int[][]{{3048,2032},{2560,1600},{1280,800}})
            for (float density : new float[]{1f,1.5f,2.5f}) {
                MiStepLayout tablet = MiStepLayout.of(screen[0],screen[1],false,density,true);
                TopBarGeometry g = new TopBarGeometry(screen[0],tablet.topStrip,0,density,true,tablet.toolHeight);
                check(g.blankTop >= tablet.toolHeight + g.edge,
                        "expanded tablet controls leave the independent title row clear");
                check(g.blankBottom + g.edge <= g.railTop,
                        "expanded tablet control/music area stays above the quick app rail");
                check(g.blankBottom > g.blankTop && g.controlWidth == screen[0]-2*g.edge,
                        "combined tablet controls use available width with positive content height");
            }
        System.out.println("TopBarFit: " + checks + " checks passed");
    }
}
