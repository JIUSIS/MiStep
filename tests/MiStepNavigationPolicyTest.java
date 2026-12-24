package com.jiusis.mistep;

/** 导航策略：全面屏手势按住态、收尾窗口与 homekey 补发豁免。 */
public final class MiStepNavigationPolicyTest {
    private static int checks;

    private static void expect(boolean expected, String reason) {
        checks++;
        boolean actual = MiStepNavigationPolicy.shouldSuspend(reason);
        if (actual != expected) {
            throw new AssertionError("reason=" + reason
                    + " expected=" + expected + " actual=" + actual);
        }
    }

    private static void check(boolean value, String name) {
        checks++;
        if (!value) throw new AssertionError(name);
    }

    public static void main(String[] args) {
        // HyperOS 2/3/4 所有系统导航广播均不得自动退出工作区。
        expect(false, "homekey");
        expect(false, "fs_gesture");
        expect(false, "recentapps");
        expect(false, "gestureNav");
        expect(false, "dream");
        expect(false, "assist");
        expect(false, "back");
        expect(false, null);
        expect(false, "HOMEKEY");

        // OS2/3/4 导航事件识别（用于横屏挂起恢复与空桌面手势联动）。
        check(MiStepNavigationPolicy.isNavigationEvent("homekey"), "homekey routed");
        check(MiStepNavigationPolicy.isNavigationEvent("fs_gesture"), "fs_gesture routed");
        check(MiStepNavigationPolicy.isNavigationEvent("gestureNav"), "gestureNav routed");
        check(MiStepNavigationPolicy.isNavigationEvent("recentapps"), "recentapps routed");
        check(!MiStepNavigationPolicy.isNavigationEvent("dream"), "dream ignored");
        check(!MiStepNavigationPolicy.isNavigationEvent("assist"), "assist ignored");
        check(!MiStepNavigationPolicy.isNavigationEvent("HOMEKEY"), "case-sensitive navigation event");
        check(!MiStepNavigationPolicy.isNavigationEvent(null), "null navigation event");
        check(NativeLandscapePolicy.shouldRestoreFromHome(true, true, "homekey"),
                "landscape suspended workspace still restores on homekey");

        hold();
        staleGesture();
        emptyMainGesture();
        System.out.println("MiStepNavigationPolicy: " + checks + " checks passed");
    }

    /** 手指先按下，手势广播后到：按住 3 秒也不超时。 */
    private static void hold() {
        long epoch = 7;
        MiStepNavigationPolicy.GestureHold hold = new MiStepNavigationPolicy.GestureHold();

        hold.down(epoch, 900);
        hold.begin(epoch, 1_000);
        check(hold.holding(epoch, 4_000), "holding never times out while the finger is down");
        check(hold.touchHeld(epoch, 4_000), "held gesture has touch evidence");
        check(MiStepNavigationPolicy.ignoreHeldHome(true, hold.holding(epoch, 4_000), true),
                "main task keeps the workspace regardless of hold duration");

        hold.up(4_010);
        check(hold.holding(epoch, 5_000), "released gesture keeps a short tail window");
        check(MiStepNavigationPolicy.ignoreHeldHome(true, hold.holding(epoch, 5_000), true),
                "follow-up homekey inside the tail window is ignored");
        check(!hold.holding(epoch, 4_010 + MiStepNavigationPolicy.HOLD_TAIL_MS + 1),
                "tail window expires");
        check(!MiStepNavigationPolicy.ignoreHeldHome(true,
                hold.holding(epoch, 4_010 + MiStepNavigationPolicy.HOLD_TAIL_MS + 1), true),
                "expired hold does not swallow a plain homekey");

        // 同场景第二次拉后台：新的 fs_gesture 重新计时，按住 3 秒仍有效。
        MiStepNavigationPolicy.GestureHold again = new MiStepNavigationPolicy.GestureHold();
        again.down(epoch, 10_000);
        again.begin(epoch, 10_000);
        again.up(10_100);
        again.down(epoch, 13_000);
        again.begin(epoch, 13_010);
        check(again.holding(epoch, 16_100), "a second gesture in the same scene is still valid");

        // 没有前置 fs_gesture 的直接 homekey（如 HyperOS 2/3/4 快速底部大退）：同样不得退出工作区。
        MiStepNavigationPolicy.GestureHold idle = new MiStepNavigationPolicy.GestureHold();
        idle.down(epoch, 20_000);
        check(!MiStepNavigationPolicy.retainHeldEmptyHome(true, idle.touchHeld(epoch, 20_000)),
                "touch alone (no fs_gesture) does not create a hold");
        check(!MiStepNavigationPolicy.shouldSuspend("homekey"),
                "direct homekey keeps workspace active");

        // recentapps 不清按住态，场景 epoch 变化才清空。
        MiStepNavigationPolicy.GestureHold recents = new MiStepNavigationPolicy.GestureHold();
        recents.down(epoch, 30_000);
        recents.begin(epoch, 30_000);
        recents.recents(30_200);
        check(recents.holding(epoch, 30_300), "recentapps keeps the held state");
        recents.sync(epoch + 1);
        check(!recents.holding(epoch, 30_300), "a new scene epoch clears the hold");
        check(!recents.holding(epoch + 1, 30_300), "the new epoch has no gesture yet");
    }

    /** 上一次手势残留 + 普通点击 + 独立 Home 必须退出。 */
    private static void staleGesture() {
        long epoch = 11;
        MiStepNavigationPolicy.GestureHold hold = new MiStepNavigationPolicy.GestureHold();
        hold.down(epoch, 1_000);
        hold.begin(epoch, 1_000);
        hold.up(1_100);
        check(hold.holding(epoch, 1_500), "completed gesture holds a short tail");

        // 2 秒后普通点一下屏幕：必须清掉上一轮手势，不能复活旧上限。
        hold.down(epoch, 3_600);
        check(!hold.holding(epoch, 3_600), "a plain tap clears the previous gesture");
        check(!hold.touchHeld(epoch, 3_600), "a plain tap is not a held gesture");
        hold.up(3_650);
        check(!hold.holding(epoch, 3_700), "after the tap no hold survives");
        check(!MiStepNavigationPolicy.ignoreHeldHome(true, hold.holding(epoch, 3_700), true),
                "plain tap clears held home tracking");
        check(!MiStepNavigationPolicy.shouldSuspend("homekey"),
                "homekey after a plain tap still keeps workspace active");
    }

    private static void emptyMainGesture() {
        long epoch = 3;
        MiStepNavigationPolicy.EmptyMainGesture gesture = new MiStepNavigationPolicy.EmptyMainGesture();
        gesture.begin(epoch, 1_000, true);
        check(gesture.consume(epoch, 1_800, true), "held empty-main gesture is accepted without a timer");
        check(!gesture.consume(epoch, 1_900, true), "a gesture is consumed once");

        gesture.begin(epoch, 1_000, true);
        check(gesture.consume(epoch, 3_500, true), "hold bypasses the two-second window");
        gesture.begin(epoch, 1_000, true);
        check(!gesture.consume(epoch, 3_500, false), "released gesture still honours the two-second window");
        gesture.begin(epoch, 1_000, true);
        check(gesture.consume(epoch, 2_500), "legacy two-argument consume keeps working");
    }
}
