package com.jiusis.mistep;

import java.util.ArrayList;
import java.util.List;

/** beta55：借出层原子写保护的纯逻辑/限频日志测试。 */
public final class MiStepLiveSwapGuardTest {
    private static int checks;
    private static void check(boolean v, String why) { checks++; if (!v) throw new AssertionError(why); }

    public static void main(String[] args) {
        Object tokenA = new Object(), tokenB = new Object();
        MiStepLiveSwapGuard.disarm(null);
        check(!MiStepLiveSwapGuard.isActive(), "clean start is inactive");
        check(!MiStepLiveSwapGuard.isGuardedLayer(10), "inactive guard never matches");

        MiStepLiveSwapGuard.arm(tokenA, new int[]{10, 20});
        check(MiStepLiveSwapGuard.isActive(), "arm activates");
        check(MiStepLiveSwapGuard.isGuardedLayer(10) && MiStepLiveSwapGuard.isGuardedLayer(20), "armed layers guarded");
        check(!MiStepLiveSwapGuard.isGuardedLayer(30), "non-guarded layer allowed");
        check(MiStepLiveSwapGuard.ownDepth() == 0, "initially outside own frame");

        MiStepLiveSwapGuard.runOwn(() -> {
            check(MiStepLiveSwapGuard.ownDepth() == 1, "runOwn depth 1");
            MiStepLiveSwapGuard.runOwn(() -> check(MiStepLiveSwapGuard.ownDepth() == 2, "nested runOwn depth 2"));
            check(MiStepLiveSwapGuard.ownDepth() == 1, "nested runOwn restored to 1");
        });
        check(MiStepLiveSwapGuard.ownDepth() == 0, "runOwn restored to 0");
        try {
            MiStepLiveSwapGuard.runOwn(() -> { throw new IllegalStateException("boom"); });
            check(false, "exception must propagate");
        } catch (IllegalStateException expected) { checks++; }
        check(MiStepLiveSwapGuard.ownDepth() == 0, "runOwn finally restores depth after exception");

        // token isolation
        MiStepLiveSwapGuard.disarm(tokenB);
        check(MiStepLiveSwapGuard.isActive() && MiStepLiveSwapGuard.isGuardedLayer(10), "stale token cannot disarm new session");
        MiStepLiveSwapGuard.arm(tokenB, new int[]{30});
        MiStepLiveSwapGuard.disarm(tokenA);
        check(MiStepLiveSwapGuard.isActive() && MiStepLiveSwapGuard.isGuardedLayer(30)
                && !MiStepLiveSwapGuard.isGuardedLayer(10), "old session disarm cannot withdraw new session");
        MiStepLiveSwapGuard.disarm(tokenB);
        check(!MiStepLiveSwapGuard.isActive() && !MiStepLiveSwapGuard.isGuardedLayer(30), "owner disarm releases immediately");

        // arm with invalid input is no-op
        MiStepLiveSwapGuard.arm(null, new int[]{1});
        check(!MiStepLiveSwapGuard.isActive(), "null owner never arms");
        MiStepLiveSwapGuard.arm(tokenA, new int[0]);
        check(!MiStepLiveSwapGuard.isActive(), "empty layers never arm");

        // formatStack: 8 frames, shortened class names, joined by " <- "
        StackTraceElement[] stack = new StackTraceElement[]{
                new StackTraceElement("android.view.foo.Bar", "doThing", "Bar.java", 123),
                new StackTraceElement("com.foo.Baz", "run", "Baz.java", 7),
                new StackTraceElement("a.b.C", "x", "C.java", 8),
                new StackTraceElement("a.b.D", "x", "D.java", 9),
                new StackTraceElement("a.b.E", "x", "E.java", 10),
                new StackTraceElement("a.b.F", "x", "F.java", 11),
                new StackTraceElement("a.b.G", "x", "G.java", 12),
                new StackTraceElement("a.b.H", "x", "H.java", 13),
                new StackTraceElement("a.b.I", "x", "I.java", 14)};
        String fs = MiStepLiveSwapGuard.formatStack(stack);
        check(fs.startsWith("Bar.doThing:123 <- Baz.run:7 <- C.x:8"), "formatStack shortened first frames");
        check(fs.split(" <- ").length == 8, "formatStack shows exactly first 8 frames");
        check(!fs.contains("I.x"), "formatStack truncated after 8th");
        check(MiStepLiveSwapGuard.formatStack(null).equals("<empty>"), "formatStack null safe");
        check(MiStepLiveSwapGuard.formatStack(new StackTraceElement[0]).equals("<empty>"), "formatStack empty safe");

        // log throttle: first 6 per session, each contains zoom keyword and does not call setResult(null)
        final List<String> logged = new ArrayList<>();
        MiStepLiveSwapGuard.setLogger(logged::add);
        MiStepLiveSwapGuard.arm(tokenA, new int[]{10, 20});
        check(MiStepLiveSwapGuard.blockedCount() == 0, "arm resets per-session log count");
        for (int i = 0; i < 6; i++)
            check(MiStepLiveSwapGuard.logBlocked("setPosition", 10, new Object[]{null, 0f, 0f}), "first 6 logs allowed");
        check(!MiStepLiveSwapGuard.logBlocked("setPosition", 10, new Object[]{null, 0f, 0f}), "7th log throttled");
        check(logged.size() == 6, "exactly 6 logged lines");
        check(MiStepLiveSwapGuard.blockedCount() == 7, "blocked count counts every attempt, logs throttled");
        for (String line : logged) {
            check(line.contains("live swap zoom guard blocked"), "log carries zoom keyword for events");
            check(line.contains("op=setPosition") && line.contains("layer=10") && line.contains("stack="),
                    "log carries op/layer/stack");
            check(line.contains("thread="), "log carries thread");
        }
        MiStepLiveSwapGuard.disarm(null);
        check(!MiStepLiveSwapGuard.isActive(), "null disarms all");

        // beta57：formatStack 跳过前导框架帧，保留真实业务栈（最多 10 帧）
        StackTraceElement[] mixed = new StackTraceElement[]{
                new StackTraceElement("dalvik.system.VMStack", "getThreadStackTrace", "VMStack.java", -2),
                new StackTraceElement("java.lang.Thread", "getStackTrace", "Thread.java", 1),
                new StackTraceElement("com.jiusis.mistep.MiStepLiveSwapGuard", "logBlocked", "MiStepLiveSwapGuard.java", 10),
                new StackTraceElement("com.jiusis.mistep.MiStepLiveSwapGuard$1", "beforeHookedMethod", "MiStepLiveSwapGuard.java", 20),
                new StackTraceElement("de.robv.android.xposed.XC_MethodHook", "callBeforeHookedMethod", "XC_MethodHook.java", 1),
                new StackTraceElement("u.intercept", "invoke", null, -1),
                new StackTraceElement("n.proceed", "proceed", null, -1),
                new StackTraceElement("com.acme.Biz", "refresh", "Biz.java", 77),
                new StackTraceElement("com.acme.Biz", "handle", "Biz.java", 88)};
        String mf = MiStepLiveSwapGuard.formatStack(mixed, 10);
        check(mf.startsWith("Biz.refresh:77 <- Biz.handle:88"), "beta57 formatStack skips leading framework/LSPosed frames: " + mf);
        check(!mf.contains("MiStepLiveSwapGuard") && !mf.contains("VMStack") && !mf.contains("intercept"),
                "beta57 formatStack does not expose framework lead frames");
        check(MiStepLiveSwapGuard.formatStack(mixed).split(" <- ").length == 2, "short real stack fully retained");
        StackTraceElement[] longBiz = new StackTraceElement[20];
        for (int i = 0; i < longBiz.length; i++) longBiz[i] = new StackTraceElement("com.acme.Biz", "m" + i, "Biz.java", i + 1);
        check(MiStepLiveSwapGuard.formatStack(longBiz, 10).split(" <- ").length == 10, "beta57 formatStack returns at most 10 real frames");
        StackTraceElement[] allFramework = {new StackTraceElement("java.lang.Thread", "x", "Thread.java", 1)};
        check(MiStepLiveSwapGuard.formatStack(allFramework, 10).equals("<empty>"), "all framework stack -> empty");

        System.out.println("MiStepLiveSwapGuard checks=" + checks + " passed");
    }
}
