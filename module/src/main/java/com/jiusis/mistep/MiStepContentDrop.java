package com.jiusis.mistep;

import android.Manifest;
import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.util.Log;
import android.view.DragEvent;
import android.view.View;
import android.view.WindowManager;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** Lets WMS issue the original DROP to the selected task or its MiStep share surface. */
final class MiStepContentDrop {
    static final String ACTION = "com.jiusis.mistep.CONTENT_DROP_TARGET";
    private static final String TAG = "MiStepDrag";
    private static final String START_KEY = "mistep.drag_started";
    private static final String RETRY_KEY = "mistep.drag_retry";
    private static final long MAX_START_DELAY_MS = 15_000L;
    private static final long TARGET_TIMEOUT_MS = 60_000L;
    private static final AtomicReference<TargetLease> current = new AtomicReference<>();

    private record TargetLease(IBinder host, long started, long expires,
            MiStepDragTarget target, ResultReceiver share) {}
    private record RejectedDrop(TargetLease lease, Method method, Object[] hostArgs,
            IBinder recipient, String pkg) {}

    private MiStepContentDrop() {}

    static void publish(Context context, IBinder host, long started, MiStepDragTarget target,
            ResultReceiver share) {
        Bundle state = new Bundle();
        state.putBinder("host", host);
        state.putLong("started", started);
        if (target != null) {
            state.putBinder("task", target.task());
            state.putInt("task_id", target.taskId());
            state.putInt("user", target.user());
            state.putInt("rotation", target.rotation());
            state.putParcelable("rendered", target.rendered());
            state.putParcelable("visible", target.visible());
            state.putBoolean("main", target.main());
            state.putParcelable("other", target.other());
            state.putBoolean("settling", target.settling());
            state.putParcelable("share", MiStepPortalRelay.ipcReceiver(share));
        }
        try {
            context.sendBroadcast(new Intent(ACTION).setPackage("android").putExtra("state", state),
                    Manifest.permission.WRITE_SECURE_SETTINGS);
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "Unable to publish drag target", unavailable);
        }
    }

    // The existing protected WMS receiver calls this on its handler.
    static void update(Intent intent) {
        Bundle state = intent.getBundleExtra("state");
        if (state == null) return;
        IBinder owner = state.getBinder("host");
        long started = state.getLong("started");
        long now = SystemClock.uptimeMillis();
        if (owner == null || !owner.isBinderAlive() || started <= 0L || started > now) return;
        TargetLease previous = current.get();
        if (previous != null && started < previous.started()) return;
        IBinder task = state.getBinder("task");
        if (task == null) {
            if (previous != null && owner.equals(previous.host()) && started == previous.started())
                current.compareAndSet(previous, null);
            return;
        }
        Rect rendered = state.getParcelable("rendered", Rect.class);
        Rect visible = state.getParcelable("visible", Rect.class);
        int taskId = state.getInt("task_id", -1), user = state.getInt("user", -1);
        int rotation = state.getInt("rotation", -1);
        if (taskId < 0 || user < 0 || rotation < 0 || rendered == null || visible == null
                || visible.isEmpty() || !rendered.contains(visible)) return;
        Rect other = state.getParcelable("other", Rect.class);
        if (other != null && other.isEmpty()) return;
        current.compareAndSet(previous, new TargetLease(owner, started, started + TARGET_TIMEOUT_MS,
                new MiStepDragTarget(task, taskId, user, 0L, 0L, rotation, rendered, visible,
                        state.getBoolean("main"), other, state.getBoolean("settling")),
                state.getParcelable("share", ResultReceiver.class)));
    }

    static boolean install(ClassLoader loader, BooleanSupplier zoomed) {
        try {
            Class<?> type = XposedHelpers.findClass("com.android.server.wm.DragState", loader);
            XC_MethodHook drop = new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam call) {
                    try {
                        if (zoomed.getAsBoolean()) {
                            route(call);
                        }
                    } catch (RuntimeException | LinkageError unavailable) {
                        Log.w(TAG, "Native drop route unavailable", unavailable);
                    }
                }
            };
            List<Method> routes = dropMethods(type);
            if (routes.isEmpty()) return false;
            for (Method method : routes) XposedBridge.hookMethod(method, drop);
            boolean observesStart = !XposedBridge.hookAllMethods(type, "broadcastDragStartedLocked", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam call) {
                    current.set(null);
                    XposedHelpers.removeAdditionalInstanceField(call.thisObject, RETRY_KEY);
                    XposedHelpers.setAdditionalInstanceField(call.thisObject, START_KEY,
                            SystemClock.uptimeMillis());
                }
            }).isEmpty();
            if (observesStart) installRejectedDrop(loader, zoomed);
            return observesStart;
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w(TAG, "Native drop capability unavailable", unavailable);
            return false;
        }
    }

    private static void installRejectedDrop(ClassLoader loader, BooleanSupplier zoomed) {
        try {
            Class<?> type = XposedHelpers.findClass("com.android.server.wm.DragDropController", loader);
            // OS1 的拖投没有拒绝后重试的回调，主投递仍使用同一条路由。
            Method observer = type.getDeclaredMethod("notifyUnhandledDrop", DragEvent.class, String.class);
            XposedBridge.hookMethod(observer, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam call) {
                    if (!"window-drop".equals(call.args[1]) || !zoomed.getAsBoolean()) return;
                    try {
                        Object drag = XposedHelpers.getObjectField(call.thisObject, "mDragState");
                        if (drag == null || !(XposedHelpers.removeAdditionalInstanceField(
                                drag, RETRY_KEY) instanceof RejectedDrop retry)) return;
                        if (retryRejected(drag, retry)) call.setResult(true);
                    } catch (Throwable unavailable) {
                        Log.w(TAG, "Share after native rejection unavailable", unavailable);
                    }
                }
            });
        } catch (NoSuchMethodException absent) {
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w(TAG, "Native rejection observer unavailable", unavailable);
        }
    }

    private static boolean retryRejected(Object drag, RejectedDrop retry) throws Throwable {
        TargetLease lease = retry.lease();
        Object service = XposedHelpers.getObjectField(drag, "mService");
        if (!Thread.holdsLock(XposedHelpers.getObjectField(service, "mGlobalLock"))
                || !retry.recipient().equals(XposedHelpers.getObjectField(drag, "mToken"))
                || SystemClock.uptimeMillis() > lease.expires() || !unlocked(service)) return false;
        Object host = window(service, lease.host());
        if (host == null || !MiStepWindowIdentity.ownsHost(host,
                XposedHelpers.callMethod(host, "getDisplayContent"))
                || !notified(drag, host) || !retry.hostArgs()[0].equals(inputToken(host))
                || !Boolean.TRUE.equals(XposedHelpers.callMethod(host, "isVisible"))) return false;
        if (!Boolean.TRUE.equals(XposedBridge.invokeOriginalMethod(retry.method(), drag,
                retry.hostArgs()))) return false;
        authorizeShare(lease, retry.pkg());
        return true;
    }

    static boolean supportedSignature(Class<?>[] parameters) {
        if ((parameters.length != 3 && parameters.length != 5) || parameters[0] != IBinder.class)
            return false;
        for (int i = 1; i < parameters.length; i++)
            if (parameters[i] != float.class) return false;
        return true;
    }

    static List<Method> dropMethods(Class<?> type) {
        List<Method> inner = new ArrayList<>();
        Method legacy = null;
        for (Method method : type.getDeclaredMethods()) {
            if (method.getReturnType() != boolean.class || !supportedSignature(method.getParameterTypes()))
                continue;
            if (method.getName().equals("reportDropWindowLockInner")) inner.add(method);
            else if (method.getName().equals("reportDropWindowLock") && method.getParameterCount() == 3)
                legacy = method;
        }
        return inner.isEmpty() && legacy != null ? List.of(legacy) : inner;
    }

    private static void skip(String reason) {
        Log.i(TAG, "drop route skipped: " + reason);
    }

    private static void route(XC_MethodHook.MethodHookParam call) {
        TargetLease lease = current.get();
        if (lease == null) return;
        if (!lease.host().isBinderAlive() || SystemClock.uptimeMillis() > lease.expires()) {
            skip("expired");
            return;
        }
        Object drag = call.thisObject;
        Object start = XposedHelpers.getAdditionalInstanceField(drag, START_KEY);
        if (!(start instanceof Long time) || lease.started() < time
                || lease.started() - time > MAX_START_DELAY_MS) {
            skip("start_mismatch");
            return;
        }
        Object service = XposedHelpers.getObjectField(drag, "mService");
        if (!Thread.holdsLock(XposedHelpers.getObjectField(service, "mGlobalLock"))) return;
        Map<?, ?> inputMap = (Map<?, ?>) XposedHelpers.getObjectField(service, "mInputToWindowMap");
        Object reported = inputMap.get(call.args[0]);
        Object host = window(service, lease.host());
        if (host == null) {
            skip("no_host");
            return;
        }
        Object display = XposedHelpers.callMethod(host, "getDisplayContent");
        if (!MiStepWindowIdentity.ownsHost(host, display)) {
            skip("host_identity");
            return;
        }
        boolean fromHost = reported == host;
        boolean fromBlocker = !fromHost && MiStepWindowIdentity.ownsTransition(reported, host, display);
        if (!unlocked(service)) {
            skip("locked");
            return;
        }
        MiStepDragTarget target = lease.target();
        if (!Integer.valueOf(0).equals(XposedHelpers.callMethod(display, "getDisplayId"))
                || !Integer.valueOf(target.rotation()).equals(XposedHelpers.callMethod(display, "getRotation"))) {
            skip("display_mismatch");
            return;
        }

        float x, y;
        if (call.args.length == 5) {
            x = (Float) call.args[3];
            y = (Float) call.args[4];
        } else if (fromHost || fromBlocker) {
            // These trusted windows fill the display and have the same physical origin.
            x = (Float) call.args[1];
            y = (Float) call.args[2];
        } else {
            // OS 1–3 report recipient-local coordinates in args 1/2.
            // The drag input receiver separately maintains the raw display position.
            try {
                x = XposedHelpers.getFloatField(drag, "mCurrentDisplayX");
                y = XposedHelpers.getFloatField(drag, "mCurrentDisplayY");
            } catch (NoSuchFieldError os2) {
                x = XposedHelpers.getFloatField(drag, "mCurrentX");
                y = XposedHelpers.getFloatField(drag, "mCurrentY");
            }
        }
        if (!target.contains(x, y)) {
            skip("outside_target");
            return;
        }
        ClipData clip = (ClipData) XposedHelpers.getObjectField(drag, "mData");
        int flags = XposedHelpers.getIntField(drag, "mFlags");
        if (!shareable(clip, flags)) {
            skip("not_shareable");
            return;
        }
        Object source = window(service, XposedHelpers.getObjectField(drag, "mLocalWin"));
        if (source == null || XposedHelpers.callMethod(source, "getDisplayContent") != display) {
            skip("source_missing");
            return;
        }
        Object original = MiStepPortalInput.originalWindow(source, display);

        Class<?> container = XposedHelpers.findClass("com.android.server.wm.WindowContainer",
                service.getClass().getClassLoader());
        Object task = XposedHelpers.callStaticMethod(container, "fromBinder", target.task());
        if (task == null || XposedHelpers.getIntField(task, "mTaskId") != target.taskId()
                || XposedHelpers.getIntField(task, "mUserId") != target.user()
                || XposedHelpers.callMethod(task, "getDisplayContent") != display
                || !target.acceptsMode((Integer) XposedHelpers.callMethod(task, "getWindowingMode"))) {
            skip("task_mismatch");
            return;
        }
        Object activity = XposedHelpers.callMethod(task, "topRunningActivity");
        if (activity == null || XposedHelpers.callMethod(activity, "getTask") != task) {
            skip("no_activity");
            return;
        }
        Object destination = XposedHelpers.callMethod(activity, "findMainWindow", false);
        boolean reportedApp = reported != null && !fromHost && !fromBlocker;
        Object reportedTask = reportedApp ? XposedHelpers.callMethod(reported, "getTask") : null;
        boolean reportedTarget = reportedApp && reportedTask == task;
        // Fixed-main swaps can put the source itself under an unmoving finger.
        Object origin = original != null ? original : source;
        boolean outgoingAtOldCell = reportedApp && reportedTask != null && target.inOriginalCell(x, y)
                && reportedTask == XposedHelpers.callMethod(origin, "getTask")
                && XposedHelpers.callMethod(reported, "getDisplayContent") == display;
        if (destination == null || reportedApp && (!reportedTarget && !outgoingAtOldCell)) {
            skip("reported_other_app");
            return;
        }
        String pkg = (String) XposedHelpers.callMethod(destination, "getOwningPackage");
        if (pkg == null || "com.android.systemui".equals(pkg) || !current.compareAndSet(lease, null)) {
            skip("lease_taken");
            return;
        }

        Object[] hostArgs = call.args.clone();
        IBinder hostInput = inputToken(host);
        boolean canShare = lease.share() != null && hostInput != null && inputMap.get(hostInput) == host
                && notified(drag, host);
        hostArgs[0] = hostInput;
        hostArgs[1] = x;
        hostArgs[2] = y;
        if (android.os.Build.VERSION.SDK_INT <= 34
                && XposedHelpers.getIntField(source, "mOwnerUid") == android.os.Process.SYSTEM_UID
                && MiStepWindowIdentity.ownsOverlay(source, display, "MiStepClipboard")
                && hasOwnedAttachment(clip)) {
            // OS1 拒绝系统 UID 转授缓存 URI；让文件所有者用原有分享代理按已核实的落点授权。
            if (canShare) {
                System.arraycopy(hostArgs, 0, call.args, 0, hostArgs.length);
                authorizeShare(lease, pkg);
            }
            return;
        }
        boolean wechatUriDrop = "com.tencent.mm".equals(pkg) && hasContentUri(clip);
        if (reportedTarget && notified(drag, reported) && !target.settling() && !wechatUriDrop) {
            if (canShare && pkg.equals(XposedHelpers.callMethod(reported, "getOwningPackage")))
                rememberRetry(call, lease, hostArgs, reported, pkg);
            return;
        }

        // 微信 Native DROP 对隐藏目录/模块 URI 会走 FUSE 裸路径被拒；含 content:// URI 时直接走代理分享链路。
        if (!wechatUriDrop && !target.settling() && !fromBlocker && !outgoingAtOldCell
                && target.inRenderedArea(x, y)
                && tryNative(call, drag, inputMap, task, destination, target, x, y)) {
            if (canShare) rememberRetry(call, lease, hostArgs, destination, pkg);
        } else if (canShare) {
            System.arraycopy(hostArgs, 0, call.args, 0, hostArgs.length);
            authorizeShare(lease, pkg);
        }
    }

    private static boolean hasContentUri(ClipData clip) {
        if (clip == null) return false;
        for (int i = 0; i < clip.getItemCount(); i++) {
            android.net.Uri uri = clip.getItemAt(i).getUri();
            if (uri != null && "content".equals(uri.getScheme())) return true;
        }
        return false;
    }

    private static boolean hasOwnedAttachment(ClipData clip) {
        for (int i = 0; i < clip.getItemCount(); i++) {
            android.net.Uri uri = clip.getItemAt(i).getUri();
            if (uri != null && ownedAttachment(uri.getScheme(), uri.getAuthority())) return true;
        }
        return false;
    }

    static boolean ownedAttachment(String scheme, String authority) {
        return "content".equals(scheme) && "com.jiusis.mistep.drag".equals(authority);
    }

    private static boolean tryNative(XC_MethodHook.MethodHookParam call, Object drag, Map<?, ?> inputMap,
            Object task, Object destination, MiStepDragTarget target, float x, float y) {
        if (!Boolean.TRUE.equals(XposedHelpers.callMethod(destination, "isVisible"))
                || !Boolean.TRUE.equals(XposedHelpers.callMethod(destination, "isDrawn"))
                || !notified(drag, destination)
                || (attrs(destination).flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)
            return false;
        IBinder token = inputToken(destination);
        if (token == null || inputMap.get(token) != destination) return false;
        Rect bounds = (Rect) XposedHelpers.callMethod(task, "getBounds");
        if (bounds == null || bounds.isEmpty()) return false;
        float taskX = axis(x, target.rendered().left, target.rendered().width(),
                bounds.left, bounds.width());
        float taskY = axis(y, target.rendered().top, target.rendered().height(),
                bounds.top, bounds.height());
        float localX = (Float) XposedHelpers.callMethod(destination, "translateToWindowX", taskX);
        float localY = (Float) XposedHelpers.callMethod(destination, "translateToWindowY", taskY);
        if (!Float.isFinite(localX) || !Float.isFinite(localY) || localX < 0 || localY < 0) return false;
        call.args[0] = token;
        call.args[1] = localX;
        call.args[2] = localY;
        Log.i(TAG, "Native DROP routed to task " + target.taskId());
        return true;
    }

    private static void rememberRetry(XC_MethodHook.MethodHookParam call, TargetLease lease,
            Object[] hostArgs, Object recipient, String pkg) {
        IBinder token = (IBinder) XposedHelpers.callMethod(
                XposedHelpers.getObjectField(recipient, "mClient"), "asBinder");
        if (token != null) XposedHelpers.setAdditionalInstanceField(call.thisObject, RETRY_KEY,
                new RejectedDrop(lease, (Method) call.method, hostArgs, token, pkg));
    }

    private static void authorizeShare(TargetLease lease, String pkg) {
        Bundle result = new Bundle();
        result.putString("package", pkg);
        result.putInt("task", lease.target().taskId());
        result.putInt("user", lease.target().user());
        lease.share().send(0, result);
        Log.i(TAG, "DROP reserved for share to task " + lease.target().taskId());
    }

    private static boolean unlocked(Object service) {
        Context context = (Context) XposedHelpers.getObjectField(service, "mContext");
        KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
        return keyguard != null && !keyguard.isKeyguardLocked();
    }

    private static Object window(Object service, Object token) {
        return ((Map<?, ?>) XposedHelpers.getObjectField(service, "mWindowMap")).get(token);
    }

    private static boolean notified(Object drag, Object window) {
        return Boolean.TRUE.equals(XposedHelpers.callMethod(drag, "isWindowNotified", window));
    }

    private static IBinder inputToken(Object window) {
        return (IBinder) XposedHelpers.getObjectField(window, "mInputChannelToken");
    }

    private static WindowManager.LayoutParams attrs(Object window) {
        return (WindowManager.LayoutParams) XposedHelpers.getObjectField(window, "mAttrs");
    }

    static float axis(float position, int drawnStart, int drawnSize, int taskStart, int taskSize) {
        return taskStart + (position - drawnStart) * taskSize / drawnSize;
    }

    private static boolean shareable(ClipData data, int flags) {
        if ((flags & View.DRAG_FLAG_GLOBAL) == 0 || data == null
                || !MiStepContentDrag.supported(data.getDescription()) || data.getItemCount() == 0)
            return false;
        for (int i = 0; i < data.getItemCount(); i++) {
            ClipData.Item item = data.getItemAt(i);
            if (item.getText() != null || item.getUri() != null) return true;
        }
        return false;
    }
}
