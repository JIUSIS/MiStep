package com.jiusis.mistep;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.view.ViewOutlineProvider;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;

/**
 * 控制中心唯一材质：单色透光玻璃。表面要么交给平台液态玻璃（原生 setMiGlass / 硬件实时模糊），
 * 要么由 {@link MiStepLiquidGlass} 的 AGSL 折射面绘制，最差退成单色半透。
 */
final class MiStepControlSurface extends Drawable {
    enum Tone { NEUTRAL, INACTIVE, CODE, ACTIVE, MENU }

    static final class Backdrop {
        private Bitmap wallpaper;
        private int width, height;

        void set(Bitmap bitmap, int width, int height) {
            this.wallpaper = bitmap;
            this.width = width;
            this.height = height;
        }
    }

    private final Context context;
    private final View owner;
    private final Backdrop backdrop;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF face = new RectF();
    private final RectF edge = new RectF();
    private final int[] position = new int[2];
    private Tone tone = Tone.NEUTRAL;
    private int accentColor = ControlCenterPalette.BLUE;
    private float radius, inset = 0f;
    private float radiusPx = -1f;
    private boolean glassButton, flat;
    private int alpha = 255;
    private boolean dark, platform, attached, appliedDark, appliedFlat, appliedGlassButton;
    private float appliedWidth = -1f, appliedHeight = -1f;
    private final RectF appliedOutline = new RectF();
    private float appliedRadius = -1f;
    private Tone appliedTone;
    private int appliedAccent;

    MiStepControlSurface(View owner, Backdrop backdrop) {
        this.context = owner.getContext();
        this.owner = owner;
        this.backdrop = backdrop;
        owner.setForceDarkAllowed(false);
    }

    static MiStepControlSurface panel(View owner, Backdrop backdrop) {
        MiStepControlSurface glass = new MiStepControlSurface(owner, backdrop);
        glass.setTone(Tone.MENU);
        glass.setRadiusPx(HyperOsStyle.dp(owner.getContext(), 24));
        return glass;
    }

    static Drawable key(Context context, float radius, Tone tone) {
        boolean dark = ControlCenterPalette.darkBackground(context);
        return ripple(context, radius, rounded(context, radius, fill(tone, dark, ControlCenterPalette.BLUE)));
    }

