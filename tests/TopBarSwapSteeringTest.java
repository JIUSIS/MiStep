package com.jiusis.mistep;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** 顶栏同拍镜像、确认不重播、取消回滚的纯状态机回归。 */
public final class TopBarSwapSteeringTest {
    static final class FakeTarget implements TopBarSwapAnimation.Target {
        final List<String> events = new ArrayList<>();
        final ArrayDeque<Runnable> pending = new ArrayDeque<>();
        boolean ready = true;
        boolean laidOut = true;

        public boolean ready() { return ready; }
        public void cancel() { events.add("cancel"); }
        public void fade(float alpha, long duration, Runnable finished) {
            events.add("fade:" + alpha + ":" + duration);
            if (finished != null) pending.add(finished);
        }
        public void move(boolean right, Runnable laidOut) {
            events.add("move:" + right);
            if (laidOut != null) pending.add(laidOut);
        }
        public void finish() { events.add("finish"); }
        void next() {
            Runnable action = pending.poll();
            if (action != null) action.run();
        }
        void drain() { while (!pending.isEmpty()) next(); }
        int count(String prefix) {
            int n = 0;
            for (String event : events) if (event.startsWith(prefix)) n++;
            return n;
        }
    }

    private static void check(boolean accepted, String why) {
        if (!accepted) throw new AssertionError(why);
    }

    public static void main(String[] args) {
        FakeTarget target = new FakeTarget();
        TopBarSwapAnimation swap = new TopBarSwapAnimation(target, false);
        swap.steer(true, 300L);
        boolean dipped = false;
        for (String event : target.events)
            if (event.startsWith("fade:")) dipped = event.startsWith("fade:" + TopBarSwapAnimation.STEER_DIP + ":");
        check(swap.steering() && dipped && target.count("fade:") == 1 && target.count("move:") == 0,
                "steer must start with a single faint dip and no early move");
        check(TopBarSwapAnimation.STEER_DIP > 0f && TopBarSwapAnimation.STEER_DIP < 0.5f,
                "steer dip must stay visible as a ghost instead of blanking the capsule");
        target.next(); // fade-out end -> move
        check(target.count("move:true") == 1, "steer must mirror once at mid-point");
        swap.confirm(true); // applyMainLayout arrives before fade-in completes
        target.next(); // laid out -> fade-in
        check(target.count("fade:1.0:") == 1 && swap.steering(), "confirm must not restart the timeline");
        target.next(); // fade-in end -> finish
        check(target.events.get(target.events.size() - 1).equals("finish")
                        && !swap.steering() && swap.steeringMoved(),
                "steered timeline must finish at target");
        int moves = target.count("move:");
        int fades = target.count("fade:");
        swap.confirm(true); // applyMainLayout(target) after completion
        check(target.count("move:") == moves && target.count("fade:") == fades,
                "confirmed landing direction must not replay TopBarSwapAnimation");

        FakeTarget early = new FakeTarget();
        TopBarSwapAnimation quick = new TopBarSwapAnimation(early, false);
        quick.steer(true, 300L);
        quick.confirm(true); // confirmation before fade-out reaches midpoint
        check(early.count("move:true") == 1 && early.count("fade:1.0:") == 0,
                "early confirm must move directly to target without waiting for fade-out end");
        early.drain();
        check(!quick.steering(), "early confirmed timeline must settle");
        quick.confirm(true);
        check(early.count("fade:") == 2, "early confirmed direction must not replay");

        FakeTarget cancelled = new FakeTarget();
        TopBarSwapAnimation cancelledSwap = new TopBarSwapAnimation(cancelled, false);
        cancelledSwap.steer(true, 300L);
        cancelled.next(); // moved to target
        cancelledSwap.revert(false); // rollback after mirror
        cancelled.drain();
        check(cancelled.count("move:false") == 1, "rollback after mirror must return to original side");
        check(cancelled.events.get(cancelled.events.size() - 1).equals("finish"),
                "rollback animation must finish visibly");

        FakeTarget old = new FakeTarget();
        old.ready = false;
        TopBarSwapAnimation legacy = new TopBarSwapAnimation(old, false);
        legacy.steer(true, 300L);
        int before = old.events.size();
        legacy.steer(false, 300L); // reverse while previous fade is pending
        old.next();
        check(old.events.size() > before && old.events.contains("move:false"),
                "reverse steer must synchronously land original side");
        check(!legacy.steering(), "reverse steer settles immediately when not ready");
        System.out.println("TopBarSwapSteering checks passed");
    }
}
