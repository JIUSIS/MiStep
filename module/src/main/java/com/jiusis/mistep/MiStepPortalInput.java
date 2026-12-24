package com.jiusis.mistep;

import android.content.Context;
import android.os.IBinder;
import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 把传送门提拖绑定到真实应用的输入通道。
 * 先用手势按下时记录的窗口；被副任务（mode 6）遮挡或已失效时回退 display.mCurrentFocus，
 * 原调用失败再按父窗口/焦点窗口重试一次。没有任何前置广播拦截。
 */
final class MiStepPortalInput {
    static final String TITLE = "MiStepPortalSource";
    private static final String ORIGINAL = "mistep_portal_drag_window";
    private static final String TRACK = "mistep_portal_drag_track";
    static final long MAX_TOUCH_AGE = 60_000L;
    private static final ThreadLocal<Start> START = new ThreadLocal<>();
    private static Object observedDisplay;
    private static Object listener;
    private static volatile Touch touch;
    private static boolean viewRootInstalled;

    record Pointer(long down, int device, int id) {
        static Pointer from(MotionEvent e) {
            return new Pointer(e.getDownTime(), e.getDeviceId(), e.getPointerId(0));
        }

        String label() { return down + ":" + device + ":" + id; }

        boolean fresh() {
            long age = android.os.SystemClock.uptimeMillis() - down;
            return age >= 0 && age < MAX_TOUCH_AGE;
        }
    }

    private record Touch(Object display, Object window, Object input, Pointer pointer) {}
    private record Start(Object root, MotionEvent event) {}
    private record Track(Object wm, Object display, Object portal, String pkg, Object first,
            boolean channel, String source, Class<?> inputType) {}

    private MiStepPortalInput() {}

