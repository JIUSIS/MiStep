package com.jiusis.mistep;

/**
 * 三档液态玻璃的纯逻辑：档位判定、{@code float[42]} 槽位与官方预设。
 * 不引用任何 Android 类型，离线单测直接跑。
 *
 * <p>槽位 0..41 解码自 17PM（OS4.0.8.0 / SDK 37）{@code miuix.theme.token.GlassToken.toShaderParams()}，
 * 预设来自 {@code MiuiSystemUI.apk} 的亮/暗/高透浮卡与彩玻内染基线。
 */
final class LiquidGlassSpec {
    private LiquidGlassSpec() {}

    static final int SLOT_COUNT = 42;

    /** 0 纯单色半透（API&lt;33）；1 通用 AGSL 折射；2 澎湃硬件实时模糊；3 澎湃 OS4 原生 setMiGlass。 */
    static final int TIER_SOLID = 0, TIER_SHADER = 1, TIER_BLUR = 2, TIER_NATIVE = 3;

    /** blend.luminanceValues[0..3]。 */
    static final int LUMINANCE_0 = 0, LUMINANCE_1 = 1, LUMINANCE_2 = 2, LUMINANCE_3 = 3;
    /** blend.luminanceAmount。 */
    static final int LUMINANCE_AMOUNT = 4;
    static final int SATURATION = 5, BRIGHTNESS = 6, DARKER = 7;
    /** darkerRange[0..1]。 */
    static final int DARKER_RANGE_0 = 8, DARKER_RANGE_1 = 9;
    /** inner.bottom。 */
    static final int INNER_BOTTOM = 10;
    /** inner.color[R, G, B, weight]：纯单色透光内染。 */
    static final int INNER_RED = 11, INNER_GREEN = 12, INNER_BLUE = 13, INNER_WEIGHT = 14;
    static final int COLOR_WHITE = 15, COLOR_MIX = 16, COLOR_POW = 17, ALPHA = 18;
    /** shape.edge / edgePow / thickness / reflectOffset。 */
    static final int SHAPE_EDGE = 19, SHAPE_EDGE_POW = 20, SHAPE_THICKNESS = 21, REFLECT_OFFSET = 22;
    /** reflect.lighten / strength。 */
    static final int REFLECT_LIGHTEN = 23, REFLECT_STRENGTH = 24;
    /** directionalLight.direction。 */
    static final int DIRECTION_X = 25, DIRECTION_Y = 26, DIRECTION_Z = 27;
    /** directionalLight.intensity / oppositeIntensity / angleRange / edgePow。 */
    static final int LIGHT_INTENSITY = 28, LIGHT_OPPOSITE = 29, LIGHT_ANGLE_RANGE = 30, LIGHT_EDGE_POW = 31;
    /** refract.ior（官方 3.0～4.0）。 */
    static final int REFRACT_IOR = 32;
    /** blurBg.saturation / brightness / burn / unShade。 */
    static final int BLUR_SATURATION = 33, BLUR_BRIGHTNESS = 34, BLUR_BURN = 35, BLUR_UNSHADE = 36;
    /** mask.pressLightCenterFall / Strength / Peak / pressRingStrength[0..1]。 */
    static final int PRESS_CENTER_FALL = 37, PRESS_STRENGTH = 38, PRESS_PEAK = 39,
            PRESS_RING_LIGHT = 40, PRESS_RING_STRENGTH = 41;

    /** 彩玻内染槽位序号，与 {@link ControlCenterPalette#tintSlot(int)} 对齐。 */
    static final int TINT_BLUE = 0, TINT_GREEN = 1, TINT_INDIGO = 2, TINT_AMBER = 3, TINT_WHITE = 4,
            TINT_SMOKE = 5;

