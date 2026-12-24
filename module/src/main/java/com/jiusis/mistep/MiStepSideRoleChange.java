package com.jiusis.mistep;

import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.concurrent.ConcurrentHashMap;
import de.robv.android.xposed.XposedHelpers;

/** 在原生 WCT 尚未同步完透明角色位时，保持对精确副任务的识别，并缓存反射查询避免 WMS 热路径开销。 */
final class MiStepSideRoleChange {
    private static final ThreadLocal<IdentityHashMap<Object, Integer>> pending = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> resolving = new ThreadLocal<>();
    private static final Object MISSING_METHOD = new Object();

    /** 按类型缓存 isForceTranslucent / getForceTranslucent 查询结果（使用 ConcurrentHashMap 兼容 Android 13/API 33，避免依赖 API 34 才引入的 ClassValue）。 */
    private static final ConcurrentHashMap<Class<?>, Boolean> HAS_IS_FORCE_TRANSLUCENT = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Boolean> HAS_GET_FORCE_TRANSLUCENT = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Object> BRIDGE_METHODS = new ConcurrentHashMap<>();

    private static boolean findMethod(Class<?> type, String name, int count) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Method method : c.getDeclaredMethods()) {
                if (method.getName().equals(name) && method.getParameterCount() == count) return true;
            }
        }
        return false;
    }

    private static boolean hasIsForceTranslucent(Object receiver) {
        if (receiver == null) return false;
        Class<?> type = receiver.getClass();
        Boolean cached = HAS_IS_FORCE_TRANSLUCENT.get(type);
        if (cached != null) return cached;
        boolean found = findMethod(type, "isForceTranslucent", 0);
        HAS_IS_FORCE_TRANSLUCENT.putIfAbsent(type, found);
        return found;
    }

    private static boolean hasGetForceTranslucent(Object receiver) {
        if (receiver == null) return false;
        Class<?> type = receiver.getClass();
        Boolean cached = HAS_GET_FORCE_TRANSLUCENT.get(type);
        if (cached != null) return cached;
        boolean found = findMethod(type, "getForceTranslucent", 0);
        HAS_GET_FORCE_TRANSLUCENT.putIfAbsent(type, found);
        return found;
    }

    private static Object bridgeCall(String name, Object... args) {
        String key = name + "#" + args.length;
        Object cached = BRIDGE_METHODS.get(key);
        if (cached == null) {
            Object resolved = MISSING_METHOD;
            try {
                Class<?> bridge = Class.forName("com.jiusis.mistep.MiStepDesktopLaunchBridge");
                for (Method method : bridge.getDeclaredMethods()) {
                    if (method.getName().equals(name) && method.getParameterCount() == args.length) {
                        method.setAccessible(true);
                        resolved = method;
                        break;
                    }
                }
            } catch (Throwable unavailable) {
                resolved = MISSING_METHOD;
            }
            BRIDGE_METHODS.putIfAbsent(key, resolved);
            cached = BRIDGE_METHODS.get(key);
        }
        if (cached == MISSING_METHOD) return null;
        try {
            return ((Method) cached).invoke(null, args);
        } catch (Throwable unavailable) {
            return null;
        }
    }

    private static boolean bridgeBoolean(String name, Object task) {
        return Boolean.TRUE.equals(bridgeCall(name, task));
    }

    static boolean isMode6(Object task) {
        return task != null && Integer.valueOf(6).equals(
                XposedHelpers.callMethod(task, "getWindowingMode"));
    }

    static Object enter(Object task, Object change, Object display) {
        if (task == null || change == null || display == null
                || XposedHelpers.callMethod(task, "getDisplayContent") != display
                || !Integer.valueOf(6).equals(XposedHelpers.callMethod(change, "getWindowingMode"))) return null;
        if (hasGetForceTranslucent(change)) {
            if ((((Integer) XposedHelpers.callMethod(change, "getChangeMask")) & 64) == 0
                    || !Boolean.TRUE.equals(XposedHelpers.callMethod(change, "getForceTranslucent"))) return null;
        } else {
            if (hasIsForceTranslucent(task)
                    && (((Integer) XposedHelpers.callMethod(change, "getChangeMask")) & 64) == 0) return null;
            Object lease = bridgeCall("recentsLease", task);
            boolean alive = Boolean.TRUE.equals(bridgeCall("recentsLeaseAlive", lease));
            if (!alive && !bridgeBoolean("ownsTopTask", task)
                    && !bridgeBoolean("ownsTopViewport", task)) return null;
        }
        IdentityHashMap<Object, Integer> roles = pending.get();
        if (roles == null) { roles = new IdentityHashMap<>(); pending.set(roles); }
        roles.put(task, roles.getOrDefault(task, 0) + 1);
        return task;
    }

    static void exit(Object task) {
        if (task == null) return;
        IdentityHashMap<Object, Integer> roles = pending.get();
        if (roles == null) return;
        Integer depth = roles.get(task);
        if (depth == null) return;
        if (depth == 1) roles.remove(task); else roles.put(task, depth - 1);
        if (roles.isEmpty()) pending.remove();
    }

    static boolean isSide(Object task) {
        if (!isMode6(task)) return false;
        IdentityHashMap<Object, Integer> roles = pending.get();
        if (roles != null && roles.containsKey(task)) return true;
        if (hasIsForceTranslucent(task)) {
            try { return Boolean.TRUE.equals(XposedHelpers.callMethod(task, "isForceTranslucent")); }
            catch (Throwable ignored) { return false; }
        }
        Object lease = bridgeCall("recentsLease", task);
        if (Boolean.TRUE.equals(bridgeCall("recentsLeaseAlive", lease))
                || bridgeBoolean("ownsTopTask", task)) return true;
        if (Boolean.TRUE.equals(resolving.get())) return false;
        resolving.set(true);
        try { return bridgeBoolean("ownsTopViewport", task); }
        catch (Throwable ignored) { return false; }
        finally { resolving.remove(); }
    }
}
