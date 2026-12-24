package com.jiusis.mistep;

final class MiStepNavigationPolicy {
    /** 抬手后保留的收尾窗口：MIUI 会在撤回后补发 homekey。 */
    static final long HOLD_TAIL_MS = 1_200L;

    private MiStepNavigationPolicy() {}

    /**
     * HyperOS 2/3/4 全面屏手势大退回桌面与三键 Home 均会派发 homekey 广播；
     * MiStep 作为 SystemUI 系统级工作区常驻，不得由任何系统导航广播自动退出。
     */
    static boolean shouldSuspend(String reason) {
        return false;
    }

    /** 需要交由宿主处理的系统导航广播（覆盖 HyperOS 2/3/4 手势与多任务路径）。 */
    static boolean isNavigationEvent(String reason) {
        return "homekey".equals(reason)
                || "fs_gesture".equals(reason)
                || "gestureNav".equals(reason)
                || "recentapps".equals(reason);
    }

    /** 全面屏手势按住态：有触摸流时按住不超时；没有触摸流时退回 2 秒保守窗口。 */
    static final class GestureHold {
        private static final long FALLBACK_MS = 2_000L;
        private long epoch = -1;
        private boolean pressed, hasTouch, fingerDown, hasGesture;
        private long gestureAt, releasedAt;

        /**
         * 新的 fs_gesture / gestureNav：每次都以本次广播重新计时。
         * 只有这一拍手指确实按在屏幕上，才算按住态。
         */
        void begin(long sceneEpoch, long now) {
            epoch = sceneEpoch;
            hasGesture = true;
            gestureAt = now;
            pressed = fingerDown;
            hasTouch = fingerDown;
            releasedAt = 0;
        }

        /**
         * 触摸按下：只记手指在屏。上一轮残留的手势状态必须清掉，
         * 否则普通点一下屏幕会复活旧手势、把随后的独立 Home 键吞掉。
         */
        void down(long sceneEpoch, long now) {
            fingerDown = true;
            epoch = -1;
            hasGesture = false;
            hasTouch = false;
            pressed = false;
            gestureAt = 0;
            releasedAt = 0;
        }

        /** 抬手或取消：进入收尾窗口。 */
        void up(long now) {
            fingerDown = false;
            if (!pressed) return;
            pressed = false;
            releasedAt = now;
        }

        /** recentapps 只推进收尾窗口，不清除按住态。 */
        void recents(long now) {
            if (!hasGesture) return;
            if (!pressed) releasedAt = now;
        }

        /** 场景 epoch 变化才清空。 */
        void sync(long sceneEpoch) {
            if (epoch != sceneEpoch) clear();
        }

        void clear() {
            epoch = -1;
            pressed = hasTouch = fingerDown = hasGesture = false;
            gestureAt = releasedAt = 0;
        }

        /** 有真实触摸证据：手指按着，或抬手后收尾窗口内。 */
        boolean touchHeld(long sceneEpoch, long now) {
            return hasTouch && holding(sceneEpoch, now);
        }

        /** 按住期间或抬手后 1200ms 内为真；没有触摸流时退回 2 秒保守窗口。 */
        boolean holding(long sceneEpoch, long now) {
            if (epoch < 0 || epoch != sceneEpoch || !hasGesture || now < 0) return false;
            if (pressed) return true;
            if (hasTouch) return releasedAt > 0 && now >= releasedAt - 50
                    && now - releasedAt <= HOLD_TAIL_MS;
            return now >= gestureAt - 50 && now - gestureAt <= FALLBACK_MS;
        }
    }

    /**
     * 手势按住/收尾窗口内的 homekey 补发：主区有真实应用时直接忽略，保留工作区。
     */
    static boolean ignoreHeldHome(boolean active, boolean holding, boolean hasMainTask) {
        return active && holding && hasMainTask;
    }

    /** 空桌面：只有真实触摸证据（手指按着/刚抬手）才拦下补发，避免吞掉之后的独立 Home。 */
    static boolean retainHeldEmptyHome(boolean active, boolean touchHeld) {
        return active && touchHeld;
    }

    /** Only a gesture which began on the empty main Home may become overview. */
    static final class EmptyMainGesture {
        private long epoch, started;
        private boolean pending;
        private long overviewAt;
        private boolean overviewRequested;

        void begin(long sceneEpoch, long now, boolean emptyHome) {
            epoch = sceneEpoch;
            started = now;
            pending = emptyHome;
            overviewRequested = false;
        }

        /** 按住期间不设时限；只有抬手后才按 2 秒窗口判断。 */
        boolean consume(long sceneEpoch, long now, boolean holding) {
            boolean matches = pending && epoch == sceneEpoch && now >= started
                    && (holding || now - started <= 2000L);
            pending = false;
            return matches;
        }

        boolean consume(long sceneEpoch, long now) { return consume(sceneEpoch, now, false); }

        void requested(long now) { overviewAt = now; overviewRequested = true; }

        boolean duplicateHome(long sceneEpoch, long now) {
            return overviewRequested && epoch == sceneEpoch
                    && now >= overviewAt && now - overviewAt <= 750L;
        }

        void clear() { pending = false; }
    }
}
