package com.jiusis.mistep;

import android.content.Context;
import android.content.Intent;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.os.UserHandle;
import java.util.ArrayList;
import java.util.Arrays;
import de.robv.android.xposed.XposedHelpers;

/** Exact scene-scoped routing from Launcher to the existing live promotion. */
final class MiStepDesktopLaunchBridge {
    static final String ACTION = "com.jiusis.mistep.DESKTOP_SIDE_TASKS";
    static final String LAUNCH = "com.jiusis.mistep.DESKTOP_ICON_LAUNCH";
    static final String PREPARE_TOP = "com.jiusis.mistep.PREPARE_TOP_VIEWPORT";
    private static Registry current;
    private static PendingTop pendingTop;
    private static PendingLegacySide pendingLegacySide;
    private static final java.util.Map<IBinder, PendingLegacySideLaunch> pendingLegacySideLaunches =
            new java.util.HashMap<>();
    private static final ThreadLocal<Boolean> resolvingLaunchCookieTaskInfo = new ThreadLocal<>();

    private static final class PendingLegacySide {
        final IBinder owner, request;
        final Object task;
        /** 仅在 MIUI 14 收纳动画期间为精确全屏任务开启透底唤醒，使真实桌面在缩窗前即完成绘制。 */
        final boolean collectReveal;
        final long expires = SystemClock.uptimeMillis() + 5000L;

        PendingLegacySide(IBinder owner, IBinder request, Object task, boolean collectReveal) {
            this.owner = owner;
            this.request = request;
            this.task = task;
            this.collectReveal = collectReveal;
        }

        boolean alive(Registry state) {
            return state != null && owner.equals(state.owner)
                    && owner.isBinderAlive() && SystemClock.uptimeMillis() <= expires;
        }
    }

    private static final class PendingLegacySideLaunch {
        final IBinder owner, request, cookie;
        final int userId, displayId;
        final long expires = SystemClock.uptimeMillis() + 5000L;

        PendingLegacySideLaunch(IBinder owner, IBinder request, IBinder cookie,
                int userId, int displayId) {
            this.owner = owner;
            this.request = request;
            this.cookie = cookie;
            this.userId = userId;
            this.displayId = displayId;
        }

        boolean alive(Registry state) {
            return state != null && owner.equals(state.owner) && owner.isBinderAlive()
                    && SystemClock.uptimeMillis() <= expires;
        }

        boolean matches(Object task, Registry state) {
            if (!alive(state) || task == null || android.os.Build.VERSION.SDK_INT != 33) return false;
            try {
                Object info = XposedHelpers.callMethod(task, "getTaskInfo");
                if (info == null || XposedHelpers.getIntField(info, "userId") != userId
                        || XposedHelpers.getIntField(info, "displayId") != displayId
                        || !Integer.valueOf(6).equals(XposedHelpers.callMethod(info, "getWindowingMode"))
                        || Boolean.TRUE.equals(XposedHelpers.callMethod(info, "hasParentTask"))
                        || !Integer.valueOf(1).equals(XposedHelpers.callMethod(info, "getActivityType")))
                    return false;
                Object cookies = XposedHelpers.getObjectField(info, "launchCookies");
                return cookies instanceof java.util.Collection && ((java.util.Collection<?>) cookies).contains(cookie);
            } catch (Throwable stale) { return false; }
        }
    }

    /** Acknowledged on the existing permission-protected scene receiver, under WM's lock. */
    static synchronized boolean prepareLegacySide(Object service, Bundle row) {
        try {
            IBinder owner = row.getBinder("owner"), request = row.getBinder("request");
            if (current == null || !current.owner.equals(owner) || !owner.isBinderAlive()
                    || current.retained || request == null || row.getBinder("task") == null) return false;
            Object task = taskFromBinder(service.getClass().getClassLoader(), row.getBinder("task"));
            if (!legacyIdentity(task, row) || !Integer.valueOf(1).equals(
                    XposedHelpers.callMethod(task, "getWindowingMode"))) return false;
            Object info = XposedHelpers.callMethod(task, "getTaskInfo");
            if (!Integer.valueOf(1).equals(XposedHelpers.callMethod(info, "getActivityType"))
                    || Boolean.TRUE.equals(XposedHelpers.callMethod(info, "hasParentTask"))) return false;
            boolean collectReveal = row.getBoolean("collectReveal", false);
            pendingLegacySide = new PendingLegacySide(owner, request, task, collectReveal);
            return true;
        } catch (Throwable stale) { return false; }
    }

