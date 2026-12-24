"""Run production glass bindings with host-side Android fakes."""
import os
from pathlib import Path
import subprocess
import sys

src = Path(__file__).resolve().parents[2] / "module/src/main/java/com/jiusis/mistep"
out = Path(sys.argv[1])


def member(name, signature):
    text = (src / name).read_text(encoding="utf-8-sig")
    start = text.index(signature)
    end = text.index("{", start) + 1
    depth = 1
    while depth:
        depth += (text[end] == "{") - (text[end] == "}")
        end += 1
    return text[start:end]


glass = "\n".join(member("MiStepLiquidGlass.java", signature) for signature in (
    "static boolean windowBlur(", "private static BitmapShader wallpaperShader(",
    "static void releaseWallpaper(", "private static void prepareRefraction(",
    "private static Object call(", "private static Object[] convert(",
)).replace("android.graphics.RuntimeShader", "RuntimeShader")
surface = "\n".join(member("MiStepControlSurface.java", signature) for signature in (
    "private void updateFace(", "private float[] params(", "private static int fill(",
    "private static int nativeWash(",
))
palette = "\n".join(member("ControlCenterPalette.java", signature) for signature in (
    "static boolean darkBackground(", "static int menuInk(",
)).replace("android.content.Context", "Context")
java = r"""package com.jiusis.mistep;
import java.lang.reflect.Method;

class Context {
    boolean night;
    float density = 1;
    Context getResources() { return this; }
    Context getDisplayMetrics() { return this; }
}
class HyperOsStyle { static boolean dark(Context c) { return c.night; } }
class Build { static class VERSION { static int SDK_INT = 34; } }
class WindowManager {
    boolean enabled;
    boolean isCrossWindowBlurEnabled() { return enabled; }
    static class LayoutParams {
        static final int FLAG_BLUR_BEHIND = 4;
        int flags, radius;
        void setBlurBehindRadius(int next) { radius = next; }
    }
}
class Shader { enum TileMode { CLAMP } }
class Bitmap {
    int getWidth() { return 1080; }
    int getHeight() { return 2460; }
}
class BitmapShader extends Shader {
    static final int FILTER_MODE_LINEAR = 2;
    final Bitmap bitmap;
    BitmapShader(Bitmap bitmap, TileMode mode1, TileMode mode2) { this.bitmap = bitmap; }
    void setFilterMode(int mode) {}
    void setLocalMatrix(Matrix matrix) {}
}
class RuntimeShader extends Shader {
    Shader input;
    float thickness, rimOnly;
    RuntimeShader(String program) {}
    void setInputShader(String name, Shader sample) { input = sample; }
    void setFloatUniform(String name, float... values) {
        if ("thickness".equals(name)) thickness = values[0];
        if ("rimOnly".equals(name)) rimOnly = values[0];
    }
}
class Matrix {
    void setScale(float x, float y) {}
    void postTranslate(float x, float y) {}
}
class Paint {
    enum Style { FILL }
    void setStyle(Style style) {}
    void setShader(Shader value) {}
    void setAlpha(int alpha) {}
}
class RectF {
    float left, top, right = 120, bottom = 60;
    float width() { return right - left; }
    float height() { return bottom - top; }
    void set(RectF rect) {left=rect.left;top=rect.top;right=rect.right;bottom=rect.bottom;}
    void inset(float x, float y) {left+=x;top+=y;right-=x;bottom-=y;}
    boolean isEmpty() { return width() <= 0 || height() <= 0; }
    @Override public boolean equals(Object other) {
        return other instanceof RectF r && left == r.left && top == r.top
                && right == r.right && bottom == r.bottom;
    }
}
class Rect extends RectF {}
class View {}
class ControlCenterPalette {
    static int tintSlot(int color) { return LiquidGlassSpec.TINT_WHITE; }
    __PALETTE__
}

class MiStepLiquidGlass {
    static final Paint PAINT = new Paint();
    static final Matrix MATRIX = new Matrix();
    static final String SHADER = "";
    static int tier = LiquidGlassSpec.TIER_SHADER;
    static BitmapShader content;
    static Bitmap contentWallpaper;
    static Object shader;
    static int calls;
    static float[] applied;
    static boolean material(View owner, boolean button, float small, float big, float[] params) {
        calls++;
        applied = params;
        return true;
    }
    static int tier() { return tier; }
    static void fail(String what, Throwable error) { throw new AssertionError(what, error); }
    __GLASS__
    static RuntimeShader prepare(Bitmap bitmap) {
        return prepare(bitmap, 0f);
    }
    static RuntimeShader prepare(Bitmap bitmap, float rimDepth) {
        prepareRefraction(bitmap, 1200, 2608, new int[2], new RectF(), 12f, rimDepth, 0xffffffff, 255);
        return (RuntimeShader) shader;
    }
    static void disablePass(VendorView view) throws Exception { call(view, "setPassWindowBlurEnabled", false); }
}
class VendorView extends View {
    boolean pass = true;
    public void setPassWindowBlurEnabled(boolean enable) { pass = enable; }
}
class Surface {
    enum Tone { NEUTRAL, ACTIVE, CODE, MENU, INACTIVE }
    Context context = new Context();
    RectF face = new RectF(), edge = new RectF(), appliedOutline = new RectF();
    Rect bounds = new Rect();
    View owner = new View();
    float inset, radius, radiusPx, appliedRadius = -1, appliedWidth = -1, appliedHeight = -1;
    Tone tone = Tone.NEUTRAL, appliedTone;
    int accentColor, appliedAccent, outlines;
    boolean dark, platform, flat, glassButton, appliedDark, appliedFlat, appliedGlassButton;
    Rect getBounds() { return bounds; }
    void applyOutline(View view) { outlines++; }
    __SURFACE__
    void drawFace() { updateFace(); }
    int fillColor() { return fill(tone, dark, accentColor); }
    int nativeColor() { return nativeWash(tone, dark); }
}

public class GlassLifecycleRegression {
    private static int checks;
    private static void check(boolean condition, String label) {
        checks++;
        if (!condition) throw new AssertionError(label);
    }
    public static void main(String[] args) throws Exception {
        WindowManager wm = new WindowManager();
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams();
        Build.VERSION.SDK_INT = 33;
        MiStepLiquidGlass.tier = LiquidGlassSpec.tier(false, false, false, Build.VERSION.SDK_INT);
        check(MiStepLiquidGlass.tier == LiquidGlassSpec.TIER_SHADER
                && !MiStepLiquidGlass.windowBlur(wm, lp, 2.75f) && lp.flags == 0,
                "MIUI 14 keeps the shader usable with cross-window blur disabled");
        wm.enabled = true;
        check(MiStepLiquidGlass.windowBlur(wm, lp, 2.75f) && lp.flags == 4 && lp.radius == 99,
                "MIUI 14 only enables window blur when WindowManager supports it");
        MiStepLiquidGlass.tier = LiquidGlassSpec.tier(false, false, true, Build.VERSION.SDK_INT);
        check(MiStepLiquidGlass.tier == LiquidGlassSpec.TIER_BLUR
                && !MiStepLiquidGlass.windowBlur(wm, new WindowManager.LayoutParams(), 3f),
                "OS1 A13 uses the vendor View blur tier");
        MiStepLiquidGlass.tier = LiquidGlassSpec.TIER_SHADER;
        check(MiStepLiquidGlass.prepare(new Bitmap()) != null, "MIUI 14 creates RuntimeShader at API 33");
        Build.VERSION.SDK_INT = 34;
        MiStepLiquidGlass.tier = LiquidGlassSpec.TIER_NATIVE;
        check(!MiStepLiquidGlass.windowBlur(wm, new WindowManager.LayoutParams(), 3f),
                "native tier does not enable AOSP window blur");

        Bitmap old = new Bitmap(), next = new Bitmap();
        RuntimeShader runtime = MiStepLiquidGlass.prepare(old);
        Shader first = runtime.input;
        check(((BitmapShader) first).bitmap == old, "first wallpaper shader");
        check(runtime.rimOnly == 0f && runtime.thickness > 0f, "AOSP keeps a full-face wallpaper sample");
        check(MiStepLiquidGlass.prepare(old, 5f) == runtime && runtime.rimOnly == 1f
                && runtime.thickness == 5f, "hardware blur switches to a soft rim on the same shader");
        check(MiStepLiquidGlass.prepare(old).input == first, "same bitmap reuses input");
        check(runtime.rimOnly == 0f, "full-face drawing resets the rim uniform");
        check(MiStepLiquidGlass.prepare(next) == runtime && runtime.input != first
                && ((BitmapShader) runtime.input).bitmap == next, "AGSL rebinds on bitmap identity change");
        MiStepLiquidGlass.releaseWallpaper(old);
        check(MiStepLiquidGlass.shader == runtime, "releasing old bitmap keeps the current shader");
        MiStepLiquidGlass.releaseWallpaper(next);
        check(MiStepLiquidGlass.shader == null && MiStepLiquidGlass.content == null
                && MiStepLiquidGlass.contentWallpaper == null, "recycling the active bitmap clears all bindings");
        check(MiStepLiquidGlass.prepare(old) != runtime, "next draw constructs a clean RuntimeShader");
        VendorView view = new VendorView();
        MiStepLiquidGlass.disablePass(view);
        check(!view.pass, "false reaches the OEM primitive boolean method");

        Surface surface = new Surface();
        surface.drawFace();
        check(MiStepLiquidGlass.calls == 1 && MiStepLiquidGlass.applied[LiquidGlassSpec.INNER_WEIGHT] == .50f,
                "light native material");
        check((surface.nativeColor() >>> 24) == 0x96,
                "native day glass stays legible while allowing live blur through");
        surface.context.night = true;
        surface.drawFace();
        check(MiStepLiquidGlass.calls == 2 && MiStepLiquidGlass.applied[LiquidGlassSpec.INNER_WEIGHT] == .22f,
                "night change reapplies native material with unchanged size and tone");
        check(surface.nativeColor() == 0, "native night glass has no white overpaint");
        surface.drawFace();
        check(MiStepLiquidGlass.calls == 2, "steady mode does not repeat native calls");
        surface.context.night = false;
        surface.drawFace();
        check(MiStepLiquidGlass.calls == 3 && !surface.dark, "switch back to light theme");
        ControlCenterInk.setLight(true);
        surface.drawFace();
        check(MiStepLiquidGlass.calls == 3 && !surface.dark,
                "the dark wallpaper changes wallpaper ink while leaving the day material intact");
        surface.tone = Surface.Tone.MENU;
        surface.drawFace();
        check(surface.fillColor() == 0xd9f5f8fc
                && ControlCenterPalette.menuInk(surface.dark, false, 0xff17181b) == 0xff17181b,
                "a day panel on dark wallpaper has a light fill and dark text");
        check((surface.nativeColor() >>> 24) == 0xc9, "native day panels retain contrast on black blur");
        surface.context.night = true;
        surface.drawFace();
        check(surface.fillColor() == 0xe521252d
                && ControlCenterPalette.menuInk(surface.dark, false, 0xff17181b) == 0xffffffff
                && ControlCenterPalette.menuInk(surface.dark, true, 0xff777b82) == 0xffd8e0ec,
                "a night panel has a dark fill and light labels");
        surface.radiusPx = 10;
        surface.drawFace();
        check(surface.outlines == 2, "a radius-only change updates the outline");
        System.out.println("Production glass bindings and lifecycle checks=" + checks + " passed");
    }
}
""".replace("__GLASS__", glass).replace("__SURFACE__", surface).replace("__PALETTE__", palette)

path = out / "GlassLifecycleRegression.java"
out.mkdir(parents=True, exist_ok=True)
path.write_text(java, encoding="utf-8")
jdk = Path(os.environ["MISTEP_JAVA_BIN"])
subprocess.run([str(jdk / "javac.exe"), "-encoding", "UTF-8", "--release", "17", "-d", str(out),
                str(src / "LiquidGlassSpec.java"), str(src / "ControlCenterInk.java"), str(path)], check=True)
subprocess.run([str(jdk / "java.exe"), "-cp", str(out),
                "com.jiusis.mistep.GlassLifecycleRegression"], check=True)
