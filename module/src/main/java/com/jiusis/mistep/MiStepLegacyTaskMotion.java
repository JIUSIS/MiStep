package com.jiusis.mistep;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Rect;
import android.view.animation.PathInterpolator;
import java.util.IdentityHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import de.robv.android.xposed.XposedHelpers;

/** 在两次同步稳态放置之间借出真实任务 leash 播放过渡动画（含翻边同伴横穿），不引入任何截图替身。 */
final class MiStepLegacyTaskMotion implements MiStepLegacyTaskTransfer.Motion {
    /** 翻边期间同步横穿至对侧副栏的真实同伴任务，保持同 taskId 与同 leash。 */
    static final class Peer {
        final LiveSwapGeometry.Task task;
        final Object controller;
        final Rect logicalBounds;
        final float oldScale;
        final float targetScale;
        Object leash;
        Object parent;

        Peer(LiveSwapGeometry.Task task, Object controller, Rect logicalBounds,
                float oldScale, float targetScale) {
            if (task == null || controller == null || logicalBounds == null)
                throw new IllegalArgumentException("legacy motion peer");
            this.task = task;
            this.controller = controller;
            this.logicalBounds = new Rect(logicalBounds.left, logicalBounds.top,
                    logicalBounds.right, logicalBounds.bottom);
            this.oldScale = oldScale;
            this.targetScale = targetScale;
        }
    }

    private static final IdentityHashMap<MiStepLegacyTaskMotion, Boolean> ACTIVE = new IdentityHashMap<>();
    static final long DURATION_MS = 300L;
    /** 尾段预提交：PathInterpolator 输出 0.99 约对应时间 78%，余量约 60–75ms。 */
    static final float PRECOMMIT_VALUE = 0.99f;
    /** 预排队 WCT：输出 0.82 约对应时间 33%（约 100ms）；更早（0.60/0.45）实测会在动画中段触发真实角色重排而错位。 */
    static final float PREQUEUE_VALUE = 0.82f;

    /** 防止动画借出同伴副任务期间异步 retained 表面修复将其提前拉回旧 TaskView。 */
    static boolean isBorrowingPeer(Object controller, int taskId, Object token) {
        if (controller == null || token == null) return false;
        synchronized (ACTIVE) {
            for (MiStepLegacyTaskMotion motion : ACTIVE.keySet()) {
                if (!motion.borrowingPeers) continue;
                for (Peer peer : motion.peers) {
                    if (peer.controller == controller && peer.task.id == taskId
                            && peer.task.token.equals(token)) return true;
                }
            }
        }
        return false;
    }

    private final Object host;
    private final int baseCount;
    private final LiveSwapGeometry.Task[] tasks;
    private final Peer[] peers;
    private final LiveSwapGeometry.Affine[] content;
    private final Object[] cellBackgrounds;
    private final Object sideContainer;
    private final Object backdrop;
    private final boolean hideSideOnFinish;
    private final boolean flip;
    private final Rect clipRect;
    private Object[] leashes;
    private final Object[] parents;
    private ValueAnimator animator;
    private Consumer<Throwable> completion;
    private Consumer<Float> progress;
    private volatile boolean borrowingPeers;

    MiStepLegacyTaskMotion(Object host, LiveSwapGeometry.Task outgoing, LiveSwapGeometry.Task incoming) {
        this(host, outgoing, incoming, null, null, null, false, null);
    }

    MiStepLegacyTaskMotion(Object host, LiveSwapGeometry.Task outgoing, LiveSwapGeometry.Task incoming,
            Object cellBackground, Object sideContainer, Object backdrop,
            boolean hideSideOnFinish, Rect clipRect) {
        this(host, outgoing, incoming, null,
                cellBackground == null ? null : new Object[]{cellBackground},
                sideContainer, backdrop, hideSideOnFinish, false, clipRect);
    }