    /** 释放精确的 Legacy 副格预租约，返回本次是否撤销了收纳透底租约以触发 WM 可见性刷新。 */
    static synchronized boolean releaseLegacySide(IBinder owner, IBinder request) {
        PendingLegacySide pending = pendingLegacySide;
        if (pending != null && owner != null && request != null
                && pending.owner.equals(owner) && pending.request.equals(request)) {
            boolean revealed = pending.collectReveal;
            pendingLegacySide = null;
            return revealed;
        }
        return false;
    }

    /** 仅在 Android 13 收纳动画尚未提交 WCT 前，允许被收纳的精确全屏根任务临时透出底层真实桌面。 */
    static synchronized boolean isLegacyCollectReveal(Object task) {
        if (android.os.Build.VERSION.SDK_INT != 33 || task == null) return false;
        PendingLegacySide pending = pendingLegacySide;
        if (pending == null || !pending.collectReveal || pending.task != task || !pending.alive(current))
            return false;
        try {
            return Integer.valueOf(1).equals(XposedHelpers.callMethod(task, "getWindowingMode"));
        } catch (Throwable stale) {
            return false;
        }
    }

    /** Exact one-launch lease keyed by TaskView's launch cookie, before a side task exists. */
    static synchronized boolean prepareLegacySideLaunch(Object service, Bundle row) {
        try {
            IBinder owner = row.getBinder("owner"), request = row.getBinder("request");
            IBinder cookie = row.getBinder("cookie");
            int user = row.getInt("userId", -1), display = row.getInt("displayId", -1);
            if (android.os.Build.VERSION.SDK_INT != 33 || current == null || owner == null
                    || !current.owner.equals(owner) || !owner.isBinderAlive() || current.retained
                    || request == null || cookie == null || user < 0 || display != 0) return false;
            pendingLegacySideLaunches.put(cookie, new PendingLegacySideLaunch(owner, request, cookie, user, display));
            return true;
        } catch (Throwable stale) { return false; }
    }

    static synchronized void releaseLegacySideLaunch(IBinder owner, IBinder request) {
        pendingLegacySideLaunches.values().removeIf(pending ->
                pending.owner.equals(owner) && pending.request.equals(request));
    }

    static synchronized boolean hasPreparedLegacySide(Object task) {
        return pendingLegacySide != null && pendingLegacySide.task == task && pendingLegacySide.alive(current);
    }

    private static Object taskFromBinder(ClassLoader loader, IBinder binder) {
        return XposedHelpers.callStaticMethod(XposedHelpers.findClass(
                "com.android.server.wm.WindowContainer", loader), "fromBinder", binder);
    }

    private static boolean legacyIdentity(Object task, Bundle row) {
        if (task == null || row == null || row.getInt("displayId", -1) != 0
                || row.getInt("taskId", -1) != XposedHelpers.getIntField(task, "mTaskId")
                || row.getInt("userId", -1) != XposedHelpers.getIntField(task, "mUserId")) return false;
        Object display = XposedHelpers.callMethod(task, "getDisplayContent");
        return display != null && Integer.valueOf(0).equals(XposedHelpers.callMethod(display, "getDisplayId"))
                && row.getBinder("task") != null
                && taskFromBinder(task.getClass().getClassLoader(), row.getBinder("task")) == task;
    }

    static ArrayList<Object> currentLegacySideTasks(ClassLoader loader) {
        ArrayList<Object> result = new ArrayList<>();
        Registry state;
        synchronized (MiStepDesktopLaunchBridge.class) { state = current; }
        if (state == null || !state.owner.isBinderAlive()) return result;
        for (Bundle row : state.recentsRows) {
            try {
                Object task = taskFromBinder(loader, row.getBinder("task"));
                if (legacyIdentity(task, row)) result.add(task);
            } catch (Throwable stale) { /* Exact attached task no longer exists. */ }
        }
        return result;
    }

    private static final class PendingTop {
        final IBinder owner, token;
        final int id, user;
        final android.graphics.Rect bounds;
        final long deadline;
        PendingTop(IBinder owner, IBinder token, int id, int user, android.graphics.Rect bounds) {
            this.owner=owner;this.token=token;this.id=id;this.user=user;
            this.bounds=new android.graphics.Rect(bounds.left,bounds.top,bounds.right,bounds.bottom);
            deadline=SystemClock.uptimeMillis()+5000L;
        }
    }

