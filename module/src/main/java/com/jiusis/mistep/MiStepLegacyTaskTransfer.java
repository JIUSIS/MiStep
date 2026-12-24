package com.jiusis.mistep;

import android.graphics.Rect;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import de.robv.android.xposed.XposedHelpers;

/** The non-Transitions Shell owns all tasks; only exact taskId listener entries move. */
final class MiStepLegacyTaskTransfer {
    interface Motion {
        void stage(Object transaction, Object outgoingLeash, Object incomingLeash);
        void play(BooleanSupplier current, Consumer<Throwable> completion);
        default void setProgress(Consumer<Float> progress) {}
        void cancel();
        default boolean peersCurrent() { return true; }
        default void restore(Object transaction) {}
        default void restore(Object transaction, boolean rollback) { restore(transaction); }
        default void close() {}
    }

    static final class Key {
        final int id, user;
        final Object token;

        Key(int id, int user, Object token) {
            if (id < 0 || user < 0 || token == null) throw new IllegalArgumentException("task identity");
            this.id = id;
            this.user = user;
            this.token = token;
        }

        boolean matches(Object info) {
            return info != null && id == XposedHelpers.getIntField(info, "taskId")
                    && user == XposedHelpers.getIntField(info, "userId")
                    && XposedHelpers.getIntField(info, "displayId") == 0
                    && token.equals(field(info, "token"))
                    && Boolean.FALSE.equals(call(info, "hasParentTask"))
                    && Integer.valueOf(1).equals(call(info, "getActivityType"));
        }
    }

    static final class Result {
        final boolean committed, original, submitted, animated;
        final String detail;

        Result(boolean committed, boolean original, boolean submitted, String detail) {
            this(committed, original, submitted, false, detail);
        }

        Result(boolean committed, boolean original, boolean submitted, boolean animated, String detail) {
            this.committed = committed;
            this.original = original;
            this.submitted = submitted;
            this.animated = animated;
            this.detail = detail;
        }
    }

    private static final class Row {
        final Object info, leash;
        Row(Object info, Object leash) { this.info = info; this.leash = leash; }
    }

    private static final class SurfaceScope {
        final Object nativeTx, queue, sync;
        SurfaceScope(Object nativeTx, Object queue, Object sync) {
            this.nativeTx = nativeTx;
            this.queue = queue;
            this.sync = sync;
        }
    }

    // Access is on the Shell executor. The scope is only around native callbacks for these two tasks.
    private static final ThreadLocal<SurfaceScope> surfaceScope = new ThreadLocal<>();
    private static final Map<Object, Map<Integer, Key>> fullscreenPins = new IdentityHashMap<>();
    static volatile Consumer<String> sTrace;

    private static void trace(String message) {
        Consumer<String> sink = sTrace;
        if (sink != null) sink.accept(message);
    }

    private final Object view, organizer, queue, lock, listeners, fullscreen, display;
    private boolean hideOutgoing;
    private final Key outgoing, incoming;
    private final int outgoingMode;
    private final Rect bounds;
    private final float scale;
    private final Object wct, undo;
    private final Function<Key, Object> coreInfo;
    private final BooleanSupplier current;
    private final Executor later, afterCommit;
    private final BiConsumer<Object, Object> stageFullscreen;
    private final Motion motion;
    /** 可选的提交前宿主同步门禁（例如收纳隐藏 '+' 或翻边同步切宿主布局与 WMS 缩放）。 */
    private final Consumer<Consumer<Boolean>> beforeCommit;
    /** 可选的回滚前同步门禁（已提交 WCT 后取消/失败时先将宿主布局与 WMS 缩放还原回原侧）。 */
    private final Consumer<Consumer<Boolean>> beforeRollback;
    /** 可选的原子事务收尾钩子（作为最后写入者将 WMS finishReplay 合并入同一 SurfaceControl.Transaction）。 */
    private final BiConsumer<Object, Boolean> onSurfaceCommit;
    private final Consumer<Result> complete;
    private final AtomicBoolean done = new AtomicBoolean();
    private boolean submitted, rollingBack, borrowed, motionStarted;
    private boolean queuedEarly;
    private Object animatedOutgoing, animatedIncoming;

