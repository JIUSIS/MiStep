package com.jiusis.mistep;

import android.app.ActivityOptions;
import android.os.Build;

final class ActivityOptionsCompat {
    private ActivityOptionsCompat() {}

    /** 仅供已通过可见性检查的用户启动操作使用。 */
    static ActivityOptions allowPendingIntentBackgroundStart(ActivityOptions options, boolean creator) {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk >= 34) {
            // 36 起限制为可见时启动，旧版只接受原有的显式允许枚举。
            int mode = sdk >= 36 ? 4 : ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED;
            if (creator) {
                try {
                    options.setPendingIntentCreatorBackgroundActivityStartMode(mode);
                } catch (NoSuchMethodError missing) {
                    // 部分 Android 14 固件没有创建方接口，交给系统默认策略。
                    if (sdk != 34) throw missing;
                }
            } else {
                options.setPendingIntentBackgroundActivityStartMode(mode);
            }
        } else if (sdk == 33 && !creator) {
            // Android 13 只有发送方布尔接口；忽略创建方前台状态会收紧启动条件。
            options.setPendingIntentBackgroundActivityLaunchAllowed(true);
        }
        return options;
    }
}
