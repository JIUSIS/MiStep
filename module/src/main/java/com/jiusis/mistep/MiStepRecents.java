package com.jiusis.mistep;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Build;
import java.lang.reflect.Method;
import java.util.function.BooleanSupplier;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** Preserve native recents filters, except TaskView's topmost flag for our exact live tasks. */
final class MiStepRecents {
    private static final ThreadLocal<Query> QUERY = new ThreadLocal<>();
    private static final class Query {
        final Object task, lease;
        Query(Object task, Object lease) { this.task = task; this.lease = lease; }
    }
    private static final String SAVED = "mistep.recents.previous";
    private static final String ENTERED = "mistep.recents.entered";
    private static final ComponentName SHELL_MANAGER_HOST =
            new ComponentName("com.android.shell", "com.android.shell.BugreportWarningActivity");
    private static final String MANAGER_CATEGORY = "org.lsposed.manager.LAUNCH_MANAGER";

    static void install(ClassLoader loader) {
        XC_MethodHook.Unhook visibility = null;
        try {
            Class<?> task = XposedHelpers.findClass("com.android.server.wm.Task", loader);
            Class<?> recent = XposedHelpers.findClass("com.android.server.wm.RecentTasks", loader);
            visibility = XposedHelpers.findAndHookMethod(recent, "isVisibleRecentTask", task, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    p.setObjectExtra(SAVED, QUERY.get());
                    p.setObjectExtra(ENTERED, Boolean.TRUE);
                    QUERY.remove();
                    if (p.args.length == 1) {
                        Object lease = MiStepDesktopLaunchBridge.recentsLease(p.args[0]);
                        if (lease != null) QUERY.set(new Query(p.args[0], lease));
                    }
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!Boolean.TRUE.equals(p.getObjectExtra(ENTERED))) return;
                    Query previous = (Query) p.getObjectExtra(SAVED);
                    if (previous == null) QUERY.remove(); else QUERY.set(previous);
                }
            });
            XposedHelpers.findAndHookMethod(task, "isAlwaysOnTopWhenVisible", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    Query query = QUERY.get();
                    // Do not build TaskInfo in this hook: that can query this same property recursively.
                    if (query != null && query.task == p.thisObject
                            && MiStepDesktopLaunchBridge.recentsLeaseAlive(query.lease))
                        p.setResult(false);
                }
            });
            XposedBridge.log("MiStepProbe: exact side-task recents filter installed");
        } catch (Throwable error) {
            if (visibility != null) visibility.unhook();
            XposedBridge.log("MiStepProbe: recents hook unavailable: " + error);
        }
    }

    static void keepManagerDuringNavigation(ClassLoader loader, BooleanSupplier workspaceActive) {
        if (Build.VERSION.SDK_INT > 34) return;
        try {
            Class<?> root = XposedHelpers.findClass("com.android.server.wm.RootWindowContainer", loader);
            Class<?> record = XposedHelpers.findClass("com.android.server.wm.ActivityRecord", loader);
            for (Method method : root.getDeclaredMethods()) {
                if (!method.getName().startsWith("lambda$closeSystemDialogActivities$")
                        || method.getReturnType() != void.class || method.getParameterCount() != 2)
                    continue;
                Class<?>[] params = method.getParameterTypes();
                if (params[0] != String.class || params[1] != record) continue;
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        Object reason = p.args[0];
                        if (!("fs_gesture".equals(reason) || "homekey".equals(reason))
                                || !workspaceActive.getAsBoolean()) return;
                        try {
                            Object activity = p.args[1];
                            if (!(XposedHelpers.getObjectField(activity, "intent") instanceof Intent intent)
                                    || !SHELL_MANAGER_HOST.equals(intent.getComponent())
                                    || !Intent.ACTION_MAIN.equals(intent.getAction())
                                    || !intent.hasCategory(MANAGER_CATEGORY)) return;
                            // Home 键也会结束寄生宿主，副格仍归工作区时按原任务租约保留。
                            Object lease = MiStepDesktopLaunchBridge.recentsLease(
                                    XposedHelpers.callMethod(activity, "getTask"));
                            if (lease != null && MiStepDesktopLaunchBridge.recentsLeaseAlive(lease)) {
                                p.setResult(null);
                                XposedBridge.log("MiStepProbe: retained LSPosed side task reason=" + reason);
                            }
                        } catch (Throwable unavailable) {
                            XposedBridge.log("MiStepProbe: manager gesture retention skipped: " + unavailable);
                        }
                    }
                });
                XposedBridge.log("MiStepProbe: SDK 34 manager gesture retention installed");
                return;
            }
        } catch (Throwable unavailable) {
            XposedBridge.log("MiStepProbe: manager close callback unavailable: " + unavailable);
        }
    }
}