    MiStepLegacyTaskMotion(Object host, LiveSwapGeometry.Task outgoing, LiveSwapGeometry.Task incoming,
            Peer[] peers, Object[] cellBackgrounds, Object sideContainer, Object backdrop,
            boolean hideSideOnFinish, boolean flip, Rect clipRect) {
        if (!MiStepLegacyTaskTransfer.valid(host) || (outgoing == null && incoming == null))
            throw new IllegalArgumentException("legacy motion surfaces");
        this.host = host;
        this.peers = peers == null ? new Peer[0] : peers.clone();
        this.cellBackgrounds = cellBackgrounds == null ? new Object[0] : cellBackgrounds.clone();
        this.sideContainer = sideContainer;
        this.backdrop = backdrop;
        this.hideSideOnFinish = hideSideOnFinish;
        this.flip = flip;
        this.clipRect = clipRect == null ? null : new Rect(clipRect.left, clipRect.top, clipRect.right, clipRect.bottom);
        this.baseCount = (outgoing != null ? 1 : 0) + (incoming != null ? 1 : 0);
        tasks = new LiveSwapGeometry.Task[baseCount + this.peers.length];
        int idx = 0;
        if (outgoing != null) tasks[idx++] = outgoing;
        if (incoming != null) tasks[idx++] = incoming;
        for (Peer peer : this.peers) {
            if (peer == null) throw new IllegalArgumentException("null legacy motion peer");
            tasks[idx++] = peer.task;
        }
        content = new LiveSwapGeometry.Affine[tasks.length];
        parents = new Object[tasks.length];
        java.util.Arrays.fill(content, LiveSwapGeometry.Affine.identity());
    }

    private static Object resolvePeerLeash(Peer peer, boolean initial) {
        Object organizer = XposedHelpers.getObjectField(peer.controller, "mTaskOrganizer");
        Object appeared = XposedHelpers.callMethod(
                XposedHelpers.getObjectField(organizer, "mTasks"), "get", peer.task.id);
        if (appeared == null) throw new IllegalStateException("legacy peer disappeared task=" + peer.task.id);
        Object info = XposedHelpers.callMethod(appeared, "getTaskInfo");
        if (info == null || XposedHelpers.getIntField(info, "taskId") != peer.task.id
                || !peer.task.token.equals(XposedHelpers.getObjectField(info, "token"))
                || XposedHelpers.getIntField(info, "displayId") != 0
                || !Integer.valueOf(6).equals(XposedHelpers.callMethod(info, "getWindowingMode"))
                || !Integer.valueOf(1).equals(XposedHelpers.callMethod(info, "getActivityType"))
                || Boolean.TRUE.equals(XposedHelpers.callMethod(info, "hasParentTask"))
                || XposedHelpers.callMethod(organizer, "getTaskListener", info, false) != peer.controller
                || !peer.task.token.equals(XposedHelpers.getObjectField(peer.controller, "mTaskToken")))
            throw new IllegalStateException("legacy peer identity or owner changed task=" + peer.task.id);
        Object leash = XposedHelpers.callMethod(appeared, "getLeash");
        Object parent = MiStepLegacyTaskTransfer.surface(peer.controller);
        if (!MiStepLegacyTaskTransfer.valid(leash) || !MiStepLegacyTaskTransfer.valid(parent)
                || !Boolean.TRUE.equals(XposedHelpers.getObjectField(peer.controller, "mSurfaceCreated")))
            throw new IllegalStateException("legacy peer surface unavailable task=" + peer.task.id);
        if (!initial && peer.leash != null && !XposedHelpers.callMethod(peer.leash, "getLayerId")
                .equals(XposedHelpers.callMethod(leash, "getLayerId")))
            throw new IllegalStateException("legacy peer leash changed task=" + peer.task.id);
        peer.leash = leash;
        peer.parent = parent;
        return leash;
    }

    @Override public boolean peersCurrent() {
        if (peers.length == 0) return true;
        try {
            for (Peer peer : peers) resolvePeerLeash(peer, false);
            return true;
        } catch (Throwable changed) {
            return false;
        }
    }

