package com.jiusis.mistep;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;
import android.view.WindowManager;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 统一液态玻璃材质：运行时按硬件能力选档，并把同一套参数喂给三条渲染路径。
 *
 * <ol>
 *   <li>{@link LiquidGlassSpec#TIER_NATIVE}：澎湃 OS4 原生 {@code setMiGlass}（官方五步调用序）；</li>
 *   <li>{@link LiquidGlassSpec#TIER_BLUR}：澎湃 OS2/3 硬件实时背景模糊；</li>
 *   <li>{@link LiquidGlassSpec#TIER_SHADER}：Android 13+ 通用 AGSL 圆角 SDF 折射；</li>
 *   <li>{@link LiquidGlassSpec#TIER_SOLID}：纯单色半透 + 1px 亮边。</li>
 * </ol>
 * 四条路径都只用单色，没有任何色彩渐变。
 */
final class MiStepLiquidGlass {
    private static final String MATERIAL_PROPERTY = "persist.sys.bionic_material_supported";

    private static final Map<View, Object> BINDINGS = new WeakHashMap<>();
    private static final Paint PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Matrix MATRIX = new Matrix();
    private static int tier = -1;
    private static boolean shaderFailed, logged;
    private static Object shader;
    private static BitmapShader content;
    private static Bitmap contentWallpaper;

    private MiStepLiquidGlass() {}

    static synchronized int tier() {
        if (tier < 0) {
            tier = detect();
            if (!logged) {
                logged = true;
                log("liquid glass tier="
                        + LiquidGlassSpec.tierName(tier) + " live=" + LiquidGlassSpec.liveGlass(tier)
                        + " sdk=" + Build.VERSION.SDK_INT);
            }
        }
        return tier;
    }

    /** 首帧进场前预编译 TIER_SHADER 材质，避免两拍翻门中段首次 draw 触发 AGSL 编译长帧。 */
    static synchronized void warmup() {
        if (tier() != LiquidGlassSpec.TIER_SHADER || shaderFailed || shader != null) return;
        try {
            shader = new android.graphics.RuntimeShader(SHADER);
            log("liquid glass shader warmed");
        } catch (Throwable error) {
            shaderFailed = true;
            fail("agsl warmup", error);
        }
    }


    private static int detect() {
        boolean property = "true".equals(property(MATERIAL_PROPERTY));
        boolean glass = has(View.class, "setMiGlass", float[].class)
                && has(View.class, "setMiViewMaterialType", int.class);
        boolean blur = has(View.class, "setMiBackgroundBlurMode", int.class)
                && has(View.class, "setMiViewBlurMode", int.class)
                && has(View.class, "setMiBackgroundBlurRadius", int.class);
        return LiquidGlassSpec.tier(property, glass, blur, Build.VERSION.SDK_INT);
    }

    /**
     * 把一个 View 变成玻璃面。返回 true 表示平台原生液态玻璃已经接管这层表面，
     * 绘制层只需留空（原生玻璃自带模糊、折射与内染）。
     */
    static boolean material(View view, boolean button, float smallRadiusDp, float bigRadiusDp,
            float[] params) {
        int current = tier();
        if (current == LiquidGlassSpec.TIER_NATIVE && nativeMaterial(view, smallRadiusDp, bigRadiusDp, params))
            return true;
        if (current == LiquidGlassSpec.TIER_BLUR) {
            // OS2/3 的模糊半径必须落在系统允许的小半径区间，500dp 会算出越界像素而失效。
            hardwareBlur(view, LiquidGlassSpec.blurRadiusDp(button));
        } else {
            clear(view);
        }
        return false;
    }

    private static boolean nativeMaterial(View view, float smallRadius, float bigRadius, float[] params) {
        try {
            call(view, "setMiBackgroundBlurMode", 1);
            call(view, "setMiViewBlurMode", 1);
            call(view, "setMiViewMaterialType", 1);
            try { call(view, "setPassWindowBlurEnabled", false); } catch (Throwable ignored) {}
            syncSdf(view);
            call(view, "setMiGlassBlurRadius", smallRadius, bigRadius);
            call(view, "setMiGlass", params == null ? LiquidGlassSpec.cleared() : params.clone());
            bind(view);
            return true;
        } catch (Throwable error) {
            fail("native glass", error);
            return false;
        }
    }

    private static boolean hardwareBlur(View view, float radiusDp) {
        try {
            call(view, "setMiBackgroundBlurMode", 1);
            call(view, "setMiViewBlurMode", 1);
            int radius = Math.max(1, Math.round(radiusDp * view.getResources().getDisplayMetrics().density));
            try { call(view, "setMiBackgroundBlurRadius", radius); }
            catch (NoSuchMethodException missing) { call(view, "setMiViewBlurRadius", radius); }
            return true;
        } catch (Throwable error) {
            fail("hardware blur", error);
            return false;
        }
    }

    /** 退场或换档时清掉平台材质，避免残留模糊区域。 */
    static void clear(View view) {
        if (view == null || tier < LiquidGlassSpec.TIER_BLUR) return;
        try {
            call(view, "setMiViewMaterialType", 0);
            call(view, "setMiGlass", LiquidGlassSpec.cleared());
        } catch (Throwable ignored) {}
        try {
            call(view, "setMiBackgroundBlurMode", 0);
            call(view, "setMiViewBlurMode", 0);
        } catch (Throwable ignored) {}
    }

    /** 已布局与后续每次尺寸变化都要同步 SDF 上限，否则圆角折射按 0 尺寸算。 */
    private static void bind(final View view) {
        if (BINDINGS.containsKey(view)) return;
        View.OnLayoutChangeListener listener = (v, left, top, right, bottom, oldLeft, oldTop,
                oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) syncSdf(v);
        };
        view.addOnLayoutChangeListener(listener);
        BINDINGS.put(view, listener);
    }

    private static void syncSdf(View view) {
        if (view.getWidth() <= 0 || view.getHeight() <= 0) return;
        try { call(view, "setMiGlassSdfMaxSize", view.getWidth(), view.getHeight()); }
        catch (Throwable ignored) {}
    }

    /** 第三档：窗口层标准 AOSP 背景模糊，仅在系统打开跨窗口模糊时启用。 */
    static boolean windowBlur(WindowManager wm, WindowManager.LayoutParams params, float density) {
        if (tier() != LiquidGlassSpec.TIER_SHADER || wm == null || params == null
                || Build.VERSION.SDK_INT < 31)
            return false;
        try {
            if (!wm.isCrossWindowBlurEnabled()) return false;
            params.setBlurBehindRadius(Math.max(1, Math.round(36f * density)));
            params.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
            return true;
        } catch (Throwable error) {
            fail("window blur", error);
            return false;
        }
    }

    /**
     * 控件层的玻璃面：在自己这块矩形里重采样壁纸（对齐屏幕坐标），
     * 第三档再叠 AGSL 圆角 SDF 折射。任何一档都不会露出黑底。
     */
    static boolean drawFace(Canvas canvas, RectF face, float radius, Bitmap wallpaper,
            int backdropWidth, int backdropHeight, int[] position, int tintColor, int alpha) {
        if (wallpaper == null || wallpaper.isRecycled() || backdropWidth < 1 || backdropHeight < 1
                || face.width() < 1f || face.height() < 1f) return false;
        boolean refract = tier() == LiquidGlassSpec.TIER_SHADER && !shaderFailed
                && Build.VERSION.SDK_INT >= 33;
        try {
            if (refract) return drawRefractedFace(canvas, face, radius, wallpaper, backdropWidth,
                    backdropHeight, position, tintColor, alpha);
            BitmapShader sample = wallpaperShader(wallpaper);
            // localMatrix 是 shader→canvas：缩放取 backdrop/bitmap，平移取屏幕偏移的负值。
            float scaleX = LiquidGlassSpec.shaderScale(backdropWidth, wallpaper.getWidth());
            float scaleY = LiquidGlassSpec.shaderScale(backdropHeight, wallpaper.getHeight());
            MATRIX.setScale(scaleX, scaleY);
            MATRIX.postTranslate(LiquidGlassSpec.shaderTranslation(position[0] + face.left),
                    LiquidGlassSpec.shaderTranslation(position[1] + face.top));
            sample.setLocalMatrix(MATRIX);
            PAINT.setStyle(Paint.Style.FILL);
            PAINT.setShader(sample);
            PAINT.setAlpha(alpha);
            drawGlassPaint(canvas, face, radius);
            return true;
        } catch (Throwable error) {
            shaderFailed = true;
            fail("face", error);
            return false;
        }
    }

    /**
     * 第三档：用 AGSL 在壁纸样本上跑圆角 SDF 折射与内染。
     * 采样点按边缘法线向内偏移，因此边缘真的"折"了底层，而不是叠一层渐变。
     */
    static boolean drawRefractedFace(Canvas canvas, RectF face, float radius, Bitmap wallpaper,
            int backdropWidth, int backdropHeight, int[] position, int tintColor, int alpha) {
        if (tier() != LiquidGlassSpec.TIER_SHADER || shaderFailed || wallpaper == null
                || wallpaper.isRecycled() || backdropWidth < 1 || backdropHeight < 1
                || face.width() < 1f || face.height() < 1f || Build.VERSION.SDK_INT < 33)
            return false;
        try {
            prepareRefraction(wallpaper, backdropWidth, backdropHeight, position, face, radius,
                    0f, tintColor, alpha);
            drawGlassPaint(canvas, face, radius);
            return true;
        } catch (Throwable error) {
            shaderFailed = true;
            fail("agsl", error);
            return false;
        }
    }

    /**
     * 第二档的玻璃边：只在圆角边缘带里跑 AGSL 折射，
     * 中间仍交给小米硬件实时模糊，11T/OS2 也不会退成发灰平板。
     */
    static boolean drawRefractedRim(Canvas canvas, RectF face, float radius, float band,
            Bitmap wallpaper, int backdropWidth, int backdropHeight, int[] position, int tintColor,
            int alpha) {
        if (tier() != LiquidGlassSpec.TIER_BLUR || shaderFailed || wallpaper == null
                || wallpaper.isRecycled() || backdropWidth < 1 || backdropHeight < 1
                || face.width() < 2f || face.height() < 2f || Build.VERSION.SDK_INT < 33)
            return false;
        try {
            float depth = Math.max(1f, Math.min(band, Math.min(face.width(), face.height()) * .2f));
            prepareRefraction(wallpaper, backdropWidth, backdropHeight, position, face, radius,
                    depth, tintColor, alpha);
            drawGlassPaint(canvas, face, radius);
            return true;
        } catch (Throwable error) {
            shaderFailed = true;
            fail("agsl rim", error);
            return false;
        }
    }

    private static void drawGlassPaint(Canvas canvas, RectF face, float radius) {
        int save = canvas.save();
        try {
            canvas.translate(face.left, face.top);
            canvas.drawRoundRect(0f, 0f, face.width(), face.height(), radius, radius, PAINT);
        } finally {
            canvas.restoreToCount(save);
            PAINT.setShader(null);
        }
    }

    private static BitmapShader wallpaperShader(Bitmap wallpaper) {
        if (content == null || contentWallpaper != wallpaper) {
            BitmapShader next = new BitmapShader(wallpaper, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            next.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
            content = next;
            contentWallpaper = wallpaper;
        }
        return content;
    }

    static void releaseWallpaper(Bitmap wallpaper) {
        if (wallpaper == null || contentWallpaper != wallpaper) return;
        PAINT.setShader(null);
        shader = null;
        content = null;
        contentWallpaper = null;
    }

    /** 折射着色器的公共准备：样本矩阵、尺寸/圆角/厚度/内染 uniform 与画笔。 */
    private static void prepareRefraction(Bitmap wallpaper, int backdropWidth, int backdropHeight,
            int[] position, RectF face, float radius, float rimDepth, int tintColor, int alpha) {
        if (shader == null) shader = new android.graphics.RuntimeShader(SHADER);
        BitmapShader sample = wallpaperShader(wallpaper);
        float scaleX = LiquidGlassSpec.shaderScale(backdropWidth, wallpaper.getWidth());
        float scaleY = LiquidGlassSpec.shaderScale(backdropHeight, wallpaper.getHeight());
        MATRIX.setScale(scaleX, scaleY);
        MATRIX.postTranslate(LiquidGlassSpec.shaderTranslation(position[0] + face.left),
                LiquidGlassSpec.shaderTranslation(position[1] + face.top));
        sample.setLocalMatrix(MATRIX);
        android.graphics.RuntimeShader runtime = (android.graphics.RuntimeShader) shader;
        runtime.setInputShader("content", sample);
        runtime.setFloatUniform("size", face.width(), face.height());
        float corner = Math.max(0f, Math.min(radius, Math.min(face.width(), face.height()) * .5f));
        runtime.setFloatUniform("radius", corner);
        runtime.setFloatUniform("thickness", rimDepth > 0f ? rimDepth : Math.max(6f, corner * .55f));
        runtime.setFloatUniform("rimOnly", rimDepth > 0f ? 1f : 0f);
        float[] tint = LiquidGlassSpec.tint(ControlCenterPalette.tintSlot(tintColor));
        runtime.setFloatUniform("tint", tint[0], tint[1], tint[2]);
        // BLUR 只画 rim，保留旧 .42；SHADER 整面一次出完，低权重雾化交给 AGSL。
        float haze = rimDepth > 0f ? .42f : LiquidGlassSpec.SHADER_HAZE;
        runtime.setFloatUniform("tintWeight", tint[3] * haze);
        PAINT.setStyle(Paint.Style.FILL);
        PAINT.setShader(runtime);
        PAINT.setAlpha(alpha);
    }

    private static final String SHADER = """
            uniform shader content;
            uniform float2 size;
            uniform float radius;
            uniform float thickness;
            uniform float rimOnly;
            uniform float3 tint;
            uniform float tintWeight;

            float sdf(float2 p) {
                float2 q = abs(p - size * 0.5) - (size * 0.5 - radius);
                return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - radius;
            }

            half4 main(float2 p) {
                float s = sdf(p);
                float probe = 0.75;
                float dx = sdf(p + float2(probe, 0.0)) - s;
                float dy = sdf(p + float2(0.0, probe)) - s;
                float2 normal = normalize(float2(dx, dy) + float2(1e-5));
                float depth = max(0.0, -s);
                float fade = 1.0 - smoothstep(0.0, thickness, depth);
                float2 sample = p - normal * fade * fade * thickness * 0.55;
                half4 base = content.eval(sample);

                // TIER_BLUR: preserve the original rim-only output exactly.
                if (rimOnly > 0.5) {
                    float3 rim = mix(float3(base.rgb), tint, tintWeight);
                    float coverage = 0.72 * fade;
                    return half4(rim * coverage, coverage);
                }

                // TIER_SHADER: one eval, no extra pass/bitmap; chromatic wash + pure-white Fresnel.
                float3 rgb = float3(base.rgb);
                float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
                rgb = mix(float3(luma), rgb, 1.20);
                rgb = clamp((rgb - 0.5) * 1.08 + 0.5, 0.0, 1.0);
                rgb = mix(rgb, tint, tintWeight);

                float edge = fade * fade;
                float hairline = 1.0 - smoothstep(0.0, 1.25, depth);
                float topness = max(0.0, -normal.y);
                float crown = 1.0 - smoothstep(0.0,
                        clamp(thickness * 0.9, 7.0, 24.0), p.y);
                float3 white = float3(1.0);
                rgb += white * (edge * 0.07 + edge * topness * 0.12
                        + crown * 0.025 + hairline * 0.32);
                rgb *= 1.0 - 0.04 * smoothstep(0.55 * size.y, size.y, p.y) * edge;
                return half4(clamp(rgb, 0.0, 1.0), 1.0);
            }
            """;

    private static boolean has(Class<?> type, String name, Class<?>... args) {
        try { type.getMethod(name, args); return true; }
        catch (NoSuchMethodException missing) { return false; }
    }

    private static String property(String key) {
        try {
            Class<?> properties = Class.forName("android.os.SystemProperties");
            Object value = properties.getMethod("get", String.class, String.class)
                    .invoke(null, key, "");
            return value == null ? "" : value.toString();
        } catch (Throwable unavailable) {
            return "";
        }
    }

    /** 反射调用小米框架方法；参数按目标声明类型自动转换（int/float/boolean/数组）。 */
    private static Object call(Object target, String name, Object... args) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (!method.getName().equals(name) || method.getParameterCount() != args.length) continue;
                Object[] converted = convert(method.getParameterTypes(), args);
                if (converted == null) continue;
                method.setAccessible(true);
                return method.invoke(target, converted);
            }
        }
        throw new NoSuchMethodException(name);
    }

    private static Object[] convert(Class<?>[] types, Object[] args) {
        Object[] out = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            Object value = args[i];
            Class<?> type = types[i];
            if (value == null) return null;
            if (type.isInstance(value) || type == boolean.class && value instanceof Boolean) {
                out[i] = value;
                continue;
            }
            if (!(value instanceof Number number)) return null;
            if (type == int.class || type == Integer.class) out[i] = number.intValue();
            else if (type == float.class || type == Float.class) out[i] = number.floatValue();
            else if (type == long.class || type == Long.class) out[i] = number.longValue();
            else if (type == double.class || type == Double.class) out[i] = number.doubleValue();
            else if (type == boolean.class || type == Boolean.class) out[i] = number.intValue() != 0;
            else return null;
        }
        return out;
    }

    private static int failures = 3;

    private static synchronized void fail(String what, Throwable error) {
        if (failures <= 0) return;
        failures--;
        log("liquid glass " + what + " unavailable: " + error);
    }

    private static void log(String message) {
        try {
            de.robv.android.xposed.XposedBridge.log("[Mi Step] " + message);
        } catch (LinkageError notHooked) {
            android.util.Log.d("MiStepGlass", message);
        }
    }
}
