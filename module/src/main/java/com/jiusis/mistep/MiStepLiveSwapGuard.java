package com.jiusis.mistep;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * beta55 任务2：MiStepLiveSwap64/真实互换会话期间，借出任务 leash 的原子写保护。
 * 仅对 getLayerId() 命中的借出 surface 生效；自身动画通过 runOwn() 放行。
 * 非 active 时快路径只有一次 volatile 读，零分配。
 */
final class MiStepLiveSwapGuard {
    private MiStepLiveSwapGuard() {}

    private static final int[] EMPTY = new int[0];
    private static volatile Object sOwnerToken;
    private static volatile int[] sGuardedLayers = EMPTY;
    private static volatile boolean sActive;
    private static final ThreadLocal<Integer> sOwnDepth = ThreadLocal.withInitial(() -> 0);
    private static final AtomicInteger sBlockedLogs = new AtomicInteger();
    private static volatile Consumer<String> sLogger;

    private static void logLine(String msg) {
        try { Consumer<String> l = sLogger; if (l != null) l.accept(msg); } catch (Throwable ignored) {}
    }
    static void setLogger(Consumer<String> logger) { sLogger = logger; }

    static void arm(Object ownerToken, int[] layerIds) {
        if (ownerToken == null || layerIds == null || layerIds.length == 0) return;
        sOwnerToken = ownerToken;
        sGuardedLayers = layerIds.clone();
        sActive = true;
        sBlockedLogs.set(0);
    }

    static void disarm(Object ownerToken) {
        if (ownerToken != null && sOwnerToken != ownerToken) return;
        sActive = false;
        sGuardedLayers = EMPTY;
        sOwnerToken = null;
    }

    static void runOwn(Runnable action) {
        int depth = sOwnDepth.get();
        sOwnDepth.set(depth + 1);
        try { action.run(); }
        finally {
            int now = sOwnDepth.get();
            sOwnDepth.set(Math.max(0, now - 1));
        }
    }

    static boolean isActive() { return sActive; }
    static int ownDepth() { return sOwnDepth.get(); }

    static boolean isGuardedLayer(int layerId) {
        if (!sActive) return false;
        int[] layers = sGuardedLayers;
        for (int guarded : layers) if (guarded == layerId) return true;
        return false;
    }

    static int getLayerId(Object surface) {
        if (surface == null) return Integer.MIN_VALUE;
        try {
            Object id = XposedHelpers.callMethod(surface, "getLayerId");
            return id instanceof Integer ? (Integer) id : Integer.MIN_VALUE;
        } catch (Throwable ignored) { return Integer.MIN_VALUE; }
    }

    static boolean isGuardedSurface(Object sc) {
        if (!sActive || sc == null) return false;
        try {
            if (!Boolean.TRUE.equals(XposedHelpers.callMethod(sc, "isValid"))) return false;
        } catch (Throwable ignored) { return false; }
        return isGuardedLayer(getLayerId(sc));
    }

    /** 测试/告警用：精简前 max 帧（仅保留类.方法:行，包名压短）。 */
    private static boolean isLeadingFrameworkFrame(StackTraceElement e) {
        String cls = e.getClassName();
        if (cls.endsWith("dalvik.system.VMStack") || cls.startsWith("java.lang.Thread")
                || cls.contains("MiStepLiveSwapGuard") || cls.contains("XC_MethodHook")
                || cls.contains("XposedBridge")) return true;
        if (e.getLineNumber() < 0) {
            String m = e.getMethodName();
            if (cls.equals("u.intercept") || cls.equals("n.proceed")
                    || m.equals("intercept") || m.equals("proceed")
                    || m.equals("setPosition") || m.equals("setMatrix") || m.equals("setScale")
                    || m.equals("reparent") || m.equals("setLayer") || m.equals("setRelativeLayer")) return true;
        }
        return false;
    }