    MiStepLegacyTaskTransfer(Object view, Key outgoing, int outgoingMode, Key incoming,
            Rect bounds, float scale, Object wct, Object undo, Function<Key, Object> coreInfo,
            BooleanSupplier current, Executor later, Executor afterCommit,
            BiConsumer<Object, Object> stageFullscreen, Motion motion, Consumer<Result> complete) {
        this(view, outgoing, outgoingMode, incoming, bounds, scale, wct, undo, coreInfo,
                current, later, afterCommit, stageFullscreen, motion, null, null, null, complete);
    }

    MiStepLegacyTaskTransfer(Object view, Key outgoing, int outgoingMode, Key incoming,
            Rect bounds, float scale, Object wct, Object undo, Function<Key, Object> coreInfo,
            BooleanSupplier current, Executor later, Executor afterCommit,
            BiConsumer<Object, Object> stageFullscreen, Motion motion,
            Consumer<Consumer<Boolean>> beforeCommit, Consumer<Result> complete) {
        this(view, outgoing, outgoingMode, incoming, bounds, scale, wct, undo, coreInfo,
                current, later, afterCommit, stageFullscreen, motion, beforeCommit, null, null, complete);
    }

    MiStepLegacyTaskTransfer(Object view, Key outgoing, int outgoingMode, Key incoming,
            Rect bounds, float scale, Object wct, Object undo, Function<Key, Object> coreInfo,
            BooleanSupplier current, Executor later, Executor afterCommit,
            BiConsumer<Object, Object> stageFullscreen, Motion motion,
            Consumer<Consumer<Boolean>> beforeCommit,
            Consumer<Consumer<Boolean>> beforeRollback,
            BiConsumer<Object, Boolean> onSurfaceCommit,
            Consumer<Result> complete) {
        if (!ShellCompat.isLegacyTaskView(view) || (outgoing == null && incoming == null)
                || (incoming != null && outgoing != null && incoming.id == outgoing.id))
            throw new IllegalArgumentException("legacy task transfer");
        this.view = view;
        this.outgoing = outgoing;
        this.outgoingMode = outgoingMode;
        this.incoming = incoming;
        this.bounds = bounds;
        this.scale = scale;
        this.wct = wct;
        this.undo = undo;
        this.coreInfo = coreInfo;
        this.current = current;
        this.later = later;
        this.afterCommit = afterCommit;
        this.stageFullscreen = stageFullscreen;
        this.motion = motion;
        this.beforeCommit = beforeCommit;
        this.beforeRollback = beforeRollback;
        this.onSurfaceCommit = onSurfaceCommit;
        this.complete = complete;
        organizer = field(view, "mTaskOrganizer");
        queue = field(view, "mSyncQueue");
        lock = field(organizer, "mLock");
        listeners = field(organizer, "mTaskListeners");
        fullscreen = call(listeners, "get", -2);
        Object area = ShellCompat.rootArea(organizer);
        display = area == null ? null : ShellCompat.call(area, "getDisplayAreaLeash", 0);
        require(fullscreen != null && valid(display), "native fullscreen owner or display leash unavailable");
    }

    void start() {
        if (motion == null) submit(false, 0, null);
        else stageMotion(0);
    }

    /** 后台归还：与最终 WCT 同拍，在交出 surface 的同一事务直接 hide outgoing。 */
    void hideOutgoingOnReturn(boolean hide) { hideOutgoing = hide; }