    @Override public void stage(Object transaction, Object outgoingLeash, Object incomingLeash) {
        int supplied = (outgoingLeash != null ? 1 : 0) + (incomingLeash != null ? 1 : 0);
        if (supplied != baseCount) throw new IllegalStateException("legacy motion task set changed");
        // 先无副作用校验全部同伴任务，任一失败时不改动任何 Surface 父层。
        Object[] resolved = new Object[tasks.length];
        int idx = 0;
        if (outgoingLeash != null) resolved[idx++] = outgoingLeash;
        if (incomingLeash != null) resolved[idx++] = incomingLeash;
        for (Peer peer : peers) resolved[idx++] = resolvePeerLeash(peer, true);
        leashes = resolved;
        for (int i = 0; i < leashes.length; i++) {
            try {
                Object builder = ShellCompat.construct(Class.forName("android.view.SurfaceControl$Builder"));
                XposedHelpers.callMethod(builder, "setName", "MiStep legacy motion task=" + tasks[i].id);
                XposedHelpers.callMethod(builder, "setContainerLayer");
                XposedHelpers.callMethod(builder, "setParent", host);
                parents[i] = XposedHelpers.callMethod(builder, "build");
            } catch (ReflectiveOperationException failed) { throw new IllegalStateException(failed); }
            // 同伴副任务置顶于主/副交换对之上，避免正在原地放大的不透明主应用在横穿过程中遮挡同伴。
            int layer = i >= baseCount ? (baseCount + 2 + (i - baseCount)) : (baseCount - i + 1);
            XposedHelpers.callMethod(transaction, "show", parents[i]);
            XposedHelpers.callMethod(transaction, "setLayer", parents[i], layer);
            if (clipRect != null) {
                // 限制在顶栏下沿以下，避免任务过渡层越界覆盖顶部控制中心与快捷栏。
                XposedHelpers.callMethod(transaction, "setPosition", parents[i], 0f, 0f);
                XposedHelpers.callMethod(transaction, "setWindowCrop", parents[i], clipRect);
            }
            XposedHelpers.callMethod(transaction, "reparent", leashes[i], parents[i]);
        }
        // 起飞同一事务隐藏旧副格实色托底（及升主离格后的 SurfaceView 容器），使底层壁纸与空槽 '+' 即刻自然透出。
        for (Object bg : cellBackgrounds) {
            if (MiStepLegacyTaskTransfer.valid(bg)) XposedHelpers.callMethod(transaction, "hide", bg);
        }
        if (hideSideOnFinish && MiStepLegacyTaskTransfer.valid(sideContainer))
            XposedHelpers.callMethod(transaction, "hide", sideContainer);
        if (backdrop != null)
            XposedHelpers.callMethod(backdrop, "stage", transaction, false, false, flip);
        if (peers.length > 0) {
            borrowingPeers = true;
            synchronized (ACTIVE) { ACTIVE.put(this, Boolean.TRUE); }
        }
        paint(transaction, 0f);
    }

