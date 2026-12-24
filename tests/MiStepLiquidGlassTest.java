package com.jiusis.mistep;

public final class MiStepLiquidGlassTest {
    private static int checks;

    private static void check(boolean value, String why) {
        checks++;
        if (!value) throw new AssertionError(why + " (check " + checks + ")");
    }

    public static void main(String[] args) {
        // 三档探测：原生属性 + setMiGlass 优先，其次小米模糊三件套，再次 API33+，其余纯单色。
        check(LiquidGlassSpec.tier(true, true, true, 37) == LiquidGlassSpec.TIER_NATIVE,
                "OS4 with setMiGlass goes native");
        check(LiquidGlassSpec.tier(true, false, true, 35) == LiquidGlassSpec.TIER_BLUR,
                "a ROM with only the blur setters degrades to hardware blur");
        check(LiquidGlassSpec.tier(false, false, true, 33) == LiquidGlassSpec.TIER_BLUR,
                "blur setters win over the shader path without the OS4 property");
        check(LiquidGlassSpec.tier(false, false, false, 33) == LiquidGlassSpec.TIER_SHADER,
                "Android 13 without vendor glass falls back to AGSL");
        check(LiquidGlassSpec.tier(false, false, false, 32) == LiquidGlassSpec.TIER_SOLID,
                "pre-13 has no AGSL, so only the solid glass remains");
        check(LiquidGlassSpec.tier(true, true, false, 34) == LiquidGlassSpec.TIER_NATIVE,
                "the property plus glass setters is enough even without blur methods");
        check(LiquidGlassSpec.liveGlass(LiquidGlassSpec.TIER_NATIVE)
                        && LiquidGlassSpec.liveGlass(LiquidGlassSpec.TIER_BLUR)
                        && !LiquidGlassSpec.liveGlass(LiquidGlassSpec.TIER_SHADER)
                        && !LiquidGlassSpec.liveGlass(LiquidGlassSpec.TIER_SOLID),
                "only platform-sampled tiers may drop the static wallpaper backing");
        check("native".equals(LiquidGlassSpec.tierName(LiquidGlassSpec.TIER_NATIVE))
                && "blur".equals(LiquidGlassSpec.tierName(LiquidGlassSpec.TIER_BLUR))
                && "shader".equals(LiquidGlassSpec.tierName(LiquidGlassSpec.TIER_SHADER))
                && "solid".equals(LiquidGlassSpec.tierName(LiquidGlassSpec.TIER_SOLID)),
                "tiers keep stable names for logs");

        // 42 维参数：官方亮卡 / 暗卡 / 高透浮卡。
        float[] light = LiquidGlassSpec.card(false);
        check(light.length == LiquidGlassSpec.SLOT_COUNT && light.length == 42, "42 slots");
        check(light[LiquidGlassSpec.LUMINANCE_0] == .5f && light[LiquidGlassSpec.DARKER] == .2f,
                "light card keeps the official luminance/darker baseline");
        check(light[LiquidGlassSpec.INNER_RED] == 1f && light[LiquidGlassSpec.INNER_WEIGHT] == 1.5f,
                "light card keeps the official inner tint");
        check(light[LiquidGlassSpec.SHAPE_EDGE] == 62f && light[LiquidGlassSpec.SHAPE_THICKNESS] == 80f
                        && light[LiquidGlassSpec.REFLECT_OFFSET] == 600f,
                "light card keeps the official shape block");
        check(light[LiquidGlassSpec.DIRECTION_X] == -.4f && light[LiquidGlassSpec.DIRECTION_Y] == .6f
                        && light[LiquidGlassSpec.DIRECTION_Z] == -.8f,
                "light card keeps the official directional light");
        check(light[LiquidGlassSpec.REFRACT_IOR] == 3f, "light card refraction index");
        float[] dark = LiquidGlassSpec.card(true);
        check(dark[LiquidGlassSpec.INNER_RED] == .27f && dark[LiquidGlassSpec.SHAPE_EDGE] == 72f
                        && dark[LiquidGlassSpec.SATURATION] == 2f,
                "dark card keeps its own baseline");
        check(dark[LiquidGlassSpec.REFRACT_IOR] >= 3f && dark[LiquidGlassSpec.REFRACT_IOR] <= 4f,
                "refraction index stays in the official 3.0–4.0 band");
        float[] floating = LiquidGlassSpec.floating();
        check(floating.length == 42 && floating[LiquidGlassSpec.SHAPE_EDGE] == 72f
                        && floating[LiquidGlassSpec.REFRACT_IOR] == 4f,
                "floating card uses the high-transparency preset");
        check(floating[LiquidGlassSpec.BLUR_SATURATION] == 2f, "floating card keeps its blur background");
        check(LiquidGlassSpec.card(false)[LiquidGlassSpec.LUMINANCE_0] == .5f,
                "card() hands out copies that a caller cannot corrupt");
        LiquidGlassSpec.card(true)[0] = 9f;
        check(LiquidGlassSpec.card(true)[LiquidGlassSpec.LUMINANCE_0] == .8f,
                "the dark baseline survives caller mutation");

        // 彩玻内染只改 11..14，其余槽位保持基线。
        float[] blue = LiquidGlassSpec.tinted(light, ControlCenterPalette.tintSlot(ControlCenterPalette.BLUE));
        check(blue[LiquidGlassSpec.INNER_RED] == .20f && blue[LiquidGlassSpec.INNER_GREEN] == .51f
                        && blue[LiquidGlassSpec.INNER_BLUE] == 1f && blue[LiquidGlassSpec.INNER_WEIGHT] == 1.4f,
                "blue tint lands in slots 11..14");
        check(blue[LiquidGlassSpec.SHAPE_EDGE] == light[LiquidGlassSpec.SHAPE_EDGE]
                        && blue[LiquidGlassSpec.REFRACT_IOR] == light[LiquidGlassSpec.REFRACT_IOR],
                "tinting never disturbs the rest of the baseline");
        check(blue[LiquidGlassSpec.INNER_BOTTOM] >= .06f, "the dye needs a visible bottom wash");
        float[] green = LiquidGlassSpec.tinted(light, LiquidGlassSpec.TINT_GREEN);
        check(green[LiquidGlassSpec.INNER_GREEN] == .84f, "green tint slot");
        float[] amber = LiquidGlassSpec.tinted(light, LiquidGlassSpec.TINT_AMBER);
        check(amber[LiquidGlassSpec.INNER_RED] == .99f && amber[LiquidGlassSpec.INNER_WEIGHT] == .8f,
                "amber tint slot");
        float[] indigo = LiquidGlassSpec.tinted(light, LiquidGlassSpec.TINT_INDIGO);
        check(indigo[LiquidGlassSpec.INNER_BLUE] == 1f && indigo[LiquidGlassSpec.INNER_RED] == .44f,
                "indigo tint slot");
        for (float[] tint : new float[][]{LiquidGlassSpec.tint(LiquidGlassSpec.TINT_BLUE),
                LiquidGlassSpec.tint(LiquidGlassSpec.TINT_GREEN),
                LiquidGlassSpec.tint(LiquidGlassSpec.TINT_INDIGO),
                LiquidGlassSpec.tint(LiquidGlassSpec.TINT_AMBER)})
            for (float channel : tint) check(channel >= 0f && channel <= 2f, "tint channels stay normalised");

        // 清空：新的 42 位全零，且能被识别。
        float[] empty = LiquidGlassSpec.cleared();
        check(empty.length == 42 && empty[LiquidGlassSpec.INNER_RED] == 0f
                        && empty[LiquidGlassSpec.REFRACT_IOR] == 0f,
                "clearing hands out a zero-filled 42-slot array");
        check(LiquidGlassSpec.cleared(empty), "an all-zero array counts as cleared");
        check(!LiquidGlassSpec.cleared(light), "a card is never treated as cleared");
        check(LiquidGlassSpec.same(light, LiquidGlassSpec.card(false)) && !LiquidGlassSpec.same(light, dark),
                "parameter equality is slot-exact");

        // 三层色阶配色。
        check(ControlCenterPalette.accent(WorkspaceOptions.WIFI) == ControlCenterPalette.BLUE
                        && ControlCenterPalette.accent(WorkspaceOptions.BLUETOOTH) == ControlCenterPalette.BLUE,
                "wi-fi and bluetooth share the system blue");
        check(ControlCenterPalette.accent(WorkspaceOptions.MOBILE_DATA) == ControlCenterPalette.GREEN,
                "mobile data uses the green accent");
        check(ControlCenterPalette.accent(WorkspaceOptions.VPN) == ControlCenterPalette.INDIGO
                        && ControlCenterPalette.accent(WorkspaceOptions.DND) == ControlCenterPalette.INDIGO,
                "vpn and dnd share the indigo accent");
        check(ControlCenterPalette.accent(WorkspaceOptions.ROTATION_LOCK) == ControlCenterPalette.AMBER,
                "rotation lock uses the warm amber");
        check(ControlCenterPalette.code(WorkspaceOptions.PAYMENT) == ControlCenterPalette.CODE_GREEN
                        && ControlCenterPalette.code(WorkspaceOptions.SCANNER) == ControlCenterPalette.CODE_BLUE
                        && ControlCenterPalette.code(WorkspaceOptions.TRANSIT) == ControlCenterPalette.CODE_ORANGE,
                "the three codes carry green/blue/orange labels");
        check(ControlCenterPalette.CODE_GREEN == 0xff129648 && ControlCenterPalette.CODE_BLUE == 0xff1e6bf0
                        && ControlCenterPalette.CODE_ORANGE == 0xffdf5a08,
                "code label colours come from the final design");
        check(ControlCenterPalette.accent(WorkspaceOptions.WIFI) == 0xff2c7af8
                        && ControlCenterPalette.accent(WorkspaceOptions.MOBILE_DATA) == 0xff24b862
                        && ControlCenterPalette.accent(WorkspaceOptions.VPN) == 0xff5e5ce6
                        && ControlCenterPalette.accent(WorkspaceOptions.ROTATION_LOCK) == 0xfff09a26,
                "the switch accents are exactly the four final colours");
        check(ControlCenterPalette.liquid(true) == ControlCenterPalette.LIQUID_VOLUME
                        && ControlCenterPalette.LIQUID_VOLUME == 0xff3682fa,
                "the volume column is the translucent system blue");
        check(ControlCenterPalette.liquid(false) == 0xfff4ae30, "brightness is the translucent amber");
        check(ControlCenterPalette.tintSlot(ControlCenterPalette.BLUE) == LiquidGlassSpec.TINT_BLUE
                        && ControlCenterPalette.tintSlot(ControlCenterPalette.GREEN) == LiquidGlassSpec.TINT_GREEN
                        && ControlCenterPalette.tintSlot(ControlCenterPalette.INDIGO) == LiquidGlassSpec.TINT_INDIGO
                        && ControlCenterPalette.tintSlot(ControlCenterPalette.AMBER) == LiquidGlassSpec.TINT_AMBER,
                "each palette colour maps to its own inner-dye slot");
        check(ControlCenterPalette.tintSlot(0xff123456) == LiquidGlassSpec.TINT_BLUE,
                "an unknown colour still lands on a valid tint");
        check(ControlCenterPalette.tintSlot(0xffffffff) == LiquidGlassSpec.TINT_WHITE,
                "white glass uses the achromatic tint slot");
        check(ControlCenterPalette.tintSlot(ControlCenterPalette.CODE_GREEN) == LiquidGlassSpec.TINT_GREEN
                        && ControlCenterPalette.tintSlot(ControlCenterPalette.CODE_ORANGE) == LiquidGlassSpec.TINT_AMBER,
                "deep code colours map to their own tint slots");

        // 白玻内染必须是纯白，不能带任何彩相。
        float[] white = LiquidGlassSpec.tint(LiquidGlassSpec.TINT_WHITE);
        check(white[0] == 1f && white[1] == 1f && white[2] == 1f && white[3] > 0f,
                "the white glass tint is achromatic");

        // BitmapShader 矩阵：localMatrix 是 shader→canvas，缩放取 backdrop/bitmap、平移取负屏幕偏移。
        check(LiquidGlassSpec.shaderScale(1080, 1080) == 1f, "a screen-sized wallpaper needs no scale");
        check(LiquidGlassSpec.shaderScale(1080, 540) == 2f, "a half-resolution wallpaper scales by two");
        check(LiquidGlassSpec.shaderScale(1080, 0) == 1f, "an unusable bitmap falls back to identity");
        check(LiquidGlassSpec.shaderTranslation(0f) == 0f, "a view at the origin needs no translation");
        check(LiquidGlassSpec.shaderTranslation(312f) == -312f,
                "the translation is the negation of the screen offset");

        // OS2/3 真实可用的模糊半径：容器 28dp、按钮 18dp（500dp 会算出越界像素而失效）。
        check(LiquidGlassSpec.blurRadiusDp(false) == 28f && LiquidGlassSpec.blurRadiusDp(true) == 18f,
                "the hardware blur radii stay inside the working band");

        // macOS Dock：40dp 高、3 颗固定图标、38dp 槽宽 / 30dp 图标 / 8dp 内边距。
        check(DockGeometry.HEIGHT_DP == 40f && DockGeometry.RADIUS_DP == 15.5f, "dock dock metrics");
        check(DockGeometry.fixedCount(0) == 0 && DockGeometry.fixedCount(3) == 3
                        && DockGeometry.fixedCount(4) == 3 && DockGeometry.fixedCount(9) == 3,
                "the fixed section holds exactly three apps");
        check(!DockGeometry.hasDivider(3) && DockGeometry.hasDivider(4),
                "the divider only appears once the recent section exists");
        check(DockGeometry.TILE_DP == 38f && DockGeometry.ICON_DP == 30f
                        && DockGeometry.PADDING_DP == 8f,
                "the dock uses a compact 38dp slot with a 30dp icon and 8dp padding");
        check(DockGeometry.ICON_DP - (DockGeometry.TILE_DP - DockGeometry.ICON_DP) == 22f,
                "the icon keeps an 8dp visual gap on both sides of its slot");
        check(DockGeometry.fitCount(1152, 3f) == 9, "a 384dp dock fits nine icons at density 3");
        check(DockGeometry.fitCount(720, 3f) == 5, "a smaller dock fits proportionally fewer icons");
        check(DockGeometry.DOT_RADIUS_DP == 1.75f && DockGeometry.FADE_DP == 14f,
                "the running dot and the right fade keep their designed sizes");
        check(DockGeometry.DIVIDER_HEIGHT_DP == 18f, "the dock divider is 18dp tall");
        check(DockGeometry.DIVIDER_GAP_DP == 5f,
                "the 1dp divider keeps 4dp on both sides (line + 4dp gap)");
        // 竖线左右对称：固定区末槽右缘 + 4dp = 线位置；线 + 1dp + 4dp = 可滑区起点。
        check(DockGeometry.TILE_DP - DockGeometry.ICON_DP == 8f,
                "slot minus icon is the 8dp visual gap around each icon");
        for (float density : new float[]{1f, 2.75f, 3f}) {
            float width = 200f * density, padding = 8f * density, slot = 38f * density;
            float edge = 131f * density;
            for (int x = 122; x < 131; x++) {
                check(DockGeometry.indexAt(x * density, width, padding, slot, edge, 0f, 6) == -1,
                        "divider gap remains inert before scroll at " + x);
                check(DockGeometry.indexAt(x * density, width, padding, slot, edge, slot, 6) == -1,
                        "divider gap remains inert after scroll at " + x);
            }
            check(DockGeometry.indexAt(121f * density, width, padding, slot, edge, slot, 6) == 2,
                    "last fixed cell keeps its target independently of scroll");
            check(DockGeometry.indexAt(edge, width, padding, slot, edge, 0f, 6) == 3,
                    "right section first hit is at the clip edge");
            check(DockGeometry.indexAt(edge, width, padding, slot, edge, slot, 6) == 4,
                    "first scrolled hit follows the right section only");
            check(DockGeometry.indexAt(edge, width, padding, slot, edge, 0f, 3) == -1,
                    "no right-side hit for a fixed-only dock");
        }

        // 高透清玻：低白漆、强穿透、清晰折光（对齐桌面文件夹玻璃）。
        float[] clear = LiquidGlassSpec.clear(false);
        check(clear.length == 42, "the clear baseline is a full 42-slot layout");
        check(clear[LiquidGlassSpec.INNER_WEIGHT] >= .08f && clear[LiquidGlassSpec.INNER_WEIGHT] <= .14f,
                "the clear glass keeps the white dye weight low");
        check(clear[LiquidGlassSpec.COLOR_MIX] >= .18f && clear[LiquidGlassSpec.COLOR_MIX] <= .28f,
                "colour mixing stays subtle");
        check(clear[LiquidGlassSpec.BLUR_SATURATION] >= 1.8f
                        && clear[LiquidGlassSpec.BLUR_SATURATION] <= 2.0f,
                "background saturation punches through the blur");
        check(clear[LiquidGlassSpec.SATURATION] >= 1.4f && clear[LiquidGlassSpec.SATURATION] <= 1.6f,
                "the sampled wallpaper keeps its saturation");
        check(clear[LiquidGlassSpec.REFRACT_IOR] >= 3.6f && clear[LiquidGlassSpec.REFRACT_IOR] <= 4.0f,
                "the refraction index stays in the clear-glass band");
        check(clear[LiquidGlassSpec.INNER_WEIGHT] < LiquidGlassSpec.card(false)[LiquidGlassSpec.INNER_WEIGHT],
                "clear glass is far less opaque than the notification card baseline");
        check(LiquidGlassSpec.clear(true)[LiquidGlassSpec.BLUR_SATURATION] == 1.6f,
                "the dark wallpaper path keeps a slightly softer punch-through");
        float[] clearWhite = LiquidGlassSpec.clearWhite(false);
        check(clearWhite[LiquidGlassSpec.INNER_RED] == 1f && clearWhite[LiquidGlassSpec.INNER_GREEN] == 1f
                        && clearWhite[LiquidGlassSpec.INNER_BLUE] == 1f,
                "container glass is only ever tinted white");
        check(clearWhite[LiquidGlassSpec.INNER_BOTTOM] >= .06f, "the white dye needs a visible wash");
        check(clearWhite[LiquidGlassSpec.INNER_WEIGHT] > .40f
                        && clearWhite[LiquidGlassSpec.INNER_WEIGHT] < .65f
                        && clearWhite[LiquidGlassSpec.DARKER] < .08f,
                "day glass has a white wash without the floating preset's darkening");
        check(LiquidGlassSpec.menuCard(false)[LiquidGlassSpec.INNER_WEIGHT]
                        > clearWhite[LiquidGlassSpec.INNER_WEIGHT],
                "the day panel raises the white weight for readable labels");

        // 深色模式：清透深烟色玻璃 + 高明度彩标，前景纯白。
        float[] darkClear = LiquidGlassSpec.clear(true);
        check(darkClear[LiquidGlassSpec.INNER_RED] == .16f
                        && darkClear[LiquidGlassSpec.INNER_GREEN] == .18f
                        && darkClear[LiquidGlassSpec.INNER_BLUE] == .22f,
                "dark mode glass carries the smoke tint");
        check(darkClear[LiquidGlassSpec.INNER_WEIGHT] == .22f,
                "dark mode keeps the smoke weight at 0.22");
        check(darkClear[LiquidGlassSpec.COLOR_MIX] == .24f
                        && darkClear[LiquidGlassSpec.BLUR_SATURATION] == 1.6f
                        && darkClear[LiquidGlassSpec.REFRACT_IOR] == 3.8f,
                "dark mode keeps 0.24 mix / 1.6 saturation / 3.8 ior");
        check(LiquidGlassSpec.clearWhite(true)[LiquidGlassSpec.INNER_RED] == .16f,
                "dark containers keep the smoke tint instead of white paint");
        float[] darkCard = LiquidGlassSpec.menuCard(true);
        check(darkCard[LiquidGlassSpec.INNER_WEIGHT] > darkClear[LiquidGlassSpec.INNER_WEIGHT]
                        && darkCard[LiquidGlassSpec.INNER_BLUE] == .22f,
                "the night panel has a deeper graphite tint");
        check(ControlCenterPalette.tintSlot(ControlCenterPalette.glassTint(false)) == LiquidGlassSpec.TINT_WHITE
                        && ControlCenterPalette.tintSlot(ControlCenterPalette.glassTint(true)) == LiquidGlassSpec.TINT_SMOKE,
                "shader fallback also honors the two glass tints");
        check(Math.abs(LiquidGlassSpec.tint(LiquidGlassSpec.TINT_SMOKE)[2] - .22f) < 1e-5f,
                "the smoke tint slot exists");

        check(ControlCenterPalette.code(WorkspaceOptions.PAYMENT, true) == 0xff4ade80
                        && ControlCenterPalette.code(WorkspaceOptions.SCANNER, true) == 0xff60a5fa
                        && ControlCenterPalette.code(WorkspaceOptions.TRANSIT, true) == 0xfffbbf24,
                "dark backgrounds use the high-luminance code labels");
        check(ControlCenterPalette.code(WorkspaceOptions.PAYMENT, false) == ControlCenterPalette.CODE_GREEN,
                "light backgrounds keep the deep code labels");
        check(ControlCenterPalette.menuInk(true, false, 0xff17181b) == 0xffffffff
                        && ControlCenterPalette.menuInk(true, true, 0xff777b82) == 0xffd8e0ec,
                "a dark surface always uses light title and caption ink");
        check(ControlCenterPalette.menuInk(false, true, 0xff777b82) == 0xff777b82,
                "a light surface keeps the original secondary ink");
        check(ControlCenterPalette.tintSlot(ControlCenterPalette.CODE_GREEN_DARK) == LiquidGlassSpec.TINT_GREEN
                        && ControlCenterPalette.tintSlot(ControlCenterPalette.CODE_ORANGE_DARK)
                        == LiquidGlassSpec.TINT_AMBER,
                "dark code colours keep their tint slots");

        // 深色壁纸反白：Rec.601 亮度 + 0.48 阈值。
        check(Math.abs(WallpaperInk.luma(0xffffffff) - 1f) < 1e-5f, "white is fully bright");
        check(WallpaperInk.luma(0xff000000) == 0f, "black has no luma");
        check(Math.abs(WallpaperInk.luma(0xff808080) - 128f / 255f) < 1e-4f, "mid grey is half bright");
        check(Math.abs(WallpaperInk.luma(0xff00ff00) - .587f) < 1e-4f, "green dominates the weights");
        check(WallpaperInk.DARK_LUMA == .48f, "the light-ink threshold is 0.48");
        check(WallpaperInk.lightInk(true, 1f), "dark theme always uses light ink");
        check(WallpaperInk.lightInk(false, .47f), "a dark wallpaper flips the ink");
        check(!WallpaperInk.lightInk(false, .48f), "the threshold itself already stays dark ink");
        check(!WallpaperInk.lightInk(false, .9f), "a bright wallpaper keeps dark ink");
        check(Math.abs(WallpaperInk.averageLuma(new int[]{0xffffffff, 0xff000000}) - .5f) < 1e-5f,
                "averaging is linear over the sample grid");
        check(WallpaperInk.averageLuma(new int[0]) == .5f, "an empty grid falls back to neutral");
        for (int[] size : new int[][]{{1, 1}, {2, 3}, {1080, 2460}, {2460, 1080}}) {
            check(WallpaperInk.sampleTopBand(size[0], size[1], (x, y) -> {
                check(x >= 0 && x < size[0] && y >= 0 && y < size[1], "actual bitmap coordinates");
                return 0xff000000;
            }) == 0f, "dark wallpaper sample");
        }
        check(WallpaperInk.sampleTopBand(100, 100, (x, y) -> {
            throw new IllegalStateException("unreadable bitmap");
        }) == .5f, "an unreadable bitmap does not break SystemUI");
        // MIUI14 TIER_SHADER 单次 AGSL：低权重雾化 + 纯白菲涅尔/亮边；BLUR rim 参数不变。
        check(LiquidGlassSpec.SHADER_HAZE == .16f,
                "full-face shader haze uses 16% tint weight independently of BLUR rim");
        check(LiquidGlassSpec.SHADER_HAZE * 1.1f < .42f * 1.1f,
                "shader haze must be lower than the unchanged BLUR rim weight");
        try {
            Class<?> tone = Class.forName("com.jiusis.mistep.MiStepControlSurface$Tone");
            @SuppressWarnings({"unchecked", "rawtypes"})
            java.lang.reflect.Method method = MiStepControlSurface.class.getDeclaredMethod(
                    "shaderWash", tone, boolean.class, int.class);
            method.setAccessible(true);
            check(((Integer) method.invoke(null, Enum.valueOf((Class) tone, "NEUTRAL"), false, 0))
                            == 0x24f5f8fc,
                    "day NEUTRAL shader wash drops to 14% so AGSL translucency survives");
            check(((Integer) method.invoke(null, Enum.valueOf((Class) tone, "MENU"), false, 0))
                            == 0x3df5f8fc,
                    "day MENU shader wash drops from 85% to 24%");
            check(((Integer) method.invoke(null, Enum.valueOf((Class) tone, "NEUTRAL"), true, 0))
                            == 0x8c222630,
                    "night NEUTRAL keeps enough smoke wash for white labels");
            check(((Integer) method.invoke(null, Enum.valueOf((Class) tone, "MENU"), true, 0))
                            == 0xa621252d,
                    "night MENU stays below the old 90% opaque wash");
        } catch (ReflectiveOperationException unavailable) {
            throw new AssertionError("shader wash policy unavailable", unavailable);
        }
        System.out.println("MiStepLiquidGlass " + checks + " checks passed");
    }
}