    /** Protected ordered request, acknowledged before the first TOP WCT is submitted. */
    static boolean prepareTop(Object service, Intent intent) {
        try {
            Bundle row=intent.getBundleExtra("state");
            if(row==null)return false;
            IBinder owner=row.getBinder("owner"), token=row.getBinder("task");
            int id=row.getInt("taskId",-1),user=row.getInt("userId",-1);
            android.graphics.Rect bounds=row.getParcelable("bounds",android.graphics.Rect.class);
            if(owner==null || !owner.isBinderAlive() || token==null || id<0 || user<0
                    || bounds==null || bounds.left!=0 || bounds.top!=0 || bounds.height()<=0
                    || bounds.width()<=0)return false;
            Class<?> type=XposedHelpers.findClass("com.android.server.wm.WindowContainer",service.getClass().getClassLoader());
            Object task=XposedHelpers.callStaticMethod(type,"fromBinder",token);
            Object info=XposedHelpers.callMethod(task,"getTaskInfo");
            if(XposedHelpers.getIntField(info,"taskId")!=id || XposedHelpers.getIntField(info,"userId")!=user
                    || XposedHelpers.getIntField(info,"displayId")!=0
                    || !Integer.valueOf(1).equals(XposedHelpers.callMethod(task,"getWindowingMode"))
                    || !Integer.valueOf(1).equals(XposedHelpers.callMethod(info,"getActivityType"))
                    || Boolean.TRUE.equals(XposedHelpers.callMethod(info,"hasParentTask")))return false;
            synchronized(MiStepDesktopLaunchBridge.class) {pendingTop=new PendingTop(owner,token,id,user,bounds);}
            return true;
        } catch(Throwable unavailable) {return false;}
    }

    /** Early lease affects only exact requested landscape bounds after the native role change. */
    static boolean ownsTopViewport(Object task) {
        if(ownsTopTask(task))return true;
        PendingTop p;
        synchronized(MiStepDesktopLaunchBridge.class) {p=pendingTop;}
        if(p==null || task==null || !p.owner.isBinderAlive() || SystemClock.uptimeMillis()>p.deadline)return false;
        try {
            if (android.os.Build.VERSION.SDK_INT == 33) {
                return MiStepSideRoleChange.isMode6(task)
                        && XposedHelpers.getIntField(task, "mTaskId") == p.id
                        && XposedHelpers.getIntField(task, "mUserId") == p.user
                        && taskFromBinder(task.getClass().getClassLoader(), p.token) == task
                        && p.bounds.equals(XposedHelpers.callMethod(task, "getBounds"));
            }
            Object info=XposedHelpers.callMethod(task,"getTaskInfo");
            Object binder=XposedHelpers.callMethod(XposedHelpers.getObjectField(info,"token"),"asBinder");
            return XposedHelpers.getIntField(info,"taskId")==p.id && XposedHelpers.getIntField(info,"userId")==p.user
                    && XposedHelpers.getIntField(info,"displayId")==0 && p.token.equals(binder)
                    && MiStepSideRoleChange.isSide(task) && p.bounds.equals(XposedHelpers.callMethod(task,"getBounds"));
        } catch(Throwable stale) {return false;}
    }

    private static final class Registry implements IBinder.DeathRecipient {
        final IBinder owner;
        final long sequence;
        final ArrayList<Bundle> rows;
        final ArrayList<Bundle> recentsRows;
        Bundle topInput;
        Bundle topLaunch;
        Bundle rotationMain;
        boolean retained;
        long lastAt;
        int lastTask = -1;
        Registry(IBinder owner, long sequence, ArrayList<Bundle> rows, ArrayList<Bundle> recentsRows) {
            this.owner = owner; this.sequence = sequence; this.rows = rows; this.recentsRows = recentsRows;
        }
        public void binderDied() {
            synchronized (MiStepDesktopLaunchBridge.class) {
                if (current == this) {
                    current = null;
                    NativeRawInputBridge.updateTop(-1, 1);
                }
            }
        }
    }