    /** 尾段预排队最终 WCT：WM 角色重排与剩余动画并行；surface 交接仍等动画结束后 runInSync。 */
    void prequeue() {
        if (done.get() || rollingBack || queuedEarly || submitted) return;
        try {
            require(current.getAsBoolean(), "cancelled before prequeue");
            Object pending = field(queue, "mQueue");
            // 与 stageMotion/submit 相同：先 pending(mQueue)，后 organizer.lock。
            synchronized (pending) {
                if (field(queue, "mInFlight") != null || !((Collection<?>) pending).isEmpty()) {
                    trace("legacy wct zoom stage=prequeue skipped: queue busy");
                    return;
                }
                boolean pinned = false;
                synchronized (lock) {
                    confirmCore(outgoing, outgoingMode);
                    confirmCore(incoming, 1);
                    Row old = outgoingRow(), next = incomingRow();
                    require(!borrowed || sameMotionLeashes(old, next), "motion task leash changed before prequeue");
                    if (next != null) {
                        call(listeners, "put", incoming.id, fullscreen);
                        fullscreenPins.computeIfAbsent(organizer, unused -> new HashMap<>())
                                .put(incoming.id, incoming);
                        pinned = true;
                    }
                }
                try {
                    trace("legacy wct zoom stage=prequeue uptime=" + System.currentTimeMillis());
                    call(queue, "queue", wct);
                    queuedEarly = true;
                    submitted = true;
                } catch (Throwable enqueueFailed) {
                    if (pinned) synchronized (lock) {
                        removePin(incoming);
                    }
                    throw enqueueFailed;
                }
            }
        } catch (Throwable unavailable) {
            trace("legacy wct zoom stage=prequeue skipped: " + unavailable);
        }
    }

    private void stageMotion(int retry) {
        try {
            require(current.getAsBoolean(), "cancelled before motion");
            Object pending = field(queue, "mQueue");
            synchronized (pending) {
                if (waitForQueue(pending, retry, () -> stageMotion(retry + 1))) return;
                confirmCore(outgoing, outgoingMode);
                confirmCore(incoming, 1);
                ShellCompat.runLegacyInSync(view, tx -> {
                    try {
                        synchronized (lock) {
                            Row old = outgoingRow(), next = incomingRow();
                            animatedOutgoing = old == null ? null : old.leash;
                            animatedIncoming = next == null ? null : next.leash;
                            MiStepTransactionCommit.add(tx, afterCommit, this::playMotion);
                            borrowed = true;
                            motion.stage(tx, animatedOutgoing, animatedIncoming);
                        }
                    } catch (Throwable failed) { rollback(failed.toString()); }
                });
            }
        } catch (Throwable failed) { rollback(failed.toString()); }
    }

    private void playMotion() {
        if (done.get() || rollingBack) return;
        try {
            require(animationCurrent(), "source changed before motion");
            motionStarted = true;
            // Keep native visibility and ownership intact until the live leashes reach their targets.
            motion.play(this::animationCurrent, error -> {
                if (error != null) {
                    rollback(error.toString());
                    return;
                }
                if (beforeCommit == null) {
                    submit(false, 0, null);
                    return;
                }
                // 保持应用层位于宿主上方，待宿主隐藏空槽 '+' 并提交帧后再切回 TaskView。
                AtomicBoolean handed = new AtomicBoolean();
                try {
                    beforeCommit.accept(ready -> afterCommit.execute(() -> {
                        if (!handed.compareAndSet(false, true) || done.get() || rollingBack) return;
                        if (Boolean.TRUE.equals(ready) && animationCurrent()) submit(false, 0, null);
                        else rollback("handoff frame refused");
                    }));
                } catch (Throwable failed) {
                    if (handed.compareAndSet(false, true)) rollback(failed.toString());
                }
            });
        } catch (Throwable failed) { rollback(failed.toString()); }
    }

    private boolean waitForQueue(Object pending, int retry, Runnable again) {
        if (field(queue, "mInFlight") == null && ((Collection<?>) pending).isEmpty()) return false;
        require(retry < 28, "legacy sync queue stayed busy");
        trace("legacy wct zoom stage=queueBusy retry=" + retry + " uptime="
                + System.currentTimeMillis());
        later.execute(again);
        return true;
    }

