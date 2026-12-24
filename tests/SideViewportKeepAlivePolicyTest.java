package com.jiusis.mistep;

/** beta57 任务3：无限小窗离屏保活纯策略穷举。 */
public final class SideViewportKeepAlivePolicyTest {
    private static int checks;
    private static void check(boolean v, String why) { checks++; if (!v) throw new AssertionError(why); }

    public static void main(String[] args) {
        // keepsOffscreenAlive：无限小窗 + sideRow>=0 + (occupied||launching||promoting) + !parked
        for (boolean sideScrolling : new boolean[]{false, true})
            for (int row : new int[]{-1, 0, 3, 7})
                for (boolean occupied : new boolean[]{false, true})
                    for (boolean launching : new boolean[]{false, true})
                        for (boolean promoting : new boolean[]{false, true})
                            for (boolean parked : new boolean[]{false, true}) {
                                boolean expected = sideScrolling && row >= 0 && (occupied || launching || promoting) && !parked;
                                check(SideViewportKeepAlivePolicy.keepsOffscreenAlive(sideScrolling, row,
                                        occupied, launching, promoting, parked) == expected, "keepsOffscreenAlive exact");
                            }
        check(SideViewportKeepAlivePolicy.keepsOffscreenAlive(true, 4, true, false, false, false), "occupied far row kept");
        check(SideViewportKeepAlivePolicy.keepsOffscreenAlive(true, 4, false, true, false, false), "launching far row kept");
        check(SideViewportKeepAlivePolicy.keepsOffscreenAlive(true, 4, false, false, true, false), "promoting far row kept");
        check(!SideViewportKeepAlivePolicy.keepsOffscreenAlive(true, 4, true, false, false, true), "parked not kept");
        check(!SideViewportKeepAlivePolicy.keepsOffscreenAlive(true, 4, false, false, false, false), "empty + slot not kept");
        check(!SideViewportKeepAlivePolicy.keepsOffscreenAlive(false, 4, true, false, false, false), "fixed mode not kept");
        check(!SideViewportKeepAlivePolicy.keepsOffscreenAlive(true, -1, true, false, false, false), "sideRow<0 not kept");

        // keepPrepared：scrolling 分支；非 scrolling 固定 3 格只 fixedRowVisible&&!sideScrolling
        for (boolean scrolling : new boolean[]{false, true})
            for (boolean sideScrolling : new boolean[]{false, true})
                for (boolean occupied : new boolean[]{false, true})
                    for (boolean launching : new boolean[]{false, true})
                        for (boolean promoting : new boolean[]{false, true})
                            for (boolean parked : new boolean[]{false, true})
                                for (boolean nearViewport : new boolean[]{false, true})
                                    for (boolean fixedVisible : new boolean[]{false, true}) {
                                        boolean expected = scrolling
                                                ? (nearViewport || ((occupied || launching || promoting) && !parked))
                                                : (fixedVisible && !sideScrolling);
                                        check(SideViewportKeepAlivePolicy.keepPrepared(scrolling, sideScrolling, occupied,
                                                launching, promoting, parked, nearViewport, fixedVisible) == expected,
                                                "keepPrepared exact");
                                    }
        check(SideViewportKeepAlivePolicy.keepPrepared(true, true, true, false, false, false, false, false),
                "infinite offscreen occupied kept prepared/visible");
        check(SideViewportKeepAlivePolicy.keepPrepared(true, true, false, false, false, false, false, false) == false,
                "infinite offscreen empty + not kept");
        check(SideViewportKeepAlivePolicy.keepPrepared(true, true, true, false, false, true, false, false) == false,
                "parked offscreen not kept");
        check(SideViewportKeepAlivePolicy.keepPrepared(true, true, false, false, false, false, true, false),
                "near viewport always kept");
        check(!SideViewportKeepAlivePolicy.keepPrepared(false, false, true, false, false, false, false, false),
                "fixed mode 4th row (fixedVisible=false) remains hidden");
        check(SideViewportKeepAlivePolicy.keepPrepared(false, false, true, false, false, false, false, true),
                "fixed mode visible row kept");

        System.out.println("SideViewportKeepAlivePolicy checks=" + checks + " passed");
    }
}