    // 17PM MiuiSystemUI.apk 官方基线：亮卡 / 暗卡 / 高透浮卡（34 实值 + 8 个未用槽位补零）。
    private static final float[] CARD_LIGHT = {
            .5f, 1f, 0f, .8f, .5f, 1.2f, 0f, .2f, -.001f, 0f,
            .03f, 1f, 1f, 1f, 1.5f, 0f, .6f, .6f, 1f,
            62f, 3.8f, 80f, 600f, 1f, .8f,
            -.4f, .6f, -.8f,
            1.2f, .6f, .8f, 1.15f,
            3f, 0f, 0f, 0f, 0f,
            0f, 0f, 0f, 0f, 0f};
    private static final float[] CARD_DARK = {
            .8f, 1f, 0f, 1f, .2f, 2f, .14f, .1f, -.001f, 0f,
            .02f, .27f, .27f, .27f, .6f, 0f, .2f, 1.2f, 1f,
            72f, 3.8f, 80f, 600f, 1f, .8f,
            -.4f, .6f, -.8f,
            1.5f, 1f, .8f, 1.15f,
            3f, 0f, 0f, 0f, 0f,
            0f, 0f, 0f, 0f, 0f};
    private static final float[] FLOAT_CARD = {
            .67f, .16f, .09f, 0f, .24f, 1.4f, -.02f, .3f, .6f, 1f,
            .03f, 1f, 1f, 1f, .1f, .2f, .3f, 1f, 1f,
            72f, 3.8f, 80f, 800f, 1.2f, 1f,
            -.4f, .6f, -.8f,
            1.4f, .7f, .8f, 1.15f,
            4f, 2f, 0f, 0f, 0f,
            0f, 0f, 0f, 0f, 0f};

    /** GlassToken 的彩玻内染：蓝 / 绿 / 靛紫 / 暖橙。 */
    private static final float[][] TINTS = {
            {.20f, .51f, 1f, 1.4f},
            {.25f, .84f, .35f, 1.4f},
            {.44f, .37f, 1f, .8f},
            {.99f, .78f, .15f, .8f},
            // 晶透亮白：三码与浮卡的白玻内染，不带任何彩相。
            {1f, 1f, 1f, 1.1f},
            // 深色模式/深色壁纸的清透深烟色玻璃。
            {.16f, .18f, .22f, .22f},
    };

    /** Maximum depth of the soft rim on the hardware blur tier. */
    static final float REFRACT_BAND_DP = 5f;
    /** 第二档（OS2/3）真实可用的模糊半径：容器 28dp、按钮 18dp。 */
    static final float BLUR_CONTAINER_DP = 28f, BLUR_BUTTON_DP = 18f;
    /** TIER_SHADER full-face 的 tint 权重系数：仅影响 11T/MIUI14，BLUR rim 仍用 .42。 */
    static final float SHADER_HAZE = .16f;
    /** 原生档容器模糊半径（small, big）：24/180，范围够大但不至于糊成灰块。 */
    static final float NATIVE_CONTAINER_SMALL_DP = 24f, NATIVE_CONTAINER_BIG_DP = 180f;

    /** BitmapShader 的 localMatrix 是 shader→canvas，缩放取 backdrop/bitmap（不是倒数）。 */
    static float shaderScale(int backdropSize, int bitmapSize) {
        return bitmapSize <= 0 ? 1f : backdropSize / (float) bitmapSize;
    }

    /** 同一矩阵的平移：把屏幕坐标换算进 shader 空间，符号必须为负。 */
    static float shaderTranslation(float screenOffset) {
        return -screenOffset;
    }

    static float blurRadiusDp(boolean button) { return button ? BLUR_BUTTON_DP : BLUR_CONTAINER_DP; }

    /**
     * 档位：属性为真且存在 setMiGlass/setMiViewMaterialType 时走原生；
     * 否则只要有小米模糊三件套就走硬件实时模糊；再否则 API33+ 用 AGSL，余下纯单色。
     */
    static int tier(boolean materialProperty, boolean glassSetters, boolean blurSetters, int sdk) {
        if (materialProperty && glassSetters) return TIER_NATIVE;
        if (blurSetters) return TIER_BLUR;
        return sdk >= 33 ? TIER_SHADER : TIER_SOLID;
    }

