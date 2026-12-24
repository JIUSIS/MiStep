package com.jiusis.mistep;

import java.util.List;

/** SystemUI 向模块委派 DROP 读权限的准入策略。 */
final class MiStepDropDelegationPolicy {
    static final int FLAG_GRANT_READ = 1;

    private MiStepDropDelegationPolicy() {}

    /**
     * 只允许 SystemUI 在解锁、同用户、工作区活跃时，为原本就带读权限的 URI 集合委派。
     */
    static boolean allows(String callerPackage, boolean sameUser, boolean zoomed, boolean locked,
            int flags, List<String> requested, List<String> original) {
        if (!"com.android.systemui".equals(callerPackage)) return false;
        if (!sameUser || !zoomed || locked) return false;
        if ((flags & FLAG_GRANT_READ) == 0) return false;
        if (requested == null || requested.isEmpty()) return false;
        if (original == null || original.isEmpty()) return false;
        for (String uri : requested) if (uri == null || !original.contains(uri)) return false;
        return true;
    }
}
