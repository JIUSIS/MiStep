package com.jiusis.mistep;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.Display;
import android.view.View;
import android.view.WindowManager;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

final class MiStepShadeBlur {
    private static final int TYPE_STATUS_BAR_SUB_PANEL = 2017;

    private record Backdrop(Drawable original, WeakReference<ColorDrawable> tint) {}

    static void install(ClassLoader loader, BooleanSupplier workspaceActive) {
        if (Build.VERSION.SDK_INT != 34) return;
        XC_MethodHook.Unhook selector = null;
        try {
            Class<?> shade = XposedHelpers.findClassIfExists(
                    "com.android.systemui.shade.NotificationShadeWindowView", loader);
            Class<?> compat = XposedHelpers.findClass("com.miui.systemui.util.MiBlurCompat", loader);
            Class<?> extension = XposedHelpers.findClass(
                    "com.android.systemui.statusbar.policy.BlurUtilsExt", loader);
            Method apply = extension.getDeclaredMethod("applyBlur", View.class, float.class, boolean.class);
            // 避免 ART 内联判断后跳过仅针对面板本次绘制的分支选择。
            if (Boolean.FALSE.equals(XposedHelpers.callStaticMethod(
                    XposedBridge.class, "deoptimizeMethod", apply))) return;
            ThreadLocal<Context> windowBlur = new ThreadLocal<>();
            selector = XposedHelpers.findAndHookMethod(compat, "getBackgroundBlurOpened", Context.class,
                    new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam p) {
                            Context context = windowBlur.get();
                            if (context != null && context == p.args[0]) p.setResult(false);
                        }
                    });
            XposedBridge.hookMethod(apply, new XC_MethodHook() {
                private final String previousKey = "mistep.shadeBlur.previous";
                private final String scopedKey = "mistep.shadeBlur.scoped";
                // 两扇面板互切时可以同时有背景动画，各自保存和恢复背景。
                private final WeakHashMap<View, Backdrop> backdrops = new WeakHashMap<>();

                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (!(p.args[0] instanceof View view)) return;
                    boolean isShade = shade != null && shade.isInstance(view);
                    // 插件接口由控制器实现。真正绘制的是挂到 control_center 窗口的 asView()。
                    boolean isControlCenter = view.getLayoutParams() instanceof WindowManager.LayoutParams attrs
                            && attrs.type == TYPE_STATUS_BAR_SUB_PANEL
                            && "control_center".contentEquals(attrs.getTitle());
                    if (!isShade && !isControlCenter) return;
                    Display display = view.getDisplay();
                    if (!workspaceActive.getAsBoolean() || !view.isAttachedToWindow()
                            || display == null || display.getDisplayId() != Display.DEFAULT_DISPLAY) {
                        restore(view, p.thisObject);
                        return;
                    }
                    float ratio = (Float) p.args[1];
                    if (!Float.isFinite(ratio)) return;
                    try {
                        if (ratio <= 0f) {
                            restore(view, p.thisObject);
                            // 收至零时原分支仍会重新打开 pass-window 取样。
                            p.setResult(null);
                            return;
                        }
                        Context context = (Context) XposedHelpers.getObjectField(p.thisObject, "context");
                        if (!backdrops.containsKey(view)) {
                            // 旧版 pass-window 会再次缩放整屏取样，关闭后复用系统跨窗口模糊与色值。
                            XposedHelpers.callStaticMethod(compat, "setPassWindowBlurEnabledCompat", view, false);
                            XposedHelpers.callStaticMethod(compat, "setMiBackgroundBlurModeCompat", 0, view);
                            XposedHelpers.callStaticMethod(compat, "setMiViewBlurModeCompat", 0, view);
                            ColorDrawable tint = new ColorDrawable(0);
                            Backdrop backdrop = new Backdrop(view.getBackground(), new WeakReference<>(tint));
                            backdrops.put(view, backdrop);
                            view.setBackground(tint);
                            XposedBridge.log("MiStepProbe: SDK 34 workspace "
                                    + (isShade ? "shade" : "control center") + " using native window blur");
                        }
                        p.setObjectExtra(previousKey, windowBlur.get());
                        p.setObjectExtra(scopedKey, Boolean.TRUE);
                        windowBlur.set(context);
                    } catch (Throwable unavailable) {
                        restore(view, p.thisObject);
                        XposedBridge.log("MiStepProbe: workspace shade blur skipped: " + unavailable);
                    }
                }

                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!Boolean.TRUE.equals(p.getObjectExtra(scopedKey))) return;
                    Context previous = (Context) p.getObjectExtra(previousKey);
                    if (previous != null) windowBlur.set(previous);
                    else windowBlur.remove();
                    if (p.hasThrowable()) restore((View) p.args[0], p.thisObject);
                }

                private void restore(View view, Object extension) {
                    Backdrop backdrop = backdrops.remove(view);
                    if (backdrop == null) return;
                    try {
                        Object blur = XposedHelpers.getObjectField(extension, "blurUtils");
                        Object root = XposedHelpers.callMethod(view, "getViewRootImpl");
                        if (root != null) XposedHelpers.callMethod(blur, "applyBlur", root, 0, false);
                    } catch (Throwable unavailable) {
                        XposedBridge.log("MiStepProbe: workspace window blur reset skipped: " + unavailable);
                    }
                    if (view.getBackground() == backdrop.tint().get()) {
                        view.setBackground(backdrop.original());
                    }
                }
            });
            XposedBridge.log("MiStepProbe: SDK 34 workspace shade blur installed");
        } catch (Throwable unavailable) {
            if (selector != null) selector.unhook();
            XposedBridge.log("MiStepProbe: workspace shade blur unavailable: " + unavailable);
        }
    }
}