    /** 记录最近一次落在主任务全屏窗口上的按下，供提拖复用其输入通道。 */
    static void installServer(ClassLoader loader, Supplier<Object> display, BooleanSupplier active) {
        try {
            Class<?> manager = XposedHelpers.findClass("com.android.server.input.InputManagerService", loader);
            boolean hooked = false;
            for (Method method : manager.getDeclaredMethods()) {
                Class<?>[] types = method.getParameterTypes();
                if (!method.getName().equals("startDragAndDrop") || method.getReturnType() != boolean.class
                        || types.length != 2 || types[0] != types[1]
                        || (types[0] != IBinder.class && !types[0].getName().equals("android.view.InputChannel")))
                    continue;
                final boolean channel = types[0] != IBinder.class;
                final Class<?> inputType = types[0];
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam call) {
                        transfer(call, channel, inputType, display, active);
                    }

                    @Override protected void afterHookedMethod(MethodHookParam call) {
                        settle(call, active);
                    }
                });
                hooked = true;
            }
            if (!hooked) throw new IllegalStateException("Native drag input method missing");
        } catch (Throwable unavailable) {
            XposedBridge.log("MiStep: portal drag input unavailable: " + unavailable);
        }
    }

    /** 把提拖窗口的输入 token 换成本次手势或焦点应用的通道。 */
    private static void transfer(XC_MethodHook.MethodHookParam call, boolean channel, Class<?> inputType,
            Supplier<Object> display, BooleanSupplier active) {
        Object dc = display.get();
        if (dc == null || !active.getAsBoolean() || call.args[0] == null) return;
        try {
            Object wm = XposedHelpers.getObjectField(dc, "mWmService");
            synchronized (XposedHelpers.getObjectField(wm, "mGlobalLock")) {
                Object token = channel ? XposedHelpers.callMethod(call.args[0], "getToken") : call.args[0];
                Object portal = windowForInput(wm, token);
                if (portal == null || !MiStepWindowIdentity.ownsOverlay(portal, dc, TITLE)) return;
                String pkg = sourcePackage(portal);
                Object[] picked = bind(wm, dc, portal, pkg);
                Object input = picked == null ? null : inputFor(picked[0], channel);
                if (input == null || !inputType.isInstance(input)) {
                    Log.i("MiStepDrag", "lift input rejected " + (picked == null ? "no_window" : "no_input"));
                    call.setResult(false);
                    return;
                }
                XposedHelpers.setAdditionalInstanceField(portal, ORIGINAL, picked[0]);
                call.args[0] = input;
                call.setObjectExtra(TRACK, new Track(wm, dc, portal, pkg, picked[0], channel,
                        (String) picked[1], inputType));
                Log.i("MiStepDrag", "lift input attached via=" + picked[1]);
            }
        } catch (RuntimeException unavailable) {
            Log.w("MiStepDrag", "lift input unavailable " + unavailable.getClass().getSimpleName());
            call.setResult(false);
        }
    }

    /** 原调用返回 false 时改用父窗口或焦点窗口重试一次。 */
    private static void settle(XC_MethodHook.MethodHookParam call, BooleanSupplier active) {
        if (!(call.getObjectExtra(TRACK) instanceof Track track)) return;
        boolean ok = !call.hasThrowable() && Boolean.TRUE.equals(call.getResult());
        if (!ok && !call.hasThrowable() && active.getAsBoolean()) ok = retry(call, track);
        if (!ok) Log.i("MiStepDrag", "lift input rejected via=" + track.source());
    }

    private static boolean retry(XC_MethodHook.MethodHookParam call, Track track) {
        try {
            synchronized (XposedHelpers.getObjectField(track.wm(), "mGlobalLock")) {
                Object parent = XposedHelpers.callMethod(track.first(), "getParentWindow");
                Object candidate = focusCandidate(parent != null ? parent
                                : XposedHelpers.getObjectField(track.display(), "mCurrentFocus"),
                        track.portal(), track.pkg(), track.display());
                if (candidate == null || candidate == track.first()) return false;
                Object input = inputFor(candidate, track.channel());
                if (input == null || !track.inputType().isInstance(input)) return false;
                Object[] args = call.args.clone();
                args[0] = input;
                if (!Boolean.TRUE.equals(XposedBridge.invokeOriginalMethod(call.method, call.thisObject, args)))
                    return false;
                XposedHelpers.setAdditionalInstanceField(track.portal(), ORIGINAL, candidate);
                call.setResult(true);
                Log.i("MiStepDrag", "lift input retry via=parent_or_focus");
                return true;
            }
        } catch (RuntimeException | ReflectiveOperationException unavailable) {
            return false;
        }
    }

    /** 手势窗口优先；不可用（被副任务遮挡/已失效）时回退当前焦点窗口。 */
    private static Object[] bind(Object wm, Object dc, Object portal, String pkg) {
        Touch gesture = touch;
        if (gesture != null && gesture.display() == dc && gesture.pointer().fresh()
                && windowForInput(wm, gesture.input()) == gesture.window()
                && eligible(gesture.window(), portal, pkg))
            return new Object[]{gesture.window(), "touch"};
        Object focus = focusCandidate(XposedHelpers.getObjectField(dc, "mCurrentFocus"), portal, pkg, dc);
        return focus == null ? null : new Object[]{focus, "focus"};
    }

    private static Object focusCandidate(Object focus, Object portal, String pkg, Object display) {
        if (focus == null || focus == portal || pkg == null) return null;
        WindowManager.LayoutParams attrs = attributes(focus);
        if (!pkg.equals(attrs.packageName)) return null;
        if (isSubWindow(attrs)) {
            Object parent = XposedHelpers.callMethod(focus, "getParentWindow");
            return eligible(parent, portal, pkg) ? parent : null;
        }
        return eligible(focus, portal, pkg) ? focus : null;
    }

    /** 主任务全屏窗口或同任务普通应用窗口；排除自身提拖窗、SystemUI 与安全窗口。 */
    private static boolean eligible(Object window, Object portal, String pkg) {
        if (window == null || window == portal) return false;
        WindowManager.LayoutParams attrs = attributes(window);
        if (pkg == null || !pkg.equals(attrs.packageName)) return false;
        if (attrs.type == MiStepWindowLayers.SYSTEM_UI_DIALOG
                || attrs.type == MiStepWindowLayers.APPLICATION_OVERLAY) return false;
        if ((attrs.flags & WindowManager.LayoutParams.FLAG_SECURE) != 0) return false;
        if (isSubWindow(attrs)) return false;
        if (!Boolean.TRUE.equals(XposedHelpers.callMethod(window, "isVisible"))) return false;
        Object task = XposedHelpers.callMethod(window, "getTask");
        return task != null && Integer.valueOf(1).equals(XposedHelpers.callMethod(task, "getWindowingMode"));
    }

    private static boolean isSubWindow(WindowManager.LayoutParams attrs) {
        return attrs.type >= WindowManager.LayoutParams.FIRST_SUB_WINDOW
                && attrs.type <= WindowManager.LayoutParams.LAST_SUB_WINDOW;
    }

    /** 提拖窗口的 accessibilityTitle 首行是来源包名。 */
    private static String sourcePackage(Object portal) {
        Object title = XposedHelpers.getObjectField(attributes(portal), "accessibilityTitle");
        String value = title == null ? null : title.toString();
        int end = value == null ? -1 : value.indexOf('\n');
        return end <= 0 ? null : value.substring(0, end);
    }

    private static Object inputFor(Object window, boolean channel) {
        return XposedHelpers.getObjectField(window,
                channel ? "mInputChannel" : "mInputChannelToken");
    }

    static Object originalWindow(Object overlay, Object display) {
        return MiStepWindowIdentity.ownsOverlay(overlay, display, TITLE)
                ? XposedHelpers.getAdditionalInstanceField(overlay, ORIGINAL) : null;
    }

    static String identity(String pkg, int task, Pointer pointer) {
        return pkg + "\n" + task + "\n" + pointer.label();
    }

    private static Object windowForInput(Object wm, Object input) {
        return ((Map<?, ?>) XposedHelpers.getObjectField(wm, "mInputToWindowMap")).get(input);
    }

    private static WindowManager.LayoutParams attributes(Object window) {
        return (WindowManager.LayoutParams) XposedHelpers.getObjectField(window, "mAttrs");
    }

    /** 观察 display 上的真实触摸：只记录主任务全屏窗口，副任务或浮层遮挡时留空。 */
    static void observeDisplay(Object display, ClassLoader loader, BooleanSupplier active) {
        if (observedDisplay == display && listener != null) return;
        try {
            if (listener != null)
                XposedHelpers.callMethod(observedDisplay, "unregisterPointerEventListener", listener);
            observedDisplay = display;
            listener = null;
            touch = null;
            Class<?> type = XposedHelpers.findClass(
                    "android.view.WindowManagerPolicyConstants$PointerEventListener", loader);
            Object observer = java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(),
                    new Class<?>[]{type}, (self, method, args) -> switch (method.getName()) {
                        case "onPointerEvent" -> {
                            if (active.getAsBoolean() && args[0] instanceof MotionEvent event) observe(display, event);
                            else touch = null;
                            yield null;
                        }
                        case "hashCode" -> System.identityHashCode(self);
                        case "equals" -> self == args[0];
                        case "toString" -> TITLE;
                        default -> null;
                    });
            XposedHelpers.callMethod(display, "registerPointerEventListener", observer);
            listener = observer;
        } catch (RuntimeException | LinkageError unavailable) {
            XposedBridge.log("MiStep: Portal system touch observer unavailable: " + unavailable);
        }
    }

    private static void observe(Object display, MotionEvent e) {
        int action = e.getActionMasked();
        if (!e.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) || action == MotionEvent.ACTION_MOVE) return;
        if (action != MotionEvent.ACTION_DOWN) {
            touch = null;
            return;
        }
        if (e.getPointerCount() != 1) return;
        touch = null;
        try {
            Object wm = XposedHelpers.getObjectField(display, "mWmService");
            synchronized (XposedHelpers.getObjectField(wm, "mGlobalLock")) {
                Object winner = XposedHelpers.callMethod(display, "getTouchableWinAtPointLocked",
                        e.getRawX(), e.getRawY());
                // 只接受主任务全屏窗口；mode 6 副任务、浮层或 SystemUI 一律留空交给焦点回退。
                if (winner != null && mainTask(winner)
                        && XposedHelpers.getObjectField(winner, "mInputChannelToken") instanceof IBinder input)
                    touch = new Touch(display, winner, input, Pointer.from(e));
            }
        } catch (RuntimeException unavailable) {
            touch = null;
        }
    }

    private static boolean mainTask(Object window) {
        WindowManager.LayoutParams attrs = attributes(window);
        if (isSubWindow(attrs) || "com.android.systemui".equals(attrs.packageName)) return false;
        Object task = XposedHelpers.callMethod(window, "getTask");
        return task != null && Integer.valueOf(1).equals(XposedHelpers.callMethod(task, "getWindowingMode"))
                && Boolean.TRUE.equals(XposedHelpers.callMethod(window, "isVisible"));
    }

    /** 真实应用 ViewRoot 的 LAST_TOUCH 信息：系统原生拖拽只接受这个来源。 */
    static void installViewRoot(ClassLoader loader) {
        try {
            Class<?> root = XposedHelpers.findClass("android.view.ViewRootImpl", loader);
            for (String name : new String[]{"getLastTouchPoint", "getLastTouchSource",
                    "getLastTouchDeviceId", "getLastTouchPointerId"}) {
                XC_MethodHook hook = new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam call) {
                        Start start = START.get();
                        if (start == null || start.root() != call.thisObject) return;
                        MotionEvent e = start.event();
                        switch (name) {
                            case "getLastTouchPoint" -> {
                                ((android.graphics.Point) call.args[0]).set(
                                        Math.round(e.getRawX()), Math.round(e.getRawY()));
                                call.setResult(null);
                            }
                            case "getLastTouchSource" -> call.setResult(e.getSource());
                            case "getLastTouchDeviceId" -> call.setResult(e.getDeviceId());
                            case "getLastTouchPointerId" -> call.setResult(e.getPointerId(0));
                            default -> { }
                        }
                    }
                };
                if ("getLastTouchPoint".equals(name))
                    XposedHelpers.findAndHookMethod(root, name, android.graphics.Point.class, hook);
                else XposedHelpers.findAndHookMethod(root, name, hook);
            }
            viewRootInstalled = true;
        } catch (RuntimeException | LinkageError unavailable) {
            XposedBridge.log("MiStep: Portal ViewRoot touch unavailable: " + unavailable);
        }
    }

    static boolean surfaceReady(View view) {
        Object root = XposedHelpers.callMethod(view, "getViewRootImpl");
        if (root == null) return false;
        Object surface = XposedHelpers.callMethod(root, "getSurfaceControl");
        return surface != null && Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"));
    }

    /** 从真实应用视图发起全局拖拽，保留原有的触摸身份。 */
    static boolean start(View view, android.content.ClipData clip, MotionEvent event,
            View.DragShadowBuilder shadow) {
        if (!viewRootInstalled) return false;
        Object root = XposedHelpers.callMethod(view, "getViewRootImpl");
        if (root == null) return false;
        START.set(new Start(root, event));
        try {
            int flags = View.DRAG_FLAG_GLOBAL | View.DRAG_FLAG_OPAQUE;
            if (clip.getItemAt(0).getUri() != null) flags |= View.DRAG_FLAG_GLOBAL_URI_READ;
            return view.startDragAndDrop(clip,
                    shadow == null ? new View.DragShadowBuilder(view) : shadow, null, flags);
        } finally {
            START.remove();
        }
    }
}
