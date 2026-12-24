package com.jiusis.mistep;

import android.graphics.Rect;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import de.robv.android.xposed.XposedHelpers;

/** One existing side task covers an exact Home identity. Home is never in our WCT/surface writes. */
final class MiStepLiveHomeTask {
    private final Object organizer, taskViews, controller, displayParent, sideParent, lock;
    private final LiveTaskSwapDriver.Home request;
    private final Consumer<String> log;
    private Object finishWct, transitionApp;
    private boolean retired;
    MiStepLiveHomeTask(Object organizer, Object taskViews, Object controller, Object displayParent,
            Object sideParent, LiveTaskSwapDriver.Home request, Consumer<String> log) {
        this.organizer = organizer; this.taskViews = taskViews; this.controller = controller;
        this.displayParent = displayParent; this.sideParent = sideParent; this.request = request;
        this.log = log;
        lock = XposedHelpers.getObjectField(organizer, "mLock");
    }
    private Object entry(int id) {
        return XposedHelpers.callMethod(XposedHelpers.getObjectField(organizer, "mTasks"), "get", id);
    }
    private static void checkIdentity(Object task, int id, Object token, int userId,
            int mode, int type, String source) {
        if (task == null) throw new IllegalStateException(source + " info absent");
        if (XposedHelpers.getIntField(task, "taskId") != id)
            throw new IllegalStateException(source + " taskId mismatch");
        if (!token.equals(XposedHelpers.getObjectField(task, "token")))
            throw new IllegalStateException(source + " token mismatch");
        if (XposedHelpers.getIntField(task, "displayId") != 0)
            throw new IllegalStateException(source + " displayId mismatch");
        if (XposedHelpers.getIntField(task, "userId") != userId)
            throw new IllegalStateException(source + " userId mismatch");
        if (mode >= 0 && !Integer.valueOf(mode).equals(XposedHelpers.callMethod(task, "getWindowingMode")))
            throw new IllegalStateException(source + " windowing mode mismatch");
        if (!Integer.valueOf(type).equals(XposedHelpers.callMethod(task, "getActivityType")))
            throw new IllegalStateException(source + " activity type mismatch");
        if (!Boolean.FALSE.equals(XposedHelpers.callMethod(task, "hasParentTask")))
            throw new IllegalStateException(source + " is not a root task");
    }
    private Object app(int mode) {
        Object entry = entry(request.app.id);
        if (entry == null) throw new IllegalStateException("side app absent from Shell mTasks");
        Object task = XposedHelpers.callMethod(entry, "getTaskInfo");
        checkIdentity(task, request.app.id, request.app.token, request.appUserId, mode, 1, "side app");
        return task;
    }

