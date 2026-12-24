package com.jiusis.mistep;

import android.content.Context;
import android.view.WindowManager;
import java.util.Arrays;
import de.robv.android.xposed.XposedHelpers;

/** WM lock only: resolve the registered window's native session and package owner. */
final class MiStepWindowIdentity {
    /** SystemUI 对话框层；提拖窗与内容面板使用该层，宿主仍是 2038。 */
    private static final int SYSTEM_UI_DIALOG = 2017;
    static boolean ownsHost(Object window, Object display) {
        return ownsOverlay(window, display, "MiStepHost");
    }

    static boolean ownsOverlay(Object window, Object display, String title) {
        if (window == null || display == null) return false;
        try {
            if (XposedHelpers.callMethod(window, "getDisplayContent") != display) return false;
            WindowManager.LayoutParams attrs = (WindowManager.LayoutParams)
                    XposedHelpers.getObjectField(window, "mAttrs");
            // 提拖窗已改用 2017 层；宿主/转场窗仍是 2038，标题与 session 校验保持一致。
            if ((attrs.type != 2038 && attrs.type != SYSTEM_UI_DIALOG)
                    || !"com.android.systemui".equals(attrs.packageName)
                    || !title.contentEquals(attrs.getTitle())
                    || (attrs.flags & WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED) != 0) return false;
            int uid = XposedHelpers.getIntField(window, "mOwnerUid");
            Object session = XposedHelpers.getObjectField(window, "mSession");
            if (uid < 0 || session == null || XposedHelpers.getIntField(session, "mUid") != uid) return false;
            Object service = XposedHelpers.getObjectField(display, "mWmService");
            Context context = (Context) XposedHelpers.getObjectField(service, "mContext");
            String[] packages = context.getPackageManager().getPackagesForUid(uid);
            return packages != null && Arrays.asList(packages).contains("com.android.systemui");
        } catch (Throwable unavailable) {
            return false; // An unavailable package/session never grants a privileged lease.
        }
    }

    static boolean ownsTransition(Object window, Object host, Object display) {
        if (window == null || !ownsHost(host, display)) return false;
        WindowManager.LayoutParams attrs = (WindowManager.LayoutParams)
                XposedHelpers.getObjectField(window, "mAttrs");
        return attrs.type == 2038 && "com.android.systemui".equals(attrs.packageName)
                && "MiStepTransitionInput".contentEquals(attrs.getTitle())
                && XposedHelpers.callMethod(window, "getDisplayContent") == display
                && XposedHelpers.getObjectField(window, "mSession")
                        == XposedHelpers.getObjectField(host, "mSession");
    }
    private MiStepWindowIdentity() {}
}
