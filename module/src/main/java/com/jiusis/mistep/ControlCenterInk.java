package com.jiusis.mistep;

/**
 * 顶栏前景色的纯逻辑：浅色壁纸/浅色主题用传入的深墨，深色壁纸或深色主题切成浅白。
 * 具体深墨值仍由 {@link HyperOsStyle} 按主题给出，这里只决定"要不要反白"。
 */
final class ControlCenterInk {
    private static boolean light;

    private ControlCenterInk() {}

    static void setLight(boolean value) { light = value; }
    static boolean light() { return light; }

    /** 时间与图标。 */
    static int primary(int darkInk) { return light ? 0xffffffff : darkInk; }

    /** 机型等次级文字：浅白约 72%。 */
    static int secondary(int darkInk) { return light ? 0xb8ffffff : darkInk; }

    /** 分隔线、运行点等细节。 */
    static int hairline(int darkInk) { return light ? 0x44ffffff : darkInk; }
}