    private boolean checkShellHomeLocked() {
        Object entry = entry(request.homeId);
        if (entry == null) return false;
        checkIdentity(XposedHelpers.callMethod(entry, "getTaskInfo"), request.homeId,
                request.homeToken, request.homeUserId, 1, 2, "Shell Home");
        return true;
    }
    private <T> T withVerifiedHome(Function<Boolean, T> action) {
        synchronized (lock) {
            if (checkShellHomeLocked()) return action.apply(false);
        }
        checkWmsHome();
        synchronized (lock) {
            // 仍须校验 Binder 查询期间新到的 Shell 条目。
            return action.apply(!checkShellHomeLocked());
        }
    }
    private void checkWmsHome() {
        // Android 14 桌面重建后可能漏发根 Home 的 appeared 回调，锁外向 WMS 核对身份。
        if (Thread.holdsLock(lock)) throw new IllegalStateException("WMS Home lookup under Shell mLock");
        List<?> roots;
        try {
            Object service = XposedHelpers.callStaticMethod(Class.forName("android.app.ActivityTaskManager"), "getService");
            roots = (List<?>) XposedHelpers.callMethod(service, "getAllRootTaskInfos");
        } catch (ClassNotFoundException error) {
            throw new IllegalStateException("WMS Home lookup unavailable", error);
        }
        if (roots == null) throw new IllegalStateException("WMS root tasks unavailable");
        for (Object task : roots) {
            if (task == null || XposedHelpers.getIntField(task, "taskId") != request.homeId) continue;
            checkIdentity(task, request.homeId, request.homeToken, request.homeUserId, 1, 2, "WMS Home");
            return;
        }
        throw new IllegalStateException("Home absent from Shell mTasks and WMS root tasks");
    }
    private Object owner(Object task) { return XposedHelpers.callMethod(organizer, "getTaskListener", task, false); }
    private Object canonical() {
        Object entry = entry(request.app.id);
        Object leash = entry == null ? null : XposedHelpers.callMethod(entry, "getLeash");
        if (!valid(leash)) throw new IllegalStateException("side app canonical leash invalid");
        return leash;
    }
    boolean preflight() {
        try {
            boolean usedWms = withVerifiedHome(fallback -> {
                if (owner(app(6)) != controller) throw new IllegalStateException("side app owner mismatch");
                if (!request.app.token.equals(XposedHelpers.getObjectField(controller, "mTaskToken")))
                    throw new IllegalStateException("side app TaskView token mismatch");
                if (!Boolean.TRUE.equals(XposedHelpers.getObjectField(controller, "mSurfaceCreated")))
                    throw new IllegalStateException("side app TaskView surface not created");
                List<?> pending = (List<?>) XposedHelpers.getObjectField(taskViews, "mPending");
                if (!pending.isEmpty()) throw new IllegalStateException("TaskView transitions pending: " + pending.size());
                canonical();
                if (!valid(displayParent)) throw new IllegalStateException("display parent invalid");
                if (!valid(sideParent)) throw new IllegalStateException("side parent invalid");
                if (!valid(request.hostRoot)) throw new IllegalStateException("Host root invalid");
                return fallback;
            });
            if (usedWms) log.accept("live Home WMS fallback verified home=" + request.homeId
                    + " app=" + request.app.id + ": Shell mTasks entry absent");
            return true;
        } catch (Throwable error) {
            log.accept("live Home preflight refused home=" + request.homeId + " app=" + request.app.id + ": " + error);
            return false;
        }
    }
    static boolean valid(Object surface) {
        return surface != null && Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"));
    }
    private void set(Object wct, String method, Object value) { ShellCompat.transaction(organizer, wct, method, request.app.token, value); }
    Object windowTransaction(boolean reverse) throws Exception {
        Object wct = Class.forName("android.window.WindowContainerTransaction").getDeclaredConstructor().newInstance();
        set(wct, "setWindowingMode", reverse ? 6 : 0);
        set(wct, "setBounds", reverse ? new Rect(request.logical) : new Rect());
        set(wct, "setForceTranslucent", reverse);
        set(wct, "setAlwaysOnTop", reverse);
        set(wct, "setFocusable", true); set(wct, "setHidden", false);
        set(wct, "setInterceptBackPressedOnTaskRoot", reverse);
        set(wct, "setTaskTrimmableFromRecents", !reverse);
        if (!reverse) {
            set(wct, "setTaskForceExcludedFromRecents", false);
            set(wct, "setDisablePip", false); set(wct, "setDisableLaunchAdjacent", false);
            ShellCompat.removeTaskViewCaptionInsets(
                    wct, request.app.token, controller, android.view.WindowInsets.Type.captionBar());
        }
        set(wct, "reorder", true);
        retainSideRoots(wct);
        return wct;
    }

