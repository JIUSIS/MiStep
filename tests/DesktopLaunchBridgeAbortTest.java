package com.jiusis.mistep;

import android.os.Bundle;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * beta59 closeout: reflection-only coverage for
 * MiStepDesktopLaunchBridge.abortCallerRemoteTransition(Object[] args).
 * Uses JVM test-double android.os.Bundle / Binder / ActivityOptions (tools/test-stubs, placed first on runtime cp).
 */
public final class DesktopLaunchBridgeAbortTest {
    private static int checks;

    private static void check(boolean v, String why) {
        checks++;
        if (!v) throw new AssertionError(why);
    }

    // --- lightweight callback fakes; production reaches them only by reflection ---
    public static final class IRemote {
        int consumed;
        Object token;
        boolean flag;
        boolean throwOnConsumed;
        public void onTransitionConsumed(Object token, boolean aborted) {
            if (throwOnConsumed) throw new IllegalStateException("fake consumed boom");
            consumed++;
            this.token = token;
            this.flag = aborted;
        }
    }

    public static final class IHyper {
        int abort = Integer.MIN_VALUE;
        int abortCalls;
        boolean throwOnAbort;
        public void onTransitionAbort(int debugId) {
            if (throwOnAbort) throw new IllegalStateException("fake abort boom");
            abortCalls++;
            abort = debugId;
        }
    }

    public static final class RemoteTransition {
        IHyper hyper;
        IRemote remote;
        public Object getHyperRemoteTransition() { return hyper; }
        public Object getRemoteTransition() { return remote; }
    }

    public static final class Adapter {
        Object runner;
        public Object getRunner() { return runner; }
    }

    public static final class SingleArgRunner {
        int calls;
        boolean arg;
        boolean throwOnCancel;
        public void onAnimationCancelled(boolean cancelled) {
            if (throwOnCancel) throw new IllegalStateException("fake legacy boom");
            calls++;
            arg = cancelled;
        }
    }

    public static final class NoArgRunner {
        int calls;
        public void onAnimationCancelled() { calls++; }
    }

    private static Method abortMethod() throws Exception {
        Method m = Class.forName("com.jiusis.mistep.MiStepDesktopLaunchBridge")
                .getDeclaredMethod("abortCallerRemoteTransition", Object[].class);
        m.setAccessible(true);
        return m;
    }

    private static void abort(Method m, Object[] args) throws Exception {
        m.invoke(null, new Object[]{args});
    }

    private static Bundle bundleWithOptions(Object remoteTransition, Object remoteAdapter) throws Exception {
        Class<?> ao = Class.forName("android.app.ActivityOptions");
        Object options = ao.getDeclaredConstructor().newInstance();
        Field rt = ao.getField("remoteTransition");
        rt.set(options, remoteTransition);
        Field ra = ao.getField("remoteAnimationAdapter");
        ra.set(options, remoteAdapter);
        Bundle b = new Bundle();
        // putObject is a test-double-only helper; call reflectively so test compiles against android.jar.
        b.getClass().getMethod("putObject", String.class, Object.class).invoke(b, "options", options);
        return b;
    }

    public static void main(String[] args) throws Exception {
        Method abort = abortMethod();

        // 1) IRemoteTransition only -> onTransitionConsumed(Binder, true)
        IRemote onlyRemote = new IRemote();
        RemoteTransition rt1 = new RemoteTransition();
        rt1.remote = onlyRemote;
        abort(abort, new Object[]{bundleWithOptions(rt1, null)});
        check(onlyRemote.consumed == 1 && onlyRemote.token != null && onlyRemote.flag,
                "remote-only: onTransitionConsumed called once with (Binder,true)");

        // 2) IHyperRemoteTransition + IRemoteTransition -> abort(-1) + consumed
        IHyper hyper = new IHyper();
        IRemote remote = new IRemote();
        RemoteTransition rt2 = new RemoteTransition();
        rt2.hyper = hyper;
        rt2.remote = remote;
        abort(abort, new Object[]{bundleWithOptions(rt2, null)});
        check(hyper.abortCalls == 1 && hyper.abort == -1, "hyper abort called with -1");
        check(remote.consumed == 1 && remote.flag && remote.token != null,
                "hyper+remote: both onTransitionAbort and onTransitionConsumed called");

        // 3) legacy RemoteAnimationAdapter: one-arg runner
        SingleArgRunner single = new SingleArgRunner();
        Adapter adapterSingle = new Adapter();
        adapterSingle.runner = single;
        abort(abort, new Object[]{bundleWithOptions(null, adapterSingle)});
        check(single.calls == 1 && !single.arg, "legacy single-arg onAnimationCancelled(false) called");

        // 4) legacy RemoteAnimationAdapter: no-arg fallback runner
        NoArgRunner noArg = new NoArgRunner();
        Adapter adapterNoArg = new Adapter();
        adapterNoArg.runner = noArg;
        abort(abort, new Object[]{bundleWithOptions(null, adapterNoArg)});
        check(noArg.calls == 1, "legacy no-arg onAnimationCancelled() fallback called");

        // 5) null / empty / no Bundle -> silently ignored, no exception
        abort(abort, null);
        abort(abort, new Object[0]);
        abort(abort, new Object[]{"not-a-bundle", Integer.valueOf(7), null});
        check(true, "null/empty/no-Bundle args are silently ignored");

        // 6) callbacks throw -> exception swallowed, subsequent callbacks still run
        IHyper throwingHyper = new IHyper();
        throwingHyper.throwOnAbort = true;
        IRemote afterHyperThrow = new IRemote();
        RemoteTransition rtThrow = new RemoteTransition();
        rtThrow.hyper = throwingHyper;
        rtThrow.remote = afterHyperThrow;
        abort(abort, new Object[]{bundleWithOptions(rtThrow, null)});
        check(afterHyperThrow.consumed == 1 && afterHyperThrow.flag,
                "hyper exception swallowed; IRemoteTransition still consumed");

        IRemote throwingRemote = new IRemote();
        throwingRemote.throwOnConsumed = true;
        SingleArgRunner legacyAfterRemoteThrow = new SingleArgRunner();
        Adapter adapterAfter = new Adapter();
        adapterAfter.runner = legacyAfterRemoteThrow;
        RemoteTransition rtThrow2 = new RemoteTransition();
        rtThrow2.remote = throwingRemote;
        abort(abort, new Object[]{bundleWithOptions(rtThrow2, adapterAfter)});
        check(legacyAfterRemoteThrow.calls == 1,
                "remote consumed exception swallowed; legacy adapter cleanup still runs");

        SingleArgRunner throwingLegacy = new SingleArgRunner();
        throwingLegacy.throwOnCancel = true;
        Adapter adapterThrowLegacy = new Adapter();
        adapterThrowLegacy.runner = throwingLegacy;
        abort(abort, new Object[]{bundleWithOptions(null, adapterThrowLegacy)});
        check(true, "legacy runner exception swallowed, no crash");

        // 7) multiple Bundles in args are both processed; non-Bundle gaps harmless
        IRemote multiA = new IRemote();
        IRemote multiB = new IRemote();
        RemoteTransition mtA = new RemoteTransition();
        mtA.remote = multiA;
        RemoteTransition mtB = new RemoteTransition();
        mtB.remote = multiB;
        abort(abort, new Object[]{"gap", bundleWithOptions(mtA, null), Integer.valueOf(3), bundleWithOptions(mtB, null)});
        check(multiA.consumed == 1 && multiB.consumed == 1, "all Bundle args in args[] processed");

        System.out.println("DesktopLaunchBridgeAbort checks=" + checks + " passed");
    }
}
