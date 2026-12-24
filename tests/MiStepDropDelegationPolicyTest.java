package com.jiusis.mistep;

import java.util.List;

/** 读权限委派策略：调用方、用户、锁屏、标志与 URI 子集校验。 */
public final class MiStepDropDelegationPolicyTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        List<String> original = List.of("content://a/1", "content://a/2");
        check(MiStepDropDelegationPolicy.allows("com.android.systemui", true, true, false,
                MiStepDropDelegationPolicy.FLAG_GRANT_READ, List.of("content://a/1"), original),
                "systemui delegating a known uri passes");
        check(!MiStepDropDelegationPolicy.allows("com.tencent.mm", true, true, false,
                MiStepDropDelegationPolicy.FLAG_GRANT_READ, List.of("content://a/1"), original),
                "third-party caller refused");
        check(!MiStepDropDelegationPolicy.allows("com.android.systemui", false, true, false,
                MiStepDropDelegationPolicy.FLAG_GRANT_READ, List.of("content://a/1"), original),
                "other user refused");
        check(!MiStepDropDelegationPolicy.allows("com.android.systemui", true, false, false,
                MiStepDropDelegationPolicy.FLAG_GRANT_READ, List.of("content://a/1"), original),
                "inactive workspace refused");
        check(!MiStepDropDelegationPolicy.allows("com.android.systemui", true, true, true,
                MiStepDropDelegationPolicy.FLAG_GRANT_READ, List.of("content://a/1"), original),
                "locked screen refused");
        check(!MiStepDropDelegationPolicy.allows("com.android.systemui", true, true, false,
                0, List.of("content://a/1"), original), "missing read flag refused");
        check(!MiStepDropDelegationPolicy.allows("com.android.systemui", true, true, false,
                MiStepDropDelegationPolicy.FLAG_GRANT_READ, List.of("content://b/9"), original),
                "uri outside the original grant refused");
        check(!MiStepDropDelegationPolicy.allows("com.android.systemui", true, true, false,
                MiStepDropDelegationPolicy.FLAG_GRANT_READ, List.of(), original),
                "empty request refused");
        check(!MiStepDropDelegationPolicy.allows("com.android.systemui", true, true, false,
                MiStepDropDelegationPolicy.FLAG_GRANT_READ, List.of("content://a/1"), null),
                "missing original grant refused");
        check(MiStepDropDelegationPolicy.allows("com.android.systemui", true, true, false,
                MiStepDropDelegationPolicy.FLAG_GRANT_READ, original, original),
                "full original set passes");

        System.out.println("MiStepDropDelegationPolicy: " + checks + " checks passed");
    }
}