    private Row outgoingRow() {
        Object binding = field(view, "mTaskToken");
        if (outgoing == null) {
            require(binding == null, "destination occupied");
            return null;
        }
        Row old = row(outgoing);
        require((assigned(old) == view && owner(outgoing) == view && outgoing.token.equals(binding))
                || (outgoingMode == 1 && binding == null && assigned(old) == fullscreen),
                "side task listener changed");
        return old;
    }

    private Row incomingRow() {
        if (incoming == null) return null;
        Row src = row(incoming);
        require(mode(src.info) == 1 && assigned(src) == fullscreen
                && owner(incoming) == null && valid(surface(view))
                && Boolean.TRUE.equals(field(view, "mSurfaceCreated")),
                "source or destination changed before adoption");
        return src;
    }

    private boolean sameMotionLeashes(Row old, Row next) {
        return (old == null ? null : old.leash) == animatedOutgoing
                && (next == null ? null : next.leash) == animatedIncoming;
    }

    private void submit(boolean rollback, int retry, String cause) {
        try {
            if (!rollback) require(current.getAsBoolean(), "cancelled before submission");
            Object pending = field(queue, "mQueue");
            synchronized (pending) {
                if (!(queuedEarly && !rollback)
                        && waitForQueue(pending, retry, () -> submit(rollback, retry + 1, cause))) return;
                if (!rollback && !queuedEarly) {
                    confirmCore(outgoing, outgoingMode);
                    confirmCore(incoming, 1);
                    synchronized (lock) {
                        Row old = outgoingRow(), next = incomingRow();
                        require(!borrowed || sameMotionLeashes(old, next), "motion task leash changed");
                        if (next != null) {
                            // Keep native fullscreen ownership until the synchronized role change.
                            call(listeners, "put", incoming.id, fullscreen);
                            fullscreenPins.computeIfAbsent(organizer, unused -> new HashMap<>())
                                    .put(incoming.id, incoming);
                        }
                    }
                }
                boolean enqueued = false;
                try {
                    if (queuedEarly && !rollback) {
                        trace("legacy wct zoom stage=queueReused uptime=" + System.currentTimeMillis());
                    } else {
                        final long queuedAt = System.currentTimeMillis();
                        trace("legacy wct zoom stage=queueSend rollback=" + rollback + " retry=" + retry
                                + " uptime=" + queuedAt);
                        call(queue, "queue", rollback ? undo : wct);
                        enqueued = true;
                        submitted = true;
                    }
                    trace("legacy wct zoom stage=inSyncQueued uptime="
                            + System.currentTimeMillis());
                    ShellCompat.runLegacyInSync(view, tx -> ready(tx, rollback, cause));
                } catch (Throwable failed) {
                    if (!enqueued && !rollback && incoming != null)
                        synchronized (lock) { removePin(incoming); }
                    if (enqueued && !rollback) {
                        rollback(failed.toString());
                        return;
                    }
                    throw failed;
                }
            }
        } catch (Throwable failed) {
            if (!rollback) rollback(failed.toString());
            else recoverMotion(false, cause + "; rollback: " + failed);
        }
    }