    /** Called only from the existing WRITE_SECURE_SETTINGS-protected system receiver. */
    static synchronized boolean update(Intent intent) {
        try {
            Bundle state = intent.getBundleExtra("state");
            if (state == null) return false;
            IBinder owner = state.getBinder("owner");
            long sequence = state.getLong("sequence", -1L);
            ArrayList<Bundle> rows = state.getParcelableArrayList("rows", Bundle.class);
            ArrayList<Bundle> recents = state.getParcelableArrayList("recents", Bundle.class);
            if (recents == null) recents = rows;
            if (owner == null || !owner.isBinderAlive() || sequence < 0
                    || rows == null || recents == null) return false;
            if (current != null && current.owner.equals(owner) && sequence <= current.sequence) return false;
            Registry next = new Registry(owner, sequence, new ArrayList<>(rows), new ArrayList<>(recents));
            next.retained = state.getBoolean("retained", false);
            next.topInput = state.getBundle("topInput");
            next.topLaunch = state.getBundle("topLaunch");
            next.rotationMain = state.getBundle("rotationMain");
            owner.linkToDeath(next, 0);
            Registry old = current;
            current = next;
            if (old != null) old.owner.unlinkToDeath(old, 0);
            return true;
        } catch (Throwable unavailable) { /* Reject an incomplete registration. */ return false; }
    }

    /** Resolve exact active task binders without TaskInfo aggregation under WM orientation locks. */
    static ArrayList<Object> rotationActivities(Object display) {
        Registry state;
        synchronized (MiStepDesktopLaunchBridge.class) { state = current; }
        ArrayList<Object> result = new ArrayList<>();
        if (state == null || !state.owner.isBinderAlive()) return result;
        ArrayList<Bundle> rows = new ArrayList<>();
        for (Bundle row : state.rows) if (!row.getBoolean("sideClipped", false)) rows.add(row);
        if (state.topInput != null) rows.add(state.topInput);
        if (state.rotationMain != null) rows.add(state.rotationMain);
        for (Bundle row : rows) {
            Object activity = rotationActivity(display, row, row == state.rotationMain);
            if (activity != null && !result.contains(activity)) result.add(activity);
        }
        synchronized (MiStepDesktopLaunchBridge.class) {
            if (current != state || !state.owner.isBinderAlive()) result.clear();
        }
        return result;
    }

    static boolean rotationMain(Object display, Object activity) {
        Registry state;
        synchronized (MiStepDesktopLaunchBridge.class) { state = current; }
        if (state == null || !state.owner.isBinderAlive() || state.rotationMain == null) return false;
        Object candidate = rotationActivity(display, state.rotationMain, true);
        synchronized (MiStepDesktopLaunchBridge.class) {
            return current == state && state.owner.isBinderAlive() && candidate == activity;
        }
    }

    private static Object rotationActivity(Object display, Bundle row, boolean main) {
        try {
            if (row == null || row.getInt("displayId", -1) != 0
                    || row.getBinder("task") == null) return null;
            Class<?> type = XposedHelpers.findClass("com.android.server.wm.WindowContainer",
                    display.getClass().getClassLoader());
            Object task = XposedHelpers.callStaticMethod(type, "fromBinder", row.getBinder("task"));
            if (task == null || XposedHelpers.callMethod(task, "getDisplayContent") != display
                    || XposedHelpers.getIntField(task, "mTaskId") != row.getInt("taskId", -1)
                    || XposedHelpers.getIntField(task, "mUserId") != row.getInt("userId", -1)
                    || (main ? !Integer.valueOf(1).equals(XposedHelpers.callMethod(task, "getWindowingMode"))
                             : !MiStepSideRoleChange.isSide(task))) return null;
            Object activity = XposedHelpers.callMethod(task, "topRunningActivity");
            if (activity == null || XposedHelpers.callMethod(activity, "getTask") != task
                    || Boolean.TRUE.equals(XposedHelpers.callMethod(activity, "isActivityTypeHome"))) return null;
            return activity;
        } catch (Throwable stale) { return null; }
    }