    /** Keep other visible TaskViews above the fullscreen root in the role change itself. */
    private void retainSideRoots(Object wct) {
        synchronized (lock) {
            for (LiveTaskSwapDriver.SideRoot side : request.sideRoots) {
                if (side.id == request.app.id || side.id == request.homeId
                        || side.token.equals(request.app.token) || side.token.equals(request.homeToken)) continue;
                Object entry = entry(side.id);
                if (entry == null) continue;
                Object task = XposedHelpers.callMethod(entry, "getTaskInfo");
                if (XposedHelpers.getIntField(task, "taskId") != side.id
                        || !side.token.equals(XposedHelpers.getObjectField(task, "token"))
                        || XposedHelpers.getIntField(task, "displayId") != 0
                        || side.userId != XposedHelpers.getIntField(task, "userId")
                        || !Integer.valueOf(6).equals(XposedHelpers.callMethod(task, "getWindowingMode"))
                        || !Integer.valueOf(1).equals(XposedHelpers.callMethod(task, "getActivityType"))
                        || Boolean.TRUE.equals(XposedHelpers.callMethod(task, "hasParentTask"))
                        || owner(task) != side.controller
                        || !side.token.equals(XposedHelpers.getObjectField(side.controller, "mTaskToken"))) continue;
                ShellCompat.transaction(organizer, wct, "setHidden", side.token, false);
                ShellCompat.transaction(organizer, wct, "setForceTranslucent", side.token, true);
                ShellCompat.transaction(organizer, wct, "setAlwaysOnTop", side.token, true);
                ShellCompat.transaction(organizer, wct, "reorder", side.token, true);
            }
        }
    }
    Object resolve(Object transition) {
        return withVerifiedHome(fallback -> {
            app(-1);
            Object match = null;
            for (Object change : (List<?>) XposedHelpers.callMethod(transition, "getChanges")) {
                Object task = XposedHelpers.callMethod(change, "getTaskInfo");
                if (task == null) continue;
                Object token = XposedHelpers.getObjectField(task, "token");
                // Home visibility bookkeeping belongs to Shell; never mutate its leash or WCT.
                if (request.homeToken.equals(token)) {
                    checkIdentity(task, request.homeId, request.homeToken, request.homeUserId, 1, 2, "transition Home");
                } else if (request.app.token.equals(token)) {
                    if (match != null) throw new IllegalStateException("duplicate Home app change");
                    checkIdentity(task, request.app.id, request.app.token, request.appUserId, 1, 1, "transition app");
                    transitionApp = task;
                    match = XposedHelpers.callMethod(change, "getLeash");
                }
            }
            if (!valid(match) || !XposedHelpers.callMethod(match, "getLayerId")
                    .equals(XposedHelpers.callMethod(canonical(), "getLayerId")))
                throw new IllegalStateException("Home app transition leash differs");
            return match;
        });
    }
    void prepare() {
        prepare(-1);
    }
    private void prepare(int mode) {
        Object snapshot = withVerifiedHome(fallback -> {
            // TransitionInfo precedes the organizer's role callback on some Shell versions.
            Object task = app(mode);
            if (transitionApp == null) throw new IllegalStateException("Home app transition not resolved");
            if (retired) return null;
            if (owner(task) != controller) throw new IllegalStateException("Home app owner changed");
            canonical();
            return transitionApp;
        });
        if (snapshot == null) return;
        // Shell executor 串行交接。旧 TaskView 的返回键拦截变更会访问服务端，须在锁外执行。
        ShellCompat.call(taskViews, "unregisterTaskView", controller);
        try {
            ShellCompat.call(organizer, "removeListener", controller);
            try { ShellCompat.retireTaskViewForHandoff(controller, snapshot); }
            finally { retired = !request.app.token.equals(XposedHelpers.getObjectField(controller, "mTaskToken")); }
        } finally {
            ShellCompat.call(taskViews, "registerTaskView", controller);
        }
    }
    boolean roles(boolean original) {
        int mode = original ? 6 : 1;
        try {
            synchronized (lock) {
                // 未收到应用角色回调时只轮询本地状态，不查 WMS。
                app(mode);
                canonical();
                if (checkShellHomeLocked()) return true;
            }
            checkWmsHome();
            synchronized (lock) {
                checkShellHomeLocked();
                app(mode);
                canonical();
                return true;
            }
        } catch (Throwable ignored) { return false; }
    }
    void finish(Object tx, boolean original, float sideScale) {
        if (!original && !retired) prepare(1);
        Object current = withVerifiedHome(usedWms -> {
            Object task = app(original ? 6 : 1);
            if (!original) {
                Object fallback = XposedHelpers.callMethod(XposedHelpers.getObjectField(organizer, "mTaskListeners"), "get", -2);
                if (fallback == null || owner(task) != fallback)
                    throw new IllegalStateException("Home fullscreen fallback not confirmed");
            }
            return canonical();
        });
        if (original) current = restoreSide(tx);
        XposedHelpers.callMethod(tx, "reparent", current, original ? sideParent : displayParent);
        float scale = original ? sideScale : 1f;
        XposedHelpers.callMethod(tx, "setMatrix", current, scale, 0f, 0f, scale);
        XposedHelpers.callMethod(tx, "setPosition", current, 0f, 0f);
        XposedHelpers.callMethod(tx, "setWindowCrop", current, original ? new Rect(request.logical) : null);
        XposedHelpers.callMethod(tx, "setAlpha", current, 1f);
        XposedHelpers.callMethod(tx, "show", current);
        stageContainer(tx, original);
    }
    private Object restoreSide(Object tx) {
        boolean bindListener;
        synchronized (lock) {
            Object occupied = XposedHelpers.getObjectField(controller, "mTaskToken");
            bindListener = !request.app.token.equals(occupied);
            if (bindListener) {
                if (occupied != null) throw new IllegalStateException("Home rollback controller occupied");
                Object listeners = XposedHelpers.getObjectField(organizer, "mTaskListeners");
                if (XposedHelpers.callMethod(listeners, "get", request.app.id) != null)
                    throw new IllegalStateException("Home rollback listener occupied");
            }
        }
        if (bindListener) ShellCompat.call(organizer, "addListenerForTaskId", controller, request.app.id);
        Object task, current;
        synchronized (lock) {
            task = app(6);
            if (owner(task) != controller) throw new IllegalStateException("Home rollback rejected");
            current = canonical();
        }
        try {
            if (finishWct == null) finishWct = Class.forName("android.window.WindowContainerTransaction").getDeclaredConstructor().newInstance();
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
        ShellCompat.call(taskViews, "prepareOpenAnimation", controller, true, tx, tx, task, current, finishWct);
        set(finishWct, "setHidden", false);
        ShellCompat.call(taskViews, "updateVisibilityState", controller, true);
        return current;
    }
    void stageContainer(Object tx, boolean visible) {
        if (valid(sideParent)) XposedHelpers.callMethod(tx, visible ? "show" : "hide", sideParent);
    }
    Object finishWindowTransaction() { return finishWct; }
    boolean sideOwned() {
        synchronized (lock) {
            try { return owner(app(6)) == controller && request.app.token.equals(XposedHelpers.getObjectField(controller, "mTaskToken")); }
            catch (Throwable ignored) { return false; }
        }
    }
}
