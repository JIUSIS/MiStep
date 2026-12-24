package com.jiusis.mistep;

/**
 * 三层色阶的纯配色表：开启态彩玻、三码彩标、竖滑杆双色液柱。
 * 全部是单色，不含任何渐变端点。
 */
final class ControlCenterPalette {
    private ControlCenterPalette() {}

    static final int BLUE = 0xff2c7af8;
    static final int GREEN = 0xff24b862;
    static final int INDIGO = 0xff5e5ce6;
    static final int AMBER = 0xfff09a26;
    private static final int SMOKE = 0xff292e38;

    /** 亮度透光暖琥珀、音量透光系统蓝。 */
    static final int LIQUID_BRIGHTNESS = 0xfff4ae30;
    static final int LIQUID_VOLUME = 0xff3682fa;

    /** 三码彩标：浅背景压在晶透白玻璃上，深背景换高明度版本。 */
    static final int CODE_GREEN = 0xff129648, CODE_BLUE = 0xff1e6bf0, CODE_ORANGE = 0xffdf5a08;
    static final int CODE_GREEN_DARK = 0xff4ade80, CODE_BLUE_DARK = 0xff60a5fa,
            CODE_ORANGE_DARK = 0xfffbbf24;

    /** Glass and the ink drawn on it follow the system theme. */
    static boolean darkBackground(android.content.Context context) {
        return HyperOsStyle.dark(context);
    }

    static int surfaceInk(android.content.Context context) {
        return menuInk(darkBackground(context), false, HyperOsStyle.textPrimary(context));
    }

    static int selectedInk(android.content.Context context) {
        return darkBackground(context) ? 0xffffffff : 0xff163963;
    }

    static int glassTint(boolean dark) { return dark ? SMOKE : 0xffffffff; }

    static int menuInk(boolean darkBackground, boolean secondary, int lightBackgroundInk) {
        if (!darkBackground) return lightBackgroundInk;
        return secondary ? 0xffd8e0ec : 0xffffffff;
    }

    /** 开启态彩玻：Wi-Fi/蓝牙蓝、移动数据绿、VPN/勿扰靛紫、方向锁定暖橙。 */
    static int accent(int action) {
        return switch (action) {
            case WorkspaceOptions.WIFI, WorkspaceOptions.BLUETOOTH -> BLUE;
            case WorkspaceOptions.MOBILE_DATA -> GREEN;
            case WorkspaceOptions.VPN, WorkspaceOptions.DND -> INDIGO;
            case WorkspaceOptions.ROTATION_LOCK -> AMBER;
            default -> BLUE;
        };
    }

    /** 三码彩标：付款码绿、扫一扫蓝、乘车码橙（底面始终是白玻）。 */
    static int code(int action) {
        return code(action, false);
    }

    /** 深背景时换高明度彩标，避免暗绿/暗蓝压在深壁纸上发灰。 */
    static int code(int action, boolean darkBackground) {
        return switch (action) {
            case WorkspaceOptions.PAYMENT -> darkBackground ? CODE_GREEN_DARK : CODE_GREEN;
            case WorkspaceOptions.SCANNER -> darkBackground ? CODE_BLUE_DARK : CODE_BLUE;
            case WorkspaceOptions.TRANSIT -> darkBackground ? CODE_ORANGE_DARK : CODE_ORANGE;
            default -> darkBackground ? CODE_BLUE_DARK : CODE_BLUE;
        };
    }

    static int liquid(boolean volume) { return volume ? LIQUID_VOLUME : LIQUID_BRIGHTNESS; }

    /** 颜色 → {@link LiquidGlassSpec} 彩玻内染槽位；白玻用 WHITE 槽。 */
    static int tintSlot(int color) {
        if (color == 0xffffffff) return LiquidGlassSpec.TINT_WHITE;
        if (color == SMOKE) return LiquidGlassSpec.TINT_SMOKE;
        if (color == GREEN || color == CODE_GREEN || color == CODE_GREEN_DARK)
            return LiquidGlassSpec.TINT_GREEN;
        if (color == INDIGO) return LiquidGlassSpec.TINT_INDIGO;
        if (color == AMBER || color == CODE_ORANGE || color == CODE_ORANGE_DARK
                || color == LIQUID_BRIGHTNESS) return LiquidGlassSpec.TINT_AMBER;
        return LiquidGlassSpec.TINT_BLUE;
    }
}