    /** Reuse the protected scene lease; never put TOP in desktop promotion rows. */
    static void refreshTopInput(Object service) {
        Registry state;
        synchronized (MiStepDesktopLaunchBridge.class) { state = current; }
        int uid = -1;
        float scale = 1;
        try {
            synchronized (XposedHelpers.getObjectField(service, "mGlobalLock")) {
                if (state != null && state.owner.isBinderAlive() && state.topInput != null) {
                    uid = MiStepTopRawInput.uid(state.topInput, service.getClass().getClassLoader());
                    if (uid >= 10000) scale = state.topInput.getFloat("scale", 1);
                }
            }
        } catch (Throwable stale) { uid = -1; }
        synchronized (MiStepDesktopLaunchBridge.class) {
            if (current != state || state == null || !state.owner.isBinderAlive()) {
                // A newer receiver owns its own update; do not erase it from an older call.
                if (current != state) return;
                uid = -1;
            }
            NativeRawInputBridge.updateTop(uid, scale,
                    uid<10000?0:state.topInput.getFloat("left",0),
                    uid<10000?0:state.topInput.getFloat("top",0));
        }
    }

    /** The existing protected registry also identifies recents exceptions by exact token. */
    static Object recentsLease(Object task) {
        if (task == null) return null;
        Registry state;
        synchronized (MiStepDesktopLaunchBridge.class) { state = current; }
        if (state == null || !state.owner.isBinderAlive()) return null;
        try {
            if (!Integer.valueOf(6).equals(XposedHelpers.callMethod(task, "getWindowingMode"))) return null;
            if (android.os.Build.VERSION.SDK_INT == 33) {
                // TaskInfo can query TaskFragment visibility while WM is already in that traversal.
                for (Bundle row : state.recentsRows)
                    if (legacyIdentity(task, row)) return state;
                if (!Boolean.TRUE.equals(resolvingLaunchCookieTaskInfo.get())) {
                    ArrayList<PendingLegacySideLaunch> launches;
                    synchronized (MiStepDesktopLaunchBridge.class) {
                        launches = new ArrayList<>(pendingLegacySideLaunches.values());
                    }
                    resolvingLaunchCookieTaskInfo.set(true);
                    try {
                        for (PendingLegacySideLaunch launch : launches)
                            if (launch.matches(task, state)) return launch;
                    } finally { resolvingLaunchCookieTaskInfo.remove(); }
                }
                synchronized (MiStepDesktopLaunchBridge.class) {
                    return hasPreparedLegacySide(task) ? pendingLegacySide : null;
                }
            }
            Object info = XposedHelpers.callMethod(task, "getTaskInfo");
            int id = XposedHelpers.getIntField(info, "taskId");
            int user = XposedHelpers.getIntField(info, "userId");
            int display = XposedHelpers.getIntField(info, "displayId");
            Object token = XposedHelpers.getObjectField(info, "token");
            Object binder = XposedHelpers.callMethod(token, "asBinder");
            if (display != 0) return null;
            for (Bundle row : state.recentsRows) {
                if (row.getInt("taskId", -1) == id && row.getInt("userId", -1) == user
                        && row.getInt("displayId", -1) == display && binder.equals(row.getBinder("task")))
                    return state;
            }
        } catch (Throwable stale) { /* Native filtering is the safe default for stale registrations. */ }
        return null;
    }

    static synchronized boolean recentsLeaseAlive(Object lease) {
        if (lease instanceof PendingLegacySide)
            return lease == pendingLegacySide && pendingLegacySide.alive(current);
        if (lease instanceof PendingLegacySideLaunch)
            return pendingLegacySideLaunches.get(((PendingLegacySideLaunch) lease).cookie) == lease
                    && ((PendingLegacySideLaunch) lease).alive(current);
        return current == lease && current != null && current.owner.isBinderAlive();
    }

    /** Launcher main-task queries exclude active TOP without making it a passive IME cell. */
    static Object runningTaskLease(Object task) {
        Object lease = recentsLease(task);
        if (lease != null) return lease;
        Registry state;
        synchronized (MiStepDesktopLaunchBridge.class) { state = current; }
        if (state == null || state.topInput == null
                || state.topInput.getInt("displayId", -1) != 0 || task == null) return null;
        try {
            if (!Integer.valueOf(6).equals(XposedHelpers.callMethod(task, "getWindowingMode"))
                    || !ownsTopTask(task)) return null;
            synchronized (MiStepDesktopLaunchBridge.class) {
                return current == state && state.owner.isBinderAlive() ? state : null;
            }
        } catch (Throwable stale) { return null; }
    }