    private void ready(Object tx, boolean rollback, String cause) {
        try {
            final long readyAt = System.currentTimeMillis();
            trace("legacy wct zoom stage=ready rollback=" + rollback + " uptime=" + readyAt);
            if (done.get() || rollingBack && !rollback) return;
            if (!rollback && !current.getAsBoolean()) throw new IllegalStateException("cancelled during sync");
            confirmCore(outgoing, rollback ? outgoingMode : 1);
            confirmCore(incoming, rollback ? 1 : 6);
            synchronized (lock) {
                Row old = outgoing == null ? null : row(outgoing);
                Row next = incoming == null ? null : row(incoming);
                Object parent = surface(view);
                if ((!rollback && next != null) || (rollback && old != null && outgoingMode == 6
                        && Boolean.TRUE.equals(field(view, "mSurfaceCreated"))))
                    require(valid(parent), "destination surface was lost");

                SurfaceScope previous = surfaceScope.get();
                surfaceScope.set(new SurfaceScope(field(view, "mTransaction"), queue, tx));
                try {
                    if (rollback) {
                        if (next != null) giveFullscreen(incoming, next, tx);
                        if (old != null) {
                            if (outgoingMode == 1) giveFullscreen(outgoing, old, tx);
                            else giveView(outgoing, old, parent, tx, false);
                        }
                    } else {
                        if (old != null) {
                            giveFullscreen(outgoing, old, tx);
                            if (hideOutgoing) {
                                trace("legacy wct zoom stage=backgroundHide task=" + outgoing.id
                                        + " uptime=" + System.currentTimeMillis());
                                call(tx, "hide", old.leash);
                            }
                            if (stageFullscreen != null) stageFullscreen.accept(tx, old.leash);
                        }
                        if (next != null) giveView(incoming, next, parent, tx, true);
                    }
                } finally {
                    if (previous == null) surfaceScope.remove();
                    else surfaceScope.set(previous);
                }
                if (borrowed) motion.restore(tx, rollback);
                if (onSurfaceCommit != null) onSurfaceCommit.accept(tx, rollback);
            }
            trace("legacy wct zoom stage=readyPrepared rollback=" + rollback + " elapsed="
                    + (System.currentTimeMillis() - readyAt) + " uptime="
                    + System.currentTimeMillis());
            MiStepTransactionCommit.add(tx, afterCommit, () -> {
                trace("legacy wct zoom stage=txCommitted rollback=" + rollback + " uptime="
                        + System.currentTimeMillis());
                if (done.get() || rollingBack && !rollback) return;
                if (!rollback && !current.getAsBoolean()) {
                    rollback("cancelled before final surface commit");
                } else finish(!rollback, rollback,
                        rollback ? cause : "native task and surface commit");
            });
        } catch (Throwable failed) {
            if (!rollback) rollback(failed.toString());
            else later.execute(() -> recoverMotion(false, cause + "; rollback: " + failed));
        }
    }

    private boolean animationCurrent() {
        if (done.get() || rollingBack || !current.getAsBoolean()) return false;
        try {
            synchronized (lock) {
                if (queuedEarly) {
                    // Final WCT 已在尾段提前排队：角色 mode 已经预期变化，仍校验同 task/同 leash。
                    if (outgoing != null && row(outgoing).leash != animatedOutgoing) return false;
                    if (incoming != null && row(incoming).leash != animatedIncoming) return false;
                    return motion == null || motion.peersCurrent();
                }
                Row old = outgoingRow(), next = incomingRow();
                return (old == null || mode(old.info) == outgoingMode) && sameMotionLeashes(old, next)
                        && (motion == null || motion.peersCurrent());
            }
        } catch (Throwable unavailable) { return false; }
    }

    private void rollback(String cause) {
        if (done.get() || rollingBack) return;
        rollingBack = true;
        if (motion != null) motion.cancel();
        if (submitted) {
            if (beforeRollback != null) {
                AtomicBoolean handed = new AtomicBoolean();
                Runnable proceed = () -> later.execute(() -> submit(true, 0, cause));
                try {
                    beforeRollback.accept(ignored -> afterCommit.execute(() -> {
                        if (handed.compareAndSet(false, true) && !done.get()) proceed.run();
                    }));
                } catch (Throwable failed) {
                    if (handed.compareAndSet(false, true) && !done.get()) proceed.run();
                }
            } else {
                later.execute(() -> submit(true, 0, cause));
            }
        } else if (borrowed || motionStarted) {
            if (beforeRollback != null) {
                AtomicBoolean handed = new AtomicBoolean();
                Runnable proceed = () -> later.execute(() -> {
                    if (submitted) submit(true, 0, cause);
                    else if (borrowed) recoverMotion(true, cause);
                    else finish(false, true, cause);
                });
                try {
                    beforeRollback.accept(ignored -> afterCommit.execute(() -> {
                        if (handed.compareAndSet(false, true) && !done.get()) proceed.run();
                    }));
                } catch (Throwable failed) {
                    if (handed.compareAndSet(false, true) && !done.get()) proceed.run();
                }
            } else if (borrowed) later.execute(() -> recoverMotion(true, cause));
            else finish(false, true, cause);
        } else finish(false, true, cause);
    }

