package com.jiusis.mistep;

import java.util.function.Supplier;

/**
 * 默认桌面判断（纯字符串逻辑，不依赖 Android 类，便于离线验证）。
 * 运行时解析出的桌面包名由 {@link DefaultLauncher} 写入；解析失败时仍兼容小米/POCO 桌面，
 * 使 OTA、POCO 机型与第三方桌面都不会因包名变化而失效。
 */
final class HomePackages {
    /** 解析失败时仍视为桌面的已知包名：小米桌面与 POCO 全球桌面。 */
    private static final String[] KNOWN = {"com.miui.home", "com.mi.android.globallauncher"};
    /** 桌面切换后的重新解析间隔；0 表示每次都重新解析。 */
    private static final long DEFAULT_RESOLVE_INTERVAL_MS = 30_000L;
    private static volatile String resolved;
    private static volatile Supplier<String> resolver;
    private static volatile long resolveIntervalMs = DEFAULT_RESOLVE_INTERVAL_MS;
    private static volatile long lastResolveAt;

    private HomePackages() {}

    /** 记录系统解析出的默认桌面包名。 */
    static void resolved(String packageName) {
        if (packageName == null || packageName.isEmpty()) return;
        resolved = packageName;
    }

    /** 已解析的默认桌面包名；尚未解析时为 null。 */
    static String resolved() {
        return resolved;
    }

    /** 安装运行时解析入口；由 {@link DefaultLauncher} 在 attach 时写入。 */
    static void resolver(Supplier<String> source) {
        resolver = source;
        lastResolveAt = 0L;
    }

    /** 解析重试间隔：0 表示每次都重新解析（桌面切换或离线验证）。 */
    static void resolveIntervalMs(long intervalMs) {
        resolveIntervalMs = Math.max(0L, intervalMs);
    }

    /** 是否为默认桌面（含已知小米/POCO 桌面）；未命中时按节流间隔重新解析。 */
    static boolean isHome(String name) {
        if (name == null) return false;
        if (matches(name)) return true;
        refresh();
        return matches(name);
    }

    /** 一组包名中是否含默认桌面，用于 getPackagesForUid 结果。 */
    static boolean isHome(String[] packages) {
        if (packages == null) return false;
        for (String name : packages) if (isHome(name)) return true;
        return false;
    }

    private static boolean matches(String name) {
        for (String known : KNOWN) if (known.equals(name)) return true;
        return name.equals(resolved);
    }

    /** 节流刷新：首次或超过间隔才真正查询，避免入口回调里反复询问包管理器。 */
    private static void refresh() {
        Supplier<String> source = resolver;
        if (source == null) return;
        long now = System.nanoTime() / 1_000_000L;
        long last = lastResolveAt;
        if (last != 0L && now >= last && now - last < resolveIntervalMs) return;
        lastResolveAt = now;
        try {
            resolved(source.get());
        } catch (RuntimeException unavailable) {
            // 解析失败保留上一次成功结果，继续用已知桌面名单兜底。
        }
    }
}