    /** Resolve only the current visible TOP registration for a physical pointer DOWN. */
    static Object topTaskAt(Object display, float x, float y) {
        Registry state;
        synchronized (MiStepDesktopLaunchBridge.class) { state = current; }
        if (state == null || !state.owner.isBinderAlive()
                || !MiStepTopPointerFocus.contains(state.topInput, x, y)) return null;
        try {
            Object task = XposedHelpers.callStaticMethod(XposedHelpers.findClass(
                    "com.android.server.wm.WindowContainer", display.getClass().getClassLoader()),
                    "fromBinder", state.topInput.getBinder("task"));
            if (task == null || XposedHelpers.callMethod(task, "getDisplayContent") != display
                    || MiStepTopRawInput.uid(state.topInput, display.getClass().getClassLoader()) < 10000)
                return null;
            synchronized (MiStepDesktopLaunchBridge.class) {
                return current == state && state.owner.isBinderAlive() ? task : null;
            }
        } catch (Throwable stale) { return null; }
    }

    static boolean ownsTopTask(Object task) {
        Registry state;
        synchronized (MiStepDesktopLaunchBridge.class) { state=current; }
        if(state==null || !state.owner.isBinderAlive() || state.topInput==null || task==null)return false;
        try {
            Bundle row=state.topInput;
            if (android.os.Build.VERSION.SDK_INT == 33) {
                boolean exact = legacyIdentity(task, row);
                synchronized (MiStepDesktopLaunchBridge.class) {
                    return exact && current == state && state.owner.isBinderAlive();
                }
            }
            Object info=XposedHelpers.callMethod(task,"getTaskInfo");
            Object token=XposedHelpers.getObjectField(info,"token");
            boolean exact=XposedHelpers.getIntField(info,"taskId")==row.getInt("taskId",-1)
                    && XposedHelpers.getIntField(info,"userId")==row.getInt("userId",-1)
                    && XposedHelpers.getIntField(info,"displayId")==0
                    && row.getBinder("task")!=null
                    && row.getBinder("task").equals(XposedHelpers.callMethod(token,"asBinder"));
            synchronized(MiStepDesktopLaunchBridge.class) {return exact && current==state && state.owner.isBinderAlive();}
        } catch(Throwable stale) {return false;}
    }

    static boolean before(Context context, Object atms, Object[] args) {
        return before(context, atms, args, (Integer) XposedHelpers.callStaticMethod(
                UserHandle.class, "getUserId", Binder.getCallingUid()));
    }

    static boolean before(Context context, Object atms, Object[] args, int launchUser) {
        if (context == null || atms == null || args == null) return false;
        if (launchUser < 0) return false;
        try {
            int uid = Binder.getCallingUid();
            String[] callers = context.getPackageManager().getPackagesForUid(uid);
            if (!HomePackages.isHome(callers)) return false;
            Intent launch = null;
            String caller = null;
            for (Object arg : args) {
                if (arg instanceof Intent) launch = (Intent) arg;
                // 参数表里混有 Integer/Binder 等非字符串对象，必须先判类型再强转。
                else if (arg instanceof String && HomePackages.isHome((String) arg)) caller = (String) arg;
            }
            String pkg = DesktopIconLaunchPolicy.packageForLauncherEntry(caller,
                    launch == null ? null : launch.getAction(),
                    launch != null && launch.hasCategory(Intent.CATEGORY_LAUNCHER),
                    launch == null || launch.getComponent() == null ? null
                            : launch.getComponent().getPackageName());
            if (pkg == null) return false;
            Registry state;
            synchronized (MiStepDesktopLaunchBridge.class) { state = current; }
            if (state == null || !state.owner.isBinderAlive()) return false;
            ArrayList<Bundle> candidates = new ArrayList<>(state.retained ? state.recentsRows : state.rows);
            if (!state.retained && state.topLaunch != null) candidates.add(state.topLaunch);
            Bundle found = null;
            Object lock = XposedHelpers.getObjectField(atms, "mGlobalLock");
            synchronized (lock) {
                Object root = XposedHelpers.getObjectField(atms, "mRootWindowContainer");
                Object focused = XposedHelpers.callMethod(root, "getTopDisplayFocusedRootTask");
                if (focused == null) return false;
                boolean homeFocused = Integer.valueOf(2).equals(
                        XposedHelpers.callMethod(focused, "getActivityType"));
                Class<?> container = XposedHelpers.findClass(
                        "com.android.server.wm.WindowContainer", atms.getClass().getClassLoader());
                for (Bundle row : candidates) {
                    if (!pkg.equals(row.getString("package"))
                            || row.getInt("userId", -1) != launchUser
                            || row.getInt("displayId", -1) != 0) continue;
                    IBinder binder = row.getBinder("task");
                    int taskId = row.getInt("taskId", -1);
                    if (binder == null || taskId < 0) continue;
                    Object task = XposedHelpers.callStaticMethod(container, "fromBinder", binder);
                    if (task == null || XposedHelpers.getIntField(task, "mTaskId") != taskId
                            || !Integer.valueOf(6).equals(XposedHelpers.callMethod(task, "getWindowingMode"))) continue;
                    if (!homeFocused && (row != state.topLaunch || focused != task)) continue;
                    Object info = XposedHelpers.callMethod(task, "getTaskInfo");
                    Object token = XposedHelpers.getObjectField(info, "token");
                    android.content.ComponentName component = (android.content.ComponentName)
                            XposedHelpers.getObjectField(info, "baseActivity");
                    if (XposedHelpers.getIntField(info, "taskId") != taskId
                            || XposedHelpers.getIntField(info, "displayId") != 0
                            || XposedHelpers.getIntField(info, "userId") != row.getInt("userId")
                            || !binder.equals(XposedHelpers.callMethod(token, "asBinder"))
                            || Boolean.TRUE.equals(XposedHelpers.callMethod(info, "hasParentTask"))
                            || component == null || !pkg.equals(component.getPackageName())
                            || !TaskLaunchIdentity.matches(context.getPackageManager(),
                                    launch.getComponent(), info)) continue;
                    if (found != null) return false;
                    found = row;
                }
            }
            if (found == null) return false;
            if (!dispatch(context, state, found)) return false;
            abortCallerRemoteTransition(args); // 锁外释放调用方（桌面）注入的 RemoteTransition/RemoteAnimationAdapter
            return true;
        } catch (Throwable unavailable) { /* A rejected binding retains the ordinary native launch. */ return false; }
    }