    /** 原生玻璃或硬件实时模糊真实采样窗口后方内容（顶栏据此撤掉静态壁纸兜底）。 */
    static boolean liveGlass(int tier) {
        return tier >= TIER_BLUR;
    }

    static String tierName(int tier) {
        return switch (tier) {
            case TIER_NATIVE -> "native";
            case TIER_BLUR -> "blur";
            case TIER_SHADER -> "shader";
            default -> "solid";
        };
    }

    static float[] card(boolean dark) { return (dark ? CARD_DARK : CARD_LIGHT).clone(); }

    static float[] floating() { return FLOAT_CARD.clone(); }

    /**
     * 高透清玻：从官方高透浮卡派生，低白漆权重、强背景色彩穿透、清晰折光，
     * 让底下的壁纸真实透上来（对齐桌面文件夹玻璃的质感）。
     */
    static float[] clear(boolean dark) {
        float[] base = FLOAT_CARD.clone();
        base[COLOR_WHITE] = dark ? .10f : .30f;
        base[COLOR_MIX] = dark ? .24f : .22f;
        base[DARKER] = dark ? .28f : .03f;
        base[BLUR_SATURATION] = dark ? 1.6f : 1.9f;
        base[BLUR_BRIGHTNESS] = dark ? .08f : .18f;
        base[SATURATION] = dark ? 1.4f : 1.5f;
        base[REFRACT_IOR] = dark ? 3.8f : 3.9f;
        base[SHAPE_EDGE] = 66f;
        if (dark) {
            // 深色模式：清透深烟色玻璃，不能过黑一团也不能发灰发白。
            base[INNER_RED] = .16f;
            base[INNER_GREEN] = .18f;
            base[INNER_BLUE] = .22f;
            base[INNER_WEIGHT] = .22f;
            base[INNER_BOTTOM] = .05f;
        } else {
            base[INNER_WEIGHT] = .10f;
            base[INNER_BOTTOM] = .03f;
        }
        return base;
    }

    /** Neutral glass uses a white wash in day mode and graphite in night mode. */
    static float[] clearWhite(boolean dark) {
        if (dark) return clear(true);
        float[] out = tinted(clear(false), TINT_WHITE);
        out[INNER_WEIGHT] = .50f;
        return out;
    }

    /** Menus carry more tint so body text stays readable over a busy backdrop. */
    static float[] menuCard(boolean dark) {
        float[] out = clearWhite(dark);
        out[INNER_WEIGHT] = dark ? .46f : .77f;
        out[SATURATION] = 1.25f;
        return out;
    }

    static float[] cleared() { return new float[SLOT_COUNT]; }

    static boolean cleared(float[] params) {
        if (params == null || params.length != SLOT_COUNT) return true;
        for (float value : params) if (value != 0f) return false;
        return true;
    }

    static float[] tint(int slot) { return TINTS[Math.floorMod(slot, TINTS.length)].clone(); }

    /** 把单色内染写进 11..14，其余槽位保持官方基线。 */
    static float[] tinted(float[] base, int slot) {
        float[] next = base == null || base.length != SLOT_COUNT ? cleared() : base.clone();
        float[] tint = tint(slot);
        next[INNER_RED] = tint[0];
        next[INNER_GREEN] = tint[1];
        next[INNER_BLUE] = tint[2];
        next[INNER_WEIGHT] = tint[3];
        // 内染要有底色才看得见：把 inner.bottom（上缘染色强度）提到官方浮卡量级。
        next[INNER_BOTTOM] = Math.max(next[INNER_BOTTOM], .06f);
        return next;
    }

    /** 高透浮卡（三码二级菜单、Dock）用的官方预设。 */
    static float[] floating(int slot) { return tinted(FLOAT_CARD, slot); }

    static boolean same(float[] left, float[] right) {
        if (left == right) return true;
        if (left == null || right == null || left.length != right.length) return false;
        for (int i = 0; i < left.length; i++) if (left[i] != right[i]) return false;
        return true;
    }
}
