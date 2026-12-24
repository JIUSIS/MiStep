package com.jiusis.mistep;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

/**
 * 封装桌面图标 alias 显隐状态读写以及向 SystemUI 发起签名受限的工作区切换请求。
 */
final class LauncherIconState {
    private static final String SYSTEMUI_PACKAGE = "com.android.systemui";

    private LauncherIconState() {}

    static ComponentName launcherAlias(Context context) {
        return new ComponentName(context.getPackageName(), EntryPortalPolicy.LAUNCHER_ALIAS_CLASS);
    }

    static boolean isEnabled(Context context) {
        try {
            int state = context.getPackageManager().getComponentEnabledSetting(launcherAlias(context));
            return EntryPortalPolicy.isComponentStateEnabled(state);
        } catch (RuntimeException unavailable) {
            return true;
        }
    }

    static boolean setEnabled(Context context, boolean enabled) {
        try {
            int nextState = enabled
                    ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
            context.getPackageManager().setComponentEnabledSetting(
                    launcherAlias(context), nextState, PackageManager.DONT_KILL_APP);
            return true;
        } catch (RuntimeException failed) {
            return false;
        }
    }

    /**
     * 通过签名权限保护的有序显式广播通知 SystemUI 切换 MiStep 工作区；
     * 若 SystemUI 侧未激活或模块未生效，回传初始结果码并回调 onUnavailable 提示用户。
     */
    static void requestWorkspaceToggle(Context context, boolean fromTile, boolean fromLauncher,
            Runnable onUnavailable) {
        Context appContext = context.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        Intent intent = new Intent(EntryPortalPolicy.ACTION_APP_TOGGLE);
        intent.setPackage(SYSTEMUI_PACKAGE);
        intent.putExtra(EntryPortalPolicy.EXTRA_FROM_TILE, fromTile);
        intent.putExtra(EntryPortalPolicy.EXTRA_FROM_LAUNCHER, fromLauncher);
        BroadcastReceiver resultReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context receiverContext, Intent resultIntent) {
                if (getResultCode() != Activity.RESULT_OK && onUnavailable != null) {
                    onUnavailable.run();
                }
            }
        };
        try {
            appContext.sendOrderedBroadcast(
                    intent, null, resultReceiver, main, Activity.RESULT_CANCELED, null, null);
        } catch (RuntimeException failed) {
            if (onUnavailable != null) main.post(onUnavailable);
        }
    }
}