    private void recoverMotion(boolean expectOriginal, String cause) {
        if (!borrowed) {
            finish(false, expectOriginal, cause);
            return;
        }
        try {
            ShellCompat.runLegacyInSync(view, tx -> {
                try {
                    final boolean original;
                    synchronized (lock) {
                        boolean old = restoreBorrowed(tx, outgoing, animatedOutgoing, outgoingMode);
                        boolean next = restoreBorrowed(tx, incoming, animatedIncoming, 1);
                        original = expectOriginal && old && next;
                        motion.restore(tx, true);
                        if (onSurfaceCommit != null) onSurfaceCommit.accept(tx, true);
                    }
                    MiStepTransactionCommit.add(tx, afterCommit, () -> finish(false, original, cause));
                } catch (Throwable failed) { finish(false, false, cause + "; restore: " + failed); }
            });
        } catch (Throwable failed) { finish(false, false, cause + "; restore: " + failed); }
    }

    private boolean restoreBorrowed(Object tx, Key key, Object leash, int originalMode) {
        if (key == null) return true;
        try {
            Row row = row(key);
            if (row.leash != leash) return false;
            Object assigned = assigned(row);
            if (assigned == fullscreen) place(tx, leash, display, null, 1f);
            else if (assigned == view && key.token.equals(field(view, "mTaskToken")))
                placeSide(tx, leash, surface(view), false);
            else return false;
            return mode(row.info) == originalMode;
        } catch (Throwable unavailable) { return false; }
    }

    private void giveFullscreen(Key key, Row row, Object tx) {
        Object owner = assigned(row);
        require(owner == view || owner == fullscreen, "unrelated fullscreen listener");
        if (owner == view) {
            require(key.token.equals(field(view, "mTaskToken")) && owner(key) == view,
                    "TaskView no longer owns this token");
            call(listeners, "put", key.id, fullscreen);
            ShellCompat.call(organizer, "updateTaskListenerIfNeeded", row.info, row.leash, view, fullscreen);
            require(field(view, "mTaskToken") == null, "TaskView did not clear native binding");
        }
        if (owner(key) == fullscreen) {
            if (mode(row.info) == 1) removePin(key);
            else fullscreenPins.computeIfAbsent(organizer, unused -> new HashMap<>()).put(key.id, key);
        }
        place(tx, row.leash, display, null, 1f);
    }

    private void giveView(Key key, Row row, Object parent, Object tx, boolean visible) {
        Object owner = assigned(row);
        require(owner == fullscreen || owner == view, "unrelated side listener");
        if (owner != view) {
            require(field(view, "mTaskToken") == null, "side controller is occupied");
            call(listeners, "put", key.id, view);
            removePin(key);
            ShellCompat.call(organizer, "updateTaskListenerIfNeeded", row.info, row.leash, owner, view);
        }
        require(key.token.equals(field(view, "mTaskToken")), "side listener did not bind task");
        placeSide(tx, row.leash, parent, visible);
    }

    private void placeSide(Object tx, Object leash, Object parent, boolean visible) {
        if (valid(parent) && Boolean.TRUE.equals(field(view, "mSurfaceCreated"))) {
            place(tx, leash, parent, bounds, scale);
            if (visible) call(tx, "show", parent);
        } else {
            require(!visible, "side parent unavailable");
            // The next native surfaceCreated will reattach this still-owned task.
            call(tx, "reparent", leash, null);
            call(tx, "hide", leash);
        }
    }

    private void confirmCore(Key key, int expected) {
        if (key == null) return;
        Object info = coreInfo.apply(key);
        require(key.matches(info) && mode(info) == expected, "WM identity or mode not confirmed task=" + key.id);
    }