    /** beta57：跳过前导框架/LSPosed 代理帧，最多取 max 帧真实业务调用栈。 */
    static String formatStack(StackTraceElement[] stack, int max) {
        if (stack == null || stack.length == 0) return "<empty>";
        int start = 0;
        while (start < stack.length && isLeadingFrameworkFrame(stack[start])) start++;
        int limit = Math.max(1, max);
        int n = Math.min(stack.length - start, limit);
        if (n <= 0) return "<empty>";
        StringBuilder out = new StringBuilder();
        for (int i = start; i < start + n; i++) {
            StackTraceElement e = stack[i];
            if (out.length() > 0) out.append(" <- ");
            String cls = e.getClassName();
            int dot = cls.lastIndexOf('.');
            out.append(dot >= 0 ? cls.substring(dot + 1) : cls).append('.').append(e.getMethodName())
                    .append(':').append(e.getLineNumber());
        }
        return out.toString();
    }

    static String formatStack(StackTraceElement[] stack) { return formatStack(stack, 8); }

    static int blockedCount() { return sBlockedLogs.get(); }

    /** 返回 true 表示已限频记录；每会话最多 6 条（含 zoom 关键字会进 events.txt）。 */
    static boolean logBlocked(String op, int layerId, Object[] args) {
        int seq = sBlockedLogs.incrementAndGet();
        if (seq > 6) return false;
        String detail = "";
        try {
            if (args != null) {
                StringBuilder b = new StringBuilder();
                for (int i = 1; i < args.length && i < 5; i++) {
                    if (b.length() > 0) b.append(',');
                    Object a = args[i];
                    if (a instanceof Object[]) b.append(java.util.Arrays.toString((Object[]) a));
                    else if (a instanceof float[]) b.append(java.util.Arrays.toString((float[]) a));
                    else if (a instanceof int[]) b.append(java.util.Arrays.toString((int[]) a));
                    else b.append(String.valueOf(a));
                }
                detail = b.toString();
            }
        } catch (Throwable ignored) {}
        String line = "live swap zoom guard blocked op=" + op + " layer=" + layerId
                + " args=[" + detail + "] thread=" + Thread.currentThread().getName()
                + " stack=" + formatStack(Thread.currentThread().getStackTrace());
        try { Consumer<String> logger = sLogger; if (logger != null) logger.accept(line); } catch (Throwable ignored) {}
        return true;
    }

    /** 当前 Transaction 调用是否应被本守卫拦截（不含日志）。 */
    static boolean shouldBlock(Object[] args) {
        if (!sActive || sOwnDepth.get() > 0 || args == null || args.length < 1 || args[0] == null) return false;
        if (!"android.view.SurfaceControl".equals(args[0].getClass().getName())) return false;
        return isGuardedSurface(args[0]);
    }

    static void install(ClassLoader cl) {
        try {
            Class<?> tx = XposedHelpers.findClass("android.view.SurfaceControl$Transaction", cl);
            String[] ops = {"setPosition", "setMatrix", "setScale", "reparent", "setLayer",
                    "setRelativeLayer", "hide"};
            int count = 0;
            for (String op : ops) {
                try {
                    java.util.Set<XC_MethodHook.Unhook> hooks = XposedBridge.hookAllMethods(tx, op, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam p) {
                            if (!sActive || sOwnDepth.get() > 0) return;
                            int layer = Integer.MIN_VALUE;
                            if (p.args == null || p.args.length < 1 || p.args[0] == null
                                    || !"android.view.SurfaceControl".equals(p.args[0].getClass().getName())) return;
                            try {
                                Object sc = p.args[0];
                                if (!Boolean.TRUE.equals(XposedHelpers.callMethod(sc, "isValid"))) return;
                                layer = getLayerId(sc);
                                if (!isGuardedLayer(layer)) return;
                                p.setResult(p.thisObject); // 链式调用安全：绝不能 null
                                logBlocked(op, layer, p.args);
                            } catch (Throwable ignored) {}
                        }
                    });
                    if (!hooks.isEmpty()) { count++; logLine("live swap zoom guard hook " + op + " installed"); }
                } catch (Throwable error) { logLine("live swap zoom guard hook " + op + " unavailable: " + error); }
            }
            logLine("live swap zoom guard hooks installed count=" + count);
        } catch (Throwable error) { logLine("live swap zoom guard install unavailable: " + error); }
    }
}
