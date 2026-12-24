package com.jiusis.mistep;

/**
 * 默认桌面识别：已知桌面、运行时解析、桌面切换重解析与节流。
 * 用假 PackageManager 走 DefaultLauncher 的真实解析链路（不手动写 resolved）。
 */
public final class DefaultLauncherTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    /** 与 ResolveInfo/ActivityInfo 的公开字段结构一致。 */
    static final class FakeActivityInfo {
        public final String packageName;

        FakeActivityInfo(String packageName) { this.packageName = packageName; }
    }

    static final class FakeResolveInfo {
        public final FakeActivityInfo activityInfo;

        FakeResolveInfo(String packageName) { activityInfo = new FakeActivityInfo(packageName); }
    }

    static final class FakePackageManager {
        String launcher;
        int queries;

        FakePackageManager(String launcher) { this.launcher = launcher; }

        public Object resolveActivity(Object intent, int flags) {
            queries++;
            return launcher == null ? null : new FakeResolveInfo(launcher);
        }
    }

    public static void main(String[] args) {
        check(HomePackages.isHome("com.miui.home"), "Xiaomi launcher recognized without resolution");
        check(HomePackages.isHome("com.mi.android.globallauncher"), "POCO global launcher recognized");
        check(!HomePackages.isHome("com.android.settings"), "settings is not a launcher");
        check(!HomePackages.isHome((String) null), "null package is not a launcher");
        check(HomePackages.isHome(new String[]{"com.other", "com.miui.home"}), "uid package list scanned");
        check(!HomePackages.isHome(new String[]{"com.other"}), "unrelated uid package list rejected");
        check(!HomePackages.isHome((String[]) null), "null uid package list rejected");

        DefaultLauncher.attach((android.content.Context) null);
        check(HomePackages.resolved() == null, "attach(null) does not resolve anything");

        // install 走真实解析链路：解析结果写进 HomePackages，第三方桌面立即生效。
        HomePackages.resolveIntervalMs(0L);
        FakePackageManager manager = new FakePackageManager("com.vendor.launcher");
        DefaultLauncher.attach(manager, new Object());
        check(manager.queries == 1, "attach-time parsing queries the package manager once");
        check("com.vendor.launcher".equals(HomePackages.resolved()),
                "resolved launcher stored by the real parser");
        check(HomePackages.isHome("com.vendor.launcher"), "third-party launcher recognized after install");

        // 用户切换默认桌面：超过间隔（这里设为 0）后重新解析。
        manager.launcher = "com.other.home";
        check(HomePackages.isHome("com.other.home"), "desktop switch is re-resolved");
        check("com.other.home".equals(HomePackages.resolved()), "new launcher replaces the cached one");

        // 解析失败保留已有结果与已知名单，不影响入口判断。
        manager.launcher = null;
        check(!HomePackages.isHome("com.missing.launcher"), "unresolvable desktop is not treated as home");
        check(HomePackages.isHome("com.other.home"), "previous resolution survives a failed lookup");
        check(HomePackages.isHome("com.miui.home"), "known launcher survives a failed lookup");

        // 节流：解析成功后，间隔内的未知包名不再触发查询。
        HomePackages.resolveIntervalMs(60_000L);
        long[] calls = {0};
        HomePackages.resolver(() -> {
            calls[0]++;
            return "com.throttled.home";
        });
        check(HomePackages.isHome("com.throttled.home"), "throttled resolver fills the cache");
        long afterFirst = calls[0];
        for (int i = 0; i < 5; i++) HomePackages.isHome("com.unknown." + i);
        check(calls[0] == afterFirst, "throttled resolver is not queried again inside the interval");

        // 空结果不覆盖已解析的桌面。
        HomePackages.resolved("");
        check("com.throttled.home".equals(HomePackages.resolved()), "empty result never overwrites the cache");

        for (String launcher : new String[]{"com.miui.home", "com.mi.android.globallauncher"}) {
            check("com.tencent.mm".equals(DesktopIconLaunchPolicy.packageForLauncherEntry(
                    launcher, "android.intent.action.MAIN", true, "com.tencent.mm")),
                    "desktop entry accepted from " + launcher);
            check(DesktopIconLaunchPolicy.packageForLauncherEntry(launcher, "android.intent.action.MAIN",
                    true, launcher) == null, "launcher's own entry ignored for " + launcher);
        }
        check(DesktopIconLaunchPolicy.packageForLauncherEntry("com.android.settings",
                "android.intent.action.MAIN", true, "com.tencent.mm") == null,
                "non launcher caller is not a desktop entry");
        check(DesktopIconLaunchPolicy.packageForLauncherEntry("com.miui.home",
                "android.intent.action.VIEW", true, "com.tencent.mm") == null,
                "non MAIN action is not a desktop entry");

        // 解析到的第三方桌面同样可用于桌面图标入口。
        HomePackages.resolveIntervalMs(0L);
        DefaultLauncher.attach(new FakePackageManager("com.other.home"), new Object());
        check("com.tencent.mm".equals(DesktopIconLaunchPolicy.packageForLauncherEntry(
                "com.other.home", "android.intent.action.MAIN", true, "com.tencent.mm")),
                "resolved launcher routes desktop icon entries");

        System.out.println("DefaultLauncher: " + checks + " checks passed");
    }
}