    static Drawable selectableKey(Context context, float radius, boolean quiet) {
        boolean dark = ControlCenterPalette.darkBackground(context);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_selected},
                rounded(context, radius, fill(Tone.ACTIVE, dark, ControlCenterPalette.BLUE)));
        states.addState(new int[0],
                rounded(context, radius, quiet ? 0 : fill(Tone.INACTIVE, dark, ControlCenterPalette.BLUE)));
        return ripple(context, radius, states);
    }

    private static Drawable ripple(Context context, float radius, Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(0x225d8fe3),
                content, rounded(context, radius, 0xffffffff));
    }

    private static GradientDrawable rounded(Context context, float radius, int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(HyperOsStyle.dp(context, radius));
        shape.setColor(color);
        return shape;
    }

    void setTone(Tone value) {
        if (tone == value) return;
        tone = value;
        updateFace();
        invalidateSelf();
    }

    /** 开启态彩玻的单色内染。 */
    void setAccent(int color) {
        if (accentColor == color) return;
        accentColor = color;
        updateFace();
        invalidateSelf();
    }

    /** 圆角半径（px）。容器方岛 22dp、胶囊 19dp、岛内按键 16dp。 */
    void setRadiusPx(float value) {
        if (radiusPx == value) return;
        radiusPx = value;
        updateFace();
        invalidateSelf();
    }

    /** 平台材质按容器或小按钮选模糊半径。 */
    void setGlassButton(boolean button) {
        if (glassButton == button) return;
        glassButton = button;
        updateFace();
        invalidateSelf();
    }

    /**
     * 轻量纯平玻璃：小按键不再单独挂一层 setMiGlass，
     * 避免父容器 + 子按键两层不透明材质叠成灰白塑料。
     */
    void setFlat(boolean value) {
        if (flat == value) return;
        flat = value;
        if (flat && owner != null) MiStepLiquidGlass.clear(owner);
        updateFace();
        invalidateSelf();
    }

    /** The painted capsule for foregrounds that must line up with this glass. */
    void visibleFace(RectF out) { out.set(face); }
    /** 玻璃面相对控件矩形的内缩；命中判定必须用它。 */
    float visibleInset() { return inset; }
    float visibleRadius() { return radius; }

    @Override protected void onBoundsChange(Rect bounds) { updateFace(); }

    /** 首帧进场后立刻补挂平台材质：原生玻璃要先有真实尺寸才能算 SDF。 */
    void attach() {
        if (attached) return;
        attached = true;
        updateFace();
    }

    private void updateFace() {
        Rect bounds = getBounds();
        face.set(bounds);
        if (face.isEmpty()) return;
        float density = context.getResources().getDisplayMetrics().density;
        float side = Math.min(face.width(), face.height());
        inset = Math.min(density * .3f, side * .12f);
        face.inset(inset, inset);
        radius = radiusPx > 0f ? radiusPx : Math.min(density * 22f, side * .5f);
        dark = ControlCenterPalette.darkBackground(context);
        boolean sizeChanged = face.width() != appliedWidth || face.height() != appliedHeight;
        boolean lookChanged = tone != appliedTone || accentColor != appliedAccent || dark != appliedDark
                || flat != appliedFlat || glassButton != appliedGlassButton;
        if (sizeChanged || lookChanged) {
            appliedWidth = face.width();
            appliedHeight = face.height();
            appliedTone = tone;
            appliedAccent = accentColor;
            appliedDark = dark;
            appliedFlat = flat;
            appliedGlassButton = glassButton;
            platform = !flat && MiStepLiquidGlass.material(owner, glassButton,
                    LiquidGlassSpec.NATIVE_CONTAINER_SMALL_DP, LiquidGlassSpec.NATIVE_CONTAINER_BIG_DP,
                    params());
        }
        if (!face.equals(appliedOutline) || radius != appliedRadius) {
            appliedOutline.set(face);
            appliedRadius = radius;
            applyOutline(owner);
            edge.set(face);
            edge.inset(.5f, .5f);
        }
    }

    /**
     * 精确圆角轮廓：平台模糊/液态玻璃的区域按它裁切，
     * 否则 19dp 圆角之外会露出直角灰色模糊方框。
     */
    private void applyOutline(View view) {
        final float r = radius;
        final float left = face.left, top = face.top, right = face.right, bottom = face.bottom;
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View ignored, Outline outline) {
                outline.setRoundRect(Math.round(left), Math.round(top), Math.round(right),
                        Math.round(bottom), r);
            }
        });
        view.setClipToOutline(true);
    }

    /** 原生玻璃的 42 维参数：三档色阶对应官方亮卡 / 暗卡 / 高透浮卡。 */
    private float[] params() {
        return switch (tone) {
            case ACTIVE -> LiquidGlassSpec.tinted(LiquidGlassSpec.clear(dark),
                    ControlCenterPalette.tintSlot(accentColor));
            // 三码与浮卡：高透清玻 + 白内染，绝不给底面染彩色。
            case CODE -> LiquidGlassSpec.clearWhite(dark);
            case MENU -> LiquidGlassSpec.menuCard(dark);
            default -> LiquidGlassSpec.clearWhite(dark);
        };
    }

    @Override public void draw(Canvas canvas) {
        if (face.isEmpty() || alpha == 0) return;
        if (dark != ControlCenterPalette.darkBackground(context)) updateFace();
        int tier = flat ? LiquidGlassSpec.TIER_SOLID : MiStepLiquidGlass.tier();
        boolean nativeGlass = tier == LiquidGlassSpec.TIER_NATIVE && platform;
        int color = nativeGlass ? nativeWash(tone, dark) : fill(tone, dark, accentColor);
        if (color == 0) return;
        int tintColor = tone == Tone.ACTIVE ? accentColor : ControlCenterPalette.glassTint(dark);
        boolean sampled = false;
        if (tier == LiquidGlassSpec.TIER_BLUR && backdrop != null && owner != null) {
            // 二档：中间交给硬件实时模糊，只在边缘带叠折射与菲涅尔亮边。
            float density = context.getResources().getDisplayMetrics().density;
            sampled = MiStepLiquidGlass.drawRefractedRim(canvas, face, radius,
                    LiquidGlassSpec.REFRACT_BAND_DP * density, backdrop.wallpaper, backdrop.width,
                    backdrop.height, position(owner), tintColor, alpha);
        } else if (tier == LiquidGlassSpec.TIER_SHADER && backdrop != null && owner != null) {
            // 三档：通用 AGSL 折射面，仍按屏幕坐标重采样壁纸，绝不露黑底。
            sampled = MiStepLiquidGlass.drawFace(canvas, face, radius, backdrop.wallpaper,
                    backdrop.width, backdrop.height, position(owner), tintColor, alpha);
        }
        boolean shaderFace = tier == LiquidGlassSpec.TIER_SHADER && sampled;
        int wash = shaderFace ? shaderWash(tone, dark, accentColor) : color;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(wash);
        paint.setAlpha(Math.round((wash >>> 24) * alpha / 255f));
        canvas.drawRoundRect(face, radius, radius, paint);
        if (!sampled && !nativeGlass && !glassButton) drawRim(canvas);
    }

    /** AGSL 已一次输出雾化/提纯/菲涅尔：只留低权重 wash，避免 66–85% 乳白把通透感糊死。 */
    private static int shaderWash(Tone tone, boolean darkBackground, int accent) {
        return switch (tone) {
            case ACTIVE -> (darkBackground ? 0x52 : 0x2e) << 24 | (accent & 0xffffff);
            case CODE -> darkBackground ? 0x33637183 : 0x2effffff;
            case MENU -> darkBackground ? 0xa621252d : 0x3df5f8fc;
            case INACTIVE -> darkBackground ? 0x2ebbc6d5 : 0x1fffffff;
            case NEUTRAL -> darkBackground ? 0x8c222630 : 0x24f5f8fc;
        };
    }

    private int[] position(View view) {
        view.getLocationOnScreen(position);
        return position;
    }

    /** Native blur can sample black in floating windows. Keep a translucent floor for day ink. */
    private static int nativeWash(Tone tone, boolean dark) {
        if (dark) return 0;
        return switch (tone) {
            case MENU -> 0xc9f5f8fc;
            case CODE -> 0xa4f5f8fc;
            case NEUTRAL, INACTIVE -> 0x96f5f8fc;
            case ACTIVE -> 0;
        };
    }

    /** Flat keys layer over the glass containers, so they use a lighter wash. */
    private static int fill(Tone tone, boolean darkBackground, int accent) {
        return switch (tone) {
            case ACTIVE -> 0x82 << 24 | (accent & 0xffffff);
            case CODE -> darkBackground ? 0x41637183 : 0xbaffffff;
            case MENU -> darkBackground ? 0xe521252d : 0xd9f5f8fc;
            case INACTIVE -> darkBackground ? 0x34bbc6d5 : 0x58ffffff;
            case NEUTRAL -> darkBackground ? 0xb0222630 : 0xa8f5f8fc;
        };
    }

    /** Subtle outer outline for glass containers on the fallback path. */
    private void drawRim(Canvas canvas) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        paint.setShader(null);
        paint.setColor(dark ? 0x33f2f7ff : 0x59ffffff);
        paint.setAlpha(Math.round((dark ? 0x33 : 0x59) * alpha / 255f));
        canvas.drawRoundRect(edge, Math.max(0f, radius - .5f), Math.max(0f, radius - .5f), paint);
    }

    @Override public void getOutline(Outline outline) {
        if (!face.isEmpty()) {
            outline.setRoundRect((int) Math.floor(face.left), (int) Math.floor(face.top),
                    (int) Math.ceil(face.right), (int) Math.ceil(face.bottom), radius);
        }
    }

    @Override public void setAlpha(int value) { alpha = value; invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
