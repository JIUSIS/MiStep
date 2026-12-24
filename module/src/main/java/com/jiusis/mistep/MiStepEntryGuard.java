package com.jiusis.mistep;

import android.app.KeyguardManager;
import android.content.Context;
import android.os.PowerManager;
import android.os.UserManager;

/** Admission only. Never use this guard to prevent cleanup or returning tasks. */
final class MiStepEntryGuard {
    private MiStepEntryGuard() {}

    static boolean canOpen(Context context) {
        if (context == null) return false;
        try {
            PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            KeyguardManager keyguard = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
            UserManager user = (UserManager) context.getSystemService(Context.USER_SERVICE);
            if (power == null || keyguard == null || user == null) return false;
            if (!admitsDisplay(context)) return false;
            return allows(power.isInteractive(), keyguard.isKeyguardLocked(),
                    keyguard.isDeviceLocked(), user.isUserUnlocked());
        } catch (Throwable unavailable) {
            // A missing service during early boot never grants permission to open over keyguard.
            return false;
        }
    }

    /** 显示区域是否足够容纳工作区；小折叠外屏等极小画面不拉起不可用界面。 */
    static boolean admitsDisplay(Context context) {
        try {
            android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
            return admitsDisplay(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi);
        } catch (Throwable unavailable) {
            return false;
        }
    }

    /** 短边至少 300dp、长边至少 480dp 才进入；异常尺寸一律拒绝。 */
    static boolean admitsDisplay(int width, int height, int densityDpi) {
        if (width <= 0 || height <= 0 || densityDpi <= 0) return false;
        long shortDp = Math.min(width, height) * 160L / densityDpi;
        long longDp = Math.max(width, height) * 160L / densityDpi;
        return shortDp >= 300 && longDp >= 480;
    }

    static boolean allows(boolean interactive, boolean keyguardLocked,
            boolean deviceLocked, boolean userUnlocked) {
        return interactive && !keyguardLocked && !deviceLocked && userUnlocked;
    }
}