    /** Recents selects an exact task ID, including when its package has multiple tasks. */
    static boolean beforeRecents(Context context, Object atms, Object[] args) {
        if (context == null || atms == null || args == null || args.length == 0
                || !(args[0] instanceof Integer)) return false;
        try {
            int uid = Binder.getCallingUid(), taskId = (Integer) args[0];
            String[] callers = context.getPackageManager().getPackagesForUid(uid);
            if (!HomePackages.isHome(callers)) return false;
            Registry state;
            synchronized (MiStepDesktopLaunchBridge.class) { state = current; }
            if (state == null || !state.owner.isBinderAlive()) return false;
            Bundle found = null;
            int user = (Integer) XposedHelpers.callStaticMethod(UserHandle.class, "getUserId", uid);
            for (Bundle row : state.retained ? state.recentsRows : state.rows) {
                if (row.getInt("taskId", -1) != taskId || row.getInt("userId", -1) != user
                        || row.getInt("displayId", -1) != 0) continue;
                if (found != null) return false;
                found = row;
            }
            if (found == null) return false;
            synchronized (XposedHelpers.getObjectField(atms, "mGlobalLock")) {
                Class<?> container = XposedHelpers.findClass("com.android.server.wm.WindowContainer",
                        atms.getClass().getClassLoader());
                Object task = XposedHelpers.callStaticMethod(container, "fromBinder", found.getBinder("task"));
                if (task == null || XposedHelpers.getIntField(task, "mTaskId") != taskId
                        || recentsLease(task) != state) return false;
                Object info = XposedHelpers.callMethod(task, "getTaskInfo");
                android.content.ComponentName base = (android.content.ComponentName)
                        XposedHelpers.getObjectField(info, "baseActivity");
                if (Boolean.TRUE.equals(XposedHelpers.callMethod(info, "hasParentTask"))
                        || base == null || !base.getPackageName().equals(found.getString("package"))) return false;
            }
            // Broadcast outside WMS's global lock. Host rechecks scene, token and binding epoch.
            if (!dispatch(context, state, found)) return false;
            abortCallerRemoteTransition(args);
            return true;
        } catch (Throwable stale) { return false; }
    }