    @Override public void play(BooleanSupplier current, Consumer<Throwable> finished) {
        completion = finished;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(DURATION_MS);
        animator.setInterpolator(new PathInterpolator(.34f, .69f, .1f, 1f));
        animator.addUpdateListener(value -> {
            Object transaction = null;
            try {
                if (!current.getAsBoolean()) throw new IllegalStateException("legacy motion cancelled");
                transaction = ShellCompat.construct(Class.forName("android.view.SurfaceControl$Transaction"));
                float fraction = (Float) value.getAnimatedValue();
                paint(transaction, fraction);
                XposedHelpers.callMethod(transaction, "apply");
                Consumer<Float> listener = progress;
                if (listener != null) listener.accept(fraction);
            } catch (Throwable failed) {
                complete(failed);
            } finally {
                if (transaction != null) XposedHelpers.callMethod(transaction, "close");
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { complete(null); }
        });
        animator.start();
    }

    @Override public void setProgress(Consumer<Float> listener) { progress = listener; }

    private void paint(Object transaction, float fraction) {
        if (!MiStepLegacyTaskTransfer.valid(host))
            throw new IllegalStateException("legacy animation Host surface lost");
        LiveSwapGeometry.Frame[] frames = LiveSwapGeometry.frames(
                tasks, LiveSwapGeometry.Affine.identity(), content, fraction);
        for (int i = 0; i < frames.length; i++) {
            Object leash = leashes[i];
            if (!MiStepLegacyTaskTransfer.valid(leash))
                throw new IllegalStateException("legacy animation task surface lost");
            LiveSwapGeometry.Affine local = frames[i].local;
            XposedHelpers.callMethod(transaction, "setMatrix", leash,
                    (float) local.a, (float) local.b, (float) local.c, (float) local.d);
            XposedHelpers.callMethod(transaction, "setPosition", leash, (float) local.x, (float) local.y);
            XposedHelpers.callMethod(transaction, "setWindowCrop", leash,
                    new Rect(0, 0, tasks[i].bufferWidth, tasks[i].bufferHeight));
            XposedHelpers.callMethod(transaction, "setAlpha", leash, 1f);
            XposedHelpers.callMethod(transaction, "show", leash);
        }
    }

    private void complete(Throwable error) {
        Consumer<Throwable> finished = completion;
        completion = null;
        cancel();
        if (finished != null) finished.accept(error);
    }

    private void clearBorrowingPeers() {
        borrowingPeers = false;
        synchronized (ACTIVE) { ACTIVE.remove(this); }
    }

    @Override public void cancel() {
        completion = null;
        ValueAnimator running = animator;
        animator = null;
        if (running != null) {
            running.removeAllUpdateListeners();
            running.removeAllListeners();
            running.cancel();
        }
    }

    @Override public void restore(Object transaction) {
        restore(transaction, false);
    }

    @Override public void restore(Object transaction, boolean rollback) {
        clearBorrowingPeers();
        // 先将同步横穿的同伴副任务归还至各自新侧（或回滚后的原侧）TaskView SurfaceControl，再移除临时容器。
        for (Peer peer : peers) {
            Object leash = peer.leash;
            if (!MiStepLegacyTaskTransfer.valid(leash)) continue;
            Object parent = MiStepLegacyTaskTransfer.surface(peer.controller);
            if (!MiStepLegacyTaskTransfer.valid(parent)) parent = peer.parent;
            if (!MiStepLegacyTaskTransfer.valid(parent)) continue;
            float scale = rollback ? peer.oldScale : peer.targetScale;
            MiStepLegacyTaskTransfer.place(transaction, leash, parent, peer.logicalBounds, scale);
            XposedHelpers.callMethod(transaction, "setLayer", leash, 0);
        }
        for (Object parent : parents) if (MiStepLegacyTaskTransfer.valid(parent))
            XposedHelpers.callMethod(transaction, "remove", parent);
        for (Object bg : cellBackgrounds) {
            if (MiStepLegacyTaskTransfer.valid(bg)) {
                XposedHelpers.callMethod(transaction,
                        (!hideSideOnFinish || rollback) ? "show" : "hide", bg);
            }
        }
        if (hideSideOnFinish && rollback && MiStepLegacyTaskTransfer.valid(sideContainer))
            XposedHelpers.callMethod(transaction, "show", sideContainer);
        if (backdrop != null)
            XposedHelpers.callMethod(backdrop, "stage", transaction, true, rollback, flip);
    }

    @Override public void close() {
        clearBorrowingPeers();
        for (int i = 0; i < parents.length; i++) {
            if (parents[i] != null) XposedHelpers.callMethod(parents[i], "release");
            parents[i] = null;
        }
        for (Peer peer : peers) {
            peer.leash = null;
            peer.parent = null;
        }
        leashes = null;
    }
}
