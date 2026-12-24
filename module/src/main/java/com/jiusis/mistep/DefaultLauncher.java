package com.jiusis.mistep;

import android.content.Context;
import android.content.Intent;

/**
 * 解析当前默认桌面并交给 {@link HomePackages}。
 * 用 ACTION_MAIN + CATEGORY_HOME 动态解析；attach 时立即解析一次，并把解析入口交给
 * HomePackages，之后桌面切换会在节流间隔后重新解析，而不是整个进程只查一次。
 */
final class DefaultLauncher {
    /** PackageManager.MATCH_DEFAULT_ONLY，避免为一次解析引入额外类型依赖。 */
    private static final int MATCH_DEFAULT_ONLY = 0x00010000;
    private static volatile Context context;

    private DefaultLauncher() {}

    /** 记录可用的应用上下文，安装解析入口并立即解析一次。 */
    static void attach(Context source) {
        if (source == null) return;
        Context application = null;
        try {
            application = source.getApplicationContext();
        } catch (RuntimeException unavailable) {
            // 早期 SystemUI/system_server 上下文可能没有 Application，直接用原上下文。
        }
        context = application != null ? application : source;
        try {
            attach(context.getPackageManager(), homeIntent());
        } catch (RuntimeException unavailable) {
            // 包管理器尚不可用时只保留已知桌面名单。
        }
    }

    /** 安装解析入口并立即解析；离线验证用假 manager/intent 走同一条真实解析链路。 */
    static void attach(Object manager, Object intent) {
        if (manager == null || intent == null) return;
        HomePackages.resolver(() -> resolve(manager, intent));
        resolve(manager, intent);
    }

    /** 当前默认桌面：已解析直接用缓存，否则再尝试解析一次。 */
    static String packageName() {
        String cached = HomePackages.resolved();
        if (cached != null) return cached;
        Context source = context;
        if (source == null) return null;
        try {
            return resolve(source.getPackageManager(), homeIntent());
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    /** 真实解析并写入 HomePackages；解析失败返回 null 且不覆盖已有结果。 */
    static String resolve(Object manager, Object intent) {
        String name = query(manager, intent);
        HomePackages.resolved(name);
        return name;
    }

    /** 反射调用 manager.resolveActivity(intent, MATCH_DEFAULT_ONLY) 并读取 activityInfo.packageName。 */
    static String query(Object manager, Object intent) {
        if (manager == null || intent == null) return null;
        try {
            for (java.lang.reflect.Method method : manager.getClass().getMethods()) {
                if (!method.getName().equals("resolveActivity") || method.getParameterCount() != 2) continue;
                Class<?>[] types = method.getParameterTypes();
                if (!types[0].isInstance(intent) || types[1] != int.class) continue;
                Object info = method.invoke(manager, intent, MATCH_DEFAULT_ONLY);
                return packageOf(info);
            }
            return null;
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return null;
        }
    }

    private static String packageOf(Object info) throws ReflectiveOperationException {
        if (info == null) return null;
        Object activity = info.getClass().getField("activityInfo").get(info);
        if (activity == null) return null;
        Object name = activity.getClass().getField("packageName").get(activity);
        return name instanceof String packageName && !packageName.isEmpty() ? packageName : null;
    }

    private static Intent homeIntent() {
        return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
    }
}