    private static boolean dispatch(Context context, Registry state, Bundle found) {
        int taskId = found.getInt("taskId", -1);
        String pkg = found.getString("package");
            long now = SystemClock.uptimeMillis();
            synchronized (MiStepDesktopLaunchBridge.class) {
                if (current != state) return false;
                if (state.lastTask == taskId && now - state.lastAt < 350L) return true;
                state.lastTask = taskId; state.lastAt = now;
            }
            Bundle handoff = new Bundle(found);
            handoff.putBoolean("hostRoute", true);
            handoff.putBoolean("retainedRoute", state.retained);
            handoff.putLong("deadline", now + 1500L);
            Intent signal = new Intent(LAUNCH).setPackage("com.android.systemui")
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    .putExtra("package", pkg).putExtra("before", true)
                    .putExtra("binding", handoff);
            // Enqueue only after exact task/Home validation. The hook reports TASK_TO_FRONT
            // and prevents a competing fullscreen Launcher transition for this owned task.
            try { context.sendBroadcast(signal, android.Manifest.permission.WRITE_SECURE_SETTINGS); }
            catch (RuntimeException failed) {
                synchronized (MiStepDesktopLaunchBridge.class) {
                    if (state.lastTask == taskId && state.lastAt == now) state.lastTask = -1;
                }
                return false;
            }
            return true;
    }

    /** beta58：拦截 ATMS.startActivity 后，释放桌面注入的远程转场，防止底栏手势等孤儿回调卡死。 */
    static void abortCallerRemoteTransition(Object[] args) {
        boolean hyperAborted = false, remoteConsumed = false, legacyCancelled = false;
        if (args == null) return;
        for (Object arg : args) {
            if (!(arg instanceof Bundle)) continue;
            try {
                Object opt;
                try {
                    Class<?> ao = Class.forName("android.app.ActivityOptions");
                    java.lang.reflect.Method fm = ao.getDeclaredMethod("fromBundle", Bundle.class);
                    fm.setAccessible(true); opt = fm.invoke(null, (Bundle) arg);
                } catch (Throwable old) {
                    try {
                        Class<?> ao = Class.forName("android.app.ActivityOptions");
                        java.lang.reflect.Constructor<?> cn = ao.getDeclaredConstructor(Bundle.class);
                        cn.setAccessible(true); opt = cn.newInstance((Bundle) arg);
                    } catch (Throwable ignored) { opt = null; }
                }
                if (opt == null) continue;
                Object rt = null;
                try { rt = XposedHelpers.callMethod(opt, "getRemoteTransition"); } catch (Throwable ignored) {}
                if (rt != null) {
                    try {
                        Object hyper = XposedHelpers.callMethod(rt, "getHyperRemoteTransition");
                        if (hyper != null) {
                            try { XposedHelpers.callMethod(hyper, "onTransitionAbort", -1); hyperAborted = true; }
                            catch (Throwable ignored) {}
                        }
                    } catch (Throwable ignored) {}
                    try {
                        Object ir = XposedHelpers.callMethod(rt, "getRemoteTransition");
                        if (ir != null) {
                            try { XposedHelpers.callMethod(ir, "onTransitionConsumed", new Binder(), Boolean.TRUE); remoteConsumed = true; }
                            catch (Throwable ignored) {}
                        }
                    } catch (Throwable ignored) {}
                }
                Object adapter = null;
                try { adapter = XposedHelpers.callMethod(opt, "getRemoteAnimationAdapter"); } catch (Throwable ignored) {}
                if (adapter != null) {
                    try {
                        Object runner = XposedHelpers.callMethod(adapter, "getRunner");
                        if (runner != null) {
                            try { XposedHelpers.callMethod(runner, "onAnimationCancelled", Boolean.FALSE); legacyCancelled = true; }
                            catch (Throwable twoArg) {
                                try { XposedHelpers.callMethod(runner, "onAnimationCancelled"); legacyCancelled = true; }
                                catch (Throwable ignored) {}
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            } catch (Throwable ignored) {}
        }
        if (hyperAborted || remoteConsumed || legacyCancelled) {
            try {
                String probe = "MiStepProbe: desktop launch bridge zoom aborted caller remote transition hyper="
                        + hyperAborted + " remote=" + remoteConsumed + " legacy=" + legacyCancelled;
                try {
                    Class<?> xb = Class.forName("de.robv.android.xposed.XposedBridge");
                    xb.getMethod("log", String.class).invoke(null, probe);
                } catch (Throwable ignored) {}
            } catch (Throwable ignored) {}
        }
    }

}