    private Row row(Key key) {
        Object appeared = call(field(organizer, "mTasks"), "get", key.id);
        require(appeared != null, "native task disappeared " + key.id);
        Object info = call(appeared, "getTaskInfo"), leash = call(appeared, "getLeash");
        require(key.matches(info) && valid(leash), "canonical task identity or leash changed " + key.id);
        return new Row(info, leash);
    }

    private Object assigned(Row row) { return call(organizer, "getTaskListener", row.info, false); }
    private Object owner(Key key) { return call(listeners, "get", key.id); }
    private void removePin(Key key) {
        if (owner(key) == fullscreen) call(listeners, "remove", key.id);
        Map<Integer, Key> pins = fullscreenPins.get(organizer);
        if (pins != null) {
            pins.remove(key.id);
            if (pins.isEmpty()) fullscreenPins.remove(organizer);
        }
    }

    static void settleFullscreenPin(Object organizer, Object info, boolean vanished) {
        Map<Integer, Key> pins = fullscreenPins.get(organizer);
        if (pins == null || info == null) return;
        int id = XposedHelpers.getIntField(info, "taskId");
        Key key = pins.get(id);
        if (key == null || !key.token.equals(field(info, "token")) || (!vanished && mode(info) != 1)) return;
        synchronized (field(organizer, "mLock")) {
            Object listeners = field(organizer, "mTaskListeners");
            if (call(listeners, "get", id) == call(listeners, "get", -2)) call(listeners, "remove", id);
            pins.remove(id);
            if (pins.isEmpty()) fullscreenPins.remove(organizer);
        }
    }

    static boolean mergeNativeApply(Object transaction) {
        SurfaceScope scope = surfaceScope.get();
        if (scope == null || transaction != scope.nativeTx || transaction == scope.sync) return false;
        call(scope.sync, "merge", transaction);
        return true;
    }

    static boolean runNativeSync(Object queue, Object callback) {
        SurfaceScope scope = surfaceScope.get();
        if (scope == null || queue != scope.queue) return false;
        call(callback, "runWithTransaction", scope.sync);
        return true;
    }

    static boolean transferring(Object view) {
        SurfaceScope scope = surfaceScope.get();
        return scope != null && scope.nativeTx == field(view, "mTransaction");
    }

    static Object surface(Object view) { return call(view, "getSurfaceControl"); }

    static boolean writeLogicalBounds(Object view, Object wct, Rect bounds) {
        Object token = field(view, "mTaskToken");
        if (token == null) return false;
        call(wct, "setBounds", token, bounds);
        return true;
    }

    static void place(Object tx, Object leash, Object parent, Rect crop, float scale) {
        require(valid(leash) && valid(parent), "stale legacy surface");
        call(tx, "reparent", leash, parent);
        call(tx, "setMatrix", leash, scale, 0f, 0f, scale);
        call(tx, "setPosition", leash, 0f, 0f);
        call(tx, "setWindowCrop", leash, crop);
        call(tx, "setAlpha", leash, 1f);
        call(tx, "show", leash);
    }

    static boolean valid(Object surface) { return surface != null && Boolean.TRUE.equals(call(surface, "isValid")); }
    private static int mode(Object info) { return (Integer) call(info, "getWindowingMode"); }
    private static Object field(Object target, String name) { return XposedHelpers.getObjectField(target, name); }
    private static Object call(Object target, String name, Object... args) {
        return XposedHelpers.callMethod(target, name, args);
    }
    private static void require(boolean accepted, String detail) {
        if (!accepted) throw new IllegalStateException(detail);
    }
    private void finish(boolean committed, boolean original, String detail) {
        if (done.compareAndSet(false, true)) {
            trace("legacy wct zoom stage=finish committed=" + committed + " uptime="
                    + System.currentTimeMillis());
            if (motion != null) {
                motion.cancel();
                motion.close();
            }
            complete.accept(new Result(committed, original, submitted, committed && motionStarted, detail));
        }
    }
}
