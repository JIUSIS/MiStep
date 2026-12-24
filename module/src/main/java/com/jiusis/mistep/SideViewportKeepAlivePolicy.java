package com.jiusis.mistep;

/** beta57 任务3：无限小窗离屏保活策略（纯 Java）。 */
final class SideViewportKeepAlivePolicy {
    private SideViewportKeepAlivePolicy() {}

    static boolean keepPrepared(boolean scrolling, boolean sideScrolling, boolean occupied,
            boolean launching, boolean promoting, boolean parked, boolean nearViewport,
            boolean fixedRowVisible) {
        if (scrolling) return nearViewport || ((occupied || launching || promoting) && !parked);
        return fixedRowVisible && !sideScrolling;
    }

    static boolean keepsOffscreenAlive(boolean sideScrolling, int sideRow, boolean occupied,
            boolean launching, boolean promoting, boolean parked) {
        return sideScrolling && sideRow >= 0 && (occupied || launching || promoting) && !parked;
    }
}
