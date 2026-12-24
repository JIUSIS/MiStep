package com.jiusis.mistep;

/** Dims buttons before their layout changes, then fades in only the latest side. */
final class TopBarSwapAnimation {
    /** Steer only dips to a faint ghost: never fully blank while the icons change sides. */
    static final float STEER_DIP = 0.2f;
    interface Target {
        boolean ready();
        void cancel();
        void fade(float alpha, long duration, Runnable finished);
        void move(boolean right, Runnable laidOut);
        void finish();
    }
    private final Target target;
    private boolean right;
    private int generation;
    private boolean steering;
    private boolean steeringTarget;
    private boolean steeringMoved;
    private boolean steeringConfirmed;
    private boolean steeringSettled;

    TopBarSwapAnimation(Target target, boolean right) { this.target = target; this.right = right; }

    void setRight(boolean next) {
        if (steeringSettled && steeringTarget == next) return;
        steering = false;
        steeringMoved = false;
        steeringConfirmed = false;
        steeringSettled = false;
        int ticket = ++generation;
        target.cancel();
        if (!target.ready()) { right = next; target.move(next, null); target.finish(); return; }
        if (right == next) { fadeIn(ticket); return; }
        target.fade(0f, 90, () -> {
            if (ticket != generation) return;
            right = next;
            target.move(next, () -> { if (ticket == generation) fadeIn(ticket); });
        });
    }

    private void fadeIn(int ticket) {
        target.fade(1f, 150, () -> { if (ticket == generation) target.finish(); });
    }

    void settle(boolean next) {
        steering = false;
        steeringMoved = false;
        steeringConfirmed = false;
        steeringSettled = false;
        ++generation;
        target.cancel();
        right = next;
        target.move(next, null);
        target.finish();
    }

    /** 与一次 300ms 翻边同拍地镜像顶栏，落位确认时不再重播。 */
    void steer(boolean next, long totalMs) {
        int ticket = ++generation;
        target.cancel();
        steering = true;
        steeringTarget = next;
        steeringMoved = false;
        steeringConfirmed = false;
        steeringSettled = false;
        if (!target.ready()) {
            right = next;
            steeringMoved = true;
            target.move(next, null);
            target.finish();
            steering = false;
            steeringSettled = true;
            return;
        }
        final long start = System.nanoTime();
        final long total = Math.max(1L, totalMs);
        long out = Math.max(1L, Math.min(total / 3L, 110L));
        // 中段只压到微透而不落到全隐，布局等待期间胶囊始终保有可辨的按钮轮廓。
        target.fade(STEER_DIP, out, () -> {
            if (ticket != generation || !steering) return;
            right = next;
            steeringMoved = true;
            target.move(next, () -> {
                if (ticket != generation || !steering) return;
                long elapsed = Math.max(0L, (System.nanoTime() - start) / 1_000_000L);
                long remaining = Math.max(1L, total - elapsed);
                target.fade(1f, remaining, () -> {
                    if (ticket != generation || !steering) return;
                    steering = false;
                    steeringSettled = true;
                    target.finish();
                });
            });
        });
    }

    /** applyMainLayout 已到同一目标：保留当前同拍淡入，不启动第二轮。 */
    void confirm(boolean next) {
        if ((steering || steeringSettled) && next == steeringTarget) {
            if (steeringSettled) return;
            steeringConfirmed = true;
            if (!steeringMoved && target.ready()) {
                // 淡出尚未到中点时就收到确认：立即停在目标，避免落位后再等一段淡出。
                int ticket = ++generation;
                target.cancel();
                right = next;
                steeringMoved = true;
                target.move(next, () -> {
                    if (ticket != generation) return;
                    right = next;
                    target.fade(1f, 0L, () -> {
                        if (ticket != generation) return;
                        steering = false;
                        steeringSettled = true;
                        target.finish();
                    });
                });
            }
            return;
        }
        setRight(next);
    }

    /** 翻边取消/回滚：若顶栏已镜像则柔和回原侧；未镜像则直接淡回可见。 */
    void revert(boolean original) {
        int ticket = ++generation;
        target.cancel();
        boolean moved = steeringMoved;
        steering = false;
        steeringMoved = false;
        steeringConfirmed = false;
        steeringSettled = false;
        if (!moved) {
            right = original;
            target.fade(1f, 120L, () -> { if (ticket == generation) target.finish(); });
            return;
        }
        target.fade(0f, 80L, () -> {
            if (ticket != generation) return;
            right = original;
            target.move(original, () -> {
                if (ticket != generation) return;
                target.fade(1f, 120L, () -> { if (ticket == generation) target.finish(); });
            });
        });
    }

    boolean steering() { return steering; }
    boolean steeringMoved() { return steeringMoved; }
}
