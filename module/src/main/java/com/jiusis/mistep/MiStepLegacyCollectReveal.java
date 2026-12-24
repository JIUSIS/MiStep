package com.jiusis.mistep;

import android.os.IBinder;
import de.robv.android.xposed.XposedHelpers;

/** One SDK 33 collection may reveal its existing Home without changing task roles. */
final class MiStepLegacyCollectReveal {
    static final long DRAW_TIMEOUT_MS = 850L;
    static final long LEASE_MS = 3000L;
    final IBinder owner, request;
    final Object task, home, display;
    final long started;

    MiStepLegacyCollectReveal(IBinder owner, IBinder request, Object task, Object home,
            Object display, long started) {
        this.owner = owner;
        this.request = request;
        this.task = task;
        this.home = home;
        this.display = display;
        this.started = started;
    }

    boolean matches(IBinder owner, IBinder request) {
        return this.owner.equals(owner) && this.request.equals(request);
    }

    boolean alive(IBinder activeOwner, boolean retained, long now) {
        return !retained && owner.equals(activeOwner) && owner.isBinderAlive()
                && now < started + LEASE_MS;
    }

    boolean reveals(Object candidate) {
        return task == candidate && Integer.valueOf(1).equals(
                XposedHelpers.callMethod(candidate, "getWindowingMode"));
    }

    /** Called under WM's global lock. A visible task or a starting window is not a draw ack. */
    boolean homeDrawn() {
        if (XposedHelpers.callMethod(home, "getDisplayContent") != display
                || !Boolean.TRUE.equals(XposedHelpers.callMethod(home, "isRootTask"))
                || !Integer.valueOf(1).equals(XposedHelpers.callMethod(home, "getWindowingMode"))) return false;
        Object activity = XposedHelpers.callMethod(home, "topRunningActivity");
        if (activity == null || !yes(activity, "isVisibleRequested") || !yes(activity, "isVisible")) return false;
        Object window = XposedHelpers.callMethod(activity, "findMainWindow", false);
        if (window == null || !yes(window, "isDrawn") || !yes(window, "isDisplayed")) return false;
        return yes(XposedHelpers.getObjectField(window, "mWinAnimator"), "getShown");
    }

    static void refresh(Object service) {
        // V9.18: RWC's three-argument overload notifies clients and delegates to DisplayContent.
        Object root = XposedHelpers.getObjectField(service, "mRoot");
        XposedHelpers.callMethod(root, "ensureActivitiesVisible", null, 0, true);
        XposedHelpers.callMethod(service, "requestTraversal");
    }

    private static boolean yes(Object receiver, String method) {
        return Boolean.TRUE.equals(XposedHelpers.callMethod(receiver, method));
    }
}
