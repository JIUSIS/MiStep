package com.jiusis.mistep;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Point;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Region;
import android.os.Handler;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;
import android.os.UserHandle;
import android.os.UserManager;
import android.hardware.display.DisplayManager;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * v1.6.1：核对原生任务/表面绑定，确认脱离后清槽，退出恢复遗留副任务。
 * 宿主不参与显示缩放，保持正常物理坐标；主区画面与触摸均让给下层系统。
 *
 * 调试广播：com.jiusis.mistep.TOGGLE / com.jiusis.mistep.DEBUG(slot,pkg,swap)。
 */
public final class MiStepHost {
    static final String LANDSCAPE_MODE_ACTION = "com.jiusis.mistep.LANDSCAPE_MODE";

    private static final String DESKTOP_ICON_LAUNCH_ACTION =
            "com.jiusis.mistep.DESKTOP_ICON_LAUNCH";

    private static final String TAG = "MiStepProbe";
    private static final int SLOT_MAIN = 0;
    private int CELL_SLOT_COUNT = 1 + MiStepLayout.CELL_COUNT;
    private static final int SLOT_TOP = 1 + MiStepLayout.MAX_CELL_COUNT;
    private static final int SLOT_COUNT = SLOT_TOP + 1;
    private FrameLayout tabletTools;
    private boolean tabletToolsOpen;
    private boolean taskCellsCovered;
    static final String TOP_TASK_STATE_ACTION = "com.jiusis.mistep.TOP_TASK_STATE";
    private static final long LAUNCH_TIMEOUT_MS = 4000L;
    private static final long SIDE_PROMOTION_TIMEOUT_MS = 3500L;

    private static volatile MiStepHost sInstance;
    private static final ThreadLocal<LegacyLaunchCookieOverride> legacyLaunchCookieOverride = new ThreadLocal<>();

    private static final class LegacyLaunchCookieOverride {
        final Object view;
        final android.os.IBinder cookie;
        final Rect bounds;
        LegacyLaunchCookieOverride(Object view, android.os.IBinder cookie, Rect bounds) {
            this.view = view;
            this.cookie = cookie;
            this.bounds = new Rect(bounds);
        }
    }

    private final Context ctx;
    private final Executor executor;
    private final Object factory;
    private final Object transitions;
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile Slot[] slots = new Slot[SLOT_COUNT];
    private final java.util.ArrayList<Slot> sideOrder = new java.util.ArrayList<>();
    private boolean sideScrolling, sideArmed, sideCaptured;
    private Object pendingSideView;
    private float sideDownX, sideDownY, sideLastPosition, sideOffset, savedSideOffset;
    private final java.util.ArrayList<Slot> sideAttached = new java.util.ArrayList<>();
    private android.animation.ValueAnimator sideScrollAnimator;
    private android.view.VelocityTracker sideVelocity;
    private android.widget.OverScroller sideFling;
    private Runnable sideFlingFrame;
    private boolean sideCompacting, sideDesktopRevealing;
    /** 顶栏 ←/→ 主屏左右切换 280ms 真实 Surface 动画运行门禁。 */
    private boolean mainSideAnimating;
    /** 快捷栏"优先副窗"模式下，Shell 异步查主屏/等副格表面就绪期间的防重入闸。 */
    private boolean quickLaunchRouting;
    private MiStepLiveBackdrop mainSideBackdrop;
    /** 顶栏 ←/→ 主动画的真实句柄，退出/锁屏必须显式 cancel() 并置空。 */
    private android.animation.ValueAnimator mainSideAnimator;
    private Object mainSideAnimOwner;
    private final java.util.List<LiveSwapVisualLease> mainSideLeases = new java.util.ArrayList<>();
    private final java.util.List<Slot> mainSideMoving = new java.util.ArrayList<>();
    private final java.util.List<Float> mainSideBaseX = new java.util.ArrayList<>();
    private long sideRevealGeneration;
    private final java.util.IdentityHashMap<Slot, Float> sideCompactionShift = new java.util.IdentityHashMap<>();
    /** 滚动补位期间托住真实 TaskView 下面的 Host 空槽 '+'；绝不绘制应用画面。 */
    private MiStepLiveBackdrop sideCompactionBackdrop;
    private final java.util.List<LiveSwapVisualLease> sideCompactionLeases = new java.util.ArrayList<>();
    private final java.util.List<Rect> sideCompactionHintRects = new java.util.ArrayList<>();
    private float sideCompactionProgress;
    private Object sideViewport;
    private final Rect sideViewportCrop = new Rect();
    private FrameLayout sideInputViewport;

    private volatile MiStepLayout layout;
    private FrameLayout root;
    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private DisplayManager displayManager;
    private DisplayManager.DisplayListener displayListener;
    private volatile int displayRotation = -1;
    private boolean geometryRefreshQueued;
    private int geometryRefreshDeferrals;
    private boolean geometryRefreshAfterLive;
    private int lpY = 0;
    private boolean zoomed;
    private String lastBroadcastZoom;
    private int lastDragSourceUser = Integer.MIN_VALUE;
    private volatile int screenW = 1080;
    private volatile int screenH = 2460;
    private final Object taskUsersLock = new Object();
    private final Object taskWindowStatesLock = new Object();
    private final java.util.Map<Integer, TaskWindowState> taskWindowStates =
            new java.util.HashMap<>();
    private volatile java.util.Set<Integer> taskUserIds;
    private volatile long taskUserIdsReadAt;
    private volatile String taskUserIdsReadError;
    private volatile boolean screenOn = true;
    private Slot launchCurrentSlot;
    private Promotion promotion;
    private SwapPreview swapPreview;
    private Object swapPreviewStatusOwner;
    private final MiStepStatusBar statusBar;
    private volatile HomeTaskReturn coveredHome;
    private CellMovePreview cellMovePreview;
    private Bitmap mainBackdrop;
    private View topStripBacking;
    private View mainGapBacking;
    private Bitmap wallpaperBackdrop;
    /** Sharp wallpaper is the glass source; the strip beneath it is softly blurred. */
    private Bitmap clearWallpaperBackdrop;
    private Bitmap softWallpaperBackdrop;
    private boolean wallpaperBackdropRequested;
    private boolean wallpaperBackdropStale;
    private int wallpaperGeneration;
    private BroadcastReceiver wallpaperReceiver;
    private BroadcastReceiver desktopIconReceiver;
    private BroadcastReceiver liveZoomReceiver;
    private LiveZoomRequest pendingLiveZoom;
    private MiStepUnlockHandoff unlockHandoff;
    private final FinishTransactions<Long> keyguardTransactions = new FinishTransactions<>(16);
    private boolean mainBackdropRequested;
    /** mirror 承载时主区显示的桌面/上一主区快照（避免隐藏任务后主区全黑）。 */
    private View carrierBackdrop;
    private int carrierSlotIndex = -1;
    private MiStepTopBar topBar;
    private volatile WorkspaceOptions workspaceOptions = WorkspaceOptions.DEFAULT;
    private WorkspaceSettingsClient workspaceSettings;
    private MiStepContentDrag contentDrag;
    private MiStepPortalSource portalSource;
    private FrameLayout topLiveClip;
    private MiStepTopTaskPane topTaskPane;
    private MiStepTopRoll topRoll;
    private final TopTaskState topTaskState = new TopTaskState();
    private final java.util.Map<TopTaskState.Key, Boolean> topDirections = new java.util.HashMap<>();
    private Slot topOriginalSlot;
    private TopCandidate tabletCoveredMain;
    private TopTaskState.Key tabletReturnedTop;
    private boolean topFromMain, topFace;
    private boolean topSelectionPending;
    private long topFaceGeneration;
    private MiStepTopTaskTransition topTransition;

    private static final class TopCandidate {
        final LiveTask task;
        final TopTaskState.Key key;
        final Slot source;
        final boolean landscape;
        TopCandidate(LiveTask task, TopTaskState.Key key, Slot source, boolean landscape) {
            this.task=task; this.key=key; this.source=source; this.landscape=landscape;
        }
    }
    private View sideBacking;
    /** 侧栏按格分段的不透明底板；承载格需要把它藏起来让下面的真实任务画面透出来。 */
    private final View[] sideBackingViews = new View[SLOT_COUNT];
    private boolean mainOnRight;
    private View dragGhost;
    private boolean dragMoved;
    private float dragStartRawX;
    private float dragStartRawY;
    private Slot dragTarget;
    private volatile boolean keyguardLocked;
    private volatile boolean retainedForLock;
    private boolean retainedWindowPrepared;
    private long retainedWindowGeneration;
    private volatile boolean keyguardWindowHidden;
    private boolean keyguardWindowNotTouchable;
    private float keyguardWindowAlpha;
    private int keyguardResumeIndex = -1;
    private volatile boolean retainedOnExit;
    private long retainedExitSourceEpoch = -1;
    private String pendingSuspendReason;
    private static final int ACTIVE = 0, SUSPENDING = 1, SUSPENDED = 2, RESUMING = 3;
    private volatile int scene = ACTIVE;
    private long sceneEpoch;
    private boolean suspendRequested;
    private final MiStepNavigationPolicy.EmptyMainGesture emptyMainGesture =
            new MiStepNavigationPolicy.EmptyMainGesture();
    private final MiStepNavigationPolicy.GestureHold gestureHold =
            new MiStepNavigationPolicy.GestureHold();
    private boolean landscapeSuspended;
    private boolean resumeAfterTabletResize;
    private boolean transferBusy;
    private boolean overlayRefreshScheduled;
    private static boolean boundsHooksReady;
    private static boolean legacyTaskInfoCallbacks;
    private static boolean surfaceHooksReady;
    private Object surfaceObserver;
    private volatile boolean traceNextSwap;
    private volatile MiStepSwapTrace swapTrace;
    private boolean compactPending;
    private MiStepCellMotion cellMotion;
    private MiStepSideDismiss sideDismiss;
    private Slot sideDismissSlot;
    private float topDismissDx, topDismissDirection;
    private static final class CellMovePlan {
        final Slot slot;
        final Rect from;
        CellMovePlan(Slot slot, Rect from) { this.slot = slot; this.from = from; }
    }
    private volatile boolean liveSwapInputBlocked;
    private MiStepTransitionInput transitionInput;
    private View transitionInputWindow;
    private final android.os.IBinder desktopSceneOwner = new android.os.Binder();
    private volatile long desktopRegistrationSequence;
    private final FinishTransactions<RenderBinding> finishTransactions = new FinishTransactions<>(16);
    private final FinishTransactions<Long> workspaceFinishes = new FinishTransactions<>(16);

    private final java.util.Map<Object, OwnedTask> ownedTasks = new java.util.HashMap<>();

    private static final class Slot implements SlotPositions.Entry {
        int index;
        View view;
        View hint;
        Object controller;
        int taskId = -1;
        Object taskToken;
        int[] rect;
        int sideRow = -1;
        volatile boolean sideShown, sidePrepared;
        Object sideViewportParent, sideViewportSurface;
        int windowMode = -1;
        TaskWindowState windowState;
        boolean occupied;
        boolean taskVisible;
        boolean reassertPending;
        long modeGuardUntil;
        int modeRepairAttempts;
        boolean modeAdmissionPending;
        final VisibilityRepair visibilityRepair = new VisibilityRepair();
        // v0.9 缩放渲染：任务按满屏排版，靠矩阵缩到格子里
        Object scaleSurface;
        Object cellBackground;
        Object cellBackgroundParent;
        int cellBackgroundWidth;
        int cellBackgroundHeight;
        boolean scaleOnLeash;
        int scaleTaskId = Integer.MIN_VALUE;
        float scaleApplied = -1f;
        int scaleAttempts;
        int taskUid;
        String pkg;
        // A tap swaps; an outward swipe releases this exact task to the background.
        MotionEvent bufferedDown;
        long touchTaskEpoch, touchSceneEpoch;
        boolean injecting;
        volatile boolean promoting;
        boolean launching;
        int retiredTaskId = -1;
        long taskEpoch;
        int removalCheckTask = -1;
        volatile boolean parked;
        volatile boolean frozen;
        volatile boolean closing;
        volatile boolean nativeReleasePending;
        // fullscreen-only 应用的 mirror 承载：任务仍是满屏前台，画面被移出屏幕，
        // 副本镜像显示在格子里；点击格子把原任务移回主区。
        int carrierTaskId = -1;
        Object carrierLeash;
        Object carrierMirror;
        View carrierTapView;
        boolean carrier;
        PendingSidePromotion pendingSidePromotion;
        // beta53：应用直接打开到副格的中心放大动画（每槽独立，可并发连续打开多个副格）。
        boolean launchPopPending;
        boolean launchPopDeferCompact;
        long launchPopGeneration;
        android.animation.ValueAnimator launchPopAnimator;
        float launchPopFactor = 1f;
        float launchPopAlpha = 1f;
        MiStepLiveBackdrop launchPopBackdrop;
        LiveSwapVisualLease launchPopLease;

        Slot(int index) {
            this.index = index;
        }

        public int position() { return index; }
        public void position(int value) { index = value; }
    }

    private static final class PendingSidePromotion {
        final Slot slot;
        final int taskId;
        final Object token;
        final long sceneEpoch;
        final long bindingEpoch;
        final long deadline;
        final String pkg;
        boolean desktopLaunch;
        int attempts;

        PendingSidePromotion(Slot slot, long sceneEpoch, boolean desktopLaunch, long deadline) {
            this.slot = slot;
            taskId = slot.taskId;
            token = slot.taskToken;
            this.sceneEpoch = sceneEpoch;
            bindingEpoch = slot.taskEpoch;
            pkg = slot.pkg;
            this.desktopLaunch = desktopLaunch;
            this.deadline = deadline;
        }
    }

    private static final class OwnedTask {
        final int id;
        final Object token;
        Object surface;
        Object recoveryController;
        int userId = -1;
        boolean recoveryCandidate;
        OwnedTask(int id, Object token) { this.id = id; this.token = token; }
    }

    private final FinishTransactions<NativeObservation> nativeObservations = new FinishTransactions<>(16);
    private volatile NativeObservation pendingNativeObservation;

    /** One commit signal or the bounded watchdog starts the same state verification. */
    private final class NativeObservation implements Runnable {
        final Object token;
        final Runnable check;
        final java.util.concurrent.atomic.AtomicBoolean consumed = new java.util.concurrent.atomic.AtomicBoolean();
        NativeObservation(Object token, Runnable check) { this.token = token; this.check = check; }
        public void run() {
            if (!consumed.compareAndSet(false, true)) return;
            main.removeCallbacks(this);
            if (pendingNativeObservation == this) pendingNativeObservation = null;
            check.run();
        }
    }

    private NativeObservation observeNativeCommit(Object token, Runnable check) {
        NativeObservation observation = new NativeObservation(token, check);
        pendingNativeObservation = observation;
        main.postDelayed(observation, 350L); // Fallback if the target omits the transition/commit callback.
        return observation;
    }

    private void cancelNativeObservation(NativeObservation observation) {
        if (observation == null) return;
        observation.consumed.set(true);
        main.removeCallbacks(observation);
        if (pendingNativeObservation == observation) pendingNativeObservation = null;
    }

    private final class LegacySidePrep {
        final android.os.IBinder request = new android.os.Binder();
        final java.util.List<Consumer<Boolean>> waiters = new java.util.ArrayList<>();
        Runnable timeout;
        boolean settled, ok, releaseRequested;
        String error;
    }

    private static final class Promotion {
        final Slot slot;
        final int taskId;
        final Object token;
        final java.util.List<Object> otherSideTokens = new java.util.ArrayList<>();
        volatile boolean cancelled;
        volatile boolean handoffAttempted;
        volatile boolean handoffComplete;
        boolean background;
        boolean externalLaunch;
        boolean nativeSwap;
        boolean nativeFlip;
        boolean nativeHome;
        boolean nativeCollect;
        boolean legacyTransfer;
        volatile boolean legacyTransferRunning;
        volatile android.os.IBinder legacySideRequest;
        volatile LegacySidePrep legacySidePrep;
        Runnable notificationLaunch;
        long liveZoomGuardUntil;
        MiStepLayout previousLayout;
        MiStepLayout targetLayout;
        boolean candidateRecovery;
        volatile boolean liveMainReveal;
        boolean restoreMainOpacityAfterHandoff;
        MiStepTopTaskTransition revealTransition;
        volatile boolean nativeSubmitted;
        volatile boolean cancelRequested;
        volatile boolean nativeCompleting;
        boolean liveMainFocusPrepared;
        int liveMainUserId = -1;
        PromotionFocusTransfer.Result liveMainFocusResult;
        LiveSwapVisualLease liveVisual;
        MiStepLiveBackdrop liveBackdrop;
        final java.util.List<LiveSwapVisualLease> peerVisuals = new java.util.ArrayList<>();
        final java.util.List<LivePeerBinding> livePeers = new java.util.ArrayList<>();
        OwnedTask previousMainCandidate;
        LiveTask previousMain;
        LiveTask homeBeforeCover;
        LiveTask collectionHome;
        boolean previousMainOnRight;
        boolean targetMainOnRight;
        LiveLiftPreview liveLift;
        /** 交换时主任务（previousMain）的真实 leash：桥上给它挖洞做 view 级缩小动画。 */
        Object mainLeash;
        Bitmap compactSnapshot;
        Rect compactSnapshotRect;
        long sceneEpoch;
        long bindingEpoch;

        Promotion(Slot slot, Slot[] slots) {
            this.slot = slot;
            this.taskId = slot.taskId;
            this.token = slot.taskToken;
            for (Slot other : slots) {
                // A parked/frozen or already hidden cell is not a live peer that can
                // block promotion. Requiring it visible caused spurious rollbacks
                // after the user returned from Home with a stale side binding.
                if (other != slot && (other.sideRow < 0 || other.sideShown)
                        && other.occupied && !other.parked && !other.frozen
                        && other.taskVisible && other.taskToken != null) {
                    otherSideTokens.add(other.taskToken);
                }
            }
        }
    }

    private static final class LivePeerBinding {
        final Slot slot;
        final long epoch;
        final int id;
        final Object token, controller;
        LivePeerBinding(Slot slot) {
            this.slot = slot; epoch = slot.taskEpoch; id = slot.taskId;
            token = slot.taskToken; controller = slot.controller;
        }
    }

    /** Hide only the selected cell's Host drawings; its SurfaceView stays attached. */
    private static final class LiveSwapVisualLease {
        private static final class AlphaHold {
            int count;
            float alpha;
            AlphaHold(float alpha) { this.alpha = alpha; }
        }
        private static final java.util.IdentityHashMap<View, AlphaHold> held = new java.util.IdentityHashMap<>();
        final View backing, hint;
        final float backingAlpha, hintAlpha;
        final int backingVisibility, hintVisibility;
        boolean restored;
        LiveSwapVisualLease(View backing, View hint) {
            this.backing = backing; this.hint = hint;
            backingAlpha = backing == null ? 1f : backing.getAlpha();
            hintAlpha = hint == null ? 1f : hint.getAlpha();
            backingVisibility = backing == null ? View.GONE : backing.getVisibility();
            hintVisibility = hint == null ? View.GONE : hint.getVisibility();
            acquire(backing);
            acquire(hint);
        }
        private static void acquire(View view) {
            if (view == null) return;
            AlphaHold hold = held.get(view);
            if (hold == null) { hold = new AlphaHold(view.getAlpha()); held.put(view, hold); }
            hold.count++; view.setAlpha(0f);
        }
        static void writeAlpha(View view, float alpha) {
            if (view == null) return;
            AlphaHold hold = held.get(view);
            if (hold != null) hold.alpha = alpha;
            else view.setAlpha(alpha);
        }
        private static void release(View view) {
            if (view == null) return;
            AlphaHold hold = held.get(view);
            if (hold != null && --hold.count == 0) {
                held.remove(view); view.setAlpha(hold.alpha);
            }
        }
        void restore() {
            if (restored) return;
            restored = true;
            // Nested handoffs and late fade callbacks cannot resurrect shared chrome.
            // Restore the latest requested alpha only when the last owner releases it.
            release(backing);
            release(hint);
        }
    }

    private static final class LiveTask {
        final int id;
        final Object token;
        final String pkg;
        final int userId;
        LiveTask(Object info) {
            id = XposedHelpers.getIntField(info, "taskId");
            token = XposedHelpers.getObjectField(info, "token");
            ComponentName base = (ComponentName) XposedHelpers.getObjectField(info, "baseActivity");
            pkg = base == null ? null : base.getPackageName();
            userId = XposedHelpers.getIntField(info, "userId");
        }
        LiveTask(Slot slot) {
            this.id = slot.taskId;
            this.token = slot.taskToken;
            this.pkg = slot.pkg;
            int user = 0;
            try {
                Object info = slot.controller == null ? null
                        : XposedHelpers.getObjectField(slot.controller, "mTaskInfo");
                if (info != null) user = XposedHelpers.getIntField(info, "userId");
            } catch (Throwable ignored) {}
            this.userId = user;
        }
        LiveTask(int id, Object token, String pkg) {
            this.id = id;
            this.token = token;
            this.pkg = pkg;
            this.userId = 0;
        }
        boolean matches(Object info) {
            return info != null && id == XposedHelpers.getIntField(info, "taskId")
                    && token != null && token.equals(XposedHelpers.getObjectField(info, "token"));
        }
    }

    private MiStepHost(Context ctx, Executor executor, Object factory, Object transitions) {
        // Keep the workspace on the physical portrait window configuration while
        // native SystemUI resources follow the main application's environment.
        Display display = ((DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE))
                .getDisplay(Display.DEFAULT_DISPLAY);
        this.ctx = ctx.createDisplayContext(display).createWindowContext(
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        this.executor = executor;
        this.factory = factory;
        this.transitions = transitions;
        DefaultLauncher.attach(this.ctx);
        statusBar = new MiStepStatusBar(main, MiStepHost::log);
        installLogicalBoundsHooks(ctx.getClassLoader());
        installRetainedSurfaces(ctx.getClassLoader());
        for (int i = 0; i < SLOT_COUNT; i++) {
            slots[i] = new Slot(i);
        }
        workspaceSettings = new WorkspaceSettingsClient(this.ctx, main, options -> {
            boolean disableDrag = workspaceOptions.crossAppDrag && !options.crossAppDrag;
            workspaceOptions = options;
            if (!options.crossAppDrag && contentDrag != null) contentDrag.close();
            if (disableDrag && portalSource != null) portalSource.close();
            if (disableDrag) MiStepClipboard.get(this.ctx).close();
            publishDragSourceUser();
            if (topBar != null) topBar.applyOptions(options);
            requestCompaction();
            if (!options.keepOnLock && retainedForLock) {
                retainedForLock = false;
                suspendSession("lock-retention-disabled");
            }
            log("workspace settings applied hidden=" + options.hiddenButtons + " swap=" + options.swapMode
                    + " keepOnLock=" + options.keepOnLock + " scrollSideTasks=" + options.scrollSideTasks
                    + " quickAppSide=" + options.quickAppOpenInSide);
        });
    }

    private boolean usesShellTransitions() {
        return ShellCompat.usesShellTransitions(transitions);
    }

    private boolean legacyTaskView(Slot slot) {
        return slot != null && ShellCompat.isLegacyTaskView(slot.controller) && !usesShellTransitions();
    }

    private Object shellTransitionsObject() {
        try {
            Object nested = XposedHelpers.getObjectField(transitions, "mTransitions");
            return nested == null ? transitions : nested;
        } catch (Throwable unavailable) {
            return transitions;
        }
    }

    private Object shellOrganizer(Slot preferred) {
        if (preferred != null && preferred.controller != null) {
            try {
                Object organizer = XposedHelpers.getObjectField(preferred.controller, "mTaskOrganizer");
                if (organizer != null) return organizer;
            } catch (Throwable ignored) { }
        }
        for (Slot slot : slots) {
            if (slot != null && slot.controller != null) {
                try {
                    Object organizer = XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
                    if (organizer != null) return organizer;
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private void roleWct(Object wct, String name, Object token, Object value, Slot preferred) {
        ShellCompat.transaction(shellOrganizer(preferred), wct, name, token, value);
    }

    public static void start(Context ctx, Executor executor, Object factory, Object transitions) {
        if (!MiStepEntryGuard.canOpen(ctx)) { log("host start rejected while locked"); return; }
        if (sInstance != null) {
            log("host already started");
            return;
        }
        sInstance = new MiStepHost(ctx, executor, factory, transitions);
        sInstance.startInternal();
    }

    /** 首次触发启动宿主，之后在显示／隐藏间切换。 */
    public static void toggleOrStart(Context ctx, Executor executor, Object factory, Object transitions) {
        if (!MiStepEntryGuard.canOpen(ctx)) { log("host gesture rejected while locked"); return; }
        if (sInstance == null) {
            start(ctx, executor, factory, transitions);
            return;
        }
        sInstance.toggleVisibility();
    }

    /** 调试用：确保宿主已启动，但不切换显示状态。 */
    public static void toggleOrStartIfNeeded(Context ctx, Executor executor, Object factory,
            Object transitions) {
        if (!MiStepEntryGuard.canOpen(ctx)) return;
        if (sInstance == null) {
            start(ctx, executor, factory, transitions);
        }
    }

    /** 亮屏／熄屏通知（HostEntry 的屏幕广播）。 */
    public static void onScreenState(boolean on) {
        MiStepHost h = sInstance;
        if (h == null) {
            return;
        }
        h.main.post(() -> {
            h.screenOn = on;
            if (!on && h.contentDrag != null) h.contentDrag.close();
            if (!on && h.portalSource != null) h.portalSource.close();
            h.publishDesktopSideTasks();
            if (!on) {
                MiStepCropPanel.dismiss();
                MiStepUnlockHandoff pending = h.unlockHandoff;
                h.unlockHandoff = null;
                if (pending != null) pending.cancel();
                h.traceNextSwap = false;
                MiStepSwapTrace trace = h.swapTrace;
                if (trace != null) trace.close();
                h.closeSwapPreview();
                h.statusBar.restore();
                h.closeCellMovePreview();
                if (!h.workspaceOptions.keepOnLock || !h.retainWorkspaceForLock())
                    h.suspendSession("screen-lock");
            } else {
                if (h.retainedForLock) h.leaveKeyguardPrivacy();
                h.updateTopBarState();
            }
        });
    }

    public static void onUserPresent() {
        MiStepHost h = sInstance;
        if (h != null) h.main.post(h::leaveKeyguardPrivacy);
    }

    public static void onNativeWake() {
        MiStepHost h = sInstance;
        if (h == null) return;
        Runnable restore = () -> {
            if (!h.retainedForLock) return;
            h.leaveKeyguardPrivacy();
            if (!h.retainedForLock) log("retained workspace restored from native wake");
        };
        if (Looper.myLooper() == h.main.getLooper()) restore.run();
        else h.main.post(restore);
    }

    static boolean handoffNativeUnlock(Runnable nativeHide) {
        MiStepHost h = sInstance;
        if (h == null || Looper.myLooper() != h.main.getLooper() || !h.retainedForLock
                || !h.keyguardWindowHidden || h.root == null || h.layout == null
                || (h.scene != ACTIVE && h.scene != RESUMING)
                || !MiStepEntryGuard.canOpen(h.ctx) || h.unlockHandoff != null) return false;
        final long epoch = h.sceneEpoch;
        h.screenOn = true;
        MiStepLayout geometry = h.layout;
        MiStepUnlockHandoff handoff = new MiStepUnlockHandoff(h.ctx, h.main,
                geometry.mainScale, geometry.mainOffsetX, geometry.mainOffsetY, ack -> {
            if (h != sInstance || epoch != h.sceneEpoch || !h.retainedForLock
                    || !h.keyguardWindowHidden || !MiStepEntryGuard.canOpen(h.ctx)) {
                h.unlockHandoff.finish(); return;
            }
            h.keyguardLocked = false;
            h.workspaceGeneration++;
            h.workspaceEntering = false;
            h.zoomAnimUntil = 0;
            h.setWorkspaceAlpha(1f);
            Object tx = null;
            try {
                tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
                XposedHelpers.callMethod(tx, "merge", ack.finishReplay);
                h.appendWorkspaceSurfaces(tx, java.util.Collections.singletonList(epoch));
                XposedHelpers.callMethod(tx, "apply");
                h.setZoomState(true);
                if (!h.setKeyguardWindowHidden(false)) throw new IllegalStateException("Host reveal failed");
                h.root.getViewTreeObserver().registerFrameCommitCallback(() -> h.main.post(() -> {
                    MiStepUnlockHandoff current = h.unlockHandoff;
                    if (current != null && current.active()) {
                        log("authenticated retained Host frame committed before native hide");
                        current.finish();
                    }
                }));
                h.root.invalidate();
            } catch (Throwable error) {
                log("retained unlock handoff stopped: " + error);
                h.unlockHandoff.finish();
            } finally { h.closeSurfaceObject(tx, "close"); }
        }, () -> {
            h.unlockHandoff = null;
            if (MiStepEntryGuard.canOpen(h.ctx)) nativeHide.run();
        });
        h.unlockHandoff = handoff;
        log("authenticated retained unlock waiting for WMS commit and Host frame");
        handoff.start();
        return true;
    }

    public static void onSystemNavigation(String reason) {
        MiStepHost h = sInstance;
        if (h != null) h.main.post(() -> {
            if (h.retainedForLock) return;
            long now = SystemClock.uptimeMillis();
            if ("fs_gesture".equals(reason) || "gestureNav".equals(reason)) {
                h.emptyMainGesture.begin(h.sceneEpoch, now, h.emptyMainHomeFocused());
                h.gestureHold.begin(h.sceneEpoch, now);
                return;
            }
            if ("recentapps".equals(reason)) {
                h.emptyMainGesture.clear();
                h.gestureHold.recents(now);
                return;
            }
            h.gestureHold.sync(h.sceneEpoch);
            boolean holding = h.gestureHold.holding(h.sceneEpoch, now);
            boolean touchHeld = h.gestureHold.touchHeld(h.sceneEpoch, now);
            if ("homekey".equals(reason) && h.scene == ACTIVE
                    && h.emptyMainGesture.duplicateHome(h.sceneEpoch, now)) {
                log("native overview follow-up Home retains empty workspace");
                return;
            }
            // 全面屏手势按住期间（或抬手 1.2s 内）补发的 homekey 只是撤回噪声：
            // 主区有应用时无条件保留工作区；空桌面同样不能因按住超过 2 秒而误退。
            if ("homekey".equals(reason) && h.scene == ACTIVE && holding) {
                if (MiStepNavigationPolicy.ignoreHeldHome(true, holding, h.mainTaskPresent())) {
                    log("fs_gesture follow-up homekey ignored; workspace retained");
                    return;
                }
                if (h.emptyMainGesture.consume(h.sceneEpoch, now, true) && h.emptyMainHomeFocused()) {
                    boolean requested = MiStepNativeRecents.show();
                    if (requested) h.emptyMainGesture.requested(now);
                    log("empty-main upward gesture retains workspace; native overview=" + requested);
                    return;
                }
                // 手指还按着（或刚抬手）时补发的 homekey：保留空桌面工作区，不误退。
                if (MiStepNavigationPolicy.retainHeldEmptyHome(true, touchHeld)) {
                    h.emptyMainGesture.clear();
                    log("fs_gesture follow-up homekey ignored; empty workspace retained");
                    return;
                }
            }
            if (NativeLandscapePolicy.shouldRestoreFromHome(
                    h.landscapeSuspended, h.scene == SUSPENDED, reason)) {
                h.resumeSession();
            } else if (MiStepNavigationPolicy.shouldSuspend(reason)) {
                h.suspendSession(reason);
            } else if ("homekey".equals(reason) && h.scene == ACTIVE) {
                // HyperOS 2/3/4 主屏手势大退回桌面直接发 homekey：仅让主区回桌面，保留工作区常驻。
                h.emptyMainGesture.clear();
                log("homekey leaves workspace active");
            }
        });
    }

    /** 触摸流：全面屏手势按住态的在线依据。 */
    public static void onNavigationTouch(MotionEvent event) {
        MiStepHost h = sInstance;
        if (h == null || event == null) return;
        int action = event.getActionMasked();
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_UP
                && action != MotionEvent.ACTION_CANCEL) return;
        long now = SystemClock.uptimeMillis();
        h.main.post(() -> {
            if (action == MotionEvent.ACTION_DOWN) h.gestureHold.down(h.sceneEpoch, now);
            else h.gestureHold.up(now);
        });
    }

    /** 主区是否还有真实应用（不含桌面）。 */
    private boolean mainTaskPresent() {
        try {
            return findMainTask() != null;
        } catch (Throwable unavailable) {
            return false;
        }
    }

    private boolean emptyMainHomeFocused() {
        if (scene != ACTIVE || !screenOn || keyguardLocked || suspendRequested
                || promotion != null || transferBusy || topTransition != null) return false;
        try {
            if (findMainTask() != null) return false;
            for (Object info : rootInfos()) {
                if (isHomeRoot(info) && XposedHelpers.getBooleanField(info, "isVisible")
                        && XposedHelpers.getBooleanField(info, "isFocused")) return true;
            }
        } catch (Throwable unavailable) {
            log("empty-main gesture context unavailable: " + unavailable);
        }
        return false;
    }

    /** Native fullscreen uses the existing retained-task suspend/resume lifecycle. */
    public static void onLandscapeMode(boolean fullscreen) {
        MiStepHost h = sInstance;
        if (h == null) return;
        h.main.post(() -> {
            if (h.retainedForLock) return;
            if (fullscreen) {
                if (h.scene == SUSPENDED && h.retainedOnExit) {
                    h.landscapeSuspended = false;
                    return;
                }
                h.landscapeSuspended = true;
                if (h.scene == ACTIVE) h.suspendSession("native-landscape");
            } else {
                h.landscapeSuspended = false;
                if (!(h.scene == SUSPENDED && h.retainedOnExit)) h.resumeSession();
            }
        });
    }

    /** 调试广播：向指定格启动一个包（无人值守验证用）。 */
    public static void debugLaunch(int slot, String pkg) {
        MiStepHost h = sInstance;
        if (h == null) {
            log("debugLaunch: host not started");
            return;
        }
        h.main.post(() -> h.launchWhenReady(slot, pkg, 0));
    }

    /** 调试广播：把指定副格与主区交换。 */
    public static void debugSwap(int slot) {
        MiStepHost h = sInstance;
        if (h == null) {
            log("debugSwap: host not started");
            return;
        }
        h.main.post(() -> h.swapWithMain(slot));
    }

    /** Keep the original notification dispatch until this exact side owner is released. */
    static boolean promoteForNotification(String pkg, int userId, Runnable dispatch) {
        MiStepHost h = sInstance;
        if (h == null || dispatch == null || pkg == null || Looper.myLooper() != h.main.getLooper()
                || h.scene != ACTIVE || !h.screenOn || h.keyguardLocked
                || !h.supportsTaskUser(userId) || h.promotion != null || h.transferBusy) return false;
        Slot match = null;
        for (Slot slot : h.slots) {
            if (slot.index <= SLOT_MAIN || slot.index >= h.CELL_SLOT_COUNT || !slot.occupied || slot.parked || slot.frozen
                    || slot.carrier || slot.windowMode != 6 || !pkg.equals(slot.pkg)
                    || !h.mayWriteSideSurface(slot)
                    || !h.controllerOwns(slot, slot.taskId, slot.taskToken)) continue;
            try {
                Object info = XposedHelpers.getObjectField(slot.controller, "mTaskInfo");
                if (XposedHelpers.getIntField(info, "taskId") != slot.taskId
                        || XposedHelpers.getIntField(info, "userId") != userId) continue;
            } catch (Throwable stale) { continue; }
            if (match != null) return false;
            match = slot;
        }
        if (match == null) return false;
        h.swapWithMain(match.index);
        Promotion ticket = h.promotion;
        if (ticket == null || ticket.cancelled || ticket.slot != match) return false;
        ticket.notificationLaunch = dispatch;
        log("notification waits for same-task promotion task=" + ticket.taskId + " package=" + pkg);
        return true;
    }

    private void resumeNotificationLaunch(Promotion ticket) {
        Runnable dispatch = ticket.notificationLaunch;
        ticket.notificationLaunch = null;
        if (dispatch != null) {
            log("notification resumes original dispatch task=" + ticket.taskId);
            main.post(dispatch);
        }
    }

    /** Arm passive instrumentation only; it never starts a swap or turns on a POC. */
    public static void debugTraceNextSwap() {
        MiStepHost h = sInstance;
        if (h == null) { log("passive trace: host not started"); return; }
        h.main.post(() -> {
            if (h.scene != ACTIVE || !h.screenOn || h.keyguardLocked
                    || h.promotion != null || h.transferBusy) return;
            h.traceNextSwap = true;
            log("passive trace armed for next one swap; 6s/384 events; no transaction mutations");
        });
    }

    private void traceSwap(Promotion ticket) {
        if (!traceNextSwap) return;
        traceNextSwap = false;
        MiStepSwapTrace old = swapTrace;
        if (old != null) old.close();
        swapTrace = null;
        try {
            LiveTask previous = ticket.previousMain;
            swapTrace = new MiStepSwapTrace(main, new java.io.File(ctx.getFilesDir(), "mistep-swap-traces"),
                    MiStepHost::log, previous == null ? -1 : previous.id,
                    previous == null ? null : previous.token, ticket.taskId, ticket.token,
                    ticket.slot.controller, shellOrganizer(), layout.describe(),
                    closed -> { if (swapTrace == closed) swapTrace = null; });
        } catch (Throwable error) { log("passive trace unavailable: " + error); }
    }

    private void traceSwapEvent(String event) {
        MiStepSwapTrace trace = swapTrace;
        if (trace != null) trace.snapshot(event);
    }

    /** 调试广播：把主区任务 mirror 成宿主窗口里的实时画面（验证 live-surface 承载）。 */
    public static void debugMirror(int taskId, int x, int y, int w, int h, int holdMs,
            int hideMode) {
        MiStepHost host = sInstance;
        if (host == null) {
            log("debugMirror: host not started");
            return;
        }
        if (w <= 0 || h <= 0) {
            log("debugMirror: bad rect " + w + "x" + h);
            return;
        }
        host.main.post(() -> host.startMirrorPoc(taskId,
                new Rect(x, y, x + w, y + h), Math.max(1000, holdMs), hideMode));
    }

    private Object mirrorPocSurface;
    private Object mirrorPocLeash;
    private int mirrorPocHideMode;

    /** 镜像专用透明 overlay 窗口：位于宿主之上、不接收触摸，mirror 作为它的子层。 */
    private FrameLayout mirrorLayerRoot;
    private WindowManager mirrorLayerWm;
    private WindowManager.LayoutParams mirrorLayerParams;

    private void createMirrorLayer() {
        if (mirrorLayerRoot != null) return;
        try {
            mirrorLayerRoot = new FrameLayout(ctx);
            mirrorLayerRoot.setBackgroundColor(0x00000000);
            mirrorLayerWm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            mirrorLayerParams = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            mirrorLayerParams.gravity = Gravity.TOP | Gravity.START;
            mirrorLayerParams.setTitle("MiStepMirrorLayer");
            HostWindowPolicy.configure(mirrorLayerParams);
            try { mirrorLayerParams.setFitInsetsTypes(0); } catch (Throwable ignored) {}
            try {
                mirrorLayerParams.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            } catch (Throwable ignored) {}
            mirrorLayerWm.addView(mirrorLayerRoot, mirrorLayerParams);
            log("mirror layer window added");
        } catch (Throwable error) {
            log("mirror layer window failed: " + error);
            mirrorLayerRoot = null;
        }
    }

    private void setMirrorLayerVisible(boolean visible) {
        if (mirrorLayerRoot == null) return;
        try {
            if (mirrorLayerRoot.getVisibility() != (visible ? View.VISIBLE : View.GONE)) {
                mirrorLayerRoot.setVisibility(visible ? View.VISIBLE : View.GONE);
            }
        } catch (Throwable ignored) {}
    }

    /** mirror 层窗口的 SurfaceControl；失败时返回 null。 */
    private Object mirrorLayerSurface() {
        try {
            if (mirrorLayerRoot == null) return null;
            Object viewRoot = XposedHelpers.callMethod(mirrorLayerRoot, "getViewRootImpl");
            return viewRoot == null ? null
                    : XposedHelpers.callMethod(viewRoot, "getSurfaceControl");
        } catch (Throwable error) {
            log("mirror layer surface unavailable: " + error);
            return null;
        }
    }

    /**
     * POC：从 ShellTaskOrganizer.getTaskLeash(taskId) 取真实任务 leash，
     * SurfaceControl.mirrorSurface 生成实时镜像，父挂到宿主窗口层并按目标矩形缩放。
     * hideMode 1/2/3/4 分别试验 alpha/移出屏幕/空 crop/hide 隐藏原任务，
     * 目标是镜像仍然实时、而主区不再显示原任务；结束时恢复。
     */
    private void startMirrorPoc(int requestedTask, Rect dest, int holdMs, int hideMode) {
        try {
            stopMirrorPoc();
            if (requestedTask < 0) {
                LiveTask main = findMainTask();
                if (main == null) {
                    log("mirror POC: no main task");
                    android.widget.Toast.makeText(ctx, "mirror: 主区无应用",
                            android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                requestedTask = main.id;
            }
            Object organizer = null;
            for (Slot slot : slots) {
                if (slot.controller != null) {
                    organizer = XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
                    break;
                }
            }
            if (organizer == null) {
                log("mirror POC: no ShellTaskOrganizer on controllers");
                return;
            }
            Object leash = ShellCompat.taskLeash(organizer, requestedTask);
            if (leash == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                log("mirror POC: leash unavailable task=" + requestedTask + " leash=" + leash);
                return;
            }
            if (hideMode == 5) {
                // 免 mirror 承载：把原任务 leash 直接变换进格子（原任务窗口仍是满屏，
                // 只是显示变换成格子大小/位置），验证画面与触摸能否同时成立。
                if (!applyDirectCarrier(leash, dest, true)) return;
                mirrorPocLeash = leash;
                mirrorPocHideMode = 5;
                log("direct carrier shown task=" + requestedTask + " dest=" + dest);
                main.postDelayed(this::stopMirrorPoc, holdMs);
                return;
            }
            Object parent = mirrorLayerSurface();
            if (parent == null) {
                Object viewRoot = XposedHelpers.callMethod(root, "getViewRootImpl");
                parent = viewRoot == null ? null
                        : XposedHelpers.callMethod(viewRoot, "getSurfaceControl");
            }
            if (parent == null) {
                log("mirror POC: host window SurfaceControl unavailable");
                return;
            }
            Class<?> scClass = Class.forName("android.view.SurfaceControl");
            Object mirror = XposedHelpers.callStaticMethod(scClass, "mirrorSurface", leash);
            float sx = dest.width() / (float) screenW;
            float sy = dest.height() / (float) screenH;
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            try {
                hideMirrorSource(tx, leash, hideMode);
                XposedHelpers.callMethod(tx, "reparent", mirror, parent);
                XposedHelpers.callMethod(tx, "setLayer", mirror, 1000000);
                XposedHelpers.callMethod(tx, "setPosition", mirror,
                        (float) dest.left, (float) dest.top);
                XposedHelpers.callMethod(tx, "setMatrix", mirror, sx, 0f, 0f, sy);
                XposedHelpers.callMethod(tx, "setAlpha", mirror, 1f);
                XposedHelpers.callMethod(tx, "show", mirror);
                XposedHelpers.callMethod(tx, "apply");
            } finally {
                try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {}
            }
            mirrorPocSurface = mirror;
            mirrorPocLeash = leash;
            mirrorPocHideMode = hideMode;
            log("mirror POC shown task=" + requestedTask + " dest=" + dest
                    + " scale=" + sx + "x" + sy + " hideMode=" + hideMode
                    + " leash=" + leash + " parent=" + parent);
            main.postDelayed(this::stopMirrorPoc, holdMs);
        } catch (Throwable error) {
            log("mirror POC failed: " + error);
            XposedBridge.log(error);
            stopMirrorPoc();
        }
    }

    /**
     * 试不同的“原任务隐藏”方式，目标是镜像仍然实时、而主区不再显示原任务：
     * 0=不隐藏；1=alpha 0（已证会让镜像一起变空）；2=移出屏幕；3=空 crop；4=hide。
     */
    private void hideMirrorSource(Object tx, Object leash, int mode) {
        try {
            switch (mode) {
                case 1:
                    XposedHelpers.callMethod(tx, "setAlpha", leash, 0f);
                    break;
                case 2:
                    XposedHelpers.callMethod(tx, "setPosition", leash, -4000f, -4000f);
                    break;
                case 3:
                    XposedHelpers.callMethod(tx, "setCrop", leash, new Rect(0, 0, 0, 0));
                    break;
                case 4:
                    XposedHelpers.callMethod(tx, "hide", leash);
                    break;
                default:
                    break;
            }
        } catch (Throwable error) {
            log("mirror hide mode " + mode + " failed: " + error);
        }
    }

    private void restoreMirrorSource(Object tx, Object leash, int mode) {
        try {
            switch (mode) {
                case 1:
                    XposedHelpers.callMethod(tx, "setAlpha", leash, 1f);
                    break;
                case 2:
                    XposedHelpers.callMethod(tx, "setPosition", leash, 0f, 0f);
                    break;
                case 3:
                    XposedHelpers.callMethod(tx, "setCrop",
                            new Class<?>[]{Class.forName("android.view.SurfaceControl"),
                                    android.graphics.Rect.class}, leash, null);
                    break;
                case 4:
                    XposedHelpers.callMethod(tx, "show", leash);
                    break;
                default:
                    break;
            }
        } catch (Throwable error) {
            log("mirror restore mode " + mode + " failed: " + error);
        }
    }

    /**
     * 免 mirror 承载：屏幕坐标 = 放大倍率 × 显示内容坐标 + 主区偏移，因此把格子的
     * 屏幕矩形反算成任务 leash 的位置/缩放。原任务窗口仍占满屏、输入通道不变。
     */
    private boolean applyDirectCarrier(Object leash, Rect dest, boolean logSuccess) {
        try {
            final float ratio = layout.mainScale;
            final float sx = dest.width() / (ratio * screenW);
            final float sy = dest.height() / (ratio * screenH);
            final float px = (dest.left - layout.mainOffsetX) / ratio;
            final float py = (dest.top - layout.mainOffsetY) / ratio;
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            try {
                XposedHelpers.callMethod(tx, "setPosition", leash, px, py);
                XposedHelpers.callMethod(tx, "setMatrix", leash, sx, 0f, 0f, sy);
                XposedHelpers.callMethod(tx, "apply");
            } finally {
                try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {}
            }
            if (logSuccess) {
                log("direct carrier transform ratio=" + ratio + " scale=" + sx + "x" + sy
                        + " pos=" + px + "," + py);
            }
            return true;
        } catch (Throwable error) {
            log("direct carrier failed: " + error);
            return false;
        }
    }

    private void restoreDirectCarrier(Object leash) {
        try {
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            try {
                XposedHelpers.callMethod(tx, "setPosition", leash, 0f, 0f);
                XposedHelpers.callMethod(tx, "setMatrix", leash, 1f, 0f, 0f, 1f);
                XposedHelpers.callMethod(tx, "apply");
            } finally {
                try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {}
            }
            log("direct carrier restored task to main");
        } catch (Throwable error) {
            log("direct carrier restore failed: " + error);
        }
    }

    private void stopMirrorPoc() {
        Object mirror = mirrorPocSurface;
        Object leash = mirrorPocLeash;
        int hideMode = mirrorPocHideMode;
        mirrorPocSurface = null;
        mirrorPocLeash = null;
        mirrorPocHideMode = 0;
        if (hideMode == 5) {
            if (leash != null && Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                restoreDirectCarrier(leash);
            }
            return;
        }
        if (mirror == null) return;
        try {
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            try {
                if (hideMode != 0 && leash != null
                        && Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                    restoreMirrorSource(tx, leash, hideMode);
                }
                XposedHelpers.callMethod(tx, "remove", mirror);
                XposedHelpers.callMethod(tx, "apply");
            } finally {
                try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {}
            }
            XposedHelpers.callMethod(mirror, "release");
            log("mirror POC removed; restoredHideMode=" + hideMode);
        } catch (Throwable error) {
            log("mirror POC cleanup failed: " + error);
        }
    }

    // ---------------------------------------------------------------- mirror 承载（fullscreen-only 应用进副格）

    private Object shellOrganizer() {
        for (Slot slot : slots) {
            if (slot.controller != null) {
                return XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
            }
        }
        return null;
    }

    /**
     * 把 fullscreen-only 应用（相机等）放进副格：
     * 任务保持满屏前台（预览继续刷新），直接把任务 leash 变换成格子的大小/位置；
     * 主区显示桌面快照。此形态真机验证宿主仍能收到触摸（mirror 形态会被 CLONE 输入窗口挡住）。
     */
    private boolean attachMirrorCarrier(Slot slot, LiveTask task) {
        if (slot == null || task == null || scene != ACTIVE || carrierSlotIndex >= 0) return false;
        if (slot.rect == null) return false;
        try {
            Object organizer = shellOrganizer();
            Object leash = organizer == null ? null
                    : ShellCompat.taskLeash(organizer, task.id);
            if (leash == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                log("carrier: no task leash for task=" + task.id);
                return false;
            }
            final Rect dest = new Rect(slot.rect[0], slot.rect[1], slot.rect[2], slot.rect[3]);
            // 不用 mirror：直接把原任务 leash 变换进格子。真机验证这种形态下宿主仍能收到
            // 触摸（mirror 形态会被 MIUI 的 CLONE 输入窗口挡住），且任务仍是前台、预览继续。
            if (!applyDirectCarrier(leash, dest, true)) {
                log("carrier: direct transform failed task=" + task.id);
                return false;
            }
            slot.carrier = true;
            slot.carrierTaskId = task.id;
            slot.carrierLeash = leash;
            slot.carrierMirror = null;
            slot.taskId = task.id;
            slot.taskToken = null;
            slot.pkg = task.pkg;
            slot.occupied = true;
            slot.parked = false;
            slot.frozen = false;
            slot.taskVisible = true;
            slot.launching = false;
            // 底板/hint 是不透明的宿主 View，会盖住下面的真实任务画面：承载格必须让位。
            View backing = sideBackingViews[slot.index];
            if (backing != null) backing.setVisibility(View.GONE);
            if (slot.hint != null) slot.hint.setVisibility(View.GONE);
            // 格子的 SF 纯色底也是宿主层的子 surface，同样会挡住真实任务画面。
            removeCellBackground(slot);
            carrierSlotIndex = slot.index;
            showCarrierBackdrop(task.pkg, slot.index);
            // 承载格没有 TaskView 可点：在格子上放一个透明点击层，点它把任务放回主区。
            try {
                final View tap = new View(ctx);
                tap.setBackgroundColor(0x01000000);
                tap.setOnClickListener(v -> {
                    log("carrier tap layer clicked slot=" + slot.index);
                    restoreCarrierToMain();
                });
                root.setOnTouchListener((v, event) -> {
                    if (carrierSlotIndex >= 0 && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        log("carrier root touch down " + event.getRawX() + "," + event.getRawY());
                    }
                    return false;
                });
                FrameLayout.LayoutParams tapParams =
                        new FrameLayout.LayoutParams(dest.width(), dest.height());
                tapParams.leftMargin = dest.left;
                tapParams.topMargin = dest.top;
                root.addView(tap, tapParams);
                slot.carrierTapView = tap;
            } catch (Throwable error) {
                log("carrier tap layer failed: " + error);
            }
            root.requestLayout();
            root.invalidate();
            log("carrier attached (direct) task=" + task.id + " slot=" + slot.index
                    + " dest=" + dest + " leash=" + leash);
            android.widget.Toast.makeText(ctx, "已放入副格",
                    android.widget.Toast.LENGTH_SHORT).show();
            return true;
        } catch (Throwable error) {
            log("carrier attach failed: " + error);
            XposedBridge.log(error);
            restoreCarrierToMain();
            return false;
        }
    }

    /** 主区在承载期间没有真实任务可看，用 Home 快照占位并提示返回方式。 */
    private void showCarrierBackdrop(String pkg, int slotIndex) {
        if (carrierBackdrop != null || root == null || layout == null) return;
        try {
            FrameLayout box = new FrameLayout(ctx);
            if (mainBackdrop != null && !mainBackdrop.isRecycled()) {
                android.widget.ImageView image = new android.widget.ImageView(ctx);
                image.setImageBitmap(mainBackdrop);
                image.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
                box.addView(image, new FrameLayout.LayoutParams(-1, -1));
                View shade = new View(ctx);
                shade.setBackgroundColor(HyperOsStyle.dark(ctx) ? 0x33000000 : 0x22000000);
                box.addView(shade, new FrameLayout.LayoutParams(-1, -1));
            } else {
                box.setBackgroundColor(HyperOsStyle.page(ctx));
            }
            TextView hint = new TextView(ctx);
            hint.setText(pkg + " 在 " + slotIndex + " 号窗口\n点按返回主区");
            hint.setTextColor(HyperOsStyle.textPrimary(ctx));
            hint.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f);
            hint.setTypeface(android.graphics.Typeface.create(
                    "sans-serif-medium", android.graphics.Typeface.NORMAL));
            hint.setGravity(Gravity.CENTER);
            hint.setBackground(HyperOsStyle.glassSheet(ctx, 22f));
            hint.setPadding(dp(18), dp(12), dp(18), dp(12));
            FrameLayout.LayoutParams hintParams = new FrameLayout.LayoutParams(-1, dp(82));
            hintParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            hintParams.leftMargin = dp(16);
            hintParams.rightMargin = dp(16);
            hintParams.bottomMargin = dp(16);
            box.addView(hint, hintParams);
            box.setOnClickListener(v -> restoreCarrierToMain());
            FrameLayout.LayoutParams params =
                    new FrameLayout.LayoutParams(layout.mainDispWidth, layout.mainDispHeight);
            params.leftMargin = layout.mainOffsetX;
            params.topMargin = layout.mainOffsetY;
            root.addView(box, params);
            carrierBackdrop = box;
            log("carrier backdrop added for " + pkg + " slot=" + slotIndex);
        } catch (Throwable error) {
            log("carrier backdrop failed: " + error);
        }
    }

    private void removeCarrierBackdrop() {
        View box = carrierBackdrop;
        carrierBackdrop = null;
        if (box != null && root != null) {
            try { root.removeView(box); } catch (Throwable ignored) {}
            root.requestLayout();
            root.invalidate();
        }
    }

    /** 心跳/系统重排后重新声明“原任务 leash 在格子里的位置/缩放”。 */
    private void reassertCarrier() {
        for (Slot slot : slots) {
            if (!slot.carrier) continue;
            Object leash = slot.carrierLeash;
            if (leash == null || slot.rect == null) continue;
            try {
                if (!Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                    log("carrier leash invalid; restoring task to main");
                    restoreCarrierToMain();
                    return;
                }
                Rect dest = new Rect(slot.rect[0], slot.rect[1], slot.rect[2], slot.rect[3]);
                applyDirectCarrier(leash, dest, false);
            } catch (Throwable error) {
                log("carrier reassert failed: " + error);
            }
        }
    }

    /** 把承载中的任务移回主区（点击格子/主区、退出一步、系统返回都走这里）。 */
    private void restoreCarrierToMain() {
        boolean restored = false;
        for (Slot slot : slots) {
            if (!slot.carrier) continue;
            Object leash = slot.carrierLeash;
            try {
                if (leash != null
                        && Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                    restoreDirectCarrier(leash);
                }
            } catch (Throwable error) {
                log("carrier restore failed: " + error);
            }
            slot.carrier = false;
            slot.carrierTaskId = -1;
            slot.carrierLeash = null;
            slot.carrierMirror = null;
            View tap = slot.carrierTapView;
            slot.carrierTapView = null;
            if (tap != null && root != null) {
                try { root.removeView(tap); } catch (Throwable ignored) {}
            }
            slot.occupied = false;
            slot.taskId = -1;
            slot.taskToken = null;
            slot.pkg = null;
            slot.taskVisible = false;
            View backing = sideBackingViews[slot.index];
            if (backing != null) backing.setVisibility(View.VISIBLE);
            if (slot.hint != null) slot.hint.setVisibility(View.VISIBLE);
            log("carrier restored slot=" + slot.index + " task to main");
            restored = true;
        }
        carrierSlotIndex = -1;
        removeCarrierBackdrop();
        if (root != null) {
            root.setOnTouchListener(null);
        }
        if (restored && root != null) {
            root.requestLayout();
            root.invalidate();
        }
    }

    /**
     * 清掉主任务 leash 上可能残留的过渡裁切。旧版 clampOpeningTransition 把动画期的
     * crop 写进了 finish 事务，任务回到常驻后仍被裁到主区矩形（顶栏启动的应用只显示
     * 一部分）；这里在进入一步、快捷启动后、主任务变化时主动清一次。
     */
    private void clearMainTaskLeashCrop(int taskId) {
        if (taskId < 0) return;
        try {
            Object organizer = shellOrganizer();
            if (organizer == null) return;
            Object leash = ShellCompat.taskLeash(organizer, taskId);
            if (leash == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                return;
            }
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            try {
                XposedHelpers.callMethod(tx, "setCrop",
                        new Class<?>[]{Class.forName("android.view.SurfaceControl"),
                                android.graphics.Rect.class}, leash, null);
                XposedHelpers.callMethod(tx, "apply");
            } finally {
                try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {}
            }
            log("main task leash crop cleared task=" + taskId);
        } catch (Throwable error) {
            log("clear main task crop failed task=" + taskId + ": " + error);
        }
    }

    /** 延时清一次主任务 leash 裁切（进入一步/恢复/快捷启动后调用）。 */
    private void scheduleMainCropClear(long delayMs) {
        main.postDelayed(() -> {
            if (root == null || scene == SUSPENDED) return;
            if (!executeOnShell(() -> {
                try {
                    LiveTask mainTask = findMainTask();
                    if (mainTask != null) clearMainTaskLeashCrop(mainTask.id);
                } catch (Throwable error) {
                    log("main task crop clear failed: " + error);
                }
            })) {
                log("main task crop clear skipped: no shell queue");
            }
        }, delayMs);
    }

    /** 副任务区在滑动起始侧，主区在另一侧：左角滑入 → 主区在右；右角滑入 → 主区在左。 */
    private static volatile int pendingMainSide = -1;

    public static void setPendingMainSide(boolean mainOnRight) {
        MiStepHost host = sInstance;
        // 已经打开时的滑动是“关闭”，不改变下一次打开的方向。
        if (host != null && host.scene == ACTIVE) return;
        pendingMainSide = mainOnRight ? 1 : 0;
    }

    private void consumePendingMainSide() {
        int pending = pendingMainSide;
        if (pending < 0) return;
        pendingMainSide = -1;
        boolean right = pending == 1;
        if (right != mainOnRight) {
            log("pending main side applied: " + (right ? "right" : "left"));
            setMainSide(right);
        }
    }

    /** 调试广播：把主区任务 leash 从主区尺寸动画到目标槽（view 级交换动画的 POC）。 */
    public static void debugLeashAnim(int slotIndex, int durationMs, String pkg) {
        MiStepHost host = sInstance;
        if (host == null) {
            log("debugLeashAnim: host not started");
            return;
        }
        host.main.post(() -> host.runLeashAnimPoc(slotIndex, Math.max(150, durationMs), pkg));
    }

    private volatile int leashAnimFrames;
    /** POC 期间该格的 SF 底板必须停止心跳重建，否则会盖住动画中的真实任务画面。 */
    private volatile int leashPocSlot = -1;

    private void runLeashAnimPoc(int slotIndex, long durationMs, String pkg) {
        if (scene != ACTIVE || layout == null || slotIndex <= SLOT_MAIN
                || slotIndex >= SLOT_COUNT || slots[slotIndex].rect == null) {
            log("leash anim POC skipped slot=" + slotIndex + " scene=" + scene);
            return;
        }
        final int index = slotIndex;
        if (!executeOnShell(() -> {
            try {
                LiveTask task = null;
                try {
                    task = findMainTask();
                } catch (Throwable error) {
                    log("leash anim: findMainTask failed: " + error);
                }
                if (task == null && pkg != null) {
                    try {
                        task = findPackageTask(pkg);
                        log("leash anim: package fallback task="
                                + (task == null ? -1 : task.id) + " pkg=" + pkg);
                    } catch (Throwable error) {
                        log("leash anim: findPackageTask failed: " + error);
                    }
                }
                if (task == null) {
                    log("leash anim POC: no main task pkg=" + pkg);
                    return;
                }
                final LiveTask resolved = task;
                Object organizer = shellOrganizer();
                Object leash = organizer == null ? null
                        : ShellCompat.taskLeash(organizer, resolved.id);
                if (leash == null
                        || !Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                    log("leash anim POC: no leash task=" + resolved.id);
                    return;
                }
                main.post(() -> animateLeashPoc(leash, slots[index].rect, index, resolved.id, durationMs));
            } catch (Throwable error) {
                log("leash anim POC setup failed: " + error);
            }
        })) {
            log("leash anim POC skipped: no shell queue");
        }
    }

    private void animateLeashPoc(Object leash, int[] rect, int slotIndex, int taskId,
            long durationMs) {
        final Rect dest = new Rect(rect[0], rect[1], rect[2], rect[3]);
        final float ratio = layout.mainScale;
        final float endScaleX = dest.width() / (ratio * screenW);
        final float endScaleY = dest.height() / (ratio * screenH);
        final float endX = (dest.left - layout.mainOffsetX) / ratio;
        final float endY = (dest.top - layout.mainOffsetY) / ratio;
        leashAnimFrames = 0;
        hideSlotChromeForPoc(slotIndex, true);
        try {
            ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(durationMs);
            anim.setInterpolator(new PathInterpolator(0.34f, 0.69f, 0.1f, 1f));
            anim.addUpdateListener(a -> {
                float f = (float) a.getAnimatedValue();
                applyLeashTransform(leash, endX * f, endY * f,
                        1f + (endScaleX - 1f) * f, 1f + (endScaleY - 1f) * f);
            });
            anim.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) {
                    applyLeashTransform(leash, endX, endY, endScaleX, endScaleY);
                    log("leash anim POC finished task=" + taskId + " dest=" + dest
                            + " frames=" + leashAnimFrames);
                    main.postDelayed(() -> reverseLeashPoc(leash, taskId, slotIndex), 1200L);
                }
            });
            anim.start();
            log("leash anim POC start task=" + taskId + " dest=" + dest
                    + " duration=" + durationMs + " endScale=" + endScaleX + "x" + endScaleY);
        } catch (Throwable error) {
            log("leash anim POC failed: " + error);
        }
    }

    /** POC 期间隐藏目标格的宿主底板，让真实任务画面能在格子里可见（正式交换也会这么做）。 */
    private void hideSlotChromeForPoc(int slotIndex, boolean hide) {
        try {
            leashPocSlot = hide ? slotIndex : -1;
            View backing = sideBackingViews[slotIndex];
            if (backing != null) {
                backing.setVisibility(hide ? View.GONE : View.VISIBLE);
            }
            Slot slot = slots[slotIndex];
            if (slot != null) {
                if (hide) {
                    if (slot.hint != null) slot.hint.setVisibility(View.GONE);
                    removeCellBackground(slot);
                } else if (slot.hint != null) {
                    slot.hint.setVisibility(View.VISIBLE);
                }
            }
            if (root != null) {
                root.requestLayout();
                root.invalidate();
            }
            log("leash anim POC slot chrome hidden=" + hide + " slot=" + slotIndex);
        } catch (Throwable error) {
            log("leash anim chrome failed: " + error);
        }
    }

    private void reverseLeashPoc(Object leash, int taskId, int slotIndex) {
        // POC 只验证“主窗 live 缩小”；hold 后直接回位，避免再引入一套反向动画。
        applyLeashTransform(leash, 0f, 0f, 1f, 1f);
        hideSlotChromeForPoc(slotIndex, false);
        log("leash anim POC restored task=" + taskId);
    }

    /**
     * view 级主窗动画：把真实主任务 leash 在桥的洞内从主区矩形缩进目标格。
     * 与 SwapPreview 同时长、同曲线，桥只画侧栏/背景，主窗画面是真实任务表面。
     */
    private void startLiveMainShrink(Promotion ticket) {
        Object leash = ticket.mainLeash;
        if (leash == null || ticket.slot == null || ticket.slot.rect == null) return;
        int[] rect = ticket.slot.rect;
        final Rect dest = new Rect(rect[0], rect[1], rect[2], rect[3]);
        final float ratio = layout.mainScale;
        final float endScaleX = dest.width() / (ratio * screenW);
        final float endScaleY = dest.height() / (ratio * screenH);
        final float endX = (dest.left - layout.mainOffsetX) / ratio;
        final float endY = (dest.top - layout.mainOffsetY) / ratio;
        try {
            ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(SwapPreview.DURATION_MS);
            anim.setInterpolator(new PathInterpolator(0.34f, 0.69f, 0.1f, 1f));
            anim.addUpdateListener(a -> {
                float f = (float) a.getAnimatedValue();
                applyLeashTransform(leash, endX * f, endY * f,
                        1f + (endScaleX - 1f) * f, 1f + (endScaleY - 1f) * f);
            });
            anim.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) {
                    applyLeashTransform(leash, endX, endY, endScaleX, endScaleY);
                    log("live main shrink finished task=" + ticket.taskId
                            + " dest=" + dest + " frames=" + leashAnimFrames);
                }
            });
            leashAnimFrames = 0;
            anim.start();
            log("live main shrink start task=" + ticket.taskId + " dest=" + dest
                    + " duration=" + SwapPreview.DURATION_MS);
        } catch (Throwable error) {
            log("live main shrink failed: " + error);
        }
    }

    private void applyLeashTransform(Object leash, float x, float y, float sx, float sy) {
        try {
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            try {
                XposedHelpers.callMethod(tx, "setPosition", leash, x, y);
                XposedHelpers.callMethod(tx, "setMatrix", leash, sx, 0f, 0f, sy);
                XposedHelpers.callMethod(tx, "apply");
                leashAnimFrames++;
            } finally {
                try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {}
            }
        } catch (Throwable error) {
            log("leash anim frame failed: " + error);
        }
    }

    /** Bounds of the visible main pane while the host owns the display zoom. */
    static Rect activeMainBounds() {
        MiStepHost h = sInstance;
        if (h == null || h.scene != ACTIVE || !h.screenOn || h.layout == null) return null;
        MiStepLayout active = h.layout;
        return new Rect(active.mainX, active.mainY,
                active.mainX + active.mainWidth, active.mainY + active.mainHeight);
    }

    /** Workspace matrix for a registered native main-task animation, never for a swap. */
    static float[] activeMainTransform() {
        MiStepHost h = sInstance;
        if (h == null || !hostSceneActive() || h.layout == null
                || h.promotion != null || h.transferBusy || h.keyguardLocked) return null;
        MiStepLayout current = h.layout;
        return new float[]{current.mainScale, current.mainOffsetY, current.mainOffsetX};
    }

    static Rect nativeFreeformAnimationStart(Object change) {
        MiStepHost h = sInstance;
        float[] transform = activeMainTransform();
        if (h == null || transform == null || change == null) return null;
        try {
            Object task = XposedHelpers.callMethod(change, "getTaskInfo");
            if (task == null || windowModeOf(task) != 5
                    || XposedHelpers.getIntField(task, "displayId") != 0
                    || h.isSideToken(XposedHelpers.getObjectField(task, "token"))) return null;
            int startRotation = (Integer) XposedHelpers.callMethod(change, "getStartRotation");
            int endRotation = (Integer) XposedHelpers.callMethod(change, "getEndRotation");
            if (startRotation < 0 || startRotation != endRotation) return null;
            return NativeFreeformAnimation.startBounds(
                    (Rect) XposedHelpers.callMethod(change, "getStartAbsBounds"),
                    h.layout.width, h.layout.height, transform);
        } catch (Throwable error) { return null; }
    }

    static float[] activeStatusBarTransform() {
        MiStepHost h = sInstance;
        if (h == null || !h.zoomed || !h.screenOn || h.keyguardLocked || h.layout == null
                || h.root == null || h.root.getVisibility() != View.VISIBLE) return null;
        MiStepLayout current = h.layout;
        return new float[]{current.mainScale, current.mainOffsetY, current.mainOffsetX};
    }

    static float[] activeIslandMonitorTransform() {
        MiStepHost h = sInstance;
        if (h == null || SystemClock.uptimeMillis() < h.zoomAnimUntil) return null;
        return activeMainTransform();
    }

    static boolean hostSceneActive() {
        MiStepHost h = sInstance;
        return h != null && h.zoomed && h.scene == ACTIVE && h.screenOn
                && h.root != null && h.root.getVisibility() == View.VISIBLE;
    }

static boolean workspaceShadeBlurActive() {
        MiStepHost h = sInstance;
        return h != null && !h.keyguardLocked && !h.retainedForLock && hostSceneActive();
    }

    static boolean shouldClampAnimationBounds(Object info, Object change) {
        MiStepHost h = sInstance;
        if (h == null || info == null || change == null) return false;
        try {
            int transitionType = (Integer) XposedHelpers.callMethod(info, "getType");
            int changeMode = (Integer) XposedHelpers.callMethod(change, "getMode");
            Object task = XposedHelpers.callMethod(change, "getTaskInfo");
            if (task == null) return false;
            Object token = XposedHelpers.getObjectField(task, "token");
            boolean sideTask = token == null || h.isSideToken(token) || windowModeOf(task) == 6;
            int startRotation = -1;
            int endRotation = -1;
            try {
                startRotation = (Integer) XposedHelpers.callMethod(change, "getStartRotation");
                endRotation = (Integer) XposedHelpers.callMethod(change, "getEndRotation");
            } catch (Throwable ignored) { }
            boolean rotating = startRotation >= 0 && endRotation >= 0
                    && startRotation != endRotation;
            return TransitionAnimationPolicy.shouldClampOpenBounds(
                    hostSceneActive(), h.promotion != null || h.transferBusy,
                    transitionType, changeMode, sideTask, windowModeOf(task), rotating);
        } catch (Throwable error) {
            return false;
        }
    }

    /** 等 TaskView 就绪再启动；宿主刚建时窗口可能还没 attach。 */
    private void launchWhenReady(int slot, String pkg, int attempt) {
        if (slot <= SLOT_MAIN || slot >= SLOT_COUNT) {
            return;
        }
        if (slots[slot].view == null && attempt < 8) {
            main.postDelayed(() -> launchWhenReady(slot, pkg, attempt + 1), 400L);
            return;
        }
        launchPackage(slot, pkg);
    }

    private void toggleVisibility() {
        main.post(() -> {
            if (scene == SUSPENDED) resumeSession();
            else if (scene == ACTIVE) suspendSession("exit");
            else if (scene == SUSPENDING) resumeAfterTabletResize = false;
        });
    }

    /** Transfer live tasks first. Removing a SurfaceView while still bound hides its task. */
    private void suspendSession(String reason) {
        gestureHold.clear();
        MiStepCropPanel.dismiss();
        if (contentDrag != null) contentDrag.close();
        if (portalSource != null) portalSource.close();
        if (topBar != null) topBar.closeQuickAppPicker();
        if (!"native-landscape".equals(reason)) landscapeSuspended = false;
        if (!"display-layout-change".equals(reason)) resumeAfterTabletResize = false;
        statusBar.restore(); // Includes a deferred exit while native ownership is changing.
        MiStepClipboard.get(ctx).close();
        if (root == null) return;
        cancelAllSideLaunchPops();
        releaseSideScrollCancelled();
        cancelMainSideSwitch();
        if (scene == RESUMING) {
            pendingSuspendReason = reason;
            suspendRequested = true;
            if (!workspaceEntering) return; // A native readoption still owns its callback.
            workspaceEntering = false;
            workspaceGeneration++; // Cancel a pending first-frame entry before it can shrink again.
            scene = ACTIVE;
        }
        if (scene != ACTIVE) return;
        if (promotion != null || transferBusy) {
            pendingSuspendReason = reason;
            suspendRequested = true;
            if (cellMotion != null) cellMotion.finish();
            if (sideDismiss != null && sideDismiss.isTracking()) sideDismiss.settle(false);
            log("suspend queued after task transfer: " + reason);
            if (promotion != null && (promotion.nativeSwap || promotion.externalLaunch))
                failPromotion(promotion, "suspend requested: " + reason);
            return;
        }
        for (Slot slot : slots) {
            if (slot.launching) {
                pendingSuspendReason = reason;
                suspendRequested = true;
                log("suspend queued after launch: " + reason);
                return;
            }
        }
        if (sideArmed || sideCaptured || isSideMotionRunning()) finishSideScroll();
        final boolean keepBoundTasks = ("exit".equals(reason) || "homekey".equals(reason))
                && canRetainBoundTasks();
        final boolean tabletResize = "display-layout-change".equals(reason) && DeviceProfile.isTablet(ctx);
        resumeAfterTabletResize = tabletResize;
        retainedExitSourceEpoch = keepBoundTasks ? sceneEpoch : -1;
        retainedOnExit = keepBoundTasks;
        sceneEpoch++;
        scene = SUSPENDING;
        if (!keepBoundTasks) resetTopForSuspend();
        publishDesktopSideTasks();
        suspendRequested = false;
        pendingSuspendReason = null;
        closeSwapPreview();
        closeCellMovePreview();
        // fullscreen-only 的镜像承载任务仍在主区：退出前先移回，避免下次进入是一块黑屏。
        restoreCarrierToMain();
        if (mainBackdrop != null) {
            mainBackdrop.recycle();
            mainBackdrop = null;
        }
        hideIme();
        workspaceEntering = false;
        final long exitAnimation = ++workspaceGeneration;
        if (screenOn) writeZoomAnimated(false); else writeZoom(false);
        setZoomState(false);
        log("suspend begin; retain live task identities: " + reason);
        final long exitEpoch = sceneEpoch;
        Runnable returnTasks = () -> {
            if (scene != SUSPENDING || sceneEpoch != exitEpoch) return;
            if (keepBoundTasks) finishRetainedSuspend(exitEpoch);
            else returnUnboundOwnedCandidates(exitEpoch, () -> parkNext(1, tabletResize));
        };
        if (screenOn) playWorkspaceFade(false, exitAnimation, returnTasks);
        else {
            android.animation.ValueAnimator previous = workspaceAnimator;
            workspaceAnimator = null;
            if (previous != null) previous.cancel();
            setWorkspaceAlpha(0f);
            returnTasks.run();
        }
    }

    private boolean canRetainBoundTasks() {
        if (root == null || root.getVisibility() != View.VISIBLE || !screenOn || retainedForLock
                || promotion != null || transferBusy || workspaceEntering || workspaceAnimator != null
                || topTransition != null || topSelectionPending
                || (topRoll != null && topRoll.rolling()) || cellMotion != null
                || (sideDismiss != null && sideDismiss.isTracking())) return false;
        int bound = 0;
        for (Slot slot : slots) {
            if (slot == null || !slot.occupied) continue;
            if (!isActive(slot) || slot.parked || slot.frozen || slot.promoting || slot.launching
                    || slot.closing || slot.nativeReleasePending || slot.windowMode != 6
                    || slot.taskToken == null || !controllerOwns(slot, slot.taskId, slot.taskToken)) return false;
            bound++;
        }
        if (bound == 0) return false;
        for (OwnedTask task : ownedTasks.values()) if (task.recoveryCandidate) return false;
        return true;
    }

    private void finishRetainedSuspend(long epoch) {
        if (scene != SUSPENDING || sceneEpoch != epoch) return;
        retainedOnExit = true;
        releaseWorkspaceBackdrop();
        root.setVisibility(View.GONE);
        setMirrorLayerVisible(false);
        scene = SUSPENDED;
        publishDesktopSideTasks();
        log("host hidden; live TaskView bindings retained: " + describeTasks());
        releaseVisibleNativeRetainedTask();
        scheduleDisplayGeometryRefresh();
    }

    /** A native launch may change the task before the exit fade completes. */
    private void releaseVisibleNativeRetainedTask() {
        for (Slot slot : slots) {
            if (slot.index <= SLOT_MAIN || !slot.occupied || slot.parked || slot.controller == null) continue;
            try {
                Object info = ShellCompat.currentTaskInfo(slot.controller, slot.taskId);
                if (ordinaryRoot(info, 1) && XposedHelpers.getBooleanField(info, "isRunning")) {
                    releaseRetainedTaskToMain(slot, true);
                    return;
                }
            } catch (Throwable unavailable) {
                log("retained native launch check unavailable slot=" + slot.index + ": " + unavailable);
            }
        }
    }

    /** A pending swap can leave A outside the saved slot; it remains in the recovery ledger. */
    private void returnUnboundOwnedCandidates(long epoch, Runnable complete) {
        OwnedTask next = null;
        for (OwnedTask candidate : ownedTasks.values()) {
            if (!candidate.recoveryCandidate) continue;
            boolean inSlot = false;
            for (Slot slot : slots) if (slot.index > 0 && slot.occupied
                    && candidate.token.equals(slot.taskToken)) { inSlot = true; break; }
            if (!inSlot) { next = candidate; break; }
        }
        if (next == null) { complete.run(); return; }
        returnUnboundOwnedCandidate(next, epoch, 0, complete);
    }

    private void returnUnboundOwnedCandidate(OwnedTask candidate, long epoch, int attempt, Runnable complete) {
        if (scene != SUSPENDING || sceneEpoch != epoch || ownedTasks.get(candidate.token) != candidate) return;
        if (!executeOnShell(() -> {
            if (scene != SUSPENDING || sceneEpoch != epoch || ownedTasks.get(candidate.token) != candidate) return;
            boolean ready = false;
            String error = "owned candidate not yet returned";
            try {
                Object controller = candidate.recoveryController;
                if (controller == null || candidate.userId < 0) throw new IllegalStateException("candidate owner/user absent");
                LiveTask identity = new LiveTask(candidate.id, candidate.token, null);
                Object organizer = XposedHelpers.getObjectField(controller, "mTaskOrganizer");
                Object core = rootInfo(identity);
                Object appeared;
                synchronized (XposedHelpers.getObjectField(organizer, "mLock")) {
                    appeared = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(
                            organizer, "mTasks")).get(candidate.id);
                    if (appeared != null && !identity.matches(XposedHelpers.callMethod(appeared, "getTaskInfo")))
                        throw new IllegalStateException("candidate canonical token changed");
                }
                if (core == null) {
                    if (appeared != null) throw new IllegalStateException("candidate still in organizer outside root list");
                    Object pending = XposedHelpers.getObjectField(controller, "mPendingInfo");
                    if (candidate.token.equals(XposedHelpers.getObjectField(controller, "mTaskToken"))
                            || (pending != null && identity.matches(pending)))
                        throw new IllegalStateException("candidate still referenced by its controller");
                    ready = true; // Exact task is gone from both sources, never infer death from roots alone.
                } else {
                    if (!identity.matches(core) || XposedHelpers.getIntField(core, "userId") != candidate.userId
                            || (!ordinaryRoot(core, 1) && !ordinaryRoot(core, 6)))
                        throw new IllegalStateException("candidate identity/user/display/role changed");
                    Slot recovery = new Slot(-1);
                    recovery.controller = controller; recovery.taskId = candidate.id;
                    recovery.taskToken = candidate.token;
                    Promotion handback = new Promotion(recovery, new Slot[0]);
                    handback.background = true; handback.candidateRecovery = true;
                    if (attempt == 0 || ordinaryRoot(core, 6)) {
                        if (!applyWct("return-unbound-owned-candidate", fullscreenExitTransaction(handback)))
                            throw new IllegalStateException("candidate fullscreen transaction refused");
                    } else {
                        handoffPromotedTask(handback);
                        ready = handback.handoffComplete;
                    }
                }
            } catch (Throwable failure) { error = failure.toString(); }
            final boolean returned = ready;
            final String detail = error;
            main.post(() -> {
                if (scene != SUSPENDING || sceneEpoch != epoch || ownedTasks.get(candidate.token) != candidate) return;
                if (returned) {
                    ownedTasks.remove(candidate.token);
                    log("unbound owned candidate returned alive task=" + candidate.id);
                    returnUnboundOwnedCandidates(epoch, complete);
                } else if (attempt < 3) {
                    main.postDelayed(() -> returnUnboundOwnedCandidate(candidate, epoch, attempt + 1, complete), 350L);
                } else {
                    // Preserve the exact A/B ledger and attached surfaces for a later explicit exit.
                    scene = ACTIVE;
                    if (screenOn && !keyguardLocked) { setWorkspaceAlpha(1f); writeZoom(true); setZoomState(true); }
                    log("suspend stopped; unresolved owned candidate retained task=" + candidate.id + ": " + detail);
                }
            });
        })) {
            scene = ACTIVE;
            if (screenOn && !keyguardLocked) { setWorkspaceAlpha(1f); writeZoom(true); setZoomState(true); }
            log("suspend stopped; owned candidate Shell executor unavailable task=" + candidate.id);
        }
    }

    private void parkNext(int index, boolean keepTopBinding) {
        if (index >= slots.length) {
            releaseWorkspaceBackdrop();
            root.setVisibility(View.GONE);
            setMirrorLayerVisible(false);
            scene = SUSPENDED;
            publishDesktopSideTasks();
            log("host suspended; all side tasks returned alive: " + describeTasks());
            scheduleDisplayGeometryRefresh();
            return;
        }
        Slot slot = slots[index];
        if (!slot.occupied || slot.parked || slot.taskToken == null) {
            parkNext(index + 1, keepTopBinding);
            return;
        }
        returnToSystem(slot, false, () -> {
            if (index == SLOT_TOP && !keepTopBinding) {
                topTaskState.sceneChanged();clearSlot(slot);topFace=false;
                if(topRoll!=null)topRoll.reset(false);
                if(topBar!=null && !layout.tabletLandscape) {topBar.setVisibility(View.VISIBLE);topBar.bringToFront();}
                if(topTaskPane!=null)topTaskPane.setVisibility(View.INVISIBLE);
            }
            parkNext(index + 1, keepTopBinding);
        }, error -> {
            // Some peers may already be parked. Restore them before exposing ACTIVE again.
            resumeAfterTabletResize = false;
            scene = RESUMING;
            setWorkspaceAlpha(1f);
            writeZoom(true);
            setZoomState(true);
            log("suspend incomplete; restore parked peers before resuming: " + error);
            resumeNext(1, sceneEpoch);
        });
    }

    private void resumeSession() {
        if (scene != SUSPENDED || !screenOn || root == null || !MiStepEntryGuard.canOpen(ctx)) return;
        resumeAfterTabletResize = false;
        landscapeSuspended = false;
        scene = RESUMING;
        final long epoch = ++sceneEpoch;
        // Read the foreground before showing our overlay or reclaiming any saved task.
        // A desktop launch while suspended is the user's new main-task choice.
        if (!executeOnShell(() -> {
            try {
                final java.util.Set<Object> foreground = new java.util.HashSet<>();
                for (Object info : rootInfos()) {
                    if (RetainedTaskRestorePolicy.preserveAsMain(ordinaryRoot(info, 1),
                            XposedHelpers.getBooleanField(info, "isVisible"),
                            XposedHelpers.getBooleanField(info, "isFocused"))) {
                        foreground.add(XposedHelpers.getObjectField(info, "token"));
                    }
                }
                main.post(() -> {
                    if (scene != RESUMING || sceneEpoch != epoch) return;
                    if (retainedOnExit) {
                        releaseForegroundRetainedTasks(epoch, foreground, 0,
                                () -> showResumingSession(epoch));
                        return;
                    }
                    for (Slot saved : slots) {
                        if (saved.parked && saved.occupied && saved.taskToken != null
                                && !RetainedTaskRestorePolicy.reclaim(
                                        saved.occupied, saved.parked, saved.taskToken, foreground)) {
                            int id = saved.taskId;
                            TaskWindowState state = saved.windowState;
                            saved.windowState = null;
                            clearSlot(saved); // Forget the slot; never remove or move the live task.
                            if (state != null) { state.slotIndex = SLOT_MAIN; state.active = true; }
                            log("resume kept desktop foreground task=" + id + " in main; old cell released");
                        }
                    }
                    showResumingSession(epoch);
                });
            } catch (Throwable error) {
                main.post(() -> {
                    if (scene != RESUMING || sceneEpoch != epoch) return;
                    scene = SUSPENDED;
                    log("resume stopped before reclaiming tasks: " + error);
                });
            }
        })) { scene = SUSPENDED; log("resume stopped: no Shell queue"); }
    }

    private void releaseForegroundRetainedTasks(long epoch, java.util.Set<Object> foreground,
            int index, Runnable complete) {
        if (scene != RESUMING || sceneEpoch != epoch) return;
        if (index >= slots.length) { complete.run(); return; }
        Slot slot = slots[index];
        if (!retainedOnExit || slot == null || !slot.occupied || slot.taskToken == null
                || !foreground.contains(slot.taskToken)) {
            releaseForegroundRetainedTasks(epoch, foreground, index + 1, complete);
            return;
        }
        int taskId = slot.taskId;
        Object token = slot.taskToken;
        if (!controllerOwns(slot, taskId, token)) {
            TaskWindowState state = slot.windowState;
            slot.windowState = null;
            clearSlot(slot);
            if (state != null) { state.slotIndex = SLOT_MAIN; state.active = true; }
            log("resume kept externally opened task=" + taskId + " in main");
            retainedOnExit = hasBoundTasks();
            releaseForegroundRetainedTasks(epoch, foreground, index + 1, complete);
            return;
        }
        returnToSystem(slot, true, () -> {
            clearSlot(slot);
            retainedOnExit = hasBoundTasks();
            log("resume released externally opened task=" + taskId + " to main");
            releaseForegroundRetainedTasks(epoch, foreground, index + 1, complete);
        }, error -> {
            if (scene == RESUMING && sceneEpoch == epoch) {
                scene = SUSPENDED;
                log("resume kept hidden; foreground task handoff failed id=" + taskId + ": " + error);
            }
        });
    }

    private boolean hasBoundTasks() {
        for (Slot slot : slots) if (slot != null && slot.occupied && !slot.parked
                && slot.taskToken != null) return true;
        return false;
    }

    private void showResumingSession(long epoch) {
        if (scene != RESUMING || sceneEpoch != epoch) return;
        if (retainedForLock) { keyguardResumeIndex = 1; return; }
        if (!MiStepEntryGuard.canOpen(ctx)) { scene = SUSPENDED; return; }
        if (DeviceProfile.isTablet(ctx)) refreshDisplayGeometry();
        consumePendingMainSide();
        setWorkspaceAlpha(0f);
        root.setVisibility(View.VISIBLE);
        setMirrorLayerVisible(true);
        main.postDelayed(this::collapseStatusBarPanels, 220L);
        beginWorkspaceEntry(() -> {
            if (scene != RESUMING || sceneEpoch != epoch) return;
            if (retainedOnExit) completeWorkspaceResume(epoch, true);
            else resumeNext(1, epoch);
        });
    }

    private void confirmRetainedResume(long epoch, int attempt, boolean visibilityRestored, Runnable reveal) {
        if (scene != RESUMING || sceneEpoch != epoch || !retainedOnExit) return;
        if (retainedForLock) { keyguardResumeIndex = 1; return; }
        if (suspendRequested || !screenOn) {
            scene = ACTIVE;
            suspendSession("navigation-during-retained-resume");
            return;
        }
        if (!executeOnShell(() -> {
            try {
                Object shell = shellTransitionsObject();
                Runnable check = () -> {
                    if (scene != RESUMING || sceneEpoch != epoch || !retainedOnExit
                            || !screenOn || suspendRequested || retainedForLock) return;
                    String detail = null;
                    java.util.ArrayList<Object> hiddenRows = new java.util.ArrayList<>();
                    try {
                        java.util.List<?> roots = rootInfos();
                        for (Slot slot : slots) {
                            if (slot == null || !slot.occupied || slot.parked) continue;
                            LiveTask live = new LiveTask(slot);
                            Object core = null;
                            for (Object info : roots) {
                                if (live.matches(info)) { core = info; break; }
                            }
                            if (!isActive(slot) || !controllerOwns(slot, slot.taskId, slot.taskToken)
                                    || !ordinaryRoot(core, 6)) {
                                detail = "task/controller mismatch slot=" + slot.index;
                                hiddenRows.clear();
                                break;
                            }
                            boolean onScreen = presentsSlot(slot);
                            boolean offscreenAlive = !onScreen && keepsOffscreenSideAlive(slot)
                                    && slot.view != null && slot.view.getVisibility() == View.VISIBLE;
                            if (onScreen && (!cellPresentationVisible(slot)
                                    || slot.view == null || slot.view.getVisibility() != View.VISIBLE)) continue;
                            if (!onScreen && !offscreenAlive) continue;
                            if (onScreen) {
                                Object leash = getSurfaceField(slot.controller, "mTaskLeash");
                                if (leash == null || getSurfaceField(slot.controller, "mSurfaceControl") == null
                                        || !mayWriteSideSurface(slot)) {
                                    detail = "task surface unavailable slot=" + slot.index;
                                    hiddenRows.clear();
                                    break;
                                }
                                if (!XposedHelpers.getBooleanField(core, "isVisible")) {
                                    if (detail == null) detail = "task hidden slot=" + slot.index;
                                    hiddenRows.add(slot.taskToken);
                                }
                            } else if (!XposedHelpers.getBooleanField(core, "isVisible")) {
                                // 离屏保活格慢半拍不阻断工作区揭示；仅加入唤醒事务，不置 detail。
                                hiddenRows.add(slot.taskToken);
                            }
                        }
                        boolean restore = !visibilityRestored && !hiddenRows.isEmpty()
                                && scene == RESUMING && sceneEpoch == epoch && retainedOnExit
                                && screenOn && !suspendRequested && !retainedForLock;
                        if (restore) {
                            // Wake the visible roots together before waiting for native TaskView transitions.
                            Object wct = Class.forName("android.window.WindowContainerTransaction")
                                    .getDeclaredConstructor().newInstance();
                            for (Object token : hiddenRows) {
                                XposedHelpers.callMethod(wct, "setHidden", token, false);
                                roleWct(wct, "setForceTranslucent", token, true, null);
                                roleWct(wct, "setAlwaysOnTop", token, true, null);
                                boolean focusable = false;
                                for (Slot s : slots) if (s.taskToken != null && s.taskToken.equals(token))
                                    focusable = s.sideRow < 0 || s.sideShown;
                                XposedHelpers.callMethod(wct, "setFocusable", token, focusable);
                                XposedHelpers.callMethod(wct, "reorder", token, true);
                            }
                            restore = applyWct("resume-retained-side-rows", wct);
                        }
                        final boolean restored = visibilityRestored || restore;
                        final String result = detail;
                        main.post(() -> finishRetainedResumeCheck(epoch, attempt, restored, result, reveal));
                    } catch (Throwable error) {
                        main.post(() -> finishRetainedResumeCheck(
                                epoch, attempt, visibilityRestored, error.toString(), reveal));
                    }
                };
                if (attempt == 0 || ShellCompat.isLegacyTaskViewMode(ctx.getClassLoader())) check.run();
                else ShellCompat.call(shell, "runOnIdle", check);
            } catch (Throwable error) {
                main.post(() -> finishRetainedResumeCheck(
                        epoch, attempt, visibilityRestored, error.toString(), reveal));
            }
        })) finishRetainedResumeCheck(epoch, attempt, visibilityRestored, "no Shell queue", reveal);
    }

    private void finishRetainedResumeCheck(long epoch, int attempt, boolean visibilityRestored,
            String detail, Runnable reveal) {
        if (scene != RESUMING || sceneEpoch != epoch || !retainedOnExit) return;
        if (retainedForLock) { keyguardResumeIndex = 1; return; }
        if (suspendRequested || !screenOn) {
            scene = ACTIVE;
            suspendSession("navigation-during-retained-resume");
            return;
        }
        if (detail == null && attempt > 0) {
            setWorkspaceAlpha(0f);
            log("retained resume surfaces ready before workspace entry");
            reveal.run();
        } else if (attempt < 6) {
            main.postDelayed(() -> confirmRetainedResume(epoch, attempt + 1, visibilityRestored, reveal), 48L);
        } else {
            log("retained resume fell back to native task handback: " + detail);
            retainedOnExit = false;
            scene = ACTIVE;
            suspendSession("retained-resume-fallback");
        }
    }

    private void completeWorkspaceResume(long epoch, boolean retained) {
        if (scene != RESUMING || sceneEpoch != epoch) return;
        scene = ACTIVE;
        retainedOnExit = false;
        configureTabletTools();
        publishDesktopSideTasks();
        requestCompaction();
        topBar.applyOptions(workspaceOptions);
        refreshQuickApps();
        reassertSideTaskViews(retained ? "resume retained bindings" : "resume complete");
        log((retained ? "host resumed with retained task bindings: "
                : "host resumed from retained task identities: ") + describeTasks());
        // 副格任务可能在真实窗口完成重挂前暂时成为 WM 焦点；恢复后重新聚焦现存主任务。
        preferMainAfterTopChange();
        finishPendingSuspend();
    }

    private void resumeNext(int index, long epoch) {
        if (scene != RESUMING || epoch != sceneEpoch) return;
        if (retainedForLock) { keyguardResumeIndex = index; return; }
        if (suspendRequested || !screenOn) {
            scene = ACTIVE;
            suspendSession("navigation-during-resume");
            return;
        }
        if (index >= slots.length) {
            completeWorkspaceResume(epoch, false);
            return;
        }
        Slot slot = slots[index];
        if (!slot.occupied || !slot.parked || fixedCellOutsideLayout(slot)) {
            resumeNext(index + 1, epoch);
            return;
        }
        LiveTask saved = new LiveTask(slot);
        Runnable next = () -> resumeNext(index + 1, epoch);
        Consumer<String> unavailable = error -> {
            // External task removal is a real empty cell; a failed admission never launches it.
            updateHint(slot);
            log("resume task unavailable; keep existing system task, no relaunch: " + error);
            next.run();
        };
        if (index != SLOT_TOP) {
            adoptExisting(slot, saved, next, unavailable);
            return;
        }
        TopTaskState.Key owner = topTaskState.owner();
        if (owner == null || owner.taskId != saved.id || !owner.token.equals(saved.token)) {
            clearSlot(slot);
            next.run();
            return;
        }
        MiStepLayout destination = layout;
        long binding = slot.taskEpoch;
        prepareTopViewport(owner, () -> {
            if (scene != RESUMING || epoch != sceneEpoch) return;
            if (destination != layout || suspendRequested || !screenOn || retainedForLock) {
                resumeNext(index, epoch);
                return;
            }
            if (!slot.occupied || !slot.parked || slot.taskEpoch != binding
                    || !owner.equals(topTaskState.owner())) {
                next.run();
                return;
            }
            adoptExisting(slot, saved, () -> {
                revealRestoredTop();
                next.run();
            }, unavailable);
        }, error -> {
            if (scene == RESUMING && epoch == sceneEpoch) unavailable.accept(error);
        });
    }

    private void revealRestoredTop() {
        topFace = true;
        if (!layout.tabletLandscape) {
            topRoll.reset(true);
            topBar.setVisibility(View.INVISIBLE);
            topTaskPane.setVisibility(View.VISIBLE);
        }
        updateTopTaskGeometry();
        Slot upper = slots[SLOT_TOP];
        updateHint(upper);
        updateTouchRegion(upper);
        reapplyScale(upper);
    }

    private void finishPendingSuspend() {
        if (suspendRequested && scene == ACTIVE && promotion == null && !transferBusy) {
            String reason = pendingSuspendReason;
            pendingSuspendReason = null;
            suspendRequested = false;
            suspendSession(reason == null ? "deferred" : reason);
        }
    }

    /** Process-wide hooks, restricted to these exact three view/controller identities. */
    private static final ThreadLocal<java.util.List<MiStepSideClose>> nativeCloses = new ThreadLocal<>();
    private static final ThreadLocal<Object> closeStartTransaction = new ThreadLocal<>();
    private static final ThreadLocal<java.util.List<?>> externalChanges = new ThreadLocal<>();
    private static final ThreadLocal<Object> closeFinishTransaction = new ThreadLocal<>();
    private static final ThreadLocal<Object> legacyAppearingView = new ThreadLocal<>();
    private static void installLogicalBoundsHooks(ClassLoader cl) {
        if (boundsHooksReady) return;
        java.util.List<XC_MethodHook.Unhook> installed = new java.util.ArrayList<>();
        try {
            Class<?> view = ShellCompat.taskViewClass(cl);
            Class<?> listener = ShellCompat.taskViewListenerClass(cl);
            final boolean legacy = ShellCompat.isLegacyTaskViewMode(cl)
                    || ShellCompat.isLegacyTaskView(view);
            if (legacy) {
                installed.addAll(XposedBridge.hookAllMethods(view, "onComputeInternalInsets",
                        new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        if (h != null && h.ownsViewOrController(p.thisObject)) p.setResult(null);
                    }
                }));
                installed.addAll(XposedBridge.hookAllMethods(view, "onLocationChanged",
                        new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        if (h == null || !h.ownsViewOrController(p.thisObject)) return;
                        if (p.args.length == 0 && (MiStepLegacyTaskTransfer.transferring(p.thisObject)
                                || h.holdsLiveFlipZoom())) {
                            p.setResult(null); // 同步交接或翻边布局切换期间由角色 WCT 统一维护逻辑边界。
                            return;
                        }
                        if (p.args.length != 1 || p.args[0] == null) return;
                        Slot slot = h.slotForObject(p.thisObject);
                        if (slot != null && MiStepLegacyTaskTransfer.writeLogicalBounds(
                                p.thisObject, p.args[0], h.logicalBounds(slot))) p.setResult(null);
                    }
                }));
                installed.addAll(XposedBridge.hookAllMethods(view, "onTaskInfoChanged",
                        new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        if (p.hasThrowable() || h == null || p.args.length != 1) return;
                        Slot slot = h.slotForObject(p.thisObject);
                        if (slot != null) h.postForSlot(slot, owner ->
                                h.onTaskInfo(owner.index, p.args[0]));
                    }
                }));
                installed.addAll(XposedBridge.hookAllMethods(view, "surfaceCreated",
                        new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        if (h == null || p.hasThrowable() || p.args.length != 1) return;
                        Slot slot = h.slotForObject(p.thisObject);
                        if (slot != null) h.legacySurfaceCreated(slot, p.thisObject);
                    }
                }));
                installed.addAll(XposedBridge.hookAllMethods(view, "onTaskAppeared",
                        new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        if (h != null && p.args.length == 2 && h.ownsViewOrController(p.thisObject))
                            legacyAppearingView.set(p.thisObject);
                    }
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (legacyAppearingView.get() == p.thisObject) legacyAppearingView.remove();
                    }
                }));
                installed.addAll(XposedBridge.hookAllMethods(view, "prepareActivityOptions",
                        new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        LegacyLaunchCookieOverride override = legacyLaunchCookieOverride.get();
                        if (override == null || override.view != p.thisObject || p.args.length != 2) return;
                        try {
                            XposedHelpers.callMethod(p.args[0], "setLaunchBounds", p.args[1]);
                            XposedHelpers.callMethod(p.args[0], "setLaunchCookie", override.cookie);
                            XposedHelpers.callMethod(p.args[0], "setLaunchWindowingMode", 6);
                            XposedHelpers.callMethod(p.args[0], "setRemoveWithTaskOrganizer", true);
                            p.setResult(null);
                        } catch (Throwable error) {
                            p.setThrowable(error);
                        }
                    }
                }));
                installed.addAll(XposedBridge.hookAllMethods(view, "startActivity",
                        new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        if (h == null || p.args.length != 4) return;
                        Slot slot = h.slotForObject(p.thisObject);
                        if (slot == null || slot.index <= SLOT_MAIN || !slot.launching
                                || !h.legacyTaskView(slot)) return;
                        p.setResult(null);
                        try { h.beginLegacySideLaunch(p.thisObject, p.method, p.args.clone(), slot); }
                        catch (Throwable error) {
                            h.failLegacySideLaunch(slot, slot.taskEpoch, null, "prepare failed: " + error);
                        }
                    }
                }));
                Class<?> queue = XposedHelpers.findClass("com.android.wm.shell.common.SyncTransactionQueue", cl);
                installed.addAll(XposedBridge.hookAllMethods(queue, "runInSync", new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        if (p.args.length == 1 && MiStepLegacyTaskTransfer.runNativeSync(p.thisObject, p.args[0]))
                            p.setResult(null);
                    }
                }));
                Class<?> organizer = XposedHelpers.findClass("com.android.wm.shell.ShellTaskOrganizer", cl);
                for (String method : new String[]{"onTaskInfoChanged", "onTaskVanished"}) {
                    final boolean vanished = "onTaskVanished".equals(method);
                    installed.addAll(XposedBridge.hookAllMethods(organizer, method, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            if (!p.hasThrowable() && p.args.length == 1)
                                MiStepLegacyTaskTransfer.settleFullscreenPin(p.thisObject, p.args[0], vanished);
                        }
                    }));
                }
                legacyTaskInfoCallbacks = true;
                boundsHooksReady = true;
                log("MIUI 14 Legacy TaskView hooks installed: insets/bounds/info/surface/appeared");
                return;
            }
            Class<?> trans = XposedHelpers.findClass("com.android.wm.shell.taskview.TaskViewTransitions", cl);
            Class<?> control = XposedHelpers.findClass("com.android.wm.shell.taskview.TaskViewTaskController", cl);
            installed.addAll(MiStepKeyguardTransition.install(trans, owner -> {
                MiStepHost h = sInstance;
                return h != null && h.transitions == owner && h.retainedForLock && h.keyguardLocked
                        && (h.scene == ACTIVE || h.scene == RESUMING);
            }));
            final boolean bridgeTaskInfo = !ShellCompat.hasMethod(listener, "onTaskInfoChanged", 1);
            if (bridgeTaskInfo) {
                java.util.Set<XC_MethodHook.Unhook> callbacks = XposedBridge.hookAllMethods(control,
                        "onTaskInfoChanged", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        if (p.hasThrowable() || p.args.length != 1 || h == null) return;
                        Slot slot = h.slotForObject(p.thisObject);
                        if (slot == null) return;
                        final Object info = p.args[0];
                        h.postForSlot(slot, owner -> h.onTaskInfo(owner.index, info));
                    }
                });
                if (callbacks.isEmpty()) throw new IllegalStateException("no legacy task-info callback");
                installed.addAll(callbacks);
            }
            installed.addAll(XposedBridge.hookAllMethods(trans, "startAnimation", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    MiStepHost h = sInstance;
                    if ((p.args.length != 5 && p.args.length != 6) || h == null || h.transitions != p.thisObject) return;
                    if (!ShellCompat.hasMethod(trans, "isValidTaskView", 2)
                            && XposedHelpers.callMethod(p.thisObject, "findPending", p.args[0]) == null) {
                        externalChanges.set((java.util.List<?>) XposedHelpers.callMethod(p.args[1], "getChanges"));
                        p.setObjectExtra("mistep.external", true);
                    }
                    int callbackIndex = p.args.length - 1;
                    // beta54（任务3）：adoption TaskViewTransitions.startAnimation —— 在 Shell 交给动画器的
                    // start/finish transaction 上、opening change 的 leash 上同拍压住 0.65× α0 与 parent α0。
                    for (Slot popSlot : h.slots) {
                        if (popSlot == null || !popSlot.launchPopPending) continue;
                        try {
                            java.util.List<?> popChanges = (java.util.List<?>) XposedHelpers.callMethod(
                                    p.args[1], "getChanges");
                            Object popParent = getSurfaceField(popSlot.controller, "mSurfaceControl");
                            for (Object popChange : popChanges) {
                                int popMode = (Integer) XposedHelpers.callMethod(popChange, "getMode");
                                if (popMode != 1) continue; // opening only
                                Object popLeash = XposedHelpers.callMethod(popChange, "getLeash");
                                if (popLeash == null) continue;
                                for (int popTxIndex = callbackIndex - 2; popTxIndex <= callbackIndex - 1; popTxIndex++) {
                                    if (popTxIndex < 0 || popTxIndex >= p.args.length) continue;
                                    Object popTx = p.args[popTxIndex];
                                    if (popTx == null) continue;
                                    h.writeSideLaunchPopTransform(popTx, popSlot, popLeash,
                                            SideLaunchZoomGeometry.START_SCALE, 0f);
                                    if (popParent != null)
                                        XposedHelpers.callMethod(popTx, "setAlpha", popParent, 0f);
                                }
                            }
                        } catch (Throwable popError) {
                            log("side launch zoom pop pre-animation mask failed: " + popError);
                        }
                    }
                    java.util.List<MiStepSideClose> closes = h.closingTasks(p.args[1]);
                    if (closes.isEmpty()) return;
                    p.setObjectExtra("mistep.closes", closes);
                    nativeCloses.set(closes);
                    closeStartTransaction.set(p.args[callbackIndex - 2]);
                    closeFinishTransaction.set(p.args[callbackIndex - 1]);
                    Object original = p.args[callbackIndex];
                    Class<?> callback = Class.forName("com.android.wm.shell.transition.Transitions$TransitionFinishCallback", false, cl);
                    java.util.concurrent.atomic.AtomicBoolean finished = new java.util.concurrent.atomic.AtomicBoolean();
                    p.args[callbackIndex] = java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[]{callback}, (proxy, method, args) -> {
                        if (!"onTransitionFinished".equals(method.getName())) return method.invoke(original, args);
                        if (!finished.compareAndSet(false, true)) return null;
                        java.util.concurrent.atomic.AtomicInteger remaining = new java.util.concurrent.atomic.AtomicInteger(closes.size());
                        Runnable finish = () -> {
                            if (remaining.decrementAndGet() == 0)
                                XposedHelpers.callMethod(original, "onTransitionFinished", args);
                        };
                        for (MiStepSideClose close : closes) close.animate(finish);
                        return null;
                    });
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    @SuppressWarnings("unchecked") java.util.List<MiStepSideClose> closes =
                            (java.util.List<MiStepSideClose>) p.getObjectExtra("mistep.closes");
                    if (p.getObjectExtra("mistep.external") != null) externalChanges.remove();
                    if (closes == null) return;
                    nativeCloses.remove();
                    closeStartTransaction.remove();
                    closeFinishTransaction.remove();
                    if (p.hasThrowable() || !Boolean.TRUE.equals(p.getResult()))
                        for (MiStepSideClose close : closes) close.abandon();
                }
            }));
            installed.addAll(XposedBridge.hookAllMethods(control, "prepareCloseAnimation", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    java.util.List<MiStepSideClose> closes = nativeCloses.get();
                    if (closes == null || p.hasThrowable() || p.args.length != 2) return;
                    for (MiStepSideClose close : closes)
                        if (close.controller == p.thisObject && close.surface == p.args[1]) {
                            try { close.prepare(p.args[0], closeFinishTransaction.get()); }
                            catch (Throwable error) { log("side close prepare: " + error); }
                        }
                }
            }));
            if (!ShellCompat.hasMethod(control, "prepareCloseAnimation", 2)) {
                installed.addAll(XposedBridge.hookAllMethods(control, "resetTaskInfo", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        java.util.List<MiStepSideClose> closes = nativeCloses.get();
                        if (closes == null || p.hasThrowable()) return;
                        for (MiStepSideClose close : closes) if (close.controller == p.thisObject) {
                            try { close.prepare(closeStartTransaction.get(), closeFinishTransaction.get()); }
                            catch (Throwable error) { log("side close OS3 prepare: " + error); }
                        }
                    }
                }));
            }
            installed.add(XposedHelpers.findAndHookMethod(view, "onComputeInternalInsets",
                    XposedHelpers.findClass("android.view.ViewTreeObserver$InternalInsetsInfo", cl),
                    new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    MiStepHost h = sInstance;
                    // TaskView normally punches its app hole out of the Host. Mi Step
                    // owns the entire side strip for tap-to-promote. A moved/retired
                    // TaskView must not subtract another cell after our Host listener.
                    if (h != null && h.ownsViewOrController(p.thisObject)) p.setResult(null);
                }
            }));
            installed.add(XposedHelpers.findAndHookMethod(view, "getCurrentBoundsOnScreen", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    MiStepHost h = sInstance;
                    if (h != null && h.ownsViewOrController(p.thisObject)) p.setResult(h.logicalBounds(h.slotForObject(p.thisObject)));
                }
            }));
            // The new container must already clip a returning task when Shell receives it.
            installed.addAll(XposedBridge.hookAllMethods(control, "surfaceCreated", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    MiStepHost h = sInstance;
                    if (h == null || p.args.length != 1) return;
                    if (h.sideViewport == null && (h.scene != RESUMING || !h.retainedOnExit)) return;
                    Slot slot = h.slotForObject(p.thisObject);
                    if (slot == null) return;
                    if (h.retainedResumeStaging() && slot.occupied)
                        h.hideReturningTaskSurface(p.args[0]);
                    if (slot.sideRow >= 0) h.attachSideViewport(slot, p.args[0]);
                }
            }));
            XC_MethodHook rectGuard = new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    MiStepHost h = sInstance;
                    if (h != null && h.transitions == p.thisObject && h.ownsViewOrController(p.args[0]))
                        p.args[1] = h.logicalBounds(h.slotForObject(p.args[0]));
                }
            };
            boolean directBounds = ShellCompat.hasMethod(trans, "setTaskBounds", control, Rect.class);
            if (directBounds) {
                installed.add(XposedHelpers.findAndHookMethod(trans, "setTaskBounds", control, Rect.class, rectGuard));
            } else if (ShellCompat.hasMethod(control, "setWindowBounds", Rect.class)) {
                // AOSP14/OS2 routes TaskView bounds through the controller itself.
                installed.add(XposedHelpers.findAndHookMethod(control, "setWindowBounds", Rect.class,
                        new XC_MethodHook() {
                            @Override protected void beforeHookedMethod(MethodHookParam p) {
                                MiStepHost h = sInstance;
                                if (h != null && p.args.length == 1 && p.args[0] instanceof Rect
                                        && h.ownsViewOrController(p.thisObject))
                                    p.args[0] = h.logicalBounds(h.slotForObject(p.thisObject));
                            }
                        }));
            } else throw new IllegalStateException("no native TaskView bounds owner");
            if (directBounds) {
                // R8 可能把 setTaskBounds 拆成 lambda$setTaskBounds$N：编号随版本变化，按结构扫描。
                java.util.List<java.lang.reflect.Method> split =
                        TaskViewBoundsHook.splitBoundsMethods(trans, control, Rect.class);
                for (java.lang.reflect.Method method : split) installed.add(XposedBridge.hookMethod(method, rectGuard));
                // 也可能整体搬进 ExternalSyntheticLambda 合成类：按字段类型识别，不写死编号与字段名。
                java.util.List<Class<?>> synthetics = TaskViewBoundsHook.syntheticTypes(
                        trans, trans.getClassLoader(), control, Rect.class);
                for (Class<?> synthetic : synthetics) {
                    XC_MethodHook consumerGuard = new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam p) {
                            MiStepHost h = sInstance;
                            if (h == null) return;
                            try {
                                TaskViewBoundsHook.rewrite(p.thisObject, trans, control, Rect.class,
                                        h.transitions, owner -> h.ownsViewOrController(owner)
                                                ? h.logicalBounds(h.slotForObject(owner)) : null);
                            } catch (Throwable ignored) {
                                // 结构不符时保持原矩形，绝不影响系统转场。
                            }
                        }
                    };
                    for (java.lang.reflect.Method entry : TaskViewBoundsHook.entryPoints(synthetic))
                        installed.add(XposedBridge.hookMethod(entry, consumerGuard));
                }
                if (split.isEmpty() && synthetics.isEmpty())
                    log("logical bounds: no split setTaskBounds body; native queue order unchanged");
                else log("logical bounds: split=" + split.size() + " synthetic=" + synthetics.size());
            }
            java.util.Set<XC_MethodHook.Unhook> external = XposedBridge.hookAllMethods(trans,
                    "isValidTaskView", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    MiStepHost h = sInstance;
                    if (h != null && h.transitions == p.thisObject && p.args.length == 2
                            && p.args[1] == null && h.leaveExternalChangeToNative(p.args[0]))
                        p.setResult(false);
                }
            });
            if (external.isEmpty()) {
                external = XposedBridge.hookAllMethods(trans, "findTaskView", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        java.util.List<?> changes = externalChanges.get();
                        if (changes == null || h == null || h.transitions != p.thisObject
                                || p.args.length != 1 || !h.ownsViewOrController(p.getResult())) return;
                        for (Object change : changes)
                            if (XposedHelpers.callMethod(change, "getTaskInfo") == p.args[0]
                                    && h.leaveExternalChangeToNative(change)) { p.setResult(null); return; }
                    }
                });
                if (external.isEmpty()) throw new IllegalStateException("no native task lookup guard");
            }
            installed.addAll(external);
            java.util.Set<XC_MethodHook.Unhook> unfold = XposedBridge.hookAllMethods(trans, "updateBoundsForUnfold", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    MiStepHost h = sInstance;
                    if (h == null || h.transitions != p.thisObject || p.args.length < 2
                            || !(p.args[0] instanceof Rect)) return;
                    for (Object arg : p.args) {
                        if (arg == null || !arg.getClass().getName().contains("RunningTaskInfo")) continue;
                        Object controller = XposedHelpers.callMethod(p.thisObject, "findTaskView", arg);
                        if (h.ownsViewOrController(controller)) {
                            for (Slot slot : h.slots) {
                                if (slot.controller == controller && !slot.parked
                                        && h.controllerOwns(slot, XposedHelpers.getIntField(arg, "taskId"),
                                        XposedHelpers.getObjectField(arg, "token"))) p.args[0] = h.logicalBounds(slot);
                            }
                        }
                    }
                }
            });
            installed.addAll(unfold);
            java.util.Set<XC_MethodHook.Unhook> opening = XposedBridge.hookAllMethods(trans, "prepareOpenAnimation", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    MiStepHost h = sInstance;
                    if (h != null && h.transitions == p.thisObject && p.args.length == 7
                            && h.ownsViewOrController(p.args[0])) {
                        Object info = p.args[4];
                        Object token = XposedHelpers.getObjectField(info, "token");
                        Object wct = p.args[6];
                        h.roleWct(wct, "setForceTranslucent", token, true, h.slotForObject(p.args[0]));
                        h.roleWct(wct, "setAlwaysOnTop", token, true, h.slotForObject(p.args[0]));
                        XposedHelpers.callMethod(wct, "setFocusable", token, true);
                        Slot slot = h.slotForObject(p.args[0]);
                        XposedHelpers.callMethod(wct, "setBounds", token, h.logicalBounds(slot));
                        h.applyTopConfiguration(wct, token, slot);
                    }
                }
            });
            installed.addAll(opening);
            legacyTaskInfoCallbacks = bridgeTaskInfo;
            boundsHooksReady = true;
            log("logical bounds guards installed: getter/queue/consumer/unfold");
        } catch (Throwable error) {
            for (XC_MethodHook.Unhook hook : installed) hook.unhook();
            log("logical bounds guards unavailable; no task admission: " + error);
        }
    }

    private void beginLegacySideLaunch(Object view, java.lang.reflect.Member original, Object[] args,
            Slot slot) {
        if (Build.VERSION.SDK_INT != 33 || args.length != 4 || !(args[2] instanceof ActivityOptions)
                || !(args[3] instanceof Rect)) throw new IllegalStateException("legacy launch signature changed");
        final long binding = slot.taskEpoch;
        final long epoch = sceneEpoch;
        final ActivityOptions options = (ActivityOptions) args[2];
        final Rect bounds = new Rect((Rect) args[3]);
        final android.os.IBinder cookie = new android.os.Binder();
        final android.os.IBinder request = new android.os.Binder();
        XposedHelpers.callMethod(options, "setLaunchBounds", bounds);
        XposedHelpers.callMethod(options, "setLaunchCookie", cookie);
        XposedHelpers.callMethod(options, "setLaunchWindowingMode", 6);
        XposedHelpers.callMethod(options, "setRemoveWithTaskOrganizer", true);
        Object shellExecutor = XposedHelpers.getObjectField(view, "mShellExecutor");
        if (!(shellExecutor instanceof Executor)) throw new IllegalStateException("TaskView Shell executor unavailable");
        ((Executor) shellExecutor).execute(() -> {
            try {
                Object organizer = XposedHelpers.getObjectField(view, "mTaskOrganizer");
                ShellCompat.call(organizer, "setPendingLaunchCookieListener", cookie, view);
                main.post(() -> requestLegacySideLaunchLease(
                        view, original, args, slot, binding, epoch, cookie, request, bounds));
            } catch (Throwable error) {
                main.post(() -> failLegacySideLaunch(slot, binding, cookie,
                        "Shell launch-cookie registration failed: " + error));
            }
        });
    }

    private void requestLegacySideLaunchLease(Object view, java.lang.reflect.Member original, Object[] args,
            Slot slot, long binding, long epoch, android.os.IBinder cookie, android.os.IBinder request,
            Rect bounds) {
        if (!legacySideLaunchCurrent(slot, binding, epoch)) {
            failLegacySideLaunch(slot, binding, cookie, "workspace changed before side launch");
            return;
        }
        android.os.Bundle row = new android.os.Bundle();
        row.putBinder("owner", desktopSceneOwner);
        row.putBinder("request", request);
        row.putBinder("cookie", cookie);
        row.putInt("userId", currentUserId());
        row.putInt("displayId", 0);
        AtomicBoolean completed = new AtomicBoolean();
        Runnable timeout = () -> {
            if (completed.compareAndSet(false, true))
                failLegacySideLaunch(slot, binding, cookie, "system_server launch lease timed out");
        };
        main.postDelayed(timeout, 1500L);
        try {
            ctx.sendOrderedBroadcast(new Intent(MiStepDesktopLaunchBridge.ACTION).setPackage("android")
                    .putExtra("legacySideLaunch", row), android.Manifest.permission.WRITE_SECURE_SETTINGS,
                    new BroadcastReceiver() {
                        @Override public void onReceive(Context context, Intent intent) {
                            if (!completed.compareAndSet(false, true)) return;
                            main.removeCallbacks(timeout);
                            if (getResultCode() != -1) {
                                failLegacySideLaunch(slot, binding, cookie, "system_server refused launch lease");
                                return;
                            }
                            if (!legacySideLaunchCurrent(slot, binding, epoch)) {
                                failLegacySideLaunch(slot, binding, cookie, "workspace changed after launch lease");
                                return;
                            }
                            LegacyLaunchCookieOverride previous = legacyLaunchCookieOverride.get();
                            legacyLaunchCookieOverride.set(new LegacyLaunchCookieOverride(view, cookie, bounds));
                            try {
                                XposedBridge.invokeOriginalMethod(original, view, args);
                            } catch (Throwable error) {
                                failLegacySideLaunch(slot, binding, cookie, "TaskView start failed: " + error);
                            } finally {
                                if (previous == null) legacyLaunchCookieOverride.remove();
                                else legacyLaunchCookieOverride.set(previous);
                            }
                        }
                    }, main, 0, null, null);
        } catch (Throwable error) {
            main.removeCallbacks(timeout);
            if (completed.compareAndSet(false, true))
                failLegacySideLaunch(slot, binding, cookie, "launch lease request failed: " + error);
        }
    }

    private boolean legacySideLaunchCurrent(Slot slot, long binding, long epoch) {
        return Build.VERSION.SDK_INT == 33 && scene == ACTIVE && sceneEpoch == epoch
                && isActive(slot) && slot.index > SLOT_MAIN && slot.taskEpoch == binding
                && slot.launching && !slot.occupied && !slot.promoting;
    }

    private void failLegacySideLaunch(Slot slot, long binding, android.os.IBinder cookie, String reason) {
        if (cookie != null) {
            try {
                Object shellExecutor = XposedHelpers.getObjectField(slot.controller, "mShellExecutor");
                ((Executor) shellExecutor).execute(() -> {
                    try {
                        Object organizer = XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
                        Object pending = XposedHelpers.getObjectField(organizer, "mLaunchCookieToListener");
                        XposedHelpers.callMethod(pending, "remove", cookie);
                    } catch (Throwable ignored) { }
                });
            } catch (Throwable ignored) { }
        }
        if (slot.taskEpoch == binding && slot.launching && !slot.occupied) {
            slot.launching = false;
            slot.modeAdmissionPending = false;
            if (launchCurrentSlot == slot) launchCurrentSlot = null;
            updateHint(slot);
        }
        log("legacy side launch rejected slot=" + slot.index + ": " + reason);
    }

    private Rect logicalBounds() { return new Rect(0, 0, screenW, screenH); }
    private Rect logicalBounds(Slot slot) {
        if(slot==null || slot.index!=SLOT_TOP)return logicalBounds();
        TopTaskGeometry upper=topGeometry();
        return new Rect(0,0,upper.logicalWidth,upper.logicalHeight);
    }

    /** Decorate the native first reparent before it can display a 1:1 task in a cell. */
    private void appendLegacyTaskAppearance(Object tx, Object view) {
        Slot slot = slotForObject(view);
        if (slot == null || XposedHelpers.getObjectField(view, "mTransaction") != tx) return;
        Object parent = MiStepLegacyTaskTransfer.surface(view);
        Object leash = getSurfaceField(view, "mTaskLeash");
        if (leash == null || parent == null) return;
        try {
            MiStepLegacyTaskTransfer.place(tx, leash, parent, logicalBounds(slot), scaleFor(slot));
            if (retainedResumeStaging()) XposedHelpers.callMethod(tx, "setAlpha", parent, 0f);
        } catch (Throwable error) {
            log("legacy TaskView appeared surface repair skipped: " + error);
        }
    }

    private void legacySurfaceCreated(Slot slot, Object view) {
        Object parent = MiStepLegacyTaskTransfer.surface(view);
        if (!MiStepLegacyTaskTransfer.valid(parent)) return;
        if (retainedResumeStaging() && slot.occupied) hideReturningTaskSurface(parent);
        if (slot.sideRow >= 0) attachSideViewport(slot, parent);
        if (!slot.occupied || slot.parked || slot.taskToken == null) return;
        final long sceneAtCreate = sceneEpoch, binding = slot.taskEpoch;
        final int id = slot.taskId;
        final Object token = slot.taskToken;
        executeOnShell(() -> {
            try {
                ShellCompat.runLegacyInSync(view, tx -> {
                    if (sceneEpoch != sceneAtCreate || slot.taskEpoch != binding || slot.promoting
                            || !controllerOwns(slot, id, token) || !mayWriteSideSurface(slot)
                            || MiStepLegacyTaskTransfer.surface(view) != parent) return;
                    Object leash = getSurfaceField(view, "mTaskLeash");
                    if (!MiStepLegacyTaskTransfer.valid(leash) || !MiStepLegacyTaskTransfer.valid(parent)) return;
                    MiStepLegacyTaskTransfer.place(tx, leash, parent, logicalBounds(slot), scaleFor(slot));
                    if (retainedResumeStaging()) XposedHelpers.callMethod(tx, "setAlpha", parent, 0f);
                });
            } catch (Throwable unavailable) { log("legacy retained Surface rebind: " + unavailable); }
        });
    }

    private Slot slotForObject(Object object) {
        for(Slot slot:slots) if(slot.view==object || slot.controller==object)return slot;
        return null;
    }
    private TopTaskGeometry topGeometry() {
        if (layout.tabletLandscape) return new TopTaskGeometry(layout.interactiveBounds(),
                ctx.getResources().getDisplayMetrics().density);
        return new TopTaskGeometry(screenW,screenH,layout.topStrip,DeviceProfile.statusBarHeightPx(ctx),
                ctx.getResources().getDisplayMetrics().density);
    }
    /** Keep app metrics in the same logical viewport as the hosted surface and input. */
    private void applyTopConfiguration(Object wct, Object token, Slot slot) {
        if (slot == null || slot.index != SLOT_TOP) return;
        TopTaskGeometry geometry = topGeometry();
        XposedHelpers.callMethod(wct, "setAppBounds", token, logicalBounds(slot));
        // Inherit native density so retained app Views never mix cached px at two DPIs.
        roleWct(wct, "setDensityDpi", token, 0, slot);
        int widthDp = Math.max(1, Math.round(geometry.logicalWidth * 160f / geometry.densityDpi));
        int heightDp = Math.max(1, Math.round(geometry.logicalHeight * 160f / geometry.densityDpi));
        XposedHelpers.callMethod(wct, "setScreenSizeDp", token, widthDp, heightDp);
        XposedHelpers.callMethod(wct, "setSmallestScreenWidthDp", token, Math.min(widthDp, heightDp));
    }
    private int[] slotBounds(Slot slot) {
        return slot.index==SLOT_TOP ? topGeometry().bounds() : slot.index>=CELL_SLOT_COUNT
                ? new int[]{0,0,1,1} : layout.cellBounds(slot.index-1);
    }

    private java.util.Set<Integer> supportedTaskUsers() {
        long now = SystemClock.uptimeMillis();
        java.util.Set<Integer> cached = taskUserIds;
        if (cached != null && now - taskUserIdsReadAt < 5000L) return cached;
        synchronized (taskUsersLock) {
            cached = taskUserIds;
            now = SystemClock.uptimeMillis();
            if (cached != null && now - taskUserIdsReadAt < 5000L) return cached;
            java.util.Set<Integer> ids = new java.util.HashSet<>();
            int currentUser = currentUserId();
            ids.add(currentUser);
            try {
                UserManager users = ctx.getSystemService(UserManager.class);
                if (users != null) {
                    java.util.List<UserHandle> profiles = users.getUserProfiles();
                    if (profiles != null) {
                        for (UserHandle profile : profiles) {
                            if (profile != null) {
                                ids.add((Integer) XposedHelpers.callMethod(profile, "getIdentifier"));
                            }
                        }
                    }
                }
                taskUserIdsReadError = null;
            } catch (Throwable error) {
                String message = String.valueOf(error);
                if (!message.equals(taskUserIdsReadError)) {
                    log("associated task profiles unavailable; owner only: " + message);
                    taskUserIdsReadError = message;
                }
            }
            taskUserIds = java.util.Collections.unmodifiableSet(ids);
            taskUserIdsReadAt = now;
            log("task profile scope current=" + currentUser + " associated=" + ids);
            return taskUserIds;
        }
    }

    private boolean supportsTaskUser(int userId) {
        java.util.Set<Integer> ids = supportedTaskUsers();
        return TaskUserPolicy.allows(userId, currentUserId(), ids);
    }

    private int currentUserId() {
        try {
            return (Integer) XposedHelpers.callStaticMethod(
                    Class.forName("android.app.ActivityManager"), "getCurrentUser");
        } catch (Throwable ignored) {
            return (Integer) XposedHelpers.callStaticMethod(UserHandle.class, "getUserId",
                    android.os.Process.myUid());
        }
    }

    private boolean ownsViewOrController(Object object) {
        if (object == null) return false;
        for (Slot slot : slots)
            if (slot.index > 0 && !slot.parked && (slot.view == object || slot.controller == object)) return true;
        return false;
    }

    /** External mode1 CHANGE belongs to Launcher, not TaskView's immediate side reparent. */
    private boolean leaveExternalChangeToNative(Object change) {
        if (change == null || (scene != ACTIVE
                && !(retainedOnExit && (scene == SUSPENDING || scene == SUSPENDED)))
                || !screenOn || keyguardLocked || transferBusy) return false;
        try {
            int mode = (Integer) XposedHelpers.callMethod(change, "getMode");
            if (mode != 6 && mode != 3) return false;
            Object info = XposedHelpers.callMethod(change, "getTaskInfo");
            if (!ordinaryRoot(info, 1)) return false;
            int taskId = XposedHelpers.getIntField(info, "taskId");
            Object token = XposedHelpers.getObjectField(info, "token");
            for (Slot slot : slots) {
                if (slot.index <= 0 || !isActive(slot) || !slot.occupied || slot.parked
                        || slot.frozen || slot.launching || slot.modeAdmissionPending
                        || slot.taskId != taskId || token == null || !token.equals(slot.taskToken)
                        || !controllerOwns(slot, taskId, token)) continue;
                Promotion current = promotion;
                if (current != null && (!current.externalLaunch || current.slot != slot
                        || current.sceneEpoch != sceneEpoch || current.bindingEpoch != slot.taskEpoch))
                    return false;
                Object queue = null;
                try { queue = XposedHelpers.getObjectField(transitions, "mPending"); }
                catch (Throwable ignored) { }
                if (queue == null) return false;
                if (!(queue instanceof Iterable<?>)) return false;
                for (Object pending : (Iterable<?>) queue)
                    if (XposedHelpers.getObjectField(pending, "mTaskView") == slot.controller) return false;
                Object organizer = XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
                synchronized (XposedHelpers.getObjectField(organizer, "mLock")) {
                    Object appeared = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(
                            organizer, "mTasks")).get(taskId);
                    Object canonical = appeared == null ? null : XposedHelpers.callMethod(appeared, "getTaskInfo");
                    if (!ordinaryRoot(canonical, 1) || !token.equals(XposedHelpers.getObjectField(canonical, "token"))
                            || XposedHelpers.getIntField(canonical, "taskId") != taskId
                            || XposedHelpers.getIntField(canonical, "userId") != XposedHelpers.getIntField(info, "userId"))
                        return false;
                }
                log("external fullscreen change kept native task=" + taskId + " slot=" + slot.index);
                return true;
            }
        } catch (Throwable unavailable) { log("external native change guard unavailable: " + unavailable); }
        return false;
    }

    private java.util.List<?> rootInfos() throws Exception {
        Object service = XposedHelpers.callStaticMethod(Class.forName("android.app.ActivityTaskManager"), "getService");
        return (java.util.List<?>) XposedHelpers.callMethod(service, "getAllRootTaskInfos");
    }

    private Object rootInfo(LiveTask task) throws Exception {
        for (Object info : rootInfos()) if (task.matches(info)) return info;
        return null;
    }

    private boolean ordinaryRoot(Object info, int mode) {
        if (info == null || XposedHelpers.getIntField(info, "displayId") != 0
                || !supportsTaskUser(XposedHelpers.getIntField(info, "userId"))
                || Boolean.TRUE.equals(XposedHelpers.callMethod(info, "hasParentTask"))
                || !Integer.valueOf(mode).equals(XposedHelpers.callMethod(info, "getWindowingMode"))
                || !Integer.valueOf(1).equals(XposedHelpers.callMethod(info, "getActivityType"))) return false;
        ComponentName base = (ComponentName) XposedHelpers.getObjectField(info, "baseActivity");
        return base != null && !HomePackages.isHome(base.getPackageName());
    }

    /** Some associated-profile roots are focused while the ROM reports isVisible=false. */
    private boolean mainTaskVisible(Object info) {
        return info != null && TaskUserPolicy.mayBeMainTask(
                XposedHelpers.getIntField(info, "userId"), currentUserId(), supportedTaskUsers(),
                XposedHelpers.getBooleanField(info, "isVisible"),
                XposedHelpers.getBooleanField(info, "isFocused"), false);
    }

    private boolean isSideToken(Object token) {
        for (Slot slot : slots) if (!slot.parked && token != null && token.equals(slot.taskToken)) return true;
        return false;
    }

    /** 诊断：打印当前所有 root task 的判定字段（findMainTask 漏判用）。 */
    private void dumpRoots(String reason) {
        try {
            java.util.List<?> roots = rootInfos();
            LiveTask main = null;
            try { main = findMainTask(); } catch (Throwable error) {
                log("roots[" + reason + "] findMainTask threw: " + error);
            }
            log("roots[" + reason + "] count=" + roots.size()
                    + " main=" + (main == null ? -1 : main.id));
            for (Object info : roots) {
                int taskId = XposedHelpers.getIntField(info, "taskId");
                int userId = XposedHelpers.getIntField(info, "userId");
                int type = (Integer) XposedHelpers.callMethod(info, "getActivityType");
                boolean visible = XposedHelpers.getBooleanField(info, "isVisible");
                boolean focused = XposedHelpers.getBooleanField(info, "isFocused");
                boolean hasParent = Boolean.TRUE.equals(
                        XposedHelpers.callMethod(info, "hasParentTask"));
                int mode = -1;
                try {
                    Object config = XposedHelpers.getObjectField(info, "configuration");
                    Object wc = XposedHelpers.getObjectField(config, "windowConfiguration");
                    mode = (Integer) XposedHelpers.callMethod(wc, "getWindowingMode");
                } catch (Throwable ignored) {}
                Object token = XposedHelpers.getObjectField(info, "token");
                boolean side = isSideToken(token);
                boolean ordinary = ordinaryRoot(info, 1);
                ComponentName base = (ComponentName) XposedHelpers.getObjectField(
                        info, "baseActivity");
                log("roots[" + reason + "] task=" + taskId + " type=" + type
                        + " user=" + userId
                        + " vis=" + visible + " focused=" + focused + " mode=" + mode
                        + " parent=" + hasParent + " side=" + side
                        + " ordinary=" + ordinary
                        + " base=" + (base == null ? "?" : base.getPackageName()));
            }
        } catch (Throwable error) {
            log("roots dump[" + reason + "] failed: " + error);
        }
    }

    /** 调试广播入口：打印 root 诊断。 */
    public static void debugRoots() {
        MiStepHost host = sInstance;
        if (host == null) {
            log("debugRoots: host not started");
            return;
        }
        if (!host.executeOnShell(() -> host.dumpRoots("debug"))) {
            log("debugRoots skipped: no shell queue");
        }
    }

    private LiveTask findMainTask() throws Exception {
        // A closing fullscreen app may remain visible while Home has already taken
        // focus. Visibility alone cannot make that departing app a swap participant.
        // If both claim focus the scene is still changing: retain both task bindings.
        LiveTask candidate = null;
        LiveTask focusedCandidate = null;
        boolean focusedHome = false;
        int visibleCandidates = 0;
        java.util.List<?> roots = rootInfos();
        for (Object info : roots) {
            if (isHomeRoot(info) && XposedHelpers.getBooleanField(info, "isVisible")
                    && XposedHelpers.getBooleanField(info, "isFocused")) focusedHome = true;
            if (!ordinaryRoot(info, 1)) continue;
            int userId = XposedHelpers.getIntField(info, "userId");
            boolean visible = XposedHelpers.getBooleanField(info, "isVisible");
            boolean focused = XposedHelpers.getBooleanField(info, "isFocused");
            boolean sideTask = isSideToken(XposedHelpers.getObjectField(info, "token"));
            if (!TaskUserPolicy.mayBeMainTask(userId, currentUserId(),
                    supportedTaskUsers(), visible, focused, sideTask)) continue;
            if (visible) visibleCandidates++;
            LiveTask task = new LiveTask(info);
            if (focused) {
                if (focusedCandidate != null)
                    throw new IllegalStateException("ambiguous focused main roots");
                focusedCandidate = task;
            }
            candidate = task;
            updateTaskWindowState(0, info, task.id, true);
        }
        if (focusedHome && focusedCandidate != null)
            throw new IllegalStateException("Home/app focus is changing; retain task bindings");
        if (focusedHome) return null;
        if (focusedCandidate != null) return focusedCandidate;
        if (visibleCandidates > 1) throw new IllegalStateException("ambiguous visible main roots");
        return candidate; // Home（type=2）不会被当主任务。
    }

    private LiveTask findPackageTask(String pkg) throws Exception {
        Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
        return findPackageTask(pkg, launch == null ? null : launch.getComponent());
    }

    private LiveTask findPackageTask(String pkg, ComponentName entry) throws Exception {
        if (entry == null) throw new IllegalStateException("task launcher entry unavailable");
        LiveTask candidate = null;
        for (Object info : rootInfos()) {
            if (!TaskUserPolicy.isCurrentUser(
                    XposedHelpers.getIntField(info, "userId"), currentUserId())) continue;
            ComponentName base = (ComponentName) XposedHelpers.getObjectField(info, "baseActivity");
            if (base == null || !pkg.equals(base.getPackageName())) continue;
            if (!TaskLaunchIdentity.matches(ctx.getPackageManager(), entry, info)) continue;
            if (!ordinaryRoot(info, 1) || isSideToken(XposedHelpers.getObjectField(info, "token")))
                throw new IllegalStateException("existing package task has unsupported owner/mode");
            if (candidate != null) throw new IllegalStateException("multiple package tasks; no implicit relaunch");
            candidate = new LiveTask(info);
        }
        return candidate;
    }

    private LiveTask existingHomeTask() throws Exception {
        LiveTask home = null;
        for (Object info : rootInfos()) {
            if (!isHomeRoot(info)) continue;
            if (home != null) throw new IllegalStateException("ambiguous existing Home roots");
            home = new LiveTask(info);
        }
        if (home == null) throw new IllegalStateException("existing Home root unavailable");
        return home;
    }

    private boolean isHomeRoot(Object info) {
        return info != null && Integer.valueOf(2).equals(
                    XposedHelpers.callMethod(info, "getActivityType"))
                && XposedHelpers.getIntField(info, "displayId") == 0
                && XposedHelpers.getIntField(info, "userId") == currentUserId()
                && !Boolean.TRUE.equals(XposedHelpers.callMethod(info, "hasParentTask"));
    }

    /** Reveal only the same Home that this app covered; never send a HOME launch intent. */
    private LiveTask existingHomeForCollection(LiveTask task) throws Exception {
        LiveTask home = existingHomeTask();
        HomeTaskReturn saved = coveredHome;
        if (saved != null && saved.covers(task.id, task.token)
                && !saved.restores(home.id, home.token))
            throw new IllegalStateException("covered Home identity changed; keep app in main");
        return home;
    }

    private Object homeForCollection(LiveTask task) throws Exception {
        return existingHomeForCollection(task).token;
    }

    private void adoptExisting(Slot slot, LiveTask task, Runnable success, Consumer<String> failure) {
        adoptExisting(slot, task, false, success, failure);
    }

    private void adoptExisting(Slot slot, LiveTask task, boolean collectFromMain,
            Runnable success, Consumer<String> failure) {
        if (!isActive(slot) || fixedCellOutsideLayout(slot) || !boundsHooksReady
                || transferBusy || slot.frozen || slot.controller == null) {
            failure.accept("adoption busy/unavailable");
            return;
        }
        transferBusy = true;
        slot.promoting = true;
        slot.modeGuardUntil = SystemClock.uptimeMillis() + 2500L;
        slot.modeRepairAttempts = 0;
        slot.parked = false;
        slot.retiredTaskId = -1;
        prepareCellSurface(slot);
        final long epoch = sceneEpoch;
        if (legacyTaskView(slot)) {
            final long binding = slot.taskEpoch;
            runLegacyTransfer(slot, null, task, collectFromMain, true, null,
                    () -> isActive(slot) && sceneEpoch == epoch && slot.taskEpoch == binding
                            && !suspendRequested,
                    result -> {
                        if (result.committed) checkAdoption(slot, task, epoch, 0, success, failure);
                        else adoptionFailed(slot, task, result.submitted && !result.original,
                                result.detail, failure);
                    });
            return;
        }
        if (!executeOnShell(() -> {
            boolean claimed = false;
            NativeObservation observation = null;
            try {
                Object core = rootInfo(task);
                if (core == null && absentFromShellAndController(slot, task)) {
                    main.post(() -> {
                        transferBusy = false;
                        slot.promoting = false;
                        if (slot.taskId == task.id && task.token.equals(slot.taskToken)) clearSlot(slot);
                        failure.accept("task confirmed gone from Core/Shell/controller");
                    });
                    return;
                }
                if (!ordinaryRoot(core, 1) || (collectFromMain && !XposedHelpers.getBooleanField(core, "isVisible")))
                    throw new IllegalStateException("required fullscreen source no longer available");
                Object controller = slot.controller;
                resetIdleTaskView(slot);
                if (XposedHelpers.getObjectField(controller, "mTaskToken") != null)
                    throw new IllegalStateException("destination controller is occupied");
                if (!Boolean.TRUE.equals(XposedHelpers.getObjectField(controller, "mSurfaceCreated"))
                        || getSurfaceField(controller, "mSurfaceControl") == null)
                    throw new IllegalStateException("destination surface unavailable");
                Object organizer = XposedHelpers.getObjectField(controller, "mTaskOrganizer");
                Object lock = XposedHelpers.getObjectField(organizer, "mLock");
                synchronized (lock) {
                    Object appeared = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(organizer, "mTasks")).get(task.id);
                    if (appeared == null) throw new IllegalStateException("canonical task not in existing organizer");
                    Object info = XposedHelpers.callMethod(appeared, "getTaskInfo");
                    Object canonical = XposedHelpers.callMethod(appeared, "getLeash");
                    Object fallback = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(organizer, "mTaskListeners")).get(-2);
                    Object explicit = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(organizer, "mTaskListeners")).get(task.id);
                    if (!task.matches(info) || !ordinaryRoot(info, 1) || explicit != null
                            || fallback == null || XposedHelpers.callMethod(organizer, "getTaskListener", info, false) != fallback
                            || canonical == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(canonical, "isValid")))
                        throw new IllegalStateException("canonical identity/fullscreen ownership gate rejected");
                    Object wct = Class.forName("android.window.WindowContainerTransaction").getDeclaredConstructor().newInstance();
                    XposedHelpers.callMethod(wct, "setWindowingMode", task.token, 6);
                    XposedHelpers.callMethod(wct, "setBounds", task.token, logicalBounds(slot));
                    applyTopConfiguration(wct, task.token, slot);
                    roleWct(wct, "setForceTranslucent", task.token, true, slot);
                    roleWct(wct, "setAlwaysOnTop", task.token, true, slot);
                    XposedHelpers.callMethod(wct, "setFocusable", task.token, true);
                    XposedHelpers.callMethod(wct, "setHidden", task.token, false);
                    if (collectFromMain) XposedHelpers.callMethod(wct, "reorder", homeForCollection(task), true);
                    XposedHelpers.callMethod(wct, "reorder", task.token, true);
                    // Existing listener is retired by the organizer, never globally replaced.
                    claimed = true;
                    ShellCompat.call(organizer, "addListenerForTaskId", controller, task.id);
                    observation = observeNativeCommit(task.token,
                            () -> checkAdoption(slot, task, epoch, 0, success, failure));
                    ShellCompat.call(transitions, "startRootTask", controller, info, canonical, wct);
                    log("adopt existing task=" + task.id + " into slot=" + slot.index + " logical=" + logicalBounds(slot));
                }
            } catch (Throwable error) {
                cancelNativeObservation(observation);
                final boolean changed = claimed;
                main.post(() -> adoptionFailed(slot, task, changed, "adopt: " + error, failure));
            }
        })) adoptionFailed(slot, task, false, "no Shell queue", failure);
    }

    private void checkAdoption(Slot slot, LiveTask task, long epoch, int attempt,
            Runnable success, Consumer<String> failure) {
        if (!isActive(slot) || epoch != sceneEpoch) {
            adoptionFailed(slot, task, true, "scene changed during adoption", failure);
            return;
        }
        if (!executeOnShell(() -> {
            boolean ready = false;
            String detail;
            try {
                Object core = rootInfo(task);
                ready = ordinaryRoot(core, 6) && XposedHelpers.getBooleanField(core, "isVisible")
                        && controllerOwns(slot, task.id, task.token)
                        && getSurfaceField(slot.controller, "mTaskLeash") != null;
                detail = "core/controller/leash=" + ready;
            } catch (Throwable error) { detail = error.toString(); }
            final boolean confirmed = ready;
            final String result = detail;
            main.post(() -> {
                if (epoch != sceneEpoch) {
                    adoptionFailed(slot, task, true, "stale adoption completion", failure);
                } else if (confirmed) {
                    bindTask(slot, task.id, task.token);
                    slot.pkg = task.pkg;
                    slot.occupied = true;
                    slot.taskVisible = true;
                    slot.launching = false;
                    slot.windowMode = 6; // Confirmed from Core and this controller above.
                    slot.promoting = false;
                    slot.parked = false;
                    transferBusy = false;
                    updateHint(slot);
                    updateTouchRegion(slot);
                    reapplyScale(slot);
                    publishDesktopSideTasks();
                    log("adoption confirmed same task=" + task.id + " slot=" + slot.index);
                    if (slot.launchPopPending) {
                        slot.launchPopDeferCompact = true;
                        startSideLaunchPop(slot, 0);
                    }
                    if(slot.index==SLOT_TOP)MiStepTopNativeCaption.refresh();
                    success.run();
                    main.postDelayed(() -> {
                        if (slot.launchPopAnimator != null) slot.launchPopDeferCompact = true;
                        else compactCellsAfterCollection();
                        // TaskView insertion can briefly hide sibling surfaces while the
                        // native transition settles. Re-show every already-owned cell
                        // without moving tasks or changing ownership.
                        main.postDelayed(() -> reassertSideTaskViews("adoption-settled"), 420L);
                    }, 120L);
                } else if (attempt < 2) {
                    main.postDelayed(() -> checkAdoption(slot, task, epoch, attempt + 1, success, failure), 500L);
                } else adoptionFailed(slot, task, true, result, failure);
            });
        })) adoptionFailed(slot, task, true, "no Shell queue for confirmation", failure);
    }

    /** A failed claim is handed back to the same native owner, never removed/restarted. */
    private void adoptionFailed(Slot slot, LiveTask task, boolean claimed, String error, Consumer<String> failure) {
        transferBusy = false;
        slot.launching = false;
        cancelSideLaunchPop(slot, true);
        if (!claimed) {
            slot.promoting = slot.frozen;
            if (slot.occupied && slot.taskId == task.id && task.token.equals(slot.taskToken))
                slot.parked = true;
            updateHint(slot);
            failure.accept(error);
            return;
        }
        bindTask(slot, task.id, task.token);
        slot.pkg = task.pkg;
        slot.occupied = true;
        returnToSystem(slot, false, () -> {
            clearSlot(slot);
            failure.accept(error + "; handed back alive");
        }, rollback -> {
            // Do not clear a still-owned controller or let a later selection overwrite it.
            slot.frozen = true;
            slot.promoting = true;
            log("adoption rollback incomplete; frozen live task=" + task.id + ": " + rollback);
            failure.accept(error + "; binding frozen");
        });
    }

    private void returnToSystem(Slot slot, boolean front, Runnable success, Consumer<String> failure) {
        returnToSystem(slot,front,false,success,failure);
    }

    private void returnToSystem(Slot slot, boolean front, boolean liveMainReveal,
            Runnable success, Consumer<String> failure) {
        returnToSystem(slot, front, liveMainReveal, false, success, failure);
    }

    private void returnToSystem(Slot slot, boolean front, boolean liveMainReveal,
            boolean nativeAlreadyFullscreen, Runnable success, Consumer<String> failure) {
        boolean legacy = legacyTaskView(slot);
        Promotion ticket = new Promotion(slot, legacy && scene == ACTIVE ? slots : new Slot[0]);
        ticket.background = !front;
        ticket.revealTransition = liveMainReveal ? topTransition : null;
        ticket.liveMainReveal = ticket.revealTransition!=null;
        if(ticket.liveMainReveal) {
            ticket.revealTransition.setNativeRestore(()->{
                ticket.liveMainReveal=false;
                restoreTopMainOpacity(ticket);
            });
        }
        ticket.sceneEpoch = sceneEpoch;
        ticket.bindingEpoch = slot.taskEpoch;
        slot.promoting = true;
        transferBusy = true;
        recycleBuffered(slot);
        if (legacy) {
            LiveTask task = new LiveTask(slot);
            runLegacyTransfer(slot, task, null, false, front, ticket,
                    () -> returnTicketCurrent(ticket), result -> {
                        if (result.committed) {
                            // beta47：后台归还的 hide 已与最终 WCT/surface 同拍完成
                            // （appendLegacyFullscreen 与 transfer.ready），不再等 7ms 后
                            // handoffPromotedTask 的第二次 hide；前后台统一立即交接。
                            ticket.handoffAttempted = ticket.handoffComplete = true;
                            checkReturned(slot, ticket, 0, success, failure);
                        } else {
                            transferBusy = false;
                            slot.frozen |= result.submitted && !result.original;
                            slot.promoting = slot.frozen;
                            failure.accept(result.detail);
                        }
                    });
            return;
        }
        if (!executeOnShell(() -> {
            NativeObservation observation = null;
            try {
                if (!returnTicketCurrent(ticket)) throw new IllegalStateException("stale return ticket");
                LiveTask identity = new LiveTask(ticket.taskId, ticket.token, slot.pkg);
                Object core = rootInfo(identity);
                if (core == null) {
                    if (!absentFromShellAndController(slot, identity))
                        throw new IllegalStateException("task missing from roots but still alive in Shell/controller");
                    main.post(() -> {
                        if (!returnTicketCurrent(ticket)) return;
                        transferBusy = false; clearSlot(slot); success.run();
                    });
                    return;
                }
                Object current = XposedHelpers.getObjectField(slot.controller, "mTaskToken");
                if (nativeAlreadyFullscreen) {
                    if (!ordinaryRoot(core, 1) || (current != null && !ticket.token.equals(current)))
                        throw new IllegalStateException("native fullscreen handback changed identity or mode");
                    observation = observeNativeCommit(ticket.token,
                            () -> finishNativeReturnWhenIdle(ticket, success, failure));
                    return;
                }
                if (current == null && ordinaryRoot(core, 1)) {
                    main.post(() -> checkReturned(slot, ticket, 0, success, failure));
                    return;
                }
                if (!ticket.token.equals(current))
                    throw new IllegalStateException("return controller identity changed");
                if (!ticket.background && retainedOnExit && scene == SUSPENDED && ordinaryRoot(core, 6)) {
                    applyRetainedDesktopReturn(ticket, success, failure);
                    return;
                }
                observation = observeNativeCommit(ticket.token, () -> checkReturned(slot, ticket, 0, success, failure));
                if (!applyWct("return-live-task", fullscreenExitTransaction(ticket)))
                    throw new IllegalStateException("return transaction failed");
            } catch (Throwable error) {
                cancelNativeObservation(observation);
                main.post(() -> {
                    transferBusy = false;
                    slot.promoting = slot.frozen;
                    failure.accept(error.toString());
                });
            }
         })) { transferBusy = false; slot.promoting = slot.frozen; failure.accept("no Shell queue"); }
    }

    private void finishNativeReturnWhenIdle(Promotion ticket, Runnable success, Consumer<String> failure) {
        Slot slot = ticket.slot;
        Consumer<String> failed = error -> {
            transferBusy = false;
            if (returnTicketCurrent(ticket)) slot.promoting = slot.frozen;
            failure.accept(error);
        };
        if (!executeOnShell(() -> {
            try {
                Object shell = shellTransitionsObject();
                ShellCompat.call(shell, "runOnIdle", (Runnable) () -> {
                    try {
                        if (!returnTicketCurrent(ticket))
                            throw new IllegalStateException("stale native return ticket");
                        Object core = rootInfo(new LiveTask(ticket.taskId, ticket.token, slot.pkg));
                        if (core != null) {
                            Object current = XposedHelpers.getObjectField(slot.controller, "mTaskToken");
                            if (!ordinaryRoot(core, 1) || (current != null && !ticket.token.equals(current)))
                                throw new IllegalStateException("native return no longer owns this binding");
                            Object cleanup = Class.forName("android.window.WindowContainerTransaction")
                                    .getDeclaredConstructor().newInstance();
                            appendTaskViewExitOverrides(cleanup, ticket);
                            if (scene == SUSPENDED && retainedOnExit && ticket.token.equals(current)
                                    && !XposedHelpers.getBooleanField(core, "isVisible")) {
                                // The old, hidden TaskView can carry its hidden flag into mode 1.
                                XposedHelpers.callMethod(cleanup, "setHidden", ticket.token, false);
                            }
                            if (!applyWct("clear-native-launch-overrides", cleanup))
                                throw new IllegalStateException("native return override cleanup failed");
                        }
                        main.post(() -> checkReturned(slot, ticket, 0, success, failure));
                    } catch (Throwable error) {
                        main.post(() -> failed.accept(error.toString()));
                    }
                });
            } catch (Throwable error) {
                main.post(() -> failed.accept(error.toString()));
            }
        })) failed.accept("no Shell queue for native fullscreen handback");
    }

    private void applyRetainedDesktopReturn(Promotion ticket, Runnable success,
            Consumer<String> failure) throws Exception {
        ticket.restoreMainOpacityAfterHandoff = true;
        ShellCompat.applySynchronized(transitions, ticket.slot.controller,
                fullscreenExitTransaction(ticket), sync -> {
                    Runnable confirm = () -> checkReturned(ticket.slot, ticket, 0, success, failure);
                    try {
                        MiStepTransactionCommit.add(sync, (Executor) main::post, confirm);
                    } catch (Throwable unavailable) {
                        log("retained desktop draw commit signal unavailable task=" + ticket.taskId);
                        main.post(confirm);
                    }
                });
        log("retained desktop return waiting for window draw task=" + ticket.taskId);
    }

    private void restoreRetainedMainOpacityAfterHandoff(Promotion ticket) {
        restoreMainOpacity(ticket, "restore-retained-main-opacity", true);
    }

    private boolean returnTicketCurrent(Promotion ticket) {
        Slot slot = ticket.slot;
        return isActive(slot) && sceneEpoch == ticket.sceneEpoch && slot.taskEpoch == ticket.bindingEpoch
                && slot.taskId == ticket.taskId && ticket.token.equals(slot.taskToken);
    }

    /** Root enumeration alone does not prove death: child/moved tasks remain in Shell. */
    private boolean absentFromShellAndController(Slot slot, LiveTask task) {
        Object organizer = XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
        synchronized (XposedHelpers.getObjectField(organizer, "mLock")) {
            Object appeared = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(organizer, "mTasks")).get(task.id);
            if (appeared != null && task.matches(XposedHelpers.callMethod(appeared, "getTaskInfo"))) return false;
            Object current = XposedHelpers.getObjectField(slot.controller, "mTaskToken");
            Object pending = legacyTaskView(slot) ? null
                    : XposedHelpers.getObjectField(slot.controller, "mPendingInfo");
            return !task.token.equals(current) && (pending == null || !task.matches(pending));
        }
    }

    private void checkReturned(Slot slot, Promotion ticket, int attempt, Runnable success, Consumer<String> failure) {
        if (!returnTicketCurrent(ticket)) {
            transferBusy = false;
            failure.accept("stale return ticket; no new binding touched");
            return;
        }
        if (!executeOnShell(() -> {
            boolean ready = false, gone = false;
            String detail;
            try {
                if (!returnTicketCurrent(ticket)) throw new IllegalStateException("stale return on Shell queue");
                LiveTask identity = new LiveTask(ticket.taskId, ticket.token, slot.pkg);
                Object core = rootInfo(identity);
                if (core == null) {
                    gone = absentFromShellAndController(slot, identity);
                    ready = gone;
                } else if (ordinaryRoot(core, 1)) {
                    handoffPromotedTask(ticket);
                    ready = ticket.handoffComplete
                            && XposedHelpers.getObjectField(slot.controller, "mTaskToken") == null
                            && (!legacyTaskView(slot) || ticket.background || mainTaskVisible(core));
                }
                detail = "native handback=" + ready + " gone=" + gone;
            } catch (Throwable error) { detail = error.toString(); }
            final boolean done = ready, removed = gone;
            final String result = detail;
            main.post(() -> {
                if (!returnTicketCurrent(ticket)) {
                    transferBusy = false;
                    failure.accept("stale return completion; no new binding touched");
                    return;
                }
                if (done) {
                    ownedTasks.remove(ticket.token);
                    if (removed) clearSlot(slot);
                    else {
                        slot.promoting = false;
                        slot.frozen = false;
                        slot.parked = true;
                        slot.taskVisible = false;
                        slot.scaleSurface = null;
                        slot.scaleTaskId = Integer.MIN_VALUE;
                        slot.scaleApplied = -1f;
                        updateHint(slot);
                    }
                    transferBusy = false;
                    removeCellBackground(slot);
                    log("returned task id=" + ticket.taskId + " gone=" + removed + " front=" + !ticket.background);
                    success.run();
                } else if (attempt < 2 && (!ticket.handoffAttempted
                        || (legacyTaskView(slot) && ticket.handoffComplete))) {
                    main.postDelayed(() -> checkReturned(slot, ticket, attempt + 1, success, failure), 500L);
                } else {
                    transferBusy = false;
                    slot.frozen |= ticket.handoffAttempted;
                    slot.promoting = slot.frozen;
                    failure.accept(result);
                }
            });
        })) { transferBusy = false; failure.accept("no Shell queue for handback"); }
    }

    private static final class RenderBinding {
        final Slot slot;
        final int id;
        final Object token, leash, parent;
        final long scene, binding;
        RenderBinding(Slot slot, long scene, Object leash, Object parent) {
            this.slot = slot; id = slot.taskId; token = slot.taskToken;
            this.scene = scene; binding = slot.taskEpoch; this.leash = leash; this.parent = parent;
        }
    }

    private void installRetainedSurfaces(ClassLoader cl) {
        if (!surfaceHooksReady) {
            java.util.List<XC_MethodHook.Unhook> installed = new java.util.ArrayList<>();
            try {
                Class<?> tx = Class.forName("android.view.SurfaceControl$Transaction");
                installed.addAll(XposedBridge.hookAllMethods(tx, "merge", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        if (h != null && !p.hasThrowable() && p.args.length == 1) {
                            h.finishTransactions.merge(p.thisObject, p.args[0]);
                            h.workspaceFinishes.merge(p.thisObject, p.args[0]);
                            h.nativeObservations.merge(p.thisObject, p.args[0]);
                            h.keyguardTransactions.merge(p.thisObject, p.args[0]);
                        }
                    }
                }));
                installed.addAll(XposedBridge.hookAllMethods(tx, "apply", new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        if (h == null) return;
                        Object legacyView = legacyAppearingView.get();
                        if (legacyView != null) h.appendLegacyTaskAppearance(p.thisObject, legacyView);
                        if (MiStepLegacyTaskTransfer.mergeNativeApply(p.thisObject)) {
                            p.setResult(null);
                            return;
                        }
                        h.appendHiddenKeyguardSurfaces(p.thisObject, h.keyguardTransactions.take(p.thisObject));
                        java.util.List<RenderBinding> frames = h.finishTransactions.take(p.thisObject);
                        if (!frames.isEmpty()) h.appendRetainedSurfaces(p.thisObject, frames);
                        h.appendWorkspaceSurfaces(p.thisObject, h.workspaceFinishes.take(p.thisObject));
                        java.util.List<NativeObservation> checks = h.nativeObservations.take(p.thisObject);
                        if (!checks.isEmpty()) {
                            try {
                                Executor uiExecutor = action -> h.main.post(action);
                                MiStepTransactionCommit.add(p.thisObject, uiExecutor,
                                        () -> { for (NativeObservation check : checks) check.run(); });
                            } catch (Throwable unavailable) {
                                log("commit signal unavailable; retain bounded observation watchdog");
                            }
                        }
                    }
                }));
                installed.addAll(XposedBridge.hookAllMethods(tx, "close", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        if (h != null) {
                            h.finishTransactions.forget(p.thisObject);
                            h.workspaceFinishes.forget(p.thisObject);
                            h.nativeObservations.forget(p.thisObject);
                            h.keyguardTransactions.forget(p.thisObject);
                        }
                    }
                }));
                if (installed.size() < 3) throw new IllegalStateException("missing finish transaction hooks");
                MiStepKeyguardTransition.installNativeStart(cl, (info, start) -> {
                    MiStepHost h = sInstance;
                    if (h != null && h.retainedForLock && h.keyguardWindowHidden)
                        h.keyguardTransactions.mark(start, java.util.Collections.singletonList(h.sceneEpoch));
                });
                surfaceHooksReady = true;
            } catch (Throwable error) {
                for (XC_MethodHook.Unhook hook : installed) hook.unhook();
                log("retained surface hooks unavailable: " + error);
                return;
            }
        }
        if (ShellCompat.isLegacyTaskViewMode(cl)) {
            log("MIUI 14 Legacy TaskView retained surfaces use SyncTransactionQueue callbacks");
            return;
        }
        executeOnShell(() -> {
            try {
                Class<?> iface = XposedHelpers.findClass(
                        "com.android.wm.shell.transition.Transitions$TransitionObserver", cl);
                surfaceObserver = Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface},
                        (self, method, args) -> {
                            try {
                                String name = method.getName();
                                if ("onTransitionReady".equals(name) && args != null && args.length == 4) {
                                    if (retainedForLock && keyguardWindowHidden
                                            && (((Integer) XposedHelpers.callMethod(args[1], "getFlags")) & 0x100) != 0)
                                        keyguardTransactions.mark(args[3], java.util.Collections.singletonList(sceneEpoch));
                                    MiStepSwapTrace trace = swapTrace;
                                    if (trace != null) trace.transition(args[1], args[2], args[3]);
                                    trackRetainedSurfaces(args[1], args[2], args[3]);
                                    scheduleOverlayRefresh();
                                }
                                else if ("onTransitionMerged".equals(name)
                                        || "onTransitionFinished".equals(name)) traceSwapEvent(name);
                                else if ("hashCode".equals(name)) return System.identityHashCode(self);
                                else if ("equals".equals(name)) return self == args[0];
                                else if ("toString".equals(name)) return "MiStepRetainedSurfaceObserver";
                                // Target onTransitionFinished precedes finishT.apply: never restore here.
                            } catch (Throwable error) { log("surface observer stopped: " + error); }
                            return null;
                        });
                Object shellTransitions = transitions;
                try {
                    Object nested = XposedHelpers.getObjectField(transitions, "mTransitions");
                    if (nested != null) shellTransitions = nested;
                } catch (Throwable ignored) { }
                String registeredVia = ShellCompat.registerTransitionObserver(
                        shellTransitions, iface, surfaceObserver, Build.VERSION.SDK_INT == 34);
                log("retained surface observer registered via " + registeredVia
                        + "; restore only in marked final apply");
            } catch (Throwable error) { log("surface observer unavailable: " + error); }
        });
    }

    private void trackRetainedSurfaces(Object info, Object start, Object finish) {
        NativeObservation observation = pendingNativeObservation;
        if (observation != null && !observation.consumed.get()) {
            java.util.List<?> observedChanges = (java.util.List<?>) XposedHelpers.callMethod(info, "getChanges");
            for (Object change : observedChanges) {
                Object task = XposedHelpers.callMethod(change, "getTaskInfo");
                if (task != null && observation.token.equals(XposedHelpers.getObjectField(task, "token"))) {
                    nativeObservations.mark(finish, java.util.Collections.singletonList(observation));
                    break;
                }
            }
        }
        if (!screenOn || (scene != ACTIVE && scene != RESUMING) || root == null) return;
        // A main activity's rotation/cleanup can reparent a previously adopted side
        // task even when that side token is absent from TransitionInfo. Resolve its
        // current canonical binding at the final apply, after native merges.
        workspaceFinishes.mark(finish, java.util.Collections.singletonList(sceneEpoch));
        // A CHANGE transition can lift an already-adopted task out of its TaskView
        // before rotating it. Keep its live hierarchy inside the same viewport
        // from the start transaction as well; final-only repair allows a fly-out.
        if (Integer.valueOf(6).equals(XposedHelpers.callMethod(info, "getType")))
            workspaceFinishes.mark(start, java.util.Collections.singletonList(sceneEpoch));
        boolean relevant = promotion != null || transferBusy;
        for (Slot slot : slots) if (slot.launching) relevant = true;
        java.util.List<?> changes = (java.util.List<?>) XposedHelpers.callMethod(info, "getChanges");
        for (Object change : changes) {
            Object task = XposedHelpers.callMethod(change, "getTaskInfo");
            if (task == null) continue;
            Object token = XposedHelpers.getObjectField(task, "token");
            if (isSideToken(token)) relevant = true;
        }
        if (!relevant) return;
        java.util.List<RenderBinding> frames = new java.util.ArrayList<>();
        for (Slot slot : slots) {
            if (!canRender(slot) || !slot.occupied || slot.promoting || slot.launching || slot.frozen
                    || !mayWriteSideSurface(slot)
                    || !controllerOwns(slot, slot.taskId, slot.taskToken)) continue;
            Object leash = getSurfaceField(slot.controller, "mTaskLeash");
            Object parent = getSurfaceField(slot.controller, "mSurfaceControl");
            if (leash != null && parent != null && leash != parent)
                frames.add(new RenderBinding(slot, sceneEpoch, leash, parent));
        }
        if (!frames.isEmpty() && !finishTransactions.mark(finish, frames))
            log("retained finish transaction cap; do not retry or touch unrelated transactions");
    }

    /**
     * WindowManager reports this overlay visible throughout fixed-rotation launches,
     * but MIUI can leave its last buffer under the transition until the next redraw.
     * Refresh only around a transition; this does not resize or recreate the host.
     */
    private void scheduleOverlayRefresh() {
        if (overlayRefreshScheduled) return;
        overlayRefreshScheduled = true;
        main.postDelayed(() -> {
            overlayRefreshScheduled = false;
            refreshOverlayAfterTransition();
        }, 60L);
        main.postDelayed(this::refreshOverlayAfterTransition, 380L);
    }

    private void refreshOverlayAfterTransition() {
        if (scene != ACTIVE || root == null || keyguardLocked) return;
        for (Slot slot : slots) if (slot.closing) {
            main.postDelayed(this::refreshOverlayAfterTransition, 120L);
            return;
        }
        if (swapPreview != null || cellMovePreview != null || promotion != null
                || transferBusy) {
            // Relayouting the host window during the visible bridge brings its
            // SurfaceView children forward for one composition. Retry after handoff.
            main.postDelayed(this::refreshOverlayAfterTransition, 120L);
            return;
        }
        try {
            root.setVisibility(View.VISIBLE);
            root.setAlpha(1f);
            root.requestLayout();
            root.invalidate();
            if (root.getWindowToken() != null && wm != null && lp != null)
                wm.updateViewLayout(root, lp);
            log("overlay refreshed for transition");
        } catch (Throwable error) {
            log("overlay refresh failed: " + error);
        }
    }

    /** Append after native finish operations have merged, before the very same apply. */
    private void appendWorkspaceSurfaces(Object tx, java.util.List<Long> epochs) {
        if (!screenOn || (scene != ACTIVE && scene != RESUMING) || root == null
                || !epochs.contains(sceneEpoch)) return;
        java.util.List<RenderBinding> frames = new java.util.ArrayList<>();
        for (Slot slot : slots) {
            if (slot.index <= SLOT_MAIN || !canRender(slot) || !slot.occupied
                    || slot.parked || slot.promoting || slot.launching || slot.frozen
                    || !mayWriteSideSurface(slot)
                    || !controllerOwns(slot, slot.taskId, slot.taskToken)) continue;
            Object leash = getSurfaceField(slot.controller, "mTaskLeash");
            Object parent = getSurfaceField(slot.controller, "mSurfaceControl");
            if (leash != null && parent != null && leash != parent)
                frames.add(new RenderBinding(slot, sceneEpoch, leash, parent));
        }
        appendRetainedSurfaces(tx, frames);
    }

    private void appendRetainedSurfaces(Object tx, java.util.List<RenderBinding> frames) {
        java.util.Set<Slot> restored = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        int count = 0;
        for (RenderBinding frame : frames) {
            Slot slot = frame.slot;
            if (MiStepLiveSwapGuard.isGuardedSurface(frame.leash)) {
                log("live swap zoom guard blocked retained surface task=" + frame.id);
                continue;
            }
            if (restored.contains(slot) || !canRender(slot) || slot.promoting || slot.launching || slot.frozen
                    || MiStepLiveSwap64.isBorrowingPeer(slot.controller, frame.id, frame.token)
                    || MiStepLegacyTaskMotion.isBorrowingPeer(slot.controller, frame.id, frame.token)
                    || !mayWriteSideSurface(slot)
                    || frame.scene != sceneEpoch || frame.binding != slot.taskEpoch
                    || frame.id != slot.taskId || !frame.token.equals(slot.taskToken)
                    || !controllerOwns(slot, frame.id, frame.token)
                    || frame.leash != getSurfaceField(slot.controller, "mTaskLeash")
                    || frame.parent != getSurfaceField(slot.controller, "mSurfaceControl")) continue;
            try {
                // Same parent/crop/position/show contract as target TaskViewTransitions.updateSurface.
                XposedHelpers.callMethod(tx, "reparent", frame.leash, frame.parent);
                XposedHelpers.callMethod(tx, "setLayer", frame.leash, 0);
                XposedHelpers.callMethod(tx, "setPosition", frame.leash, 0f, 0f);
                XposedHelpers.callMethod(tx, "setWindowCrop", frame.leash, logicalBounds(slot));
                appendSlotViewport(tx, slot);
                float scale = scaleFor(slot);
                XposedHelpers.callMethod(tx, "setMatrix", frame.leash, scale, 0f, 0f, scale);
                XposedHelpers.callMethod(tx, "setAlpha", frame.leash, 1f);
                XposedHelpers.callMethod(tx, "show", frame.leash);
                if (retainedResumeStaging())
                    XposedHelpers.callMethod(tx, "setAlpha", frame.parent, 0f);
                restored.add(slot);
                count++;
            } catch (Throwable error) { log("retained surface skipped task=" + frame.id + ": " + error); }
        }
        if (count > 0) log("final transaction retained own side surfaces=" + count);
    }

    /** Native unlock may animate its wrappers, but our live tasks stay under the hidden Host. */
    private void appendHiddenKeyguardSurfaces(Object tx, java.util.List<Long> epochs) {
        if (!retainedForLock || !keyguardWindowHidden || root == null
                || !epochs.contains(sceneEpoch) || (scene != ACTIVE && scene != RESUMING)) return;
        int count = 0;
        for (Slot slot : slots) {
            if (slot == null || slot.index <= SLOT_MAIN || !isActive(slot) || !slot.occupied
                    || slot.parked || slot.promoting || slot.launching || slot.frozen
                    || !mayWriteSideSurface(slot) || !controllerOwns(slot, slot.taskId, slot.taskToken)) continue;
            Object leash = getSurfaceField(slot.controller, "mTaskLeash");
            Object parent = getSurfaceField(slot.controller, "mSurfaceControl");
            if (leash == null || parent == null || leash == parent) continue;
            try {
                XposedHelpers.callMethod(tx, "reparent", leash, parent);
                XposedHelpers.callMethod(tx, "setLayer", leash, 0);
                XposedHelpers.callMethod(tx, "setPosition", leash, 0f, 0f);
                XposedHelpers.callMethod(tx, "setWindowCrop", leash, logicalBounds(slot));
                float scale = scaleFor(slot);
                XposedHelpers.callMethod(tx, "setMatrix", leash, scale, 0f, 0f, scale);
                XposedHelpers.callMethod(tx, "setAlpha", leash, 1f);
                XposedHelpers.callMethod(tx, "show", leash);
                count++;
            } catch (Throwable error) { log("hidden retained parent skipped task=" + slot.taskId + ": " + error); }
        }
        if (count > 0) log("native keyguard transaction retained hidden parents=" + count);
    }


    private void setZoomState(boolean on) {
        on = on && !keyguardLocked && screenOn;
        zoomed = on;
        if (!on && portalSource != null) portalSource.close();
        publishDragSourceUser();
        HostEntry.setHostZoomed(on);
        MiStepStatusBarSampling.geometryChanged();
        HotZoneGesture.raiseAll(ctx);
    }

    /**
     * 写缩放触发文件（SystemUI 私有目录，system_server 侧轮询）。
     * 呼出/退出为 300ms 整屏缩放动画（system_server 侧 2.2.4+ 的 anim 命令）；
     * 动画结束后再写一次稳态续租，避免 4 秒租约把进行中的动画取消。
     */
    private static final long ZOOM_ANIM_MS = 300L;
    private android.animation.ValueAnimator workspaceAnimator;
    private long workspaceGeneration;
    private volatile float workspaceAlpha = 1f;
    private boolean workspaceEntering;
    private long workspaceZoomStart;
    /** 手机竖屏两拍长方体进出场动画的方向、复写态、硬件层缓存与零分配缓冲。 */
    private boolean workspaceAnimatingEnter = true;
    private boolean workspaceCubeApplied;
    private boolean workspaceTopLayerHeld;
    private boolean workspaceCubeTopSettled;
    private boolean workspaceCubeSideHidden;
    private boolean workspaceSideBackingMoved;
    private boolean workspaceTopClipApplied;
    private static java.lang.reflect.Constructor<?> sSurfaceTxCtor;
    private final float[] workspaceTopSrc = new float[8];
    private final float[] workspaceTopQuad = new float[8];
    private final float[] workspaceSideTransform = new float[4];
    private final float[] workspaceSlotOrigin = new float[2];
    private final int[] workspaceSideClip = new int[4];
    private final Rect workspaceSideClipRect = new Rect();
    private final Rect workspaceTopClipRect = new Rect();
    private final android.graphics.Matrix workspaceTopMatrix = new android.graphics.Matrix();
    private MiStepLiveBackdrop workspaceBackdrop;
    private View workspaceBackdropOwner;
    private View.OnAttachStateChangeListener workspaceBackdropDetach;

    /** Wait for the real Host buffer/wallpaper before shrinking the existing main surface. */
    private void beginWorkspaceEntry(Runnable ready) {
        final long generation = ++workspaceGeneration;
        workspaceEntering = true;
        zoomAnimUntil = SystemClock.uptimeMillis() + 1000L;
        MiStepLiquidGlass.warmup();
        setWorkspaceAlpha(0f);
        awaitWorkspaceFrame(generation, 0, ready);
    }

    private void prepareWorkspaceBackdrop(long generation, int attempt, Runnable ready) {
        if (generation != workspaceGeneration || root == null || scene != ACTIVE && scene != RESUMING) return;
        if (wallpaperBackdrop == null && attempt < 24) {
            main.postDelayed(() -> prepareWorkspaceBackdrop(generation, attempt + 1, ready), 16L);
            return;
        }
        // 手机竖屏与平板横排统一挂载位于主任务下方的全屏物理壁纸层，彻底消除
        // 进出场跨进程 1 帧相位差黑缝及副格 SurfaceView 打洞移位后的黑色穿透块。
        if (workspaceBackdrop != null || wallpaperBackdrop == null) {
            ready.run();
            return;
        }
        final View owner=root;
        // 手机竖屏选用 360x820 轻量柔焦壁纸（仅 ~1.1MB，较全屏 10.6MB 降低 9 倍显存与主线程绘制耗时）；
        // 浅色模式不叠黑色暗幕（防止开场整屏灰黑后突然变亮），深色模式沿用与顶栏一致的轻暗幕。
        boolean phoneTwoBeat = layout != null && !layout.tabletLandscape;
        Bitmap backdropSource = (phoneTwoBeat && softWallpaperBackdrop != null
                && !softWallpaperBackdrop.isRecycled()) ? softWallpaperBackdrop : wallpaperBackdrop;
        int backdropScrim = (phoneTwoBeat && HyperOsStyle.dark(ctx))
                ? HyperOsStyle.topWallpaperTint(ctx) : 0;
        MiStepWorkspaceBackdrop.acquire(ctx, main, root.getWindowToken(), backdropSource,
                screenW, screenH, backdropScrim, backdrop -> {
                    if (generation!=workspaceGeneration || root!=owner || !screenOn || keyguardLocked
                            || scene!=ACTIVE && scene!=RESUMING) {
                        if(backdrop!=null)backdrop.close();return;
                    }
                    workspaceBackdrop=backdrop;
                    if(backdrop!=null) {
                        workspaceBackdropOwner=owner;
                        workspaceBackdropDetach=new View.OnAttachStateChangeListener() {
                        @Override public void onViewAttachedToWindow(View view) {}
                        @Override public void onViewDetachedFromWindow(View view) {
                            if(workspaceBackdrop==backdrop)releaseWorkspaceBackdrop();
                        }
                        };
                        owner.addOnAttachStateChangeListener(workspaceBackdropDetach);
                    }
                    ready.run();
                }, MiStepHost::log);
    }

    private void releaseWorkspaceBackdrop() {
        if(workspaceBackdropOwner!=null && workspaceBackdropDetach!=null)
            workspaceBackdropOwner.removeOnAttachStateChangeListener(workspaceBackdropDetach);
        workspaceBackdropOwner=null;workspaceBackdropDetach=null;
        if(workspaceBackdrop!=null)workspaceBackdrop.close();
        workspaceBackdrop=null;
    }

    private void awaitWorkspaceFrame(long generation, int attempt, Runnable ready) {
        if (generation != workspaceGeneration || root == null || !screenOn || keyguardLocked
                || scene != ACTIVE && scene != RESUMING) return;
        if (wallpaperBackdrop == null && attempt < 24) {
            main.postDelayed(() -> awaitWorkspaceFrame(generation, attempt + 1, ready), 16L);
            return;
        }
        FrameLayout enteringRoot = root;
        Runnable start = () -> main.post(() -> {
            if (generation != workspaceGeneration || root != enteringRoot || !screenOn || keyguardLocked
                    || scene != ACTIVE && scene != RESUMING) return;
            if (scene == RESUMING && !sideOrder.isEmpty()) layoutSideViewport(true);
            // WM must see this Host's first buffer before validating its visible
            // window and lending the physical wallpaper parent. Reversing these
            // gates rejected every first entry and exposed an empty surround.
            Runnable reveal = () -> prepareWorkspaceBackdrop(generation, 0, () -> {
                if (generation != workspaceGeneration || root != enteringRoot || !screenOn || keyguardLocked
                        || scene != ACTIVE && scene != RESUMING) return;
                writeZoomAnimated(true);
                setZoomState(true);
                scheduleMainCropClear(900L);
                playWorkspaceFade(true, generation, ready);
            });
            if (scene == RESUMING && retainedOnExit)
                confirmRetainedResume(sceneEpoch, 0, false, reveal);
            else reveal.run();
        });
        if (root.isAttachedToWindow() && root.isHardwareAccelerated()) {
            root.getViewTreeObserver().registerFrameCommitCallback(start);
            root.invalidate();
        } else start.run();
    }

    private void hideReturningTaskSurface(Object surface) {
        if (surface == null) return;
        Object tx = null;
        try {
            if (!Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"))) return;
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(tx, "setAlpha", surface, 0f);
            XposedHelpers.callMethod(tx, "apply");
        } catch (Throwable error) { log("retained TaskView alpha setup failed: " + error); }
        finally { closeSurfaceObject(tx, "close"); }
    }

    private boolean retainedResumeStaging() {
        return scene == RESUMING && retainedOnExit && workspaceAlpha == 0f;
    }

    /** Fade Host controls and real TaskView surface parents; task buffers are never copied. */
    private void setWorkspaceAlpha(float value) {
        float previousAlpha = workspaceAlpha;
        workspaceAlpha = Math.max(0f, Math.min(1f, value));
        boolean animatingCube = layout != null
                && WorkspaceEntryCubeGeometry.isCoupledCubeActive(layout.tabletLandscape, workspaceAlpha);
        boolean restoreCube = !animatingCube && workspaceCubeApplied;
        boolean backingMovesAsDoor = animatingCube && workspaceBackdrop != null;
        float p1 = animatingCube
                ? WorkspaceEntryCubeGeometry.beat1Progress(workspaceAlpha, workspaceAnimatingEnter)
                : workspaceAlpha;
        float p2 = animatingCube
                ? WorkspaceEntryCubeGeometry.beat2Progress(workspaceAlpha, workspaceAnimatingEnter)
                : workspaceAlpha;
        float topAlpha = animatingCube ? WorkspaceEntryCubeGeometry.topAlpha(p1) : workspaceAlpha;
        float sideAlpha = animatingCube ? WorkspaceEntryCubeGeometry.sideAlpha(p2) : workspaceAlpha;
        if (topBar != null) {
            if (animatingCube && !topFace && topBar.getWidth() > 0 && topBar.getHeight() > 0) {
                if (p1 >= 1f) {
                    // 第 2 拍期间控制中心已翻平落位，立即释放硬件缓存层并保持零畸变稳态展示。
                    if (!workspaceCubeTopSettled) {
                        // 第 2 拍期间只清矩阵/置 alpha；硬件层留到 onAnimationEnd 统一释放，
                        // 避免在副格翻门中段触发一次窗口 relayout 长帧。
                        topBar.setAnimationMatrix(null);
                        topBar.setAlpha(1f);
                        workspaceCubeTopSettled = true;
                    }
                } else {
                    workspaceCubeTopSettled = false;
                    // OS4 原生 setMiGlass 在离屏硬件层 FBO 内无法采样背景会灰黑；仅在非原生档启用硬件层缓存省去每帧 AGSL 重绘。
                    if (shouldCacheTopCubeLayer() && !workspaceTopLayerHeld) {
                        topBar.setLayerType(View.LAYER_TYPE_HARDWARE, null);
                        workspaceTopLayerHeld = true;
                    }
                    int topW = topBar.getWidth(), topH = topBar.getHeight();
                    if (WorkspaceEntryCubeGeometry.topQuad(
                            workspaceTopQuad, p1, topW, topH, layout.mainOffsetY)) {
                        workspaceTopSrc[0] = 0f; workspaceTopSrc[1] = 0f;
                        workspaceTopSrc[2] = topW; workspaceTopSrc[3] = 0f;
                        workspaceTopSrc[4] = topW; workspaceTopSrc[5] = topH;
                        workspaceTopSrc[6] = 0f; workspaceTopSrc[7] = topH;
                        workspaceTopMatrix.reset();
                        if (workspaceTopMatrix.setPolyToPoly(workspaceTopSrc, 0, workspaceTopQuad, 0, 4)) {
                            // 仅更新矩阵并标记父容器重合成，绝不调 topBar.invalidate() 毁掉硬件层缓存。
                            topBar.setAnimationMatrix(new android.graphics.Matrix(workspaceTopMatrix));
                            topBar.setAlpha(topAlpha);
                            if (topLiveClip != null) topLiveClip.invalidate();
                        } else {
                            topBar.setAnimationMatrix(null);
                            topBar.setAlpha(0f);
                        }
                    } else {
                        topBar.setAnimationMatrix(null);
                        topBar.setAlpha(0f);
                    }
                }
            } else {
                if (workspaceTopLayerHeld) {
                    topBar.setLayerType(View.LAYER_TYPE_NONE, null);
                    workspaceTopLayerHeld = false;
                }
                workspaceCubeTopSettled = false;
                topBar.setAnimationMatrix(null);
                topBar.setAlpha(workspaceAlpha);
            }
        }
        if (tabletTools != null) tabletTools.setAlpha(workspaceAlpha);
        if (topTaskPane != null) topTaskPane.setAlpha(workspaceAlpha);
        // 手机竖屏已挂底层物理壁纸时跳过每帧全屏挖孔重绘；无物理壁纸降级时保留挖孔防黑底。
        boolean movingBackdrop = layout != null && (layout.tabletLandscape || (animatingCube && !backingMovesAsDoor));
        android.graphics.RectF hole = movingBackdrop ? workspaceMainHole() : null;
        if (backingMovesAsDoor) {
            if (topStripBacking != null) {
                if (topStripBacking.getBackground() instanceof WallpaperCropDrawable)
                    ((WallpaperCropDrawable) topStripBacking.getBackground()).setMainHole(null);
                if (p1 >= 1f) {
                    if (workspaceTopClipApplied) {
                        topStripBacking.setClipBounds(null);
                        workspaceTopClipApplied = false;
                    }
                    LiveSwapVisualLease.writeAlpha(topStripBacking, 1f);
                } else {
                    // 第 1 拍按实时主屏顶边做零重绘 GPU 裁剪，既不遮挡缩小中的主屏，
                    // 又始终为顶栏原生 setMiGlass 提供明亮的窗口内壁纸采样，消除灰黑闪亮。
                    int clipBottom = Math.max(0, Math.min(layout.topStrip,
                            Math.round(WorkspaceEntryCubeGeometry.mainTop(p1, layout.mainOffsetY))));
                    workspaceTopClipRect.set(0, 0, screenW, clipBottom);
                    topStripBacking.setClipBounds(workspaceTopClipRect);
                    workspaceTopClipApplied = true;
                    LiveSwapVisualLease.writeAlpha(topStripBacking, clipBottom > 0 ? 1f : 0f);
                }
            }
            if (mainGapBacking != null) {
                if (mainGapBacking.getBackground() instanceof WallpaperCropDrawable)
                    ((WallpaperCropDrawable) mainGapBacking.getBackground()).setMainHole(null);
                LiveSwapVisualLease.writeAlpha(mainGapBacking, 0f);
            }
        } else {
            if (workspaceTopClipApplied && topStripBacking != null) {
                topStripBacking.setClipBounds(null);
                workspaceTopClipApplied = false;
            }
            updateWorkspaceBacking(topStripBacking, hole);
            updateWorkspaceBacking(mainGapBacking, hole);
        }
        float sx = 1f, sy = 1f, txX = 0f, txY = 0f;
        if (animatingCube) {
            workspaceCubeApplied = true;
            WorkspaceEntryCubeGeometry.sideTransform(workspaceSideTransform, p1, p2,
                    screenW, screenH, layout.topStrip, layout.mainWidth, layout.sideWidth,
                    layout.mainOnRight, layout.mainScale, layout.mainOffsetX, layout.mainOffsetY);
            sx = workspaceSideTransform[0];
            sy = workspaceSideTransform[1];
            txX = workspaceSideTransform[2];
            txY = workspaceSideTransform[3];
            WorkspaceEntryCubeGeometry.sideClipBounds(workspaceSideClip, p1,
                    screenW, screenH, layout.mainOnRight, layout.mainScale,
                    layout.mainOffsetX, layout.mainOffsetY);
            if (sideInputViewport != null) {
                workspaceSideClipRect.set(workspaceSideClip[0], workspaceSideClip[1],
                        workspaceSideClip[2], workspaceSideClip[3]);
                sideInputViewport.setClipBounds(workspaceSideClipRect);
            }
        } else if (restoreCube) {
            workspaceCubeApplied = false;
            workspaceCubeSideHidden = false;
            updateSideInputViewportBounds();
        }
        boolean skipHiddenSideFrame = animatingCube && sideAlpha <= 0f && workspaceCubeSideHidden;
        if (animatingCube) workspaceCubeSideHidden = sideAlpha <= 0f;
        if (skipHiddenSideFrame) {
            // 第 1 拍前半段副栏与空格子面板均已隐身，跳过重复属性写入与 SurfaceControl 事务。
            return;
        }
        Object tx = null;
        Object hostRoot = (animatingCube || restoreCube) ? safeLiveHostRootSurface() : null;
        try {
            Object viewport = sideViewport;
            boolean viewportValid = viewport != null
                    && Boolean.TRUE.equals(XposedHelpers.callMethod(viewport, "isValid"));
            if (viewportValid) {
                if (animatingCube) {
                    if (sSurfaceTxCtor == null) sSurfaceTxCtor = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor();
                    tx = sSurfaceTxCtor.newInstance();
                    // 动画期临时把副栏容器层抬到壁纸底板之上，与主屏/顶栏零重叠并保持真实应用层。
                    XposedHelpers.callMethod(tx, "setLayer", viewport, 1);
                    XposedHelpers.callMethod(tx, "setMatrix", viewport, sx, 0f, 0f, sy);
                    XposedHelpers.callMethod(tx, "setPosition", viewport, txX, txY);
                    XposedHelpers.callMethod(tx, "setAlpha", viewport, sideAlpha);
                } else if (restoreCube) {
                    if (sSurfaceTxCtor == null) sSurfaceTxCtor = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor();
                    tx = sSurfaceTxCtor.newInstance();
                    XposedHelpers.callMethod(tx, "setLayer", viewport, -2);
                    XposedHelpers.callMethod(tx, "setMatrix", viewport, 1f, 0f, 0f, 1f);
                    XposedHelpers.callMethod(tx, "setPosition", viewport, 0f, 0f);
                    XposedHelpers.callMethod(tx, "setAlpha", viewport, workspaceAlpha == 0f ? 0f : 1f);
                } else if (retainedResumeStaging() || (previousAlpha == 0f && workspaceAlpha > 0f)) {
                    if (sSurfaceTxCtor == null) sSurfaceTxCtor = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor();
                    tx = sSurfaceTxCtor.newInstance();
                    // Keep the row group concealed even if a native finish resets individual parents.
                    XposedHelpers.callMethod(tx, "setAlpha", viewport, workspaceAlpha == 0f ? 0f : 1f);
                }
            }
            for (int i = 1; i < slots.length; i++) {
                if (i < SLOT_COUNT) {
                    View backing = sideBackingViews[i];
                    if (backing != null) {
                        if (backingMovesAsDoor && i != SLOT_TOP) {
                            // 空格子磨砂面板与加号、真实小窗共用同一翻门变换，进退场整体主动翻开与收起。
                            workspaceSideBackingMoved = true;
                            if (backing.getBackground() instanceof WallpaperCropDrawable)
                                ((WallpaperCropDrawable) backing.getBackground()).setMainHole(null);
                            if (sideAlpha <= 0f) {
                                LiveSwapVisualLease.writeAlpha(backing, 0f);
                            } else {
                                backing.setPivotX(0f);
                                backing.setPivotY(0f);
                                backing.setScaleX(sx);
                                backing.setScaleY(sy);
                                WorkspaceEntryCubeGeometry.slotOrigin(
                                        workspaceSlotOrigin, workspaceSideTransform,
                                        backing.getLeft(), backing.getTop());
                                backing.setX(workspaceSlotOrigin[0]);
                                backing.setY(workspaceSlotOrigin[1]);
                                LiveSwapVisualLease.writeAlpha(backing, taskCellsCovered ? 0f : sideAlpha);
                            }
                        } else {
                            if (workspaceSideBackingMoved && i != SLOT_TOP) {
                                backing.setScaleX(1f);
                                backing.setScaleY(1f);
                                backing.setTranslationX(0f);
                                backing.setTranslationY(0f);
                            }
                            updateWorkspaceBacking(backing, hole);
                        }
                    }
                }
                Slot slot = slots[i];
                if (slot == null) continue;
                boolean sideCell = slot.index != SLOT_TOP;
                if (slot.hint != null) {
                    if (animatingCube && sideCell && slot.rect != null) {
                        if (sideAlpha <= 0f) {
                            LiveSwapVisualLease.writeAlpha(slot.hint, 0f);
                        } else {
                            slot.hint.setPivotX(0f);
                            slot.hint.setPivotY(0f);
                            slot.hint.setScaleX(sx);
                            slot.hint.setScaleY(sy);
                            WorkspaceEntryCubeGeometry.slotOrigin(
                                    workspaceSlotOrigin, workspaceSideTransform, slot.rect[0], slot.rect[1]);
                            slot.hint.setX(workspaceSlotOrigin[0]);
                            slot.hint.setY(workspaceSlotOrigin[1]);
                            LiveSwapVisualLease.writeAlpha(slot.hint, taskCellsCovered ? 0f : sideAlpha);
                        }
                    } else {
                        if (restoreCube && sideCell) {
                            slot.hint.setScaleX(1f);
                            slot.hint.setScaleY(1f);
                            if (slot.rect != null) {
                                slot.hint.setX(slot.rect[0]);
                                slot.hint.setY(slot.rect[1]);
                            }
                        }
                        LiveSwapVisualLease.writeAlpha(slot.hint,
                                taskCellsCovered && sideCell ? 0f : workspaceAlpha);
                    }
                    if (slot.hint.getBackground() instanceof WallpaperCropDrawable)
                        ((WallpaperCropDrawable) slot.hint.getBackground()).setMainHole(hole);
                    if (slot.hint.getBackground() != null)
                        slot.hint.getBackground().setAlpha(255);
                }
                Object surface = getSurfaceField(slot.controller, "mSurfaceControl");
                boolean surfaceValid = surface != null
                        && Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"));
                boolean underViewport = sideCell && viewportValid
                        && slot.sideViewportParent == viewport && slot.sideViewportSurface == surface;
                if (!ownsCellPresentation(slot)) {
                    if (restoreCube && sideCell && surfaceValid && !underViewport
                            && !slot.promoting && !slot.launching && !slot.frozen) {
                        if (tx == null) {
                            if (sSurfaceTxCtor == null) sSurfaceTxCtor = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor();
                            tx = sSurfaceTxCtor.newInstance();
                        }
                        applySideSurfaceLayer(tx, surface, hostRoot, -2);
                        XposedHelpers.callMethod(tx, "setMatrix", surface, 1f, 0f, 0f, 1f);
                        if (slot.rect != null)
                            XposedHelpers.callMethod(tx, "setPosition", surface, (float) slot.rect[0], (float) slot.rect[1]);
                    }
                    continue;
                }
                boolean visible = cellPresentationVisible(slot);
                if (slot.view != null) slot.view.setAlpha(visible ? 1f : 0f);
                if (!surfaceValid) continue;
                if (tx == null) {
                    if (sSurfaceTxCtor == null) sSurfaceTxCtor = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor();
                    tx = sSurfaceTxCtor.newInstance();
                }
                if (animatingCube && sideCell) {
                    if (underViewport) {
                        // 已挂在 sideViewport 下：透明度与几何变换均由容器层统一承载，避免双重相乘。
                        XposedHelpers.callMethod(tx, "setAlpha", surface, visible ? 1f : 0f);
                    } else if (slot.rect != null) {
                        // 固定三格等直接挂宿主下的真实副任务：施加与 sideViewport 完全等价的翻门变换。
                        WorkspaceEntryCubeGeometry.slotOrigin(
                                workspaceSlotOrigin, workspaceSideTransform, slot.rect[0], slot.rect[1]);
                        applySideSurfaceLayer(tx, surface, hostRoot, 1);
                        XposedHelpers.callMethod(tx, "setMatrix", surface, sx, 0f, 0f, sy);
                        XposedHelpers.callMethod(tx, "setPosition", surface,
                                workspaceSlotOrigin[0], workspaceSlotOrigin[1]);
                        XposedHelpers.callMethod(tx, "setAlpha", surface, visible ? sideAlpha : 0f);
                    } else {
                        XposedHelpers.callMethod(tx, "setAlpha", surface, visible ? sideAlpha : 0f);
                    }
                } else {
                    if (restoreCube && sideCell && !underViewport) {
                        applySideSurfaceLayer(tx, surface, hostRoot, -2);
                        XposedHelpers.callMethod(tx, "setMatrix", surface, 1f, 0f, 0f, 1f);
                        if (slot.rect != null)
                            XposedHelpers.callMethod(tx, "setPosition", surface, (float) slot.rect[0], (float) slot.rect[1]);
                    }
                    XposedHelpers.callMethod(tx, "setAlpha", surface, visible ? workspaceAlpha : 0f);
                }
            }
            if (!backingMovesAsDoor) workspaceSideBackingMoved = false;
            if (tx != null) XposedHelpers.callMethod(tx, "apply");
        } catch (Throwable error) { log("workspace surface fade: " + error); }
        finally { closeSurfaceObject(tx, "close"); }
    }

    /** 非 OS4 原生玻璃档才在翻滚期间启用硬件层缓存，避免离屏 FBO 破坏 setMiGlass 实时采样。 */
    private static boolean shouldCacheTopCubeLayer() {
        return MiStepLiquidGlass.tier() != LiquidGlassSpec.TIER_NATIVE;
    }

    /** 安全获取 VRI-MiStepHost 根图层；分离或不可用时返回 null，不中断复位流程。 */
    private Object safeLiveHostRootSurface() {
        try {
            return liveHostRootSurface();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 调整直接挂在 SurfaceView 下的侧格层序：Android 17（OS4）中 SurfaceView 位于中间容器
     * Bounds for - MiStepHost 之下，必须用 setRelativeLayer(surface, hostRoot, layer)
     * 维持 relativeParentId=VRI-MiStepHost；直接调用 setLayer 会清空相对父层，导致侧格浮到宿主上方并抢占触摸。
     */
    private static void applySideSurfaceLayer(Object tx, Object surface, Object hostRoot, int layer) {
        if (hostRoot != null) {
            XposedHelpers.callMethod(tx, "setRelativeLayer", surface, hostRoot, layer);
        } else {
            XposedHelpers.callMethod(tx, "setLayer", surface, layer);
        }
    }

    /** 锁屏挂起或屏幕尺寸变更中止动画时，立刻复位全部连体矩阵、硬件缓存层、顶栏裁剪、空格子面板与相对层序。 */
    private void resetWorkspaceCubeVisuals() {
        if (!workspaceCubeApplied && !workspaceTopLayerHeld && !workspaceSideBackingMoved
                && !workspaceTopClipApplied) return;
        workspaceCubeApplied = false;
        workspaceCubeTopSettled = false;
        workspaceCubeSideHidden = false;
        if (topBar != null) {
            if (workspaceTopLayerHeld) {
                topBar.setLayerType(View.LAYER_TYPE_NONE, null);
                workspaceTopLayerHeld = false;
            }
            topBar.setAnimationMatrix(null);
        }
        if (workspaceTopClipApplied && topStripBacking != null) {
            topStripBacking.setClipBounds(null);
            workspaceTopClipApplied = false;
        }
        if (workspaceSideBackingMoved) {
            workspaceSideBackingMoved = false;
            for (int i = 1; i < SLOT_COUNT; i++) {
                View backing = sideBackingViews[i];
                if (backing != null && i != SLOT_TOP) {
                    backing.setScaleX(1f);
                    backing.setScaleY(1f);
                    backing.setTranslationX(0f);
                    backing.setTranslationY(0f);
                }
            }
        }
        updateSideInputViewportBounds();
        Object tx = null;
        Object hostRoot = safeLiveHostRootSurface();
        try {
            Object viewport = sideViewport;
            boolean viewportValid = viewport != null
                    && Boolean.TRUE.equals(XposedHelpers.callMethod(viewport, "isValid"));
            if (viewportValid) {
                if (sSurfaceTxCtor == null) sSurfaceTxCtor = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor();
                tx = sSurfaceTxCtor.newInstance();
                XposedHelpers.callMethod(tx, "setLayer", viewport, -2);
                XposedHelpers.callMethod(tx, "setMatrix", viewport, 1f, 0f, 0f, 1f);
                XposedHelpers.callMethod(tx, "setPosition", viewport, 0f, 0f);
            }
            for (int i = 1; i < slots.length; i++) {
                Slot slot = slots[i];
                if (slot == null || slot.index == SLOT_TOP) continue;
                if (slot.hint != null) {
                    slot.hint.setScaleX(1f);
                    slot.hint.setScaleY(1f);
                    if (slot.rect != null) {
                        slot.hint.setX(slot.rect[0]);
                        slot.hint.setY(slot.rect[1]);
                    }
                }
                if (slot.promoting || slot.launching || slot.frozen) continue;
                Object surface = getSurfaceField(slot.controller, "mSurfaceControl");
                boolean surfaceValid = surface != null
                        && Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"));
                boolean underViewport = viewportValid
                        && slot.sideViewportParent == viewport && slot.sideViewportSurface == surface;
                if (surfaceValid && !underViewport) {
                    if (tx == null) {
                        if (sSurfaceTxCtor == null) sSurfaceTxCtor = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor();
                        tx = sSurfaceTxCtor.newInstance();
                    }
                    applySideSurfaceLayer(tx, surface, hostRoot, -2);
                    XposedHelpers.callMethod(tx, "setMatrix", surface, 1f, 0f, 0f, 1f);
                    if (slot.rect != null)
                        XposedHelpers.callMethod(tx, "setPosition", surface, (float) slot.rect[0], (float) slot.rect[1]);
                }
            }
            if (tx != null) XposedHelpers.callMethod(tx, "apply");
        } catch (Throwable error) { log("workspace cube reset: " + error); }
        finally { closeSurfaceObject(tx, "close"); }
    }

    private android.graphics.RectF workspaceMainHole() {
        float p = (layout != null && !layout.tabletLandscape)
                ? WorkspaceEntryCubeGeometry.beat1Progress(workspaceAlpha, workspaceAnimatingEnter)
                : workspaceAlpha;
        float scale = 1f + (layout.mainScale - 1f) * p;
        float x = layout.mainOffsetX * p, y = layout.mainOffsetY * p;
        return new android.graphics.RectF(x, y, x + screenW * scale, y + screenH * scale);
    }

    /** Keep wallpaper opaque outside the moving main task; never fade to the empty display. */
    private void updateWorkspaceBacking(View view, android.graphics.RectF hole) {
        if (view == null) return;
        // Keep the editable cutout wallpaper visible throughout the real-task zoom.
        // The native wallpaper parent can gain its first composited buffer a frame
        // or more after acquisition; hiding this fallback exposed a black surround.
        boolean wallpaper = view.getBackground() instanceof WallpaperCropDrawable;
        // A cold Host still has plain page-color placeholders. They cannot cut
        // out the full-size main task, so keep them hidden until entry fades in.
        // The live backdrop owns the empty-cell drawings until Host takes over.
        LiveSwapVisualLease.writeAlpha(view, hole != null && wallpaper ? 1f : workspaceAlpha);
        if (wallpaper)
            ((WallpaperCropDrawable) view.getBackground()).setMainHole(hole);
    }

    private void playWorkspaceFade(boolean entering, long generation, Runnable complete) {
        android.animation.ValueAnimator previous = workspaceAnimator;
        workspaceAnimator = null;
        if (previous != null) previous.cancel();
        workspaceAnimatingEnter = entering;
        final float from = entering ? 0f : workspaceAlpha;
        boolean phoneTwoBeat = layout != null && !layout.tabletLandscape;
        final long durationMs = phoneTwoBeat ? WorkspaceEntryCubeGeometry.TOTAL_DURATION_MS : ZOOM_ANIM_MS;
        android.animation.ValueAnimator animator = android.animation.ValueAnimator.ofFloat(from, entering ? 1f : 0f);
        animator.setDuration(durationMs);
        // 手机竖屏使用线性总时间轴，内部按两拍分别套用 easeBeat1 / easeBeat2；平板横排保持原曲线不变。
        animator.setInterpolator(phoneTwoBeat
                ? new android.view.animation.LinearInterpolator()
                : new android.view.animation.PathInterpolator(.34f, .69f, .1f, 1f));
        animator.addUpdateListener(value -> {
            if (workspaceAnimator == animator && generation == workspaceGeneration)
                setWorkspaceAlpha((Float) value.getAnimatedValue());
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator value) {
                if (workspaceAnimator != animator || generation != workspaceGeneration) return;
                workspaceAnimator = null;
                if (entering) workspaceEntering = false;
                setWorkspaceAlpha(entering ? 1f : 0f);
                if (complete != null) complete.run();
            }
        });
        workspaceAnimator = animator;
        if (entering && phoneTwoBeat && topBar != null && !topFace && shouldCacheTopCubeLayer()
                && topBar.getWidth() > 0 && topBar.getHeight() > 0 && !workspaceTopLayerHeld) {
            topBar.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            workspaceTopLayerHeld = true;
        }
        // 手机竖屏宿主相对服务端延后 28ms 起播，抵消 WMS traversal + SF 合成管线延迟。
        long hostStart = workspaceZoomStart > 0L
                ? (phoneTwoBeat
                        ? workspaceZoomStart + WorkspaceEntryCubeGeometry.PHONE_HOST_PHASE_OFFSET_MS
                        : workspaceZoomStart)
                : 0L;
        if (hostStart > 0L) animator.setStartDelay(Math.max(0L,
                hostStart - SystemClock.uptimeMillis()));
        animator.start();
        if (hostStart > 0L && SystemClock.uptimeMillis() > hostStart)
            animator.setCurrentPlayTime(Math.min(durationMs,
                    SystemClock.uptimeMillis() - hostStart));
    }
    /** 动画期间宿主不得写普通稳态（会取消动画）；心跳按此时间窗跳过。 */
    private volatile long zoomAnimUntil;
    private long zoomCommandGeneration;

    private String zoomOnCommand() {
        return layout.mainScale + " " + layout.mainOffsetY + " " + layout.mainOffsetX;
    }

    private void writeZoomAnimated(boolean on) {
        final long generation = ++zoomCommandGeneration;
        final String steady = on ? zoomOnCommand() : "1 0 0";
        boolean phoneTwoBeat = layout != null && !layout.tabletLandscape;
        long totalMs = phoneTwoBeat ? WorkspaceEntryCubeGeometry.TOTAL_DURATION_MS : ZOOM_ANIM_MS;
        long wmDuration = phoneTwoBeat ? WorkspaceEntryCubeGeometry.BEAT1_DURATION_MS : ZOOM_ANIM_MS;
        zoomAnimUntil = android.os.SystemClock.uptimeMillis() + totalMs + 250L;
        // 平板维持原 32ms 同源起播；手机竖屏进场第 1 拍立即起缩（282ms），退场对称倒放延后 158ms 等小窗先折回。
        workspaceZoomStart = SystemClock.uptimeMillis() + (phoneTwoBeat ? 16L : 32L);
        long wmStart = (phoneTwoBeat && !on)
                ? workspaceZoomStart + WorkspaceEntryCubeGeometry.EXIT_MAIN_DELAY_MS
                : workspaceZoomStart;
        writeZoomLine("anim " + steady + " " + wmDuration
                + (wmStart > 0 ? " at=" + wmStart : ""));
        main.postDelayed(() -> {
            if (!ZoomLifecyclePolicy.shouldApplyDelayedWrite(generation,
                    zoomCommandGeneration, on, zoomed)) {
                log("stale zoom animation completion ignored generation=" + generation);
                return;
            }
            writeZoomLine(steady);
        }, totalMs + 150L);
    }

    private void writeZoom(boolean on) {
        zoomCommandGeneration++;
        writeZoomLine(on ? zoomOnCommand() : "1 0 0");
    }

    private void writeZoomLine(String command) {
        writeZoomLine(command, System.currentTimeMillis());
    }

    private void writeZoomLine(String command, long issuedAt) {
        if (keyguardLocked || !screenOn) command = "1 0 0";
        // Independent transport: a failed private-file write must not suppress zoom/restore.
        broadcastZoom(command, issuedAt);
        try {
            java.io.File f = new java.io.File(ctx.getFilesDir(), "mistep-zoom");
            android.util.AtomicFile file = new android.util.AtomicFile(f);
            java.io.FileOutputStream stream = null;
            try {
                stream = file.startWrite();
                stream.write(command.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                file.finishWrite(stream);
                // system_server 需要读这个文件来应用单手模式缩放；AtomicFile 默认 0600，必须放开读权限。
                if (!f.setReadable(true, false)) {
                    log("writeZoom: setReadable(false) returned false");
                }
            } catch (java.io.IOException failure) {
                if (stream != null) file.failWrite(stream);
                throw failure;
            }
            log("zoom trigger written: " + command);
        } catch (Throwable t) {
            log("writeZoom failed: " + t);
        }
    }


    /** 广播直投：绕过 system_server 读 SystemUI 私有文件的权限/SELinux 限制。 */
    private void broadcastZoom(String command, long issuedAt) {
        try {
            long issuedElapsed = SystemClock.elapsedRealtime();
            String encoded = ZoomChannelState.encode(command, issuedAt);
            String steady = command.trim();
            if (steady.startsWith("anim")) {
                String[] parts = steady.split("\\s+");
                if (parts.length < 4) return;
                steady = parts[1] + " " + parts[2] + " " + parts[3];
            }
            boolean changed = !command.equals(lastBroadcastZoom);
            publishDragSourceUser();
            try {
                // A heartbeat renews the timestamp too; rereading Settings must not renew it.
                if (!android.provider.Settings.Global.putString(ctx.getContentResolver(), "mistep_zoom", encoded)) {
                    log("zoom settings write returned false");
                }
            } catch (Throwable settingsError) {
                log("zoom settings write failed: " + settingsError);
            }
            String[] parts = steady.split("\\s+");
            float scale = Float.parseFloat(parts[0]);
            float offsetY = Float.parseFloat(parts[1]);
            float offsetX = Float.parseFloat(parts[2]);
            android.content.Intent intent = new android.content.Intent("com.jiusis.mistep.ZOOM");
            intent.putExtra("request", encoded);
            intent.putExtra("issuedElapsed", issuedElapsed);
            intent.putExtra("scale", scale);
            intent.putExtra("offsetY", offsetY);
            intent.putExtra("offsetX", offsetX);
            intent.addFlags(android.content.Intent.FLAG_RECEIVER_REGISTERED_ONLY);
            ctx.sendBroadcast(intent);
            if (changed) log("zoom broadcast sent: " + command);
            lastBroadcastZoom = command;
        } catch (Throwable error) {
            log("zoom broadcast failed: " + error);
        }
    }
    private void startInternal() {
        main.post(() -> {
            if (!MiStepEntryGuard.canOpen(ctx)) {
                if (sInstance == this && root == null) sInstance = null;
                log("queued host start rejected while locked");
                return;
            }
            try {
                registerDesktopIconReceiver();
                buildLayout();
                MiStepClipboard.get(ctx).cropSource(this::cropRegion);
                createSubViews();
                registerWallpaperReceiver();
                main.postDelayed(this::collapseStatusBarPanels, 220L);
        main.postDelayed(this::loadWallpaperBackdrop, 250L);
            } catch (Throwable t) {
                log("startInternal FAILED: " + t);
                XposedBridge.log(t);
            }
        });
    }

    private void buildLayout() {
        workspaceSettings.refresh();
        readDisplayGeometry();
        int w = screenW;
        int h = screenH;
        int pendingSide = pendingMainSide;
        if (pendingSide >= 0) {
            pendingMainSide = -1;
            mainOnRight = pendingSide == 1;
            log("layout mainOnRight from gesture edge=" + mainOnRight);
        }
        log("device: " + DeviceProfile.describe(ctx));
        float layoutDensity = ctx.getResources().getDisplayMetrics().density;
        layout = MiStepLayout.of(w, h, mainOnRight, layoutDensity, DeviceProfile.isTablet(ctx));
        CELL_SLOT_COUNT = 1 + layout.cellCount;
        mainOnRight = layout.mainOnRight;
        log("layout: " + layout.describe()
                + " mainScale=" + mainScale() + " cellScale=" + cellScale());

        root = new FrameLayout(ctx) {
            @Override public boolean dispatchDragEvent(android.view.DragEvent event) {
                if (contentDrag != null && contentDrag.dispatch(event)) {
                    if (portalSource != null && event.getAction() == android.view.DragEvent.ACTION_DRAG_STARTED)
                        portalSource.otherDragStarted();
                    return true;
                }
                return super.dispatchDragEvent(event);
            }

            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                if (transitionInput != null && transitionInput.consume(event.getActionMasked())) return true;
                boolean wasCaptured = sideCaptured;
                if (trackSideScroll(event)) {
                    if (!wasCaptured && event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        try { super.dispatchTouchEvent(cancel); } finally { cancel.recycle(); }
                    }
                    return true;
                }
                return super.dispatchTouchEvent(event) || sideArmed;
            }
        };
        contentDrag = new MiStepContentDrag(root, this::canReceiveContentDrag,
                this::contentDragTarget, this::promoteContentDragTarget, this::isCurrentDragRecipient,
                this::contentShareRailBounds, this::currentUserId,
                description -> portalSource == null ? null : portalSource.nativeLift(description),
                this::separateShareRail, this::showDragHint);
        transitionInput = new MiStepTransitionInput(root, this::acquireTransitionInputWindow, this::releaseTransitionInputWindow, blocked -> {
            liveSwapInputBlocked = blocked;
            for (Slot slot : slots) if (slot != null && slot.index > 0) updateTouchRegion(slot);
            if (root != null) { root.requestLayout(); root.invalidate(); }
        }, MiStepHost::log);
        root.setClipChildren(false);
        root.setBackgroundColor(0x00000000);
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { observeSideViewportRoot(view); }
            @Override public void onViewDetachedFromWindow(View view) {
                if (view == root && contentDrag != null) contentDrag.close();
                if (view == root && portalSource != null) portalSource.close();
            }
        });
        installHostTouchRegion();

        wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.setTitle("MiStepHost");
        HostWindowPolicy.configure(lp);
        // APPLICATION_OVERLAY 默认被状态栏/cutout 顶下去（真机 122px）。两者都关掉后
        // 窗口坐标系才等于屏幕坐标系（[0,0]-[1080,2460]）。
        try {
            lp.setFitInsetsTypes(0);
            log("fitInsetsTypes=0 applied");
        } catch (Throwable t) {
            log("setFitInsetsTypes failed: " + t);
        }
        try {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            log("cutoutMode=ALWAYS applied");
        } catch (Throwable t) {
            log("cutout mode failed: " + t);
        }
        // AGSL shader mode samples the wallpaper for the top controls and must
        // leave the full-screen Host content sharp on MIUI 14.
        if (MiStepLiquidGlass.tier() != LiquidGlassSpec.TIER_SHADER)
            MiStepLiquidGlass.windowBlur(wm, lp, ctx.getResources().getDisplayMetrics().density);
        wm.addView(root, lp);
        registerDefaultDisplayListener();
        // A13's debug mirror can use the existing Host Surface. Avoid a second
        // full-screen window and BLAST buffer on every legacy entry.
        if (Build.VERSION.SDK_INT != 33 || !ShellCompat.isLegacyTaskViewMode(ctx.getClassLoader()))
            createMirrorLayer();
        log("host 2.9.41 HyperOS glass added " + w + "x" + h
                + " privateFlags=0x" + Integer.toHexString(
                        XposedHelpers.getIntField(lp, "privateFlags")));
        // v1.3.3：呼出Mi Step = 整块屏缩进主区（写缩放触发文件，system_server 轮询执行）。
        main.postDelayed(this::collapseStatusBarPanels, 220L);
        // Host-owned toolbar and app strip, matching the Mi Step 3.0 interaction surface.
        try {
            java.util.List<QuickApp> quickApps;
            try {
                quickApps = MiStepWarmup.quickApps(ctx);
            } catch (Throwable error) {
                quickApps = java.util.Collections.emptyList();
                log("top app strip unavailable: " + error);
            }
            topBar = new MiStepTopBar(ctx, layout, quickApps, new MiStepTopBar.Listener() {
                @Override public void onOpenSettings() { openSettingsInMain(); }
                @Override public void onMoveMain(boolean right) { moveMainFromHeader(right); }
                @Override public void onOpenClipboard() {
                    if (scene == ACTIVE && promotion == null && !transferBusy) {
                        topBar.toggleClipboard(workspaceOptions.crossAppDrag, () -> {
                            if (tabletToolsOpen) setTabletToolsOpen(false, true);
                        });
                    }
                }
                @Override public void onToggleTorch() {
                    if (scene == ACTIVE && promotion == null && !transferBusy)
                        MiStepSystemActions.toggleTorch(ctx);
                }
                @Override public void onScreenshot() {
                    if (scene == ACTIVE && promotion == null && !transferBusy)
                        MiStepSystemActions.takeScreenshot(ctx);
                }
                @Override public void onCropMain() { openCrop(); }
                @Override public void onScreenRecord() {
                    if (scene == ACTIVE && promotion == null && !transferBusy)
                        MiStepSystemActions.toggleScreenRecord(ctx);
                }
                @Override public void onExit() {
                    log("top bar exit tapped");
                    toggleVisibility();
                }
                @Override public void onLaunch(QuickApp entry) { launchQuick(entry); }
                @Override public boolean canCustomizeApps() {
                    return scene == ACTIVE && screenOn && !keyguardLocked
                            && promotion == null && !transferBusy
                            && (!topFace || layout.tabletLandscape && tabletToolsOpen);
                }
                @Override public void onDragStart(MotionEvent event) { beginWindowDrag(event); }
                @Override public void onDragMove(MotionEvent event) { updateWindowDrag(event); }
                @Override public void onDragEnd(MotionEvent event) { finishWindowDrag(event); }
                @Override public void onOpenLandscape() { openTopFace(true); }
                @Override public void onTaskCellsCovered(boolean covered) { setTaskCellsCovered(covered); }
                @Override public boolean isAppRunning(QuickApp entry) { return quickAppRunning(entry); }
            });
            if (contentDrag != null) contentDrag.attachQuickRail(topBar.quickRailView());
            refreshQuickApps();
            topStripBacking = new View(ctx);
            topStripBacking.setBackgroundColor(0xFF1E2420);
            root.addView(topStripBacking, new FrameLayout.LayoutParams(-1, layout.topStrip));
            topLiveClip=new FrameLayout(ctx);
            topLiveClip.setClipChildren(true);
            topLiveClip.setClipToPadding(true);
            topLiveClip.setClipBounds(new Rect(0,0,screenW,layout.tabletLandscape?screenH:layout.topStrip));
            root.addView(topLiveClip,new FrameLayout.LayoutParams(-1,layout.tabletLandscape?-1:layout.topStrip));
            topLiveClip.addView(topBar, new FrameLayout.LayoutParams(-1, layout.topStrip));
            topBar.setStatusBarInset(DeviceProfile.statusBarHeightPx(ctx));
            main.post(this::applyWallpaperBackdrops);
            for (int i = 1; i < SLOT_TOP; i++) {
                View backing = new View(ctx);
                if (i < CELL_SLOT_COUNT) {
                    root.addView(backing, sideBackingParams(i));
                } else {
                    backing.setVisibility(View.GONE);
                    root.addView(backing, new FrameLayout.LayoutParams(0, 0));
                }
                sideBackingViews[i] = backing;
            }
            log("Mi Step top bar ready shortcuts=" + quickApps.size());
        } catch (Throwable t) {
            log("top bar add failed: " + t);
        }
        root.post(this::updateTopBarState);
        loadWallpaperBackdrop();
        beginWorkspaceEntry(null);
        // Keep corner activation disabled while active; HyperOS GestureStub owns back gestures.
        HotZoneGesture.raiseAll(ctx);
        // v0.9.9：心跳保证热区始终在位上（面板关闭路径异常时也能自动恢复，否则会卡在"撤下"）。
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (root == null || sInstance != MiStepHost.this) {
                    return;
                }
                if (scene != ACTIVE || !screenOn || keyguardLocked || root.getVisibility() != View.VISIBLE) {
                    main.postDelayed(this, 4000L);
                    return;
                }
                if (layout != null && !holdsLiveFlipZoom()
                        && android.os.SystemClock.uptimeMillis() >= zoomAnimUntil) {
                    writeZoom(true);
                }
                if (carrierSlotIndex >= 0) {
                    reassertCarrier();
                }
                if (!zoomed && !HotZoneGesture.isAttached()) {
                    log("hotzone heartbeat: re-raise");
                    HotZoneGesture.raiseAll(ctx);
                }
                // v1.1.3：转场可能覆盖 leash 的位置/矩阵（"只显示一部分"），心跳里周期性重发。
                for (Slot s : slots) {
                    if (holdsLiveFlipZoom()) continue;
                    if (s.carrier || s.index == leashPocSlot) {
                        continue;
                    }
                    ensureCellBackground(s);
                    if (!s.occupied || s.promoting) {
                        continue;
                    }
                    reapplyScale(s);
                    if (!s.taskVisible) scheduleSideVisibilityRepair(s);
                }
                main.postDelayed(this, 4000L);
            }
        }, 4000L);
    }

    private void createSubViews() {
        sideInputViewport = createSideInputViewport();
        root.addView(sideInputViewport, new FrameLayout.LayoutParams(-1, -1));
        updateSideInputViewportBounds();
        createNext(1);
    }

    private void updateSideInputViewportBounds() {
        if (sideInputViewport != null) sideInputViewport.setClipBounds(sideViewportBounds());
    }

    private FrameLayout createSideInputViewport() {
        FrameLayout viewport = new FrameLayout(ctx) {
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                // setClipBounds limits drawing, but child touch dispatch uses full view bounds.
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                        && !isInSideViewport(event.getX(), event.getY())) return false;
                return super.dispatchTouchEvent(event);
            }
        };
        viewport.setClipChildren(false);
        return viewport;
    }

    private void createTopTaskControls() {
        Slot upper=slots[SLOT_TOP];upper.hint=makeEmptyHint();
        upper.hint.setOnClickListener(v->captureMainIntoTop());
        topTaskPane=new MiStepTopTaskPane(ctx,upper.hint);
        topTaskPane.setAlpha(workspaceAlpha);
        FrameLayout taskParent=layout.tabletLandscape?root:topLiveClip;
        taskParent.addView(topTaskPane,new FrameLayout.LayoutParams(-1,layout.topStrip));
        topRoll=new MiStepTopRoll(ctx,this::topRollSettled,this::renderTopRollFrame);
        topLiveClip.addView(topRoll,new FrameLayout.LayoutParams(-1,layout.topStrip));
        updateTopTaskGeometry();
        // The upper TaskView was added after the controls; its empty surface hole would
        // otherwise blank them until the first roll settles and reorders the views.
        if(!topFace && topBar!=null)topBar.bringToFront();
    }

    private void configureTabletTools() {
        if (root==null || topBar==null) return;
        if (tabletTools!=null) {root.removeView(tabletTools);tabletTools=null;}
        if (!layout.tabletLandscape) {
            tabletToolsOpen=false;
            topBar.clearTabletHeader();
            topBar.setVisibility(topFace?View.INVISIBLE:View.VISIBLE);
            return;
        }
        topFace=true;
        tabletTools=topBar.createTabletHeader(layout.toolHeight,
                ()->setTabletToolsOpen(!tabletToolsOpen, false));
        topBar.setTabletToolsExpanded(tabletToolsOpen,false);
        tabletTools.setAlpha(workspaceAlpha);
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(-1,layout.toolHeight);
        p.topMargin=0;
        root.addView(tabletTools,p);
        updateTopTaskGeometry();
    }

    private void setTabletToolsOpen(boolean open, boolean clipboardDragging) {
        if (!layout.tabletLandscape || topBar==null || tabletTools==null) return;
        tabletToolsOpen=open;
        if (!open) {
            topBar.closeQuickAppPicker();
            if (!clipboardDragging) MiStepClipboard.get(ctx).close();
            MiStepScanner.closeImmediately();
        }
        topBar.setTabletToolsExpanded(open, !clipboardDragging);
        if (open) {topLiveClip.bringToFront();topBar.bringToFront();}
        tabletTools.bringToFront();
        root.requestLayout();
    }

    private void setTaskCellsCovered(boolean covered) {
        if (taskCellsCovered == covered) return;
        taskCellsCovered = covered;
        for (Slot slot : slots) if (slot.index > SLOT_MAIN && slot.index != SLOT_TOP) updateHint(slot);
        if (root != null) { root.requestLayout(); root.invalidate(); }
    }

    private void captureMainIntoTop() {
        if(!topReady() || !topFace || slots[SLOT_TOP].occupied || topTaskState.busy() || topTransition!=null)return;
        TopCandidate current=currentTopCandidate();
        if(current==null) {
            android.widget.Toast.makeText(ctx,"先在主屏打开应用，再点此格收进来",android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        if(!startTopCollectionTransition(current,()->claimTopTask(current,true)))claimTopTask(current,true);
    }

    private boolean startTopCollectionTransition(TopCandidate selected,Runnable transfer) {
        Slot upper=slots[SLOT_TOP];
        if(root==null || topTransition!=null || upper.view==null || upper.controller==null)return false;
        try {
            Object organizer=XposedHelpers.getObjectField(upper.controller,"mTaskOrganizer");
            Object lock=XposedHelpers.getObjectField(organizer,"mLock");
            Object source;
            synchronized(lock) {
                Object appeared=((android.util.SparseArray<?>)XposedHelpers.getObjectField(organizer,"mTasks")).get(selected.task.id);
                if(appeared==null)return false;
                source=XposedHelpers.callMethod(appeared,"getLeash");
                if(!topCollectionSourceCurrent(organizer,selected,source))return false;
            }
            boolean started=startTopTaskTransition(true,false,transfer,source,
                    ()->topCollectionSourceCurrent(organizer,selected,source),upper.view,null);
            if(started) {
                MiStepTopTaskTransition prepared=topTransition;
                prepared.setNativeRestore(()->setTopCollectionTranslucent(selected,false));
                if(!executeOnShell(()->{
                    try {
                        if(topTransition!=prepared || !topCollectionSourceCurrent(organizer,selected,source))
                            throw new IllegalStateException("collection source changed before background sync");
                        Object wct=topCollectionTransaction(selected,true);
                        if(wct==null)throw new IllegalStateException("collection source no longer fullscreen");
                        MiStepSyncPreparation.submit(upper.controller,wct,action->main.post(action),()->{
                            if(topTransition==prepared) {
                                if(!prepared.collectionReady())setTopCollectionTranslucent(selected,false);
                            } else if(topTransition==null)setTopCollectionTranslucent(selected,false);
                        },error->{log("upper background sync failed: "+error);prepared.close();});
                    } catch(Throwable error) {
                        log("upper background sync unavailable: "+error);main.post(prepared::close);
                    }
                }))prepared.close();
            }
            return started;
        } catch(Throwable error) {
            log("upper live collection unavailable: "+error);return false;
        }
    }

    private boolean setTopCollectionTranslucent(TopCandidate selected,boolean translucent) {
        try {
            Object wct=topCollectionTransaction(selected,translucent);
            return wct!=null && applyWct("upper-live-collect-opacity-"+translucent,wct);
        } catch(Throwable error) {
            log("upper live collection opacity: "+error);return false;
        }
    }

    private Object topCollectionTransaction(TopCandidate selected,boolean translucent) throws Exception {
        Object info=rootInfo(selected.task);
        if(!selected.task.matches(info) || !ordinaryRoot(info,1)
                || XposedHelpers.getIntField(info,"userId")!=selected.key.userId)return null;
        Object wct=Class.forName("android.window.WindowContainerTransaction")
                .getDeclaredConstructor().newInstance();
        if(translucent) {
            XposedHelpers.callMethod(wct,"reorder",homeForCollection(selected.task),true);
            XposedHelpers.callMethod(wct,"reorder",selected.task.token,true);
        }
        roleWct(wct, "setForceTranslucent", selected.task.token, translucent, null);
        return wct;
    }

    private boolean topCollectionSourceCurrent(Object organizer,TopCandidate selected,Object surface) {
        try {
            synchronized(XposedHelpers.getObjectField(organizer,"mLock")) {
                Object appeared=((android.util.SparseArray<?>)XposedHelpers.getObjectField(organizer,"mTasks")).get(selected.task.id);
                if(appeared==null || XposedHelpers.callMethod(appeared,"getLeash")!=surface)return false;
                Object info=XposedHelpers.callMethod(appeared,"getTaskInfo");
                return selected.task.matches(info) && XposedHelpers.getIntField(info,"userId")==selected.key.userId
                        && ordinaryRoot(info,1) && mainTaskVisible(info);
            }
        } catch(Throwable unavailable) {return false;}
    }

    private boolean startTopTaskTransition(boolean intoTop, Runnable transfer) {
        return startTopTaskTransition(intoTop,false,transfer);
    }

    private boolean startLiveMainRevealTransition(Runnable transfer) {
        return startTopTaskTransition(false,true,transfer);
    }

    private boolean startLiveMainRevealTransition(Runnable transfer, TopTaskReturnPolicy.RevealFrame initial) {
        return startTopTaskTransition(false,true,transfer,null,null,null,initial);
    }

    private boolean startTopTaskTransition(boolean intoTop, boolean liveMainReveal, Runnable transfer) {
        return startTopTaskTransition(intoTop,liveMainReveal,transfer,null,null,null,null);
    }

    private boolean startTopTaskTransition(boolean intoTop, boolean liveMainReveal, Runnable transfer,
            Object source,java.util.function.BooleanSupplier sourceCurrent,View destination,
            TopTaskReturnPolicy.RevealFrame initial) {
        if(root==null || topTransition!=null)return false;
        if(intoTop ? source==null || sourceCurrent==null || destination==null : !liveMainReveal)return false;
        final long epoch=sceneEpoch;
        final FrameLayout drawingRoot=root;
        try {
            topTransition=new MiStepTopTaskTransition(drawingRoot,screenW,screenH,
                    ()->root==drawingRoot && sceneEpoch==epoch && scene==ACTIVE
                            && screenOn && !keyguardLocked && !suspendRequested,
                    transfer,closed->{
                        if(topTransition==closed)topTransition=null;
                        finishPendingSuspend();
                    },MiStepHost::log,initial);
            if(intoTop)topTransition.collect(source,sourceCurrent,destination);
            topTransition.start();
            return true;
        } catch(Throwable error) {
            cancelTopTaskTransition();
            log("upper transition unavailable; keep native handoff: "+error);
            return false;
        }
    }

    private void revealTopTaskTransition() {
        if(topTransition!=null)topTransition.reveal();
    }

    private void cancelTopTaskTransition() {
        if(topTransition!=null)topTransition.close();
    }

    private void updateTopTaskGeometry() {
        if(layout==null || topTaskPane==null || topRoll==null)return;
        Slot upper=slots[SLOT_TOP];
        FrameLayout taskParent=layout.tabletLandscape?root:topLiveClip;
        reparentTopView(upper.view,taskParent);
        reparentTopView(topTaskPane,taskParent);
        upper.rect=slotBounds(upper);applyRect(upper);
        refreshTopHintBackdrop(upper);
        if(layout.tabletLandscape) {
            topFace=true;
            topLiveClip.setLayoutParams(new FrameLayout.LayoutParams(-1,layout.topStrip));
            topLiveClip.setClipBounds(new Rect(0,0,screenW,layout.topStrip));
            FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(
                    upper.rect[2]-upper.rect[0],upper.rect[3]-upper.rect[1]);
            p.leftMargin=upper.rect[0];p.topMargin=upper.rect[1];
            topTaskPane.setLayoutParams(p);topTaskPane.setVisibility(View.VISIBLE);
            topTaskPane.setTranslationX(0);topTaskPane.setTranslationY(0);
            topTaskPane.setScaleX(1);topTaskPane.setScaleY(1);
            topRoll.setVisibility(View.GONE);
            upper.view.setScaleX(1);upper.view.setScaleY(1);
            upper.view.setClipBounds(new Rect(0,0,p.width,p.height));
            if(topTransition!=null)topTransition.applyCollectionFrame(upper.view);
            updateCellSurfaceVisibility(upper);
            return;
        }
        topRoll.setVisibility(View.VISIBLE);
        topLiveClip.setLayoutParams(new FrameLayout.LayoutParams(-1,layout.topStrip));
        topLiveClip.setClipBounds(new Rect(0,0,screenW,layout.topStrip));
        topTaskPane.setLayoutParams(new FrameLayout.LayoutParams(-1,layout.topStrip));
        topTaskPane.setTranslationX(0);topTaskPane.setTranslationY(0);
        topRoll.setLayoutParams(new FrameLayout.LayoutParams(-1,layout.topStrip));
        topRoll.renderFrame();
    }

    private void reparentTopView(View view,FrameLayout parent) {
        if(view==null || view.getParent()==parent)return;
        if(view.getParent() instanceof android.view.ViewGroup)
            ((android.view.ViewGroup)view.getParent()).removeView(view);
        parent.addView(view,view.getLayoutParams());
    }

    private boolean topReady() {
        return root!=null && scene==ACTIVE && screenOn && !keyguardLocked && !transferBusy
                && promotion==null && cellMotion==null && !workspaceEntering && topRoll!=null;
    }

    /** Match the current TOP binding, not a package, focused task or ordinary native window. */
    static boolean ownsTopNativeCaption(Object info) {
        MiStepHost h=sInstance;
        if(h==null || h.root==null || h.scene!=ACTIVE || info==null)return false;
        Slot upper=h.slots[SLOT_TOP];
        if(upper==null || !upper.occupied || upper.taskId<0 || upper.taskToken==null)return false;
        try {
            return XposedHelpers.getIntField(info,"displayId")==0
                    && Integer.valueOf(6).equals(XposedHelpers.callMethod(info,"getWindowingMode"))
                    && XposedHelpers.getIntField(info,"taskId")==upper.taskId
                    && upper.taskToken.equals(XposedHelpers.getObjectField(info,"token"));
        } catch(Throwable ignored) {return false;}
    }

    private void resetTopForSuspend() {
        tabletCoveredMain=null;tabletReturnedTop=null;
        cancelTopTaskTransition();
        topFaceGeneration++;
        topTaskState.sceneChanged();
        topSelectionPending=false;
        topFace=false;
        if(topRoll!=null)topRoll.reset(false);
        if(topTaskPane!=null)topTaskPane.setVisibility(View.INVISIBLE);
        tabletToolsOpen=false;
        if(topBar!=null) {
            if(layout.tabletLandscape) topBar.setTabletToolsExpanded(false,false);
            else {topBar.setVisibility(View.VISIBLE);topBar.bringToFront();}
        }
    }

    private void prepareLiveTopRoll() {
        ++topFaceGeneration;
        topTaskPane.occupied(slots[SLOT_TOP].occupied && !slots[SLOT_TOP].parked);
        // Paint the other live face after SurfaceView clears its transparent hole.
        // The projected faces meet at an edge, so this does not cover the live task.
        topBar.bringToFront();
    }

    /** SurfaceView's frame transaction carries this transform to the original task surface. */
    private void renderTopRollFrame(TopRollMotion.Frame frame) {
        if(root==null || topBar==null || topTaskPane==null)return;
        if(layout.tabletLandscape) {updateTopTaskGeometry();return;}
        topBar.setPivotY(0f);
        topBar.setScaleY(Math.max(.0001f,frame.frontScale));
        topBar.setTranslationY(frame.frontTop);
        topTaskPane.setPivotY(0f);
        topTaskPane.setScaleY(Math.max(.0001f,frame.taskScale));
        topTaskPane.setTranslationY(frame.taskTop);
        Slot upper=slots[SLOT_TOP];
        if(upper.view!=null) {
            upper.view.setPivotY(0f);
            upper.view.setScaleY(Math.max(.0001f,frame.taskScale));
            upper.view.setTranslationY(frame.taskTop);
            float scale=Math.max(.0001f,frame.taskScale);
            int height=layout.topStrip;
            int clipTop=Math.max(0,Math.min(height,(int)Math.floor(-frame.taskTop/scale)));
            int clipBottom=Math.max(clipTop,Math.min(height,
                    (int)Math.ceil((height-frame.taskTop)/scale)));
            upper.view.setClipBounds(new Rect(0,clipTop,screenW,clipBottom));
            if(topTransition!=null)topTransition.applyCollectionFrame(upper.view);
        }
        if(scene!=ACTIVE || !screenOn || keyguardLocked)return;
        boolean rolling=topRoll!=null && topRoll.rolling();
        topBar.setVisibility(rolling || !topRoll.showingTask()?View.VISIBLE:View.INVISIBLE);
        topTaskPane.setVisibility(rolling || topRoll.showingTask()?View.VISIBLE:View.INVISIBLE);
        updateCellSurfaceVisibility(upper);
    }

    static int topGestureHeight() {
        int[] bounds=topGestureBounds();
        return bounds==null?0:bounds[3]-bounds[1];
    }

    static int[] topGestureBounds() {
        MiStepHost h=sInstance;
        if(h==null || !hostSceneActive() || h.suspendRequested || h.topTransition!=null)return null;
        boolean ready=h.topReady() || (h.sideDismiss!=null && h.sideDismissSlot==h.slots[SLOT_TOP]
                && h.sideDismiss.isTracking());
        if(!ready)return null;
        if(h.layout.tabletLandscape) return h.slots[SLOT_TOP].rect;
        return new int[]{0,0,h.screenW,h.layout.topStrip};
    }

    static int topGestureDirection() {
        MiStepHost h=sInstance;
        return h!=null && h.layout.tabletLandscape ? (h.layout.mainOnRight?-1:1) : 0;
    }

    static void requestTopBack(Object token) {
        MiStepHost h=sInstance;
        if(h==null || !h.layout.tabletLandscape || token==null
                || !token.equals(topDismissToken()))return;
        try { MiStepTopBack.request(h.ctx,token); log("tablet inner-edge back requested"); }
        catch(Throwable error) {log("tablet inner-edge back unavailable: "+error);}
    }

    private static int topDismissWidth(MiStepHost h) {
        int[] bounds=h.slots[SLOT_TOP].rect;
        return h.layout.tabletLandscape && bounds!=null ? bounds[2]-bounds[0] : h.screenW;
    }

    static boolean topDismissDirectionAllowed(float dx) {
        return Float.isFinite(dx) && dx!=0;
    }

    /* A visible real task lease remains authoritative throughout the gesture. */
    static Object topDismissToken() {
        MiStepHost h=sInstance;
        if(h==null || !h.topReady() || h.suspendRequested || h.topTransition!=null
                || !h.topFace || (!h.layout.tabletLandscape && h.topRoll.rolling()) || h.sideDismiss!=null)return null;
        Slot upper=h.slots[SLOT_TOP];
        TopTaskState.Key owner=h.topTaskState.owner();
        if(!upper.occupied || upper.parked || upper.frozen || upper.promoting || upper.launching
                || upper.closing || upper.view==null || upper.taskToken==null || owner==null
                || owner.taskId!=upper.taskId || !owner.token.equals(upper.taskToken)
                || !h.controllerOwns(upper,upper.taskId,upper.taskToken))return null;
        for(Slot slot:h.slots)if(slot.launching || slot.promoting || slot.closing)return null;
        return upper.taskToken;
    }

    static boolean beginTopDismiss(float dx,Object token) {
        MiStepHost h=sInstance;
        if(token==null || !token.equals(topDismissToken()) || !topDismissDirectionAllowed(dx))return false;
        final Slot upper=h.slots[SLOT_TOP];
        final long binding=upper.taskEpoch,epoch=h.sceneEpoch;
        final int taskId=upper.taskId;
        final View hostRoot=h.root;
        final TopTaskState.Key key=h.topTaskState.owner();
        final boolean intoMain=h.layout.tabletLandscape && dx*topGestureDirection()<0;
        h.topDismissDx=dx;h.topDismissDirection=Math.signum(dx);
        h.transferBusy=true;upper.promoting=true;
        try {
            final MiStepSideDismiss[] run=new MiStepSideDismiss[1];
            Runnable release=()->{
                run[0].close();
                if(h.sideDismiss==run[0]) {h.sideDismiss=null;h.sideDismissSlot=null;}
                if(h.root==hostRoot && h.sceneEpoch==epoch) {
                    h.updateHint(upper);h.updateTouchRegion(upper);hostRoot.invalidate();
                }
                h.finishPendingSuspend();
            };
            run[0]=new MiStepSideDismiss(hostRoot,upper.view,
                    h.topDismissDirection*(topDismissWidth(h)+HyperOsStyle.dp(h.ctx,8f)),
                    ()->h.root==hostRoot && h.sceneEpoch==epoch && h.scene==ACTIVE && h.screenOn
                            && !h.keyguardLocked && !h.suspendRequested && h.isActive(upper)
                            && upper.taskEpoch==binding && upper.taskId==taskId && token.equals(upper.taskToken),
                    reachedEdge->{
                        if(!reachedEdge) {
                            if(upper.taskEpoch==binding && upper.taskId==taskId)upper.promoting=upper.frozen;
                            h.transferBusy=false;release.run();return;
                        }
                        final TopCandidate covered=intoMain?h.currentTopCandidate():null;
                        Runnable handback=()->h.returnToSystem(upper,intoMain,
                                intoMain && h.topTransition!=null,()->{
                            h.topTaskState.release(key,true);
                            if(upper.taskEpoch==binding && upper.taskId==taskId)h.clearSlot(upper);
                            h.topOriginalSlot=null;h.topFromMain=false;
                            if(intoMain) {
                                h.tabletReturnedTop=key;
                                h.tabletCoveredMain=covered!=null && !covered.key.equals(key)?covered:null;
                            } else h.preferMainAfterTopChange();
                            log("upper horizontal swipe handed back task="+taskId+" front="+intoMain);
                            if(intoMain)h.revealTopTaskTransition();
                            release.run();
                        },error->{
                            h.cancelTopTaskTransition();
                            log("upper horizontal handback stopped; binding retained: "+error);release.run();
                        });
                        if(!intoMain) {handback.run();return;}
                        int[] bounds=upper.rect;
                        TopTaskReturnPolicy.RevealFrame initial=TopTaskReturnPolicy.tabletPushFrame(
                                upper.view.getX(),upper.view.getY(),bounds[2]-bounds[0],bounds[3]-bounds[1],
                                h.layout.mainOffsetX,h.layout.mainOffsetY,h.layout.mainScale,h.screenW,h.screenH);
                        if(!h.startLiveMainRevealTransition(handback,initial))handback.run();
                    },MiStepHost::log);
            h.sideDismiss=run[0];h.sideDismissSlot=upper;
            MiStepClipboard.get(h.ctx).close();MiStepScanner.closeImmediately();
            run[0].follow(dx);
            return true;
        } catch(Throwable error) {
            if(h.sideDismiss!=null && h.sideDismissSlot==upper) {
                h.sideDismiss.close();h.sideDismiss=null;h.sideDismissSlot=null;
            }
            h.transferBusy=false;upper.promoting=upper.frozen;
            log("upper horizontal preparation stopped: "+error);h.finishPendingSuspend();return false;
        }
    }

    static void moveTopDismiss(float dx) {
        MiStepHost h=sInstance;
        if(h!=null && h.sideDismiss!=null && h.sideDismissSlot==h.slots[SLOT_TOP]) {
            h.topDismissDx=dx;h.sideDismiss.follow(dx);
        }
    }

    static void endTopDismiss(boolean cancelled) {
        MiStepHost h=sInstance;
        if(h==null || h.sideDismiss==null || h.sideDismissSlot!=h.slots[SLOT_TOP])return;
        boolean commit=!cancelled && Math.signum(h.topDismissDx)==h.topDismissDirection
                && Math.abs(h.topDismissDx)>=Math.max(topDismissWidth(h)*.22f,HyperOsStyle.dp(h.ctx,72f));
        h.sideDismiss.settle(commit);
    }

    static boolean beginTopGesture() {
        MiStepHost h=sInstance;
        if(h==null || h.layout.tabletLandscape || topGestureHeight()==0)return false;
        if(!h.topRoll.rolling())h.prepareLiveTopRoll();
        h.topSelectionPending=!h.topFace;
        MiStepClipboard.get(h.ctx).close(); MiStepScanner.closeImmediately();
        h.topRoll.beginGesture();
        return true;
    }

    static void moveTopGesture(float displacement, long time) {
        MiStepHost h=sInstance;
        if(h!=null && h.topRoll!=null)h.topRoll.moveGesture(displacement,time);
    }

    static void endTopGesture(boolean cancelled) {
        MiStepHost h=sInstance;
        if(h!=null && h.topRoll!=null)h.topRoll.finishGesture(cancelled);
    }

    private void openTopFace(boolean manual) {
        if(!topReady() || topRoll.rolling() || topTransition!=null)return;
        if(topFace) {if(!slots[SLOT_TOP].occupied)showTopCandidates(); return;}
        MiStepClipboard.get(ctx).close(); MiStepScanner.closeImmediately();
        topSelectionPending=manual; prepareLiveTopRoll(); topRoll.show(true);
    }

    private void topRollSettled(boolean taskFace) {
        if(root==null || scene!=ACTIVE || !screenOn || keyguardLocked)return;
        if(layout.tabletLandscape) {
            topFace=true;topSelectionPending=false;
            // The drawer owns its visibility until its current animation settles.
            updateTopTaskGeometry();updateHint(slots[SLOT_TOP]);root.requestLayout();return;
        }
        topFace=taskFace; topFaceGeneration++;
        topBar.setVisibility(taskFace?View.INVISIBLE:View.VISIBLE);
        // The empty SurfaceView can still clear its old hole while Shell finishes returning.
        // Paint the restored controls after it, including the now full-width adaptive hole.
        if(!taskFace)topBar.bringToFront();
        topTaskPane.setVisibility(taskFace?View.VISIBLE:View.INVISIBLE);
        if(!taskFace) {

            Slot upper=slots[SLOT_TOP];
            if(upper.occupied) {
                Boolean mainOccupied=mainTaskOccupiedBeside(upper.taskId);
                boolean occupiedOrUnknown=mainOccupied==null || mainOccupied;
                if(TopTaskReturnPolicy.keepUpperTask(occupiedOrUnknown)) {
                    log("upper task retained in landscape TaskView while main is occupied or unknown task="
                            +upper.taskId);
                } else if(TopTaskReturnPolicy.liveCenterReveal(false,topFromMain,topOriginalSlot==null)) {
                    if(!startLiveMainRevealTransition(
                            ()->releaseTopTask(false,true,null,true)))
                        releaseTopTask(false,true,null);
                } else releaseTopTask(false,true,null);
            }
        } else if(!slots[SLOT_TOP].occupied) {
            showTopCandidates();
        }
        topSelectionPending=false;
        updateHint(slots[SLOT_TOP]); root.requestLayout();
    }

    private TopCandidate candidate(Object info, Slot source) {
        LiveTask task=new LiveTask(info);
        TopTaskState.Key key=new TopTaskState.Key(task.id,XposedHelpers.getIntField(info,"userId"),task.token);
        Boolean directed=topDirections.get(key);
        boolean landscape=directed!=null?directed:configurationOrientationOf(info)==2
                || FullscreenRotationPolicy.requestsLandscape(requestedOrientationOf(info));
        return new TopCandidate(task,key,source,landscape);
    }

    private TopCandidate currentTopCandidate() {
        try {
            LiveTask task=findMainTask();
            Object info=task==null?null:rootInfo(task);
            return ordinaryRoot(info,1) && mainTaskVisible(info)?candidate(info,null):null;
        } catch(Throwable unavailable) {log("upper current candidate unavailable: "+unavailable);return null;}
    }

    private void showTopCandidates() {
        if(topTaskPane==null || !topFace || !topReady())return;
        topTaskPane.occupied(slots[SLOT_TOP].occupied && !slots[SLOT_TOP].parked);
        root.requestLayout();
    }

    private Boolean mainTaskOccupiedBeside(int upperTaskId) {
        try {
            LiveTask mainTask=findMainTask();
            return mainTask!=null && mainTask.id!=upperTaskId;
        } catch(Throwable unavailable) {
            log("upper return cannot confirm main task: "+unavailable);
            return null;
        }
    }

    private void replaceTopTask(TopCandidate candidate) {
        if(!topReady())return;
        if(candidate.key.equals(topTaskState.owner())) {topTaskPane.occupied(true);root.requestLayout();return;}
        if(slots[SLOT_TOP].occupied)releaseTopTask(false,true,()->claimTopTask(candidate,true));
        else claimTopTask(candidate,true);
    }

    private void claimTopTask(TopCandidate selected, boolean manual) {
        if(!manual || !topReady() || !topFace || slots[SLOT_TOP].occupied) {cancelTopTaskTransition();return;}
        try {
            Object fresh=rootInfo(selected.task);
            if(fresh==null || XposedHelpers.getIntField(fresh,"userId")!=selected.key.userId) {cancelTopTaskTransition();return;}
            if(selected.source==null && (!ordinaryRoot(fresh,1) || !mainTaskVisible(fresh))) {cancelTopTaskTransition();return;}
            if(selected.source!=null && (!ordinaryRoot(fresh,6) || !controllerOwns(selected.source,selected.task.id,selected.task.token))) {cancelTopTaskTransition();return;}
            TopCandidate checked=candidate(fresh,selected.source);
            TopTaskState.Ticket ticket=topTaskState.request(checked.key,sceneEpoch,true,checked.landscape,manual,selected.source==null);
            if(ticket==null) {cancelTopTaskTransition();return;}
            topTaskPane.message("正在接入原任务…");
            if(selected.source==null)adoptTopTask(checked,ticket,true);
            else returnToSystem(selected.source,false,()->{
                if(!topTaskState.current(ticket,sceneEpoch)) {topTaskState.cancel(ticket);finishPendingSuspend();return;}
                clearSlot(selected.source);
                adoptTopTask(checked,ticket,false);
            },error->{topTaskState.cancel(ticket);topTaskPane.message("原窗口保持："+error);finishPendingSuspend();});
        } catch(Throwable error) {cancelTopTaskTransition();log("upper admission stopped: "+error);topTaskPane.message("接入未完成，原任务保持");}
    }

    private void adoptTopTask(TopCandidate selected, TopTaskState.Ticket ticket, boolean fromMain) {
        if(!topTaskState.current(ticket,sceneEpoch)) {cancelTopTaskTransition();return;}
        prepareTopViewport(selected.key,()->adoptTopTaskPrepared(selected,ticket,fromMain),
                error->topAdoptionFailed(selected,ticket,error));
    }

    private void prepareTopViewport(TopTaskState.Key key,Runnable ready,Consumer<String> failure) {
        final java.util.concurrent.atomic.AtomicBoolean completed=new java.util.concurrent.atomic.AtomicBoolean();
        final Runnable timeout=()->{
            if(completed.compareAndSet(false,true))failure.accept("窗口信息准备超时");
        };
        try {
            android.os.Bundle row=new android.os.Bundle();
            row.putBinder("owner",desktopSceneOwner);
            row.putBinder("task",(android.os.IBinder)XposedHelpers.callMethod(key.token,"asBinder"));
            row.putInt("taskId",key.taskId);row.putInt("userId",key.userId);
            row.putParcelable("bounds",logicalBounds(slots[SLOT_TOP]));
            main.postDelayed(timeout,1500L);
            ctx.sendOrderedBroadcast(new Intent(MiStepDesktopLaunchBridge.PREPARE_TOP).setPackage("android")
                    .putExtra("state",row),android.Manifest.permission.WRITE_SECURE_SETTINGS,
                    new BroadcastReceiver() {
                        @Override public void onReceive(Context c,Intent intent) {
                            if(!completed.compareAndSet(false,true))return;
                            main.removeCallbacks(timeout);
                            if(getResultCode()==-1)ready.run();else failure.accept("窗口信息准备被拒绝");
                        }
                    },main,0,null,null);
        } catch(Throwable error) {
            main.removeCallbacks(timeout);
            if(completed.compareAndSet(false,true))failure.accept("窗口信息准备失败："+error);
        }
    }

    private void adoptTopTaskPrepared(TopCandidate selected, TopTaskState.Ticket ticket, boolean fromMain) {
        if(!topTaskState.current(ticket,sceneEpoch)) {cancelTopTaskTransition();return;}
        adoptExisting(slots[SLOT_TOP],selected.task,fromMain,()->{
            if(!topTaskState.commit(ticket,sceneEpoch)) {releaseTopTask(false,false,null);return;}
            topOriginalSlot=selected.source;topFromMain=fromMain;
            topTaskPane.occupied(true);
            updateTopTaskGeometry();applyFullscreenBounds(slots[SLOT_TOP]);applySlotScale(slots[SLOT_TOP]);
            publishDesktopSideTasks();
            root.requestLayout();
            log("upper task admitted task="+selected.key.taskId+" user="+selected.key.userId+" original="+(selected.source==null?"main":selected.source.index));
            restoreTabletCoveredMain(selected.key);
            revealTopTaskTransition();
            preferMainAfterTopChange();
            finishPendingSuspend();
        },error->topAdoptionFailed(selected,ticket,error));
    }

    private void topAdoptionFailed(TopCandidate selected,TopTaskState.Ticket ticket,String error) {
            cancelTopTaskTransition();
            topTaskState.cancel(ticket);topTaskPane.message("横屏接入失败，正在归还原任务");
            log("upper adoption failed: "+error);
            Slot origin=selected.source;
            if(origin!=null && !origin.occupied && topReady() && !suspendRequested)
                adoptExisting(origin,selected.task,()->{finishPendingSuspend();},failure->{log("upper original slot restore: "+failure);finishPendingSuspend();});
            else finishPendingSuspend();
    }

    private void restoreTabletCoveredMain(TopTaskState.Key collected) {
        final TopCandidate covered=tabletCoveredMain;
        boolean returning=collected.equals(tabletReturnedTop);
        tabletCoveredMain=null;tabletReturnedTop=null;
        if(!layout.tabletLandscape || !returning || covered==null)return;
        final long epoch=sceneEpoch;
        executeOnShell(()->{
            if(scene!=ACTIVE || sceneEpoch!=epoch || suspendRequested
                    || !collected.equals(topTaskState.owner()))return;
            try {
                Object fresh=rootInfo(covered.task);
                if(!covered.task.matches(fresh) || !ordinaryRoot(fresh,1)
                        || XposedHelpers.getIntField(fresh,"userId")!=covered.key.userId
                        || isSideToken(covered.task.token))return;
                Object wct=Class.forName("android.window.WindowContainerTransaction")
                        .getDeclaredConstructor().newInstance();
                XposedHelpers.callMethod(wct,"setHidden",covered.task.token,false);
                XposedHelpers.callMethod(wct,"reorder",covered.task.token,true);
                if(applyWct("tablet-top-covered-main",wct))
                    log("tablet covered main restored task="+covered.key.taskId);
            } catch(Throwable unavailable) {log("tablet covered main no longer available: "+unavailable);}
        });
    }

    private void releaseTopTask(boolean front, boolean dismissed, Runnable after) {
        releaseTopTask(front,dismissed,after,false);
    }

    private void releaseTopTask(boolean front, boolean dismissed, Runnable after,
            boolean liveMainReveal) {
        if (front && topTransition != null) return;
        final Slot upper=slots[SLOT_TOP];
        final long binding=upper.taskEpoch;
        final int taskId=upper.taskId;
        final Object token=upper.taskToken;
        java.util.function.BooleanSupplier stillBound = () -> upper.taskEpoch == binding
                && upper.taskId == taskId && java.util.Objects.equals(upper.taskToken, token);
        // Explicit returns roll the real TOP and control faces before changing the task's mode.
        if(front && topReady() && slots[SLOT_TOP].occupied
                && !slots[SLOT_TOP].promoting && !suspendRequested
                && startLiveMainRevealTransition(()->{
                    if (!stillBound.getAsBoolean()) {
                        cancelTopTaskTransition();
                        return;
                    }
                    final MiStepTopTaskTransition bridge = topTransition;
                    Runnable handBack = () -> {
                        if (topTransition != bridge) {
                            if (topTransition == null && topReady() && topFace)
                                topRoll.reset(true);
                            return;
                        }
                        if (!stillBound.getAsBoolean()) {
                            cancelTopTaskTransition();
                            if (topReady() && topFace) topRoll.reset(true);
                            return;
                        }
                        releaseTopTaskNow(front, dismissed, after, true);
                    };
                    if (topFace && !layout.tabletLandscape) {
                        prepareLiveTopRoll();
                        topRoll.show(false, handBack);
                    } else handBack.run();
                }))return;
        releaseTopTaskNow(front,dismissed,after,liveMainReveal);
    }

    private void releaseTopTaskNow(boolean front, boolean dismissed, Runnable after) {
        releaseTopTaskNow(front,dismissed,after,false);
    }

    private void releaseTopTaskNow(boolean front, boolean dismissed, Runnable after,
            boolean liveMainReveal) {
        Slot upper=slots[SLOT_TOP];
        if(!upper.occupied) {cancelTopTaskTransition();if(after!=null)after.run();return;}
        if(scene!=ACTIVE || promotion!=null || transferBusy || upper.promoting) {cancelTopTaskTransition();return;}
        final LiveTask task=new LiveTask(upper);
        final TopTaskState.Key key=topTaskState.owner();
        final Slot origin=topOriginalSlot;
        boolean mainOccupied=false;
        if(front && topFace && topRoll!=null) {
            try {
                LiveTask mainTask=findMainTask();
                mainOccupied=mainTask!=null && mainTask.id!=task.id;
            } catch(Throwable unavailable) { log("upper return main task unavailable: "+unavailable); }
        }
        final boolean animateBackToMain=TopRollMotion.shouldAnimateBackToMain(mainOccupied);
        boolean returnFront=front;
        try { if(topFromMain && origin==null && findMainTask()==null)returnFront=true; } catch(Throwable ignored){}
        final boolean bringingFront=returnFront;
        returnToSystem(upper,bringingFront,liveMainReveal,()->{
            topTaskState.release(key,dismissed);clearSlot(upper);topOriginalSlot=null;
            Runnable finish=()->{
                if(front && topFace && topRoll!=null) {
                    if(topTransition!=null) {topRoll.reset(false);topRollSettled(false);}
                    else if(animateBackToMain) {prepareLiveTopRoll();topRoll.show(false);}
                    else {topRoll.reset(false);topRollSettled(false);}
                }
                revealTopTaskTransition();
                if(after!=null)after.run();finishPendingSuspend();
            };
            if(!front && origin!=null && isActive(origin) && !origin.occupied && scene==ACTIVE)
                adoptExisting(origin,task,finish,error->{log("upper return original unavailable: "+error);finish.run();});
            else finish.run();
            log("upper task returned alive="+task.id+" front="+bringingFront+" dismissed="+dismissed);
        },error->{
            cancelTopTaskTransition();
            if (front && liveMainReveal && topFace && topRoll != null && !layout.tabletLandscape)
                topRoll.reset(true);
            topTaskPane.message("收回未确认，保留原任务："+error);
            if(!topFace) {topFace=true;topBar.setVisibility(View.INVISIBLE);topTaskPane.setVisibility(View.VISIBLE);}
            updateHint(upper);root.requestLayout();log("upper return stopped: "+error);finishPendingSuspend();
        });
    }

    static void onTopTaskState(Intent intent) {
        MiStepHost host=sInstance;
        if(host==null)return;
        final int taskId=intent.getIntExtra("task",-1), userId=intent.getIntExtra("user",-1);
        final Object token=intent.getParcelableExtra("token");
        final boolean landscape=intent.getBooleanExtra("landscape",false);
        if(taskId<0 || userId<0 || token==null)return;
        host.main.post(()->host.topTaskDirection(new TopTaskState.Key(taskId,userId,token),landscape));
    }

    private void topTaskDirection(TopTaskState.Key key, boolean landscape) {
        if(root==null || !supportsTaskUser(key.userId))return;
        topDirections.put(key,landscape);
        if(topDirections.size()>64)topDirections.keySet().removeIf(item->!item.equals(topTaskState.owner()) && !item.equals(key));
        topTaskState.observe(key,landscape);
        // Observe only. A direction change never opens the upper face or claims a task.
    }

    /** Default focus at admission only; later explicit top touches use native focus. */
    private void preferMainAfterTopChange() {
        final long epoch=sceneEpoch;
        executeOnShell(()->{
            if(epoch!=sceneEpoch || scene!=ACTIVE || suspendRequested || !screenOn || keyguardLocked)return;
            try {
                for(Object info:rootInfos())if(XposedHelpers.getBooleanField(info,"isFocused")
                        && windowModeOf(info)!=1 && !isSideToken(XposedHelpers.getObjectField(info,"token")))return;
                LiveTask target=findMainTask();
                if(target==null)target=existingHomeTask();
                Object info=rootInfo(target);
                if(info==null || windowModeOf(info)!=1 || !XposedHelpers.getBooleanField(info,"isVisible"))return;
                Object service=XposedHelpers.callStaticMethod(Class.forName("android.app.ActivityTaskManager"),"getService");
                XposedHelpers.callMethod(service,"setFocusedTask",target.id);
                log("upper default main focus task="+target.id);
            } catch(Throwable error) {log("upper main focus unavailable: "+error);}
        });
    }

    private void createNext(final int index) {
        if (index >= SLOT_COUNT) {
            configureTabletTools();
            log("TaskViews ready cells="+layout.cellCount+" interactive=1; system main has no TaskView");
            requestCompaction();
            return;
        }
        Slot owner = slots[index];
        ShellCompat.createTaskView(factory, ctx, executor, taskView ->
                main.post(() -> onTaskViewCreated(owner, taskView, true)));
    }

    private boolean onTaskViewCreated(Slot slot, Object taskViewObj, boolean next) {
        final int index = slot.index;
        boolean attached = false;
        try {
            View view = (View) taskViewObj;
            slot.view = view;
            slot.controller = ShellCompat.taskViewController(view);
            slot.rect = slotBounds(slot);

            Object listener = makeListener(index);
            XposedHelpers.callMethod(view, "setListener", executor, listener);

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    slot.rect[2] - slot.rect[0], slot.rect[3] - slot.rect[1]);
            if (!boundsHooksReady) throw new IllegalStateException("logical bounds hooks unavailable");
            // ViewGroup clipping does not constrain separately composed task surfaces.
            XposedHelpers.callMethod(view,"setEnableSurfaceClipping",true);
            if (index != SLOT_TOP && view instanceof android.view.SurfaceView) {
                // TaskView renders task leashes as children, not in its opaque buffer.
                // Do not expose SurfaceView's opaque resize colour between real frames.
                ((android.view.SurfaceView) view).getHolder().setFormat(PixelFormat.TRANSLUCENT);
            }
            if (slot.sideRow >= 0 && index >= CELL_SLOT_COUNT) view.setVisibility(View.INVISIBLE);
            if(index==SLOT_TOP) {
                // Compose the original TOP surface above the host instead of punching a hole
                // through the other live face. Set before attach; keep the native task parent.
                XposedHelpers.callMethod(view,"setZOrderOnTop",true);
                (layout.tabletLandscape?root:topLiveClip).addView(view,lp);
            } else (sideInputViewport == null ? root : sideInputViewport).addView(view, lp);
            applyRect(slot);
            ensureCellBackground(slot);

            if(index==SLOT_TOP) {
                createTopTaskControls();
                updateHint(slot); updateTouchRegion(slot);
                log("upper landscape TaskView ready");
                createNext(index+1);
                return true;
            }
            slot.hint = makeEmptyHint();
            slot.hint.setOnClickListener(v -> { if (!taskCellsCovered) onSlotTapped(slot.index); });
            (sideInputViewport == null ? root : sideInputViewport).addView(slot.hint, hintParams(slot));
            // 修：hint 在 applyRect 之后才创建，之前一直停在 (0,0)（屏幕上左上角那个多余的加号）。
            applyRect(slot);
            updateHint(slot);

            if (workspaceAlpha < 1f) setWorkspaceAlpha(workspaceAlpha);

            view.setOnClickListener(v -> { if (!taskCellsCovered) onSlotTapped(slotIndexOfView(v)); });
            view.setOnTouchListener((v, e) -> canRender(slot) && scene == ACTIVE && onSlotTouch(slot.index, e));
            updateTouchRegion(slot);
            log("slot " + index + " attached rect=" + java.util.Arrays.toString(slot.rect));
            attached = true;
        } catch (Throwable t) {
            log("onTaskViewCreated slot=" + index + " FAILED: " + t);
            XposedBridge.log(t);
        }
        if (next) createNext(index + 1);
        return attached;
    }

    private TextView makeEmptyHint() {
        TextView tv = new TextView(ctx) {
            private final android.graphics.Paint plus = new android.graphics.Paint(
                    android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(android.graphics.Canvas canvas) {
                super.onDraw(canvas);
                if (length() != 0) return;
                drawEmptyCellPlus(canvas, getWidth(), getHeight(), getCurrentTextColor(), plus);
            }
        };
        tv.setText("");
        tv.setBackground(null);
        tv.setTextColor(HyperOsStyle.textSecondary(ctx));
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 38f);
        tv.setTypeface(android.graphics.Typeface.create(
                "sans-serif-light", android.graphics.Typeface.NORMAL));
        tv.setGravity(Gravity.CENTER);
        tv.setContentDescription("空白窗口，点按添加应用");
        return tv;
    }

    private void drawEmptyCellPlus(android.graphics.Canvas canvas, int width, int height,
            int color, android.graphics.Paint plus) {
        plus.setColor(color);
        plus.setStrokeWidth(HyperOsStyle.dp(ctx, 1.25f));
        plus.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        float x = width * .5f, y = height * .5f;
        float radius = HyperOsStyle.dp(ctx, 10f);
        canvas.drawLine(x - radius, y, x + radius, y, plus);
        canvas.drawLine(x, y - radius, x, y + radius, plus);
    }

    private FrameLayout.LayoutParams hintParams(Slot slot) {
        return new FrameLayout.LayoutParams(
                slot.rect[2] - slot.rect[0], slot.rect[3] - slot.rect[1]);
    }

    /** 空格子显示"+"提示；有任务时隐藏。 */
    private void updateHint(Slot slot) {
        if (slot.index != SLOT_TOP && slot.hint != null)
            LiveSwapVisualLease.writeAlpha(slot.hint, taskCellsCovered ? 0f : workspaceAlpha);
        if (!presentsSlot(slot)) {
            if(slot.hint!=null)slot.hint.setVisibility(View.GONE);
            updateCellSurfaceVisibility(slot);
            return;
        }
        if(slot.index==SLOT_TOP) {
            refreshTopHintBackdrop(slot);
            ensureCellBackground(slot); updateCellSurfaceVisibility(slot);
            if(topTaskPane!=null)topTaskPane.occupied(slot.occupied && !slot.parked);
            return;
        }
        ensureCellBackground(slot);
        updateCellSurfaceVisibility(slot);
        if (slot.hint == null) {
            return;
        }
        if (slot.hint instanceof TextView) {
            TextView label = (TextView) slot.hint;
            label.setText(slot.parked ? "恢复" : "");
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,
                    slot.parked ? 15f : 38f);
            label.setTextColor(slot.parked
                    ? HyperOsStyle.accent(ctx) : HyperOsStyle.textSecondary(ctx));
            label.setContentDescription(slot.parked
                    ? "已保留的窗口，点按恢复" : "空白窗口，点按添加应用");
        }
        slot.hint.setVisibility((slot.occupied && !slot.parked)
                || (sideCompacting && slot.sideRow >= 0) ? View.GONE : View.VISIBLE);
    }

    private boolean ownsCellPresentation(Slot slot) {
        // Shell owns the borrowed task parents until the whole handoff finishes.
        // clearSlot/bindTask is only a logical replacement during a native swap;
        // an independent hide here would blank the just-committed real task.
        return !slot.promoting && !slot.launching && cellMotion == null
                && !slot.launchPopPending && slot.launchPopAnimator == null
                && !(promotion != null && promotion.nativeSwap && !promotion.cancelled);
    }

    private boolean cellPresentationVisible(Slot slot) {
        boolean inViewport = sideScrolling && slot.sideRow >= 0 ? slot.sidePrepared : presentsSlot(slot);
        return inViewport && !(taskCellsCovered && slot.index != SLOT_TOP)
                && slot.occupied && !slot.parked && slot.taskToken != null
                && controllerOwns(slot, slot.taskId, slot.taskToken)
                && (slot.index!=SLOT_TOP || topFace
                        || (topRoll!=null && (topRoll.rolling() || topRoll.showingTask())));
    }

    /** The same gate owns normal updates, workspace fades and covered task cells. */
    private void updateCellSurfaceVisibility(Slot slot) {
        if (!ownsCellPresentation(slot)) return;
        boolean visible = cellPresentationVisible(slot);
        // An empty native container can be re-shown by SurfaceView's next position frame.
        // Its RenderNode must also be transparent; keep its surface alive for the next launch.
        if (slot.view != null) slot.view.setAlpha(visible ? 1f : 0f);
        Object surface = getSurfaceField(slot.controller, "mSurfaceControl");
        if (surface == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"))) return;
        Object tx = null;
        try {
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(tx, "setAlpha", surface, visible ? workspaceAlpha : 0f);
            XposedHelpers.callMethod(tx, visible ? "show" : "hide", surface);
            XposedHelpers.callMethod(tx, "apply");
        } catch (Throwable error) { log("cell container visibility: " + error); }
        finally { closeSurfaceObject(tx, "close"); }
    }

    /** Native preparation owns show/hide; open the destination hole over the shared backdrop. */
    private void prepareCellSurface(Slot slot) {
        if (slot.launchPopPending) {
            // beta53：在 SurfaceView 打洞前先挂 Z=-100 单格雾面底板，再锁 container alpha=0，
            // 杜绝冷启动/接管前 1~2 帧的满格闪现或未缩放残帧。
            beginSideLaunchPopBackdrop(slot);
            if (slot.view != null) slot.view.setAlpha(1f);
            Object surface = getSurfaceField(slot.controller, "mSurfaceControl");
            if (surface == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"))) return;
            Object tx = null;
            try {
                tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
                XposedHelpers.callMethod(tx, "setAlpha", surface, 0f);
                XposedHelpers.callMethod(tx, "apply");
            } catch (Throwable error) { log("cell destination preparation: " + error); }
            finally { closeSurfaceObject(tx, "close"); }
            return;
        }
        if (slot.view != null) slot.view.setAlpha(1f);
        Object surface = getSurfaceField(slot.controller, "mSurfaceControl");
        if (surface == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"))) return;
        Object tx = null;
        try {
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(tx, "setAlpha", surface, workspaceAlpha);
            XposedHelpers.callMethod(tx, "apply");
        } catch (Throwable error) { log("cell destination preparation: " + error); }
        finally { closeSurfaceObject(tx, "close"); }
    }

    /** A host-owned backing stays inside the cell, below the real task, even for translucent apps. */
    private void ensureCellBackground(Slot slot) {
        if (!slot.occupied || slot.parked || (sideScrolling && slot.sideRow >= 0)) {
            removeCellBackground(slot);
            return;
        }
        if (wallpaperBackdrop != null || clearWallpaperBackdrop != null) applyWallpaperBackdrops();
        if (root == null || slot.index <= SLOT_MAIN || slot.controller == null || slot.rect == null) {
            return;
        }
        Object parent = getSurfaceField(slot.controller, "mSurfaceControl");
        if (parent == null) return;
        int width = slot.rect[2] - slot.rect[0];
        int height = slot.rect[3] - slot.rect[1];
        if (parent == slot.cellBackgroundParent && width == slot.cellBackgroundWidth
                && height == slot.cellBackgroundHeight) return;
        removeCellBackground(slot);
        // Remember a failed attempt too: no allocation/log loop for the same surface generation.
        slot.cellBackgroundParent = parent;
        slot.cellBackgroundWidth = width;
        slot.cellBackgroundHeight = height;
        Object background = null;
        Object transaction = null;
        try {
            Object builder = Class.forName("android.view.SurfaceControl$Builder")
                    .getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(builder, "setName", "MiStepCellBacking" + slot.index);
            XposedHelpers.callMethod(builder, "setColorLayer");
            XposedHelpers.callMethod(builder, "setParent", parent);
            background = XposedHelpers.callMethod(builder, "build");
            transaction = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            int page = HyperOsStyle.page(ctx);
            XposedHelpers.callMethod(transaction, "setColor", background,
                    new float[]{android.graphics.Color.red(page) / 255f,
                            android.graphics.Color.green(page) / 255f,
                            android.graphics.Color.blue(page) / 255f});
            XposedHelpers.callMethod(transaction, "setWindowCrop", background,
                    new Rect(0, 0, width, height));
            XposedHelpers.callMethod(transaction, "setLayer", background, -1);
            XposedHelpers.callMethod(transaction, "show", background);
            XposedHelpers.callMethod(transaction, "apply");
            slot.cellBackground = background;
            background = null; // The slot owns only the newly created backing, never the parent.
            log("cell backing ready slot=" + slot.index);
        } catch (Throwable failure) {
            log("cell backing failed slot=" + slot.index + ": " + failure);
        } finally {
            closeSurfaceObject(transaction, "close");
            if (background != null) destroyCellSurface(background);
        }
    }

    private void registerDefaultDisplayListener() {
        if (displayListener != null) return;
        try {
            displayManager = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            if (displayManager == null) throw new IllegalStateException("DisplayManager unavailable");
            displayListener = new DisplayManager.DisplayListener() {
                @Override public void onDisplayAdded(int displayId) {}
                @Override public void onDisplayRemoved(int displayId) {}
                @Override public void onDisplayChanged(int displayId) {
                    if (displayId == Display.DEFAULT_DISPLAY) scheduleDisplayGeometryRefresh();
                }
            };
            displayManager.registerDisplayListener(displayListener, main);
            log("default display geometry listener registered");
        } catch (Throwable error) {
            displayListener = null;
            log("default display geometry listener unavailable: " + error);
        }
    }

    private void readDisplayGeometry() {
        android.util.DisplayMetrics metrics = ctx.getResources().getDisplayMetrics();
        int width = metrics.widthPixels;
        int height = metrics.heightPixels;
        try {
            if (displayManager == null) {
                displayManager = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            }
            Display display = displayManager == null
                    ? null : displayManager.getDisplay(Display.DEFAULT_DISPLAY);
            if (display != null) {
                Point realSize = new Point();
                display.getRealSize(realSize);
                if (realSize.x > 0 && realSize.y > 0) {
                    width = realSize.x;
                    height = realSize.y;
                }
                displayRotation = display.getRotation();
            }
        } catch (Throwable error) {
            log("display geometry read fell back to resources: " + error);
        }
        if (width > 0 && height > 0) {
            boolean tablet = DeviceProfile.isTablet(ctx);
            screenW = WorkspaceDisplayPolicy.width(tablet, width, height);
            screenH = WorkspaceDisplayPolicy.height(tablet, width, height);
        }
    }

    private void scheduleDisplayGeometryRefresh() {
        if (geometryRefreshQueued) return;
        geometryRefreshQueued = true;
        main.postDelayed(() -> {
            geometryRefreshQueued = false;
            refreshDisplayGeometry();
            if (scene == SUSPENDED && resumeAfterTabletResize) {
                resumeAfterTabletResize = false;
                resumeSession();
            }
        }, 120L);
    }

    private void refreshDisplayGeometry() {
        // 归还任务时保留原槽位。进场动画由原回调收尾，之后再重算几何。
        if (root == null || displayManager == null || scene == SUSPENDING) return;
        if (workspaceAnimator != null) {
            scheduleDisplayGeometryRefresh();
            return;
        }
        if (scene == RESUMING && transferBusy && DeviceProfile.isTablet(ctx)) {
            scheduleDisplayGeometryRefresh();
            return;
        }
        if (cellMotion != null || promotion != null && promotion.nativeSwap) {
            int oldWidth = screenW;
            int oldHeight = screenH;
            int oldRotation = displayRotation;
            readDisplayGeometry();
            int newWidth = screenW;
            int newHeight = screenH;
            int newRotation = displayRotation;
            // Display notifications also report non-geometric changes. Keep the
            // in-flight coordinate space intact until its finish or rollback.
            screenW = oldWidth;
            screenH = oldHeight;
            displayRotation = oldRotation;
            if (oldWidth == newWidth && oldHeight == newHeight && oldRotation == newRotation) {
                if (cellMotion != null) log("unchanged display geometry retains real cell motion");
                return;
            }
            if (contentDrag != null) contentDrag.close();
            if (portalSource != null) portalSource.close();
            if (cellMotion != null) {
                cellMotion.finish();
                scheduleDisplayGeometryRefresh();
                return;
            }
            geometryRefreshAfterLive = true;
            failPromotion(promotion, "display geometry changed during live swap "
                    + oldWidth + "x" + oldHeight + " r" + oldRotation
                    + " -> " + newWidth + "x" + newHeight + " r" + newRotation);
            return;
        }
        if (transferBusy || swapPreview != null || cellMovePreview != null) {
            if (geometryRefreshDeferrals++ < 8) {
                scheduleDisplayGeometryRefresh();
                return;
            }
        }
        geometryRefreshDeferrals = 0;
        int oldWidth = screenW;
        int oldHeight = screenH;
        int oldRotation = displayRotation;
        readDisplayGeometry();
        if (oldWidth != screenW || oldHeight != screenH || oldRotation != displayRotation) {
            if (contentDrag != null) contentDrag.close();
            if (portalSource != null) portalSource.close();
            MiStepClipboard.get(ctx).close();
        }
        cancelAllSideLaunchPops();
        if(layout!=null && scene==ACTIVE && (oldWidth!=screenW || oldHeight!=screenH)) {
            screenW=oldWidth;screenH=oldHeight;displayRotation=oldRotation;
            log("display capacity change: return all real tasks before changing layout");
            suspendSession("display-layout-change");
            return;
        }
        if (NativeLandscapePolicy.shouldRestoreFromDisplay(
                landscapeSuspended, scene == SUSPENDED, displayRotation)) {
            log("restore workspace after native landscape rotation=" + displayRotation);
            resumeSession();
            return;
        }
        if (!DeviceProfile.isTablet(ctx)
                && displayRotation != FullscreenRotationPolicy.portraitDisplayRotation()) {
            if (oldRotation != displayRotation) {
                log("workspace retains portrait geometry during display rotation "
                        + displayRotation + "; waiting for WM portrait configuration");
            }
            return;
        }
        if ((oldWidth == screenW && oldHeight == screenH && oldRotation == displayRotation)
                || screenW <= 0 || screenH <= 0) return;

        boolean wasTabletLandscape = layout != null && layout.tabletLandscape;
        resetWorkspaceCubeVisuals();
        layout = makeAdaptiveLayout(mainOnRight);
        CELL_SLOT_COUNT=1+layout.cellCount;
        mainOnRight=layout.mainOnRight;
        updateSideInputViewportBounds();
        FrameLayout.LayoutParams topParams = new FrameLayout.LayoutParams(-1, layout.topStrip);
        if (topStripBacking != null) topStripBacking.setLayoutParams(topParams);
        if (topLiveClip != null) {
            topLiveClip.setLayoutParams(new FrameLayout.LayoutParams(-1,layout.tabletLandscape?-1:layout.topStrip));
            topLiveClip.setClipBounds(new Rect(0,0,screenW,layout.tabletLandscape?screenH:layout.topStrip));
        }
        if (topBar != null) {
            topBar.setLayoutParams(new FrameLayout.LayoutParams(-1, layout.topStrip));
            topBar.setStatusBarInset(DeviceProfile.statusBarHeightPx(ctx));
        }
        if (!sideOrder.isEmpty()) {
            if (layout.tabletLandscape && sideOrder.size() == slots.length - 3)
                sideOrder.add(slots[MiStepLayout.MAX_CELL_COUNT]);
            sideOffset = sideScrolling ? Math.min(maxSideOffset(), Math.round(sideOffset)) : 0f;
            mapSideSlots((int) sideOffset);
            ensureSideViewport();
        }
        for (int i = 1; i < slots.length; i++) {
            Slot slot = slots[i];
            slot.rect = slotBounds(slot);
            applyRect(slot);
            updateTouchRegion(slot);
            updateHint(slot);
            if (i < SLOT_TOP && sideBackingViews[i] != null) {
                View backing = sideBackingViews[i];
                if (i < CELL_SLOT_COUNT) backing.setLayoutParams(sideBackingParams(i));
                backing.setVisibility(i < CELL_SLOT_COUNT ? View.VISIBLE : View.GONE);
            }
            if (slot.carrierTapView != null) {
                FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                        slot.rect[2] - slot.rect[0], slot.rect[3] - slot.rect[1]);
                params.leftMargin = slot.rect[0];
                params.topMargin = slot.rect[1];
                slot.carrierTapView.setLayoutParams(params);
            }
        }
        if (carrierBackdrop != null) {
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    layout.mainDispWidth, layout.mainDispHeight);
            params.leftMargin = layout.mainOffsetX;
            params.topMargin = layout.mainOffsetY;
            carrierBackdrop.setLayoutParams(params);
        }
        if (wasTabletLandscape && !layout.tabletLandscape) {
            Slot upper = slots[SLOT_TOP];
            topFace = upper.occupied && !upper.parked;
            if (topRoll != null) topRoll.reset(topFace);
            if (topTaskPane != null) topTaskPane.setVisibility(topFace ? View.VISIBLE : View.INVISIBLE);
            if (!topFace && topBar != null) topBar.bringToFront();
        }
        configureTabletTools();
        updateTopTaskGeometry();
        applyWallpaperBackdrops();
        if (carrierSlotIndex >= 0) reassertCarrier();
        if (wm != null && lp != null) {
            try { wm.updateViewLayout(root, lp); }
            catch (Throwable error) { log("host window resize refresh failed: " + error); }
        }
        root.requestLayout();
        root.invalidate();
        boolean activeRoot = ZoomLifecyclePolicy.shouldReassertGeometry(
                scene == ACTIVE && !keyguardLocked, root.getVisibility() == View.VISIBLE, screenOn);
        if (activeRoot) writeZoom(true);
        else log("display geometry changed while host inactive; skip zoom/task reassert");
        boolean queued = activeRoot && executeOnShell(() -> {
            if (scene != ACTIVE) return;
            for (Slot slot : slots) {
                if (slot.index > SLOT_MAIN && slot.occupied && !slot.carrier
                        && !slot.promoting && !slot.launching) applyFullscreenBounds(slot);
            }
        });
        main.postDelayed(() -> {
            if (!ZoomLifecyclePolicy.shouldReassertGeometry(scene == ACTIVE && !keyguardLocked,
                    root != null && root.getVisibility() == View.VISIBLE, screenOn)) return;
            for (Slot slot : slots) {
                if (slot.index > SLOT_MAIN && slot.occupied && !slot.carrier) reapplyScale(slot);
            }
        }, queued ? 180L : 0L);
        log("display geometry changed " + oldWidth + "x" + oldHeight + " r" + oldRotation
                + " -> " + screenW + "x" + screenH + " r" + displayRotation
                + " queuedTaskBounds=" + queued + " " + layout.describe());
    }

    private void refreshQuickApps() {
        if (topBar == null || root == null) return;
        final MiStepTopBar readyBar = topBar;
        final FrameLayout readyRoot = root;
        final long readyEpoch = sceneEpoch;
        MiStepWarmup.whenQuickAppsReady(ctx, apps -> {
            if (sInstance == this && topBar == readyBar && root == readyRoot
                && sceneEpoch == readyEpoch && screenOn && !keyguardLocked)
                readyBar.setQuickApps(apps);
        });
    }

    private void updateTopBarState() {
        if (workspaceAnimator != null || workspaceAlpha < 1f) return;
        boolean available = scene == ACTIVE && screenOn && !keyguardLocked
                && promotion == null && !transferBusy;
        if (topBar != null) topBar.setAlpha(available ? 1f : 0.92f);
    }

    /** Hide the overlay window without detaching TaskViews or handing their tasks back. */
    private boolean setKeyguardWindowHidden(boolean hidden) {
        if (hidden == keyguardWindowHidden) return true;
        if (root == null || wm == null || lp == null) return false;
        float previousAlpha = lp.alpha;
        int previousFlags = lp.flags;
        if (hidden) {
            keyguardWindowAlpha = lp.alpha;
            keyguardWindowNotTouchable = (lp.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0;
            lp.alpha = 0f;
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            lp.alpha = keyguardWindowAlpha;
            if (!keyguardWindowNotTouchable) lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        try {
            wm.updateViewLayout(root, lp);
            keyguardWindowHidden = hidden;
            root.requestLayout();
            return true;
        } catch (Throwable error) {
            lp.alpha = previousAlpha;
            lp.flags = previousFlags;
            log("lock window update failed: " + error);
            return false;
        }
    }

    private boolean retainWorkspaceForLock() {
        // 桌面正在接回任务时，走普通退出的精确归还流程。
        if (promotion != null && promotion.externalLaunch) return false;
        if (retainedForLock) {
            keyguardLocked = true;
            writeZoom(false);
            setZoomState(false);
            return setKeyguardWindowHidden(true);
        }
        if (root == null || (scene != ACTIVE && scene != RESUMING)) return false;
        keyguardLocked = true;
        retainedForLock = true;
        cancelAllSideLaunchPops();
        releaseSideScrollCancelled();
        cancelMainSideSwitch();
        keyguardResumeIndex = scene == RESUMING && workspaceEntering ? 1 : -1;
        workspaceEntering = false;
        workspaceGeneration++;
        android.animation.ValueAnimator previous = workspaceAnimator;
        workspaceAnimator = null;
        if (previous != null) previous.cancel();
        resetWorkspaceCubeVisuals();
        if (topBar != null) topBar.closeQuickAppPicker();
        MiStepClipboard.get(ctx).close();
        publishDesktopSideTasks();
        statusBar.restore();
        hideIme();
        writeZoom(false);
        setZoomState(false);
        if (!setKeyguardWindowHidden(true)) {
            retainedForLock = false;
            return false;
        }
        setMirrorLayerVisible(false);
        retainedWindowPrepared = false;
        final long generation = retainedWindowGeneration = System.currentTimeMillis();
        final long epoch = sceneEpoch;
        final View owner = root;
        MiStepRetainedWindow.request(ctx, main, root.getWindowToken(), generation,
                layout.mainScale, layout.mainOffsetX, layout.mainOffsetY, hidden -> {
            if (!hidden || sInstance != this || root != owner || sceneEpoch != epoch
                    || retainedWindowGeneration != generation || !retainedForLock
                    || !keyguardWindowHidden || MiStepEntryGuard.canOpen(ctx)) return;
            // WMS has confirmed that this exact window is hidden by native policy.
            // Keep its live buffer drawn at normal alpha behind that hidden parent.
            float oldAlpha = lp.alpha;
            lp.alpha = keyguardWindowAlpha;
            try {
                wm.updateViewLayout(root, lp);
                retainedWindowPrepared = true;
                log("native-hidden retained Host buffer warmed without showing window");
            } catch (Throwable error) { lp.alpha = oldAlpha; log("retained buffer warm stopped: " + error); }
        });
        log("workspace retained for lock; native lockscreen zoom restored");
        return true;
    }

    private void leaveKeyguardPrivacy() {
        if (unlockHandoff != null && unlockHandoff.active()) return;
        if (!MiStepEntryGuard.canOpen(ctx)) return;
        // USER_PRESENT can precede SCREEN_ON. The native guard already confirms
        // an interactive, unlocked display before updating our broadcast cache.
        if (retainedForLock) screenOn = true;
        if (!screenOn) return;
        boolean restore = retainedForLock;
        keyguardLocked = false;
        if (restore && root != null && (scene == ACTIVE || scene == RESUMING)) {
            // The real workspace stayed attached. Restore its steady geometry
            // before revealing it; unlocking is not a new animated entry.
            workspaceGeneration++;
            workspaceEntering = false;
            zoomAnimUntil = 0L;
            setWorkspaceAlpha(1f);
            restoreRetainedWorkspaceSurfaces();
            if (!retainedWindowPrepared) writeZoom(true);
            // With a warm buffer, WMS restores the real main geometry in the very
            // transaction which natively shows this Host WindowState.
            setZoomState(true);
        }
        if (!setKeyguardWindowHidden(false)) {
            if (restore) {
                keyguardLocked = true;
                writeZoom(false);
                setZoomState(false);
            }
            return;
        }
        retainedForLock = false;
        publishDesktopSideTasks();
        if (restore && root != null && (scene == ACTIVE || scene == RESUMING)) {
            // 暖窗口由 WMS 在解锁事务中恢复几何。显示成功后立即续租，避免磁贴和输入继续读取锁屏态。
            if (retainedWindowPrepared) writeZoom(true);
            final int resumeIndex = keyguardResumeIndex;
            keyguardResumeIndex = -1;
            setMirrorLayerVisible(true);
            if (scene == RESUMING && resumeIndex >= 1) resumeNext(resumeIndex, sceneEpoch);
            else if (scene == ACTIVE) reassertSideTaskViews("unlock retained workspace");
            log("unlock restored retained workspace without entry animation: " + describeTasks());
        }
        updateTopBarState();
        if (scene == ACTIVE && screenOn) {
            for (Slot slot : slots) {
                if (slot.occupied && !slot.promoting) {
                    reapplyScale(slot);
                    scheduleSideVisibilityRepair(slot);
                }
            }
        }
        log("keyguard privacy cleared");
    }

    /** Restore existing task parents before the retained overlay becomes visible. */
    private void restoreRetainedWorkspaceSurfaces() {
        if (!retainedForLock || !keyguardWindowHidden || keyguardLocked || !screenOn
                || root == null || (scene != ACTIVE && scene != RESUMING)) return;
        Object tx = null;
        try {
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            appendWorkspaceSurfaces(tx, java.util.Collections.singletonList(sceneEpoch));
            XposedHelpers.callMethod(tx, "apply");
        } catch (Throwable error) { log("retained unlock surface restore failed: " + error); }
        finally { closeSurfaceObject(tx, "close"); }
    }


    /** 只取桌面壁纸做高斯模糊底（不使用应用内容），供顶栏/侧栏格子的液态玻璃使用。 */
    private void loadWallpaperBackdrop() {
        if (wallpaperBackdropRequested) return;
        if (!wallpaperBackdropStale && clearWallpaperBackdrop != null && !clearWallpaperBackdrop.isRecycled()) {
            applyWallpaperBackdrops();
            return;
        }
        if (screenW <= 0 || screenH <= 0) return;
        wallpaperBackdropRequested = true;
        int generation = ++wallpaperGeneration;
        int width = screenW, height = screenH;
        Thread loader = new Thread(() -> {
            Bitmap ready = null;
            Bitmap sharp = null;
            Bitmap soft = null;
            try {
                ready = MiStepWarmup.wallpaper(ctx, width, height);
            } catch (Throwable error) {
                log("wallpaper blur failed: " + error);
            }
            try {
                sharp = HyperOsStyle.clearWallpaper(ctx, width, height);
            } catch (Throwable error) {
                log("clear wallpaper failed: " + error);
            }
            try {
                soft = HyperOsStyle.softlyBlurredWallpaper(sharp);
            } catch (Throwable error) {
                log("strip wallpaper blur failed: " + error);
            }
            final Bitmap bitmap = ready;
            final Bitmap sharpBitmap = sharp;
            final Bitmap softBitmap = soft;
            main.post(() -> {
                if (generation != wallpaperGeneration) {
                    if (bitmap != null) bitmap.recycle();
                    if (sharpBitmap != null && sharpBitmap != bitmap) sharpBitmap.recycle();
                    if (softBitmap != null) softBitmap.recycle();
                    return;
                }
                wallpaperBackdropRequested = false;
                if ((bitmap == null || bitmap.isRecycled())
                        && (sharpBitmap == null || sharpBitmap.isRecycled())) {
                    log("wallpaper blur unavailable");
                    return;
                }
                Bitmap oldBlur = wallpaperBackdrop;
                Bitmap oldSharp = clearWallpaperBackdrop;
                Bitmap oldSoft = softWallpaperBackdrop;
                if (oldBlur != null && oldBlur != bitmap) MiStepClipboard.get(ctx).close();
                wallpaperBackdrop = bitmap;
                clearWallpaperBackdrop = sharpBitmap;
                softWallpaperBackdrop = softBitmap;
                wallpaperBackdropStale = false;
                if (softBitmap != null)
                    log("strip wallpaper soft backdrop ready " + softBitmap.getWidth() + "x" + softBitmap.getHeight());
                if (bitmap != null && !bitmap.isRecycled())
                    log("wallpaper gaussian backdrop ready " + bitmap.getWidth() + "x" + bitmap.getHeight());
                applyWallpaperBackdrops();
                if (oldBlur != null && oldBlur != bitmap) {
                    MiStepLiquidGlass.releaseWallpaper(oldBlur);
                    oldBlur.recycle();
                }
                if (oldSharp != null && oldSharp != sharpBitmap && oldSharp != oldBlur) {
                    MiStepLiquidGlass.releaseWallpaper(oldSharp);
                    oldSharp.recycle();
                }
                if (oldSoft != null && oldSoft != softBitmap) oldSoft.recycle();
            });
        }, "MiStepWallpaperBlur");
        loader.start();
    }

    /** Dock 运行中圆点：该应用是否正占着某块任务区。 */
    private boolean quickAppRunning(QuickApp entry) {
        if (entry == null || entry.component == null) return false;
        String pkg = entry.component.getPackageName();
        for (Slot slot : slots) {
            if (slot == null || !slot.occupied || slot.parked || slot.pkg == null) continue;
            if (pkg.equals(slot.pkg)) return true;
        }
        return false;
    }

    private Bitmap slotWallpaperBackdrop() {
        if (wallpaperBackdrop != null && !wallpaperBackdrop.isRecycled()) return wallpaperBackdrop;
        return softWallpaperBackdrop != null && !softWallpaperBackdrop.isRecycled()
                ? softWallpaperBackdrop : null;
    }

    private void applyWallpaperBackdrops() {
        if (root != null && layout != null) {
            if (layout.tabletLandscape) {
                if (mainGapBacking == null) {
                    mainGapBacking = new View(ctx);
                    mainGapBacking.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    mainGapBacking.setBackground(HyperOsStyle.topBackground(ctx));
                    root.addView(mainGapBacking);
                }
                int[] bounds = layout.mainGapBounds();
                FrameLayout.LayoutParams gap = new FrameLayout.LayoutParams(bounds[2]-bounds[0], bounds[3]-bounds[1]);
                gap.leftMargin = bounds[0];
                gap.topMargin = bounds[1];
                mainGapBacking.setLayoutParams(gap);
                mainGapBacking.setAlpha(1f);
                View backing = sideBackingViews[SLOT_TOP];
                if (backing == null) {
                    backing = new View(ctx);
                    backing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    sideBackingViews[SLOT_TOP] = backing;
                    root.addView(backing, 0);
                }
                int[] side = layout.interactiveBounds();
                FrameLayout.LayoutParams sideParams = new FrameLayout.LayoutParams(side[2]-side[0], side[3]-side[1]);
                sideParams.leftMargin=side[0];sideParams.topMargin=side[1];
                backing.setLayoutParams(sideParams);
            } else if (mainGapBacking != null) {
                root.removeView(mainGapBacking);
                mainGapBacking = null;
            }
            if (!layout.tabletLandscape && sideBackingViews[SLOT_TOP] != null) {
                root.removeView(sideBackingViews[SLOT_TOP]);
                sideBackingViews[SLOT_TOP] = null;
            }
        }
        updateWorkspaceBackdropVisibility();
        if (layout == null) return;
        Bitmap clear = clearWallpaperBackdrop != null && !clearWallpaperBackdrop.isRecycled()
                ? clearWallpaperBackdrop : null;
        Bitmap slotBackdrop = slotWallpaperBackdrop();
        Bitmap strip = softWallpaperBackdrop != null && !softWallpaperBackdrop.isRecycled()
                ? softWallpaperBackdrop : slotBackdrop != null ? slotBackdrop : clear;
        int tint = HyperOsStyle.topWallpaperTint(ctx);
        if (mainGapBacking != null) {
            int[] bounds = layout.mainGapBounds();
            mainGapBacking.setBackground(slotBackdrop == null ? null : new WallpaperCropDrawable(
                    slotBackdrop, screenW, screenH, bounds[0], bounds[1], tint));
        }
        if (sideBackingViews[SLOT_TOP] != null) {
            int[] bounds = layout.interactiveBounds();
            sideBackingViews[SLOT_TOP].setBackground(slotBackdrop == null ? null : new WallpaperCropDrawable(
                    slotBackdrop, screenW, screenH, bounds[0], bounds[1], tint));
        }
        Bitmap drop = clear != null ? clear : slotBackdrop;
        if (topBar != null && drop != null) {
            topBar.setWallpaperBackdrop(drop, strip, screenW, screenH);
            if (MiStepLiquidGlass.tier() == LiquidGlassSpec.TIER_SHADER) {
                // 仅 SHADER：控制面采样适度柔焦（σ≈4px）而非重度模糊图；清晰回退仍保底。
                // WallpaperInk 的亮度已由上方 setWallpaperBackdrop(drop, ...) 决定，不随之下改。
                Bitmap sample = softWallpaperBackdrop != null && !softWallpaperBackdrop.isRecycled()
                        ? softWallpaperBackdrop
                        : wallpaperBackdrop != null && !wallpaperBackdrop.isRecycled()
                        ? wallpaperBackdrop : null;
                if (sample != null) topBar.controlBackdrop().set(sample, screenW, screenH);
            }
        }
        if (topStripBacking != null && strip != null && !strip.isRecycled()) {
            topStripBacking.setBackground(new WallpaperCropDrawable(strip, screenW, screenH,
                    0, 0, tint));
        }
        Slot upper = slots[SLOT_TOP];
        if (upper != null) refreshTopHintBackdrop(upper);
        for (int i = 1; i < CELL_SLOT_COUNT; i++) {
            View backing = sideBackingViews[i];
            if (backing == null) continue;
            int[] bounds = sideBackingBounds(i);
            backing.setBackground(slotBackdrop == null ? null : new WallpaperCropDrawable(
                    slotBackdrop, screenW, screenH, bounds[0], bounds[1], tint));
        }
        updateWorkspaceBackdropVisibility();
    }

    /** The separate TOP face carries its own wallpaper during the toolbar roll. */
    private void refreshTopHintBackdrop(Slot slot) {
        if (slot.hint == null || slot.rect == null || (slot.occupied && !slot.parked)) return;
        Bitmap blur = slotWallpaperBackdrop();
        if (blur == null) {
            if (slot.hint.getBackground() != null) slot.hint.setBackground(null);
            return;
        }
        int x = slot.rect[0], y = slot.rect[1];
        int tint = HyperOsStyle.topWallpaperTint(ctx);
        if (slot.hint.getBackground() instanceof WallpaperCropDrawable) {
            WallpaperCropDrawable current = (WallpaperCropDrawable) slot.hint.getBackground();
            if (current.matchesWallpaper(blur, screenW, screenH, tint)) {
                current.setScreenOrigin(x, y);
                return;
            }
        }
        WallpaperCropDrawable backdrop = new WallpaperCropDrawable(
                blur, screenW, screenH, x, y, tint);
        if (layout != null && layout.tabletLandscape) backdrop.setMainHole(workspaceMainHole());
        slot.hint.setBackground(backdrop);
    }

    /** Apply the same cold-entry gate to newly created and replaced backgrounds. */
    private void updateWorkspaceBackdropVisibility() {
        if (layout == null) return;
        // 手机竖屏已挂底层物理壁纸并在两拍翻门动画中途时，跳过静态铺底改写，防止把主动收起的空格子面板刷亮。
        if (WorkspaceEntryCubeGeometry.isCoupledCubeActive(layout.tabletLandscape, workspaceAlpha)
                && workspaceBackdrop != null) return;
        // Wallpaper can arrive during a task handoff; do not rewrite its Surface alpha.
        boolean movingBackdrop = layout.tabletLandscape
                || WorkspaceEntryCubeGeometry.isCoupledCubeActive(layout.tabletLandscape, workspaceAlpha);
        android.graphics.RectF hole = movingBackdrop ? workspaceMainHole() : null;
        for (View backing : new View[]{topStripBacking,mainGapBacking})
            updateWorkspaceBacking(backing, hole);
        for (int i=1;i<SLOT_COUNT;i++) {
            View backing=sideBackingViews[i];
            updateWorkspaceBacking(backing, hole);
            Slot slot=slots[i];
            if (slot!=null && slot.hint!=null && slot.hint.getBackground() instanceof WallpaperCropDrawable)
                ((WallpaperCropDrawable) slot.hint.getBackground()).setMainHole(hole);
        }
    }

    /** 角部滑动起手在状态栏区域时 MIUI 通知栏/控制中心会被顺带拉出并盖住主区；打开一步后主动收起。 */
    private void collapseStatusBarPanels() {
        try {
            Object sbm = ctx.getSystemService(Context.STATUS_BAR_SERVICE);
            if (sbm == null) return;
            java.lang.reflect.Method method = sbm.getClass().getMethod("collapsePanels");
            method.invoke(sbm);
            log("status bar panels collapsed");
        } catch (Throwable error) {
            log("collapse status bar panels failed: " + error);
        }
    }

    /** 换壁纸后自动重算模糊底，避免一步里还是旧壁纸。 */
    private void registerWallpaperReceiver() {
        if (wallpaperReceiver != null) return;
        try {
            wallpaperReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    log("wallpaper changed; reloading blur backdrop");
                    MiStepClipboard.get(ctx).close();
                    wallpaperGeneration++;
                    wallpaperBackdropStale = true;
                    wallpaperBackdropRequested = false;
                    loadWallpaperBackdrop();
                }
            };
            ctx.registerReceiver(wallpaperReceiver, new IntentFilter(Intent.ACTION_WALLPAPER_CHANGED));
            log("wallpaper change receiver registered");
        } catch (Throwable error) {
            log("wallpaper receiver failed: " + error);
        }
    }

    private void registerDesktopIconReceiver() {
        if (desktopIconReceiver != null) return;
        try {
            desktopIconReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    if (intent != null && intent.getBooleanExtra("before", false)) {
                        preannounceDesktopLaunch(intent.getBundleExtra("binding"));
                        return;
                    }
                    String pkg = intent == null ? null : intent.getStringExtra("package");
                    promoteSideTaskForDesktopLaunch(pkg,
                            intent == null ? -1 : intent.getIntExtra("userId", -1),
                            intent == null ? null : intent.getParcelableExtra("component", ComponentName.class));
                }
            };
            IntentFilter filter = new IntentFilter(DESKTOP_ICON_LAUNCH_ACTION);
            ctx.registerReceiver(desktopIconReceiver, filter,
                    "android.permission.MANAGE_ACTIVITY_TASKS", main,
                    Context.RECEIVER_EXPORTED);
            log("desktop icon launch receiver registered");
        } catch (Throwable error) {
            desktopIconReceiver = null;
            log("desktop icon launch receiver failed: " + error);
        }
    }

    private void preannounceDesktopLaunch(android.os.Bundle binding) {
        if (binding == null || !screenOn || keyguardLocked) return;
        final boolean hostRoute = binding.getBoolean("hostRoute", false);
        final boolean registeredAsRetained = binding.getBoolean("retainedRoute", false);
        final long registeredScene = binding.getLong("scene", -1L);
        final boolean retainedRoute = hostRoute && retainedOnExit && (scene == SUSPENDING || scene == SUSPENDED)
                && registeredScene >= 0 && registeredScene == (registeredAsRetained ? sceneEpoch : retainedExitSourceEpoch);
        if (!retainedRoute && (scene != ACTIVE || registeredAsRetained || registeredScene != sceneEpoch)) return;
        int taskId = binding.getInt("taskId", -1);
        android.os.IBinder token = binding.getBinder("task");
        for (Slot slot : slots) {
            if (!isActive(slot) || !slot.occupied || slot.parked || slot.frozen || slot.closing || slot.nativeReleasePending
                    || slot.taskId != taskId || slot.taskToken == null
                    || slot.taskEpoch != binding.getLong("binding", -1L)
                    || !java.util.Objects.equals(slot.pkg, binding.getString("package"))) continue;
            try {
                if (!java.util.Objects.equals(token, XposedHelpers.callMethod(slot.taskToken, "asBinder"))) return;
                if (hostRoute) {
                    if (SystemClock.uptimeMillis() > binding.getLong("deadline", 0L)) {
                        log("desktop host route expired without changing task=" + taskId); return;
                    }
                    if (scene == SUSPENDING || transferBusy || promotion != null || slot.promoting || slot.launching
                            || sideCompacting || sideDesktopRevealing || sideDismiss != null) {
                        main.postDelayed(() -> preannounceDesktopLaunch(binding), 32L);
                    } else if (retainedRoute) {
                        log("desktop launch preannounced retained task=" + taskId + " slot=" + slot.index);
                        releaseRetainedTaskToMain(slot);
                    } else if (slot.windowMode == 6 && mayWriteSideSurface(slot)) {
                        if (sideScrolling && slot.sideRow >= 0 && !sideRowInPlace(slot)) {
                            revealSideTaskForDesktop(slot, binding);
                            return;
                        }
                        log("desktop host route uses real promotion task=" + taskId);
                        onSlotTapped(slot.index);
                    }
                } else queueSidePromotion(slot, true);
            } catch (Throwable unavailable) { log("desktop preannouncement rejected: " + unavailable); }
            return;
        }
    }

    /** Publish only confirmed bindings; system_server rechecks each native task before use. */
    private void publishDesktopSideTasks() {
        final long sequence = ++desktopRegistrationSequence;
        final long epoch = sceneEpoch;
        final java.util.List<Slot> owners = new java.util.ArrayList<>();
        for (Slot slot : slots) if (slot != null && slot.index > 0
                && (slot.index < CELL_SLOT_COUNT || slot.sideRow >= 0 || retainedOnExit
                        && (scene == SUSPENDING || scene == SUSPENDED))) owners.add(slot);
        final boolean active = scene == ACTIVE && screenOn && !keyguardLocked && root != null;
        final boolean keepRecents = root != null && (scene != SUSPENDED || retainedOnExit);
        Runnable send = () -> {
            if (sequence != desktopRegistrationSequence || epoch != sceneEpoch) return;
            android.os.Bundle state = new android.os.Bundle();
            java.util.ArrayList<android.os.Bundle> rows = new java.util.ArrayList<>();
            java.util.ArrayList<android.os.Bundle> recents = new java.util.ArrayList<>();
            if (active || keepRecents) for (Slot slot : owners) {
                try {
                    if (!isActive(slot) || !slot.occupied || slot.parked || slot.taskId < 0
                            || slot.taskToken == null || slot.pkg == null
                            || !controllerOwns(slot, slot.taskId, slot.taskToken)) continue;
                    Object organizer = XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
                    synchronized (XposedHelpers.getObjectField(organizer, "mLock")) {
                        Object appeared = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(
                                organizer, "mTasks")).get(slot.taskId);
                        Object info = appeared == null ? null : XposedHelpers.callMethod(appeared, "getTaskInfo");
                        if (info == null || !slot.taskToken.equals(XposedHelpers.getObjectField(info, "token"))) continue;
                        android.os.Bundle row = new android.os.Bundle();
                        row.putBinder("task", (android.os.IBinder) XposedHelpers.callMethod(slot.taskToken, "asBinder"));
                        row.putInt("taskId", slot.taskId);
                        row.putInt("userId", XposedHelpers.getIntField(info, "userId"));
                        row.putInt("displayId", XposedHelpers.getIntField(info, "displayId"));
                        row.putString("package", slot.pkg);
                        row.putLong("scene", epoch);
                        row.putLong("binding", slot.taskEpoch);
                        row.putBoolean("sideClipped", slot.sideRow >= 0 && !slot.sideShown);
                        if (keepRecents && (scene != SUSPENDED || retainedOnExit)
                                && windowModeOf(info) == 6) recents.add(row);
                        if (active && scene == ACTIVE && screenOn && !keyguardLocked
                                && !slot.frozen && !slot.promoting && !slot.launching
                                && mayWriteSideSurface(slot)) rows.add(row);
                    }
                } catch (Throwable unavailable) { log("desktop binding omitted: " + unavailable); }
            }
            if (sequence != desktopRegistrationSequence || epoch != sceneEpoch) return;
            state.putBinder("owner", desktopSceneOwner);
            state.putBoolean("retained", retainedOnExit && (scene == SUSPENDING || scene == SUSPENDED));
            if (active && scene == ACTIVE && screenOn && !keyguardLocked) {
                try {
                    LiveTask mainTask = findMainTask();
                    Object info = mainTask == null ? null : rootInfo(mainTask);
                    if (info != null && windowModeOf(info) == 1) {
                        android.os.Bundle row = new android.os.Bundle();
                        row.putBinder("task", (android.os.IBinder) XposedHelpers.callMethod(mainTask.token, "asBinder"));
                        row.putInt("taskId", mainTask.id);
                        row.putInt("userId", XposedHelpers.getIntField(info, "userId"));
                        row.putInt("displayId", XposedHelpers.getIntField(info, "displayId"));
                        state.putBundle("rotationMain", row);
                    }
                } catch (Throwable changing) { log("rotation main binding omitted: " + changing); }
            }
            Slot upper = slots[SLOT_TOP];
            TopTaskState.Key upperOwner = topTaskState.owner();
            if (active && scene == ACTIVE && screenOn && !keyguardLocked && topFace
                    && upperOwner != null && upperOwner.taskId == upper.taskId
                    && upperOwner.token.equals(upper.taskToken)
                    && isActive(upper) && upper.occupied && !upper.parked
                    && !upper.frozen && !upper.promoting && !upper.launching
                    && upper.taskToken != null && controllerOwns(upper, upper.taskId, upper.taskToken)) {
                TopTaskGeometry geometry = topGeometry();
                android.os.Bundle topInput = new android.os.Bundle();
                topInput.putBinder("task", (android.os.IBinder) XposedHelpers.callMethod(upper.taskToken, "asBinder"));
                topInput.putInt("taskId", upper.taskId);
                topInput.putInt("userId", upperOwner.userId);
                topInput.putInt("displayId", 0);
                topInput.putInt("width", geometry.logicalWidth);
                topInput.putInt("height", geometry.logicalHeight);
                topInput.putFloat("scale", geometry.scale);
                topInput.putFloat("left", geometry.left);
                topInput.putFloat("top", geometry.top);
                state.putBundle("topInput", topInput);
                if (upper.pkg != null && mayWriteSideSurface(upper)) {
                    android.os.Bundle launch = new android.os.Bundle(topInput);
                    launch.putString("package", upper.pkg);
                    launch.putLong("scene", epoch);
                    launch.putLong("binding", upper.taskEpoch);
                    state.putBundle("topLaunch", launch);
                }
            }
            state.putLong("sequence", sequence);
            state.putParcelableArrayList("rows", rows);
            state.putParcelableArrayList("recents", recents);
            ctx.sendBroadcast(new Intent(MiStepDesktopLaunchBridge.ACTION).setPackage("android")
                    .putExtra("state", state), android.Manifest.permission.WRITE_SECURE_SETTINGS);
        };
        if (active || keepRecents) executeOnShell(send); else send.run();
    }

    private void promoteSideTaskForDesktopLaunch(String pkg, int launchUser, ComponentName entry) {
        if (pkg == null || entry == null || !pkg.equals(entry.getPackageName()) || scene != ACTIVE) return;
        if (!supportsTaskUser(launchUser)) return;
        String[] packages = new String[slots.length - 1];
        int[] users = new int[slots.length - 1];
        boolean[] occupied = new boolean[slots.length - 1];
        for (int i = 1; i < slots.length; i++) {
            packages[i - 1] = slots[i].pkg;
            occupied[i - 1] = sideTaskMatchesEntry(slots[i], launchUser, entry);
            users[i - 1] = launchUser;
        }
        int sideIndex = DesktopIconLaunchPolicy.uniqueSideSlot(pkg, launchUser, packages, users, occupied);
        if (sideIndex < 0) {
            log("desktop launch has no unique side task package=" + pkg);
            return;
        }
        Slot match = slots[sideIndex + 1];
        if (match.index == SLOT_TOP) return; // The original launch has already started.
        log("desktop icon selected side task package=" + pkg + " slot=" + match.index
                + " task=" + match.taskId + "; promote existing task");
        queueSidePromotion(match, true);
    }

    private boolean sideTaskMatchesUser(Slot slot, int user) {
        if (user < 0 || slot == null || !slot.occupied || slot.parked || slot.frozen
                || slot.controller == null || slot.taskToken == null) return false;
        try {
            Object info = XposedHelpers.getObjectField(slot.controller, "mTaskInfo");
            return controllerOwns(slot, slot.taskId, slot.taskToken)
                    && XposedHelpers.getIntField(info, "userId") == user;
        } catch (Throwable unavailable) { return false; }
    }

    private boolean sideTaskMatchesEntry(Slot slot, int user, ComponentName entry) {
        if (!sideTaskMatchesUser(slot, user)) return false;
        try {
            Object info = XposedHelpers.getObjectField(slot.controller, "mTaskInfo");
            return TaskLaunchIdentity.matches(ctx.getPackageManager(), entry, info);
        } catch (Throwable unavailable) { return false; }
    }

    private void queueSidePromotion(Slot slot, boolean desktopLaunch) {
        if (slot == null || slot.index <= SLOT_MAIN || !isActive(slot)
                || !slot.occupied || slot.taskId < 0 || slot.taskToken == null
                || slot.parked || slot.frozen || slot.launching) return;
        PendingSidePromotion pending = slot.pendingSidePromotion;
        if (pending != null && pending.taskId == slot.taskId
                && pending.token.equals(slot.taskToken)
                && pending.bindingEpoch == slot.taskEpoch
                && pending.sceneEpoch == sceneEpoch) {
            pending.desktopLaunch |= desktopLaunch;
            return;
        }
        pending = new PendingSidePromotion(slot, sceneEpoch, desktopLaunch,
                SystemClock.uptimeMillis() + SIDE_PROMOTION_TIMEOUT_MS);
        slot.pendingSidePromotion = pending;
        retrySidePromotion(pending);
    }

    private void retrySidePromotion(PendingSidePromotion request) {
        Slot slot = request.slot;
        if (slot.pendingSidePromotion != request) return;
        boolean sameTask = scene == ACTIVE && isActive(slot) && slot.occupied
                && !slot.parked && !slot.frozen && !slot.launching
                && SidePromotionPolicy.sameBinding(request.taskId, request.token,
                        request.sceneEpoch, request.bindingEpoch, request.pkg,
                        slot.taskId, slot.taskToken, sceneEpoch, slot.taskEpoch, slot.pkg);
        if (!sameTask) {
            slot.pendingSidePromotion = null;
            log("pending side promotion cancelled: task binding changed slot=" + slot.index);
            return;
        }
        if (promotion != null && promotion.slot == slot
                && promotion.taskId == request.taskId && request.token.equals(promotion.token)) {
            slot.pendingSidePromotion = null;
            return;
        }
        if (slot.modeAdmissionPending && !request.desktopLaunch) {
            slot.pendingSidePromotion = null;
            return;
        }
        long now = SystemClock.uptimeMillis();
        long wait = SidePromotionPolicy.retryDelay(now, request.deadline,
                slot.modeGuardUntil, promotion != null || transferBusy || slot.promoting
                        || slot.windowMode != 1);
        if (wait < 0L || request.attempts >= 40) {
            slot.pendingSidePromotion = null;
            log("pending side promotion expired slot=" + slot.index + " task=" + request.taskId
                    + " mode=" + slot.windowMode + " attempts=" + request.attempts);
            if (slot.windowMode == 6) reapplyScale(slot);
            return;
        }
        if (wait == 0L) {
            slot.pendingSidePromotion = null;
            log("pending side promotion execute slot=" + slot.index + " task=" + request.taskId
                    + " desktop=" + request.desktopLaunch + " mode=" + slot.windowMode);
            // The system has already made this task fullscreen. Submitting another
            // fullscreen TaskView pending here repeats prepareOpen/updateBounds and
            // suppresses the original Launcher transition. Observe that transition.
            beginExternalPromotion(request);
            return;
        }
        request.attempts++;
        main.postDelayed(() -> retrySidePromotion(request), wait);
    }

    private void beginExternalPromotion(PendingSidePromotion request) {
        Slot slot = request.slot;
        if (promotion != null || transferBusy || !isActive(slot)
                || !SidePromotionPolicy.sameBinding(request.taskId, request.token,
                        request.sceneEpoch, request.bindingEpoch, request.pkg,
                        slot.taskId, slot.taskToken, sceneEpoch, slot.taskEpoch, slot.pkg)
                || slot.windowMode != 1) return;
        if (legacyTaskView(slot)) {
            returnToSystem(slot, true, false, true, () -> {
                clearSlot(slot);
                finishPendingSuspend();
            }, error -> {
                log("legacy native launch handback failed: " + error);
                finishPendingSuspend();
            });
            return;
        }
        Promotion ticket = new Promotion(slot, slots);
        ticket.sceneEpoch = sceneEpoch;
        ticket.bindingEpoch = slot.taskEpoch;
        ticket.externalLaunch = true;
        ticket.previousMainOnRight = mainOnRight;
        ticket.targetMainOnRight = mainOnRight;
        promotion = ticket;
        slot.promoting = true;
        recycleBuffered(slot);
        MiStepClipboard.get(ctx).close();
        statusBar.hideFor(ticket, null);
        // 状态栏可以先恢复，外部升主仍需要自己的超时回收。
        main.postDelayed(() -> {
            if (promotion == ticket && !ticket.cancelled)
                failPromotion(ticket, "external promotion confirmation timed out");
        }, SwapStatusBarLease.TIMEOUT_MS);
        if (!executeOnShell(() -> {
            try {
                if (!externalPromotionCurrent(ticket)) return;
                ticket.homeBeforeCover = existingHomeTask();
                traceSwap(ticket);
                observeNativeCommit(ticket.token, () -> afterExternalTransitionIdle(ticket));
                log("observe external fullscreen task=" + ticket.taskId
                        + "; retain original launch, no second fullscreen pending");
            } catch (Throwable error) {
                main.post(() -> failPromotion(ticket, "external prepare: " + error));
            }
        })) failPromotion(ticket, "external promotion Shell executor unavailable");
    }

    private boolean externalPromotionCurrent(Promotion ticket) {
        return promotion == ticket && !ticket.cancelled && !ticket.cancelRequested && scene == ACTIVE
                && screenOn && !keyguardLocked
                && sceneEpoch == ticket.sceneEpoch && isActive(ticket.slot)
                && ticket.slot.taskEpoch == ticket.bindingEpoch
                && ticket.slot.taskId == ticket.taskId
                && ticket.token.equals(ticket.slot.taskToken);
    }

    private void afterExternalTransitionIdle(Promotion ticket) {
        if (!externalPromotionCurrent(ticket)) return;
        if (!executeOnShell(() -> {
            try {
                if (!externalPromotionCurrent(ticket)) return;
                Object shellTransitions = transitions;
                try {
                    Object nested = XposedHelpers.getObjectField(transitions, "mTransitions");
                    if (nested != null) shellTransitions = nested;
                } catch (Throwable ignored) { }
                // The exact target ROM queues this until pending transitions and all
                // tracks are idle. Its finish observer runs before finishT.apply.
                ShellCompat.call(shellTransitions, "runOnIdle", (Runnable) () ->
                        main.post(() -> {
                            if (externalPromotionCurrent(ticket)) checkPromotion(ticket, 0);
                        }));
            } catch (Throwable error) {
                main.post(() -> failPromotion(ticket, "external transition idle unavailable: " + error));
            }
        })) failPromotion(ticket, "external transition Shell queue unavailable");
    }

    private void scheduleSideSurfaceRestore(Slot slot, int taskId, Object token,
            long bindingEpoch, long epoch) {
        for (long delay : new long[]{90L, 320L, 800L}) {
            main.postDelayed(() -> {
                if (scene != ACTIVE || sceneEpoch != epoch || !isActive(slot)
                        || slot.taskId != taskId || slot.taskEpoch != bindingEpoch
                        || !java.util.Objects.equals(slot.taskToken, token)
                        || !slot.occupied || slot.promoting || slot.parked
                        || slot.windowMode != 6) return;
                reapplyScale(slot);
            }, delay);
        }
    }


    private MiStepLayout makeAdaptiveLayout(boolean right) {
        android.util.DisplayMetrics metrics = ctx.getResources().getDisplayMetrics();
        return MiStepLayout.of(screenW, screenH, right, metrics.density, DeviceProfile.isTablet(ctx));
    }


    /** 调试广播入口：打印宿主 View 树（定位残带/残留视图）。 */
    public static void debugDumpViews() {
        MiStepHost host = sInstance;
        if (host == null) { log("debugDumpViews: host not started"); return; }
        host.main.post(() -> host.dumpViewTree());
    }

    private void dumpViewTree() {
        if (root == null) { log("view tree: root null"); return; }
        log("view tree root children=" + root.getChildCount());
        dumpViewRecursive(root, 0);
    }

    private void dumpViewRecursive(View view, int depth) {
        if (view == null) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < depth; i++) sb.append("| ");
        sb.append(view.getClass().getSimpleName())
                .append(" vis=").append(view.getVisibility())
                .append(" l=").append(view.getLeft()).append(" t=").append(view.getTop())
                .append(" w=").append(view.getWidth()).append(" h=").append(view.getHeight())
                .append(" a=").append(view.getAlpha());
        if (view.getBackground() != null) {
            sb.append(" bg=").append(view.getBackground().getClass().getSimpleName());
        }
        log("view: " + sb);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                dumpViewRecursive(group.getChildAt(i), depth + 1);
            }
        }
    }


    /** 交换确认后把新主任务 leash 完全复位：position/matrix/alpha/crop，避免副格残留变换把画面顶到主区上方。 */
    private void resetMainTaskLeash(int taskId) {
        if (taskId < 0) return;
        try {
            Object organizer = shellOrganizer();
            if (organizer == null) return;
            Object leash = ShellCompat.taskLeash(organizer, taskId);
            if (leash == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                return;
            }
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            try {
                XposedHelpers.callMethod(tx, "setPosition",
                        new Class<?>[]{Class.forName("android.view.SurfaceControl"),
                                float.class, float.class}, leash, 0f, 0f);
                XposedHelpers.callMethod(tx, "setMatrix",
                        new Class<?>[]{Class.forName("android.view.SurfaceControl"),
                                float.class, float.class, float.class, float.class},
                        leash, 1f, 0f, 0f, 1f);
                XposedHelpers.callMethod(tx, "setAlpha",
                        new Class<?>[]{Class.forName("android.view.SurfaceControl"),
                                float.class}, leash, 1f);
                XposedHelpers.callMethod(tx, "setCrop",
                        new Class<?>[]{Class.forName("android.view.SurfaceControl"),
                                android.graphics.Rect.class}, leash, null);
                XposedHelpers.callMethod(tx, "apply");
            } finally {
                try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {}
            }
            log("main task leash reset task=" + taskId);
        } catch (Throwable error) {
            log("reset main task leash failed task=" + taskId + ": " + error);
        }
    }

    private void launchQuick(QuickApp entry) {
        if (entry == null || entry.component == null || scene != ACTIVE
                || promotion != null || transferBusy) return;
        if (!workspaceOptions.quickAppOpenInSide) {
            // 开关关闭：100% 保持原逻辑（先升已有副格任务，否则主屏启动）。
            if (promoteRunningQuick(entry)) return;
            launchQuickFallbackMain(quickLaunchIntent(entry), entry.label);
            return;
        }
        if (mainSideAnimating || quickLaunchRouting) return;
        if (promoteRunningQuick(entry)) return;
        final Intent launch = quickLaunchIntent(entry);
        final long epoch = sceneEpoch;
        quickLaunchRouting = true;
        if (!executeOnShell(() -> {
            LiveTask mainTask = null;
            boolean probeFailed = false;
            try {
                mainTask = findMainTask();
            } catch (Throwable error) {
                probeFailed = true;
                log("top shortcut main probe failed: " + error);
            }
            final LiveTask task = mainTask;
            final boolean failed = probeFailed;
            main.post(() -> resolveQuickLaunch(epoch, entry, launch, task, failed));
        })) {
            quickLaunchRouting = false;
            launchQuickFallbackMain(launch, entry.label);
        }
    }

    private Intent quickLaunchIntent(QuickApp entry) {
        return new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(entry.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
    }

    private boolean promoteRunningQuick(QuickApp entry) {
        for (Slot slot : slots) {
            if (slot.index > SLOT_MAIN && sideTaskMatchesEntry(slot, currentUserId(), entry.component)) {
                log("top shortcut promotes existing side task slot=" + slot.index);
                onSlotTapped(slot.index);
                return true;
            }
        }
        return false;
    }

    private void launchQuickFallbackMain(Intent launch, String label) {
        try {
            ctx.startActivity(launch);
            log("top shortcut launch main " + (launch.getComponent() == null ? label
                    : launch.getComponent().flattenToShortString()));
            scheduleMainCropClear(1400L);
        } catch (Throwable error) {
            log("top shortcut launch failed: " + error);
            android.widget.Toast.makeText(ctx, "无法打开 " + label,
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /** 主线程：依据 Shell 查得的主屏状态决定是否落副格。 */
    private void resolveQuickLaunch(long epoch, QuickApp entry, Intent launch, LiveTask mainTask,
            boolean probeFailed) {
        boolean keepRouting = false;
        try {
            if (scene != ACTIVE || sceneEpoch != epoch) return;
            QuickAppLaunchPolicy.MainState state = probeFailed
                    ? QuickAppLaunchPolicy.MainState.UNKNOWN
                    : mainTask == null ? QuickAppLaunchPolicy.MainState.EMPTY
                    : QuickAppLaunchPolicy.MainState.PRESENT;
            boolean sameAsMain = state == QuickAppLaunchPolicy.MainState.PRESENT
                    && entry.component.getPackageName() != null
                    && entry.component.getPackageName().equals(mainTask.pkg);
            Slot empty = state == QuickAppLaunchPolicy.MainState.PRESENT && !sameAsMain
                    ? firstEmptyQuickSideSlot() : null;
            if (state == QuickAppLaunchPolicy.MainState.PRESENT && !sameAsMain
                    && sideScrolling && empty == null) {
                // beta54（2B）：无限小窗不应回主屏；先申请尾部空副格并短等其创建，再平滑上滑+中心放大。
                if (pendingSideView == null) appendSideRow();
                keepRouting = awaitQuickAppendedSideSlot(entry, launch, epoch, 0);
                return;
            }
            QuickAppLaunchPolicy.Action action = QuickAppLaunchPolicy.decide(true, false, false,
                    state, sameAsMain, empty != null);
            switch (action) {
                case NOTICE_ALREADY_MAIN:
                    log("top shortcut already in main: " + entry.component.flattenToShortString());
                    android.widget.Toast.makeText(ctx, "该应用已在主区显示，请直接使用主区",
                            android.widget.Toast.LENGTH_SHORT).show();
                    break;
                case LAUNCH_SIDE:
                    if (empty == null) { launchQuickFallbackMain(launch, entry.label); break; }
                    log("top shortcut launch side slot=" + empty.index + " "
                            + entry.component.flattenToShortString());
                    keepRouting = launchQuickIntoSideSlot(empty, launch, entry.label, epoch);
                    break;
                case FALLBACK_MAIN:
                    log("top shortcut fallback to main: no empty side slot");
                    launchQuickFallbackMain(launch, entry.label);
                    break;
                case LAUNCH_MAIN:
                    if (probeFailed) log("top shortcut main probe failed; fallback to main launch");
                    launchQuickFallbackMain(launch, entry.label);
                    break;
                default:
                    launchQuickFallbackMain(launch, entry.label);
                    break;
            }
        } finally {
            if (!keepRouting) quickLaunchRouting = false;
        }
    }

    /** 无限小窗按 sideOrder 取第一个可用空槽；固定格按 1..cellCount 取。 */
    private Slot firstEmptyQuickSideSlot() {
        if (sideScrolling && !sideOrder.isEmpty()) {
            for (Slot slot : sideOrder) {
                if (slot == null || slot.index <= SLOT_MAIN || slot.index == SLOT_TOP) continue;
                if (!QuickAppLaunchPolicy.sideSlotUsable(slot.occupied, slot.parked,
                        slot.launching, slot.promoting, slot.frozen, slot.view != null)) continue;
                return slot;
            }
            return null;
        }
        int capacity = Math.min(layout.cellCount, slots.length - 1);
        for (int i = 1; i <= capacity; i++) {
            if (i == SLOT_TOP) continue;
            Slot slot = slots[i];
            if (slot == null) continue;
            if (!QuickAppLaunchPolicy.sideSlotUsable(slot.occupied, slot.parked,
                    slot.launching, slot.promoting, slot.frozen, slot.view != null)) continue;
            return slot;
        }
        return null;
    }

    /**
     * 返回 true 表示仍在等副格表面就绪（quickLaunchRouting 仍由本路径持有）。
     * 视口外的空副格先滚入可见视口，再等 mSurfaceCreated 作为启动前提。
     */
    private boolean launchQuickIntoSideSlot(final Slot slot, final Intent launch, final String label,
            final long epoch) {
        if (slot == null || !isActive(slot)) return false;
        if (slot.sideRow >= 0) {
            int old = Math.round(sideOffset);
            int target = QuickAppLaunchPolicy.targetScrollRow(old, slot.sideRow,
                    layout.cellCount, maxSideOffset());
            if (!sideRowInPlace(slot) || Math.abs(sideOffset - target) > 0.01f) {
                // beta54：彻底去掉瞬间硬跳；复用既有 animateSideOffset 平滑滚入，再 commit + 等表面 + 中心放大。
                cancelSideAnimator(); recycleSideVelocity(); sideArmed = sideCaptured = false;
                sideScrollCancelled = () -> quickLaunchRouting = false;
                log("quick side zoom scroll start from=" + old + " to=" + target
                        + " row=" + slot.sideRow);
                animateSideOffset(target, Math.min(320L, 210L + 40L * Math.abs(target - old)), () -> {
                    if (scene != ACTIVE || sceneEpoch != epoch || !isActive(slot)) {
                        quickLaunchRouting = false; return;
                    }
                    commitSideScrollPosition();
                    log("quick side zoom scroll settled row=" + (int) sideOffset
                            + " slot=" + slot.index);
                    awaitQuickSideSurface(slot, launch, label, epoch, 0);
                });
                return true; // quickLaunchRouting 由本路径继续持有到 awaitQuickSideSurface 完成
            }
        }
        return awaitQuickSideSurface(slot, launch, label, epoch, 0);
    }

    /** beta54（2B）：无限小窗尾部空槽尚未建好时的短等待（25ms×24≈600ms）。返回 true=仍在等。 */
    private boolean awaitQuickAppendedSideSlot(final QuickApp entry, final Intent launch,
            final long epoch, int attempt) {
        if (scene != ACTIVE || sceneEpoch != epoch) { quickLaunchRouting = false; return false; }
        Slot empty = firstEmptyQuickSideSlot();
        if (empty != null) return launchQuickIntoSideSlot(empty, launch, entry.label, epoch);
        if (attempt >= 24) {
            quickLaunchRouting = false;
            log("quick side append timeout; fallback to main launch");
            launchQuickFallbackMain(launch, entry.label);
            return false;
        }
        if (pendingSideView == null) appendSideRow();
        main.postDelayed(() -> awaitQuickAppendedSideSlot(entry, launch, epoch, attempt + 1), 25L);
        return true;
    }

    private boolean awaitQuickSideSurface(Slot slot, Intent launch, String label, long epoch,
            int attempt) {
        if (scene != ACTIVE || sceneEpoch != epoch || !isActive(slot)) {
            quickLaunchRouting = false;
            return false;
        }
        boolean created = false;
        try {
            created = Boolean.TRUE.equals(
                    XposedHelpers.getObjectField(slot.controller, "mSurfaceCreated"));
        } catch (Throwable unavailable) { created = false; }
        if (QuickAppLaunchPolicy.sideSurfaceReady(slot.sideRow, slot.sideShown,
                presentsSlot(slot), created)) {
            quickLaunchRouting = false;
            launchIntoSlot(slot.index, launch, label);
            return false;
        }
        if (attempt >= 24) {
            quickLaunchRouting = false;
            log("top shortcut side surface timeout; fallback to main launch");
            launchQuickFallbackMain(launch, label);
            return false;
        }
        main.postDelayed(() -> awaitQuickSideSurface(slot, launch, label, epoch, attempt + 1), 25L);
        return true;
    }

    private void openSettingsInMain() {
        if (scene != ACTIVE || promotion != null || transferBusy) return;
        for (Slot slot : slots) {
            if (slot.index > SLOT_MAIN && sideTaskMatchesUser(slot, currentUserId())
                    && "com.android.settings".equals(slot.pkg)) {
                onSlotTapped(slot.index);
                return;
            }
        }
        try {
            Intent settings = new Intent(android.provider.Settings.ACTION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            ctx.startActivity(settings);
            log("system settings launched in main");
        } catch (Throwable error) {
            log("system settings launch failed: " + error);
            android.widget.Toast.makeText(ctx, "无法打开系统设置",
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void beginWindowDrag(MotionEvent event) {
        if (isSideMotionRunning()) finishSideScroll();
        dragMoved = false;
        dragStartRawX = event.getRawX();
        dragStartRawY = event.getRawY();
        dragTarget = null;
    }

    private void updateWindowDrag(MotionEvent event) {
        float dx = event.getRawX() - dragStartRawX;
        float dy = event.getRawY() - dragStartRawY;
        if (!dragMoved && dx * dx + dy * dy < dp(10) * dp(10)) return;
        dragMoved = true;
        if (dragGhost == null) createDragGhost();
        if (dragGhost != null) {
            dragGhost.setX(event.getRawX() - dragGhost.getWidth() * 0.5f);
            dragGhost.setY(event.getRawY() - dragGhost.getHeight() * 0.5f);
        }
        Slot target = slotAtPoint(event.getRawX(), event.getRawY());
        if (target != dragTarget) {
            setDropHighlight(dragTarget, false);
            dragTarget = target;
            setDropHighlight(dragTarget, true);
        }
    }

    private void finishWindowDrag(MotionEvent event) {
        boolean cancelled = event.getActionMasked() == MotionEvent.ACTION_CANCEL;
        boolean moved = dragMoved;
        Slot target = slotAtPoint(event.getRawX(), event.getRawY());
        setDropHighlight(dragTarget, false);
        if (dragGhost != null) {
            root.removeView(dragGhost);
            dragGhost = null;
        }
        dragTarget = null;
        if (!moved || cancelled) return;
        if (target == null) {
            log("window drag ended outside side cells");
            return;
        }
        if (target.occupied) {
            log("window drag target occupied slot=" + target.index);
            android.widget.Toast.makeText(ctx, "请拖到空白副槽",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        log("window drag collect main into slot=" + target.index);
        captureMainIntoEmptySlot(target);
    }

    private void createDragGhost() {
        TextView ghost = new CapsuleLabel(ctx, 18f, 6f);
        ghost.setText("当前应用");
        ghost.setTextColor(HyperOsStyle.textPrimary(ctx));
        ghost.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f);
        ghost.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
        ghost.setGravity(Gravity.CENTER);
        ghost.setAlpha(0.92f);
        ghost.setElevation(1600f);
        ghost.setBackground(HyperOsStyle.glassPill(ctx, 18f, true));
        int width = dp(120), height = dp(56);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height);
        params.leftMargin = Math.round(dragStartRawX - width * 0.5f);
        params.topMargin = Math.round(dragStartRawY - height * 0.5f);
        root.addView(ghost, params);
        dragGhost = ghost;
        root.requestLayout();
    }

    private void setDropHighlight(Slot slot, boolean active) {
        if (slot == null || slot.hint == null) return;
        slot.hint.setScaleX(1f);
        slot.hint.setScaleY(1f);
        LiveSwapVisualLease.writeAlpha(slot.hint, 1f);
    }

    /** 将连续的壁纸底按转场租约分段，格缝也使用同一张壁纸。 */
    private int[] sideBackingBounds(int slotIndex) {
        if (layout.tabletLandscape) {
            int left = layout.cellBounds(slotIndex - 1)[0];
            int right = slotIndex < layout.cellCount ? layout.cellBounds(slotIndex)[0] : layout.width;
            return new int[]{left, layout.toolHeight, right, layout.topStrip};
        }
        int left = layout.mainOnRight ? 0 : layout.mainWidth;
        int top = slotIndex == 1 ? layout.topStrip : layout.cellBounds(slotIndex - 2)[3];
        int bottom = slotIndex == layout.cellCount
                ? layout.height : layout.cellBounds(slotIndex - 1)[3];
        return new int[]{left, top, left + layout.sideWidth, bottom};
    }

    private FrameLayout.LayoutParams sideBackingParams(int slotIndex) {
        int[] bounds = sideBackingBounds(slotIndex);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                bounds[2] - bounds[0], bounds[3] - bounds[1]);
        params.leftMargin = bounds[0];
        params.topMargin = bounds[1];
        return params;
    }

    private Slot slotAtPoint(float x, float y) {
        if (!isInSideViewport(x, y)) return null;
        for (Slot slot : slots) {
            if (slot.index <= SLOT_MAIN || slot.index >= CELL_SLOT_COUNT || slot.rect == null) continue;
            if (slot.sideRow >= 0 && !slot.sideShown) continue;
            if (x >= slot.rect[0] && x < slot.rect[2]
                    && y >= slot.rect[1] && y < slot.rect[3]) return slot;
        }
        return null;
    }

    private boolean canReceiveContentDrag() {
        return workspaceOptions.crossAppDrag && root != null && root.isShown() && zoomed
                && scene == ACTIVE && screenOn && !keyguardLocked && !suspendRequested;
    }

    static void observeContentTouch(MotionEvent event) {
        MiStepHost host = sInstance;
        if (host == null || !host.canReceiveContentDrag()) return;
        if (host.contentDrag != null) host.contentDrag.observePointer(event);
        if (host.portalSource == null) {
            if (event.getActionMasked() != MotionEvent.ACTION_DOWN) return;
            host.portalSource = new MiStepPortalSource(host.ctx, host.main, host::portalMain);
        }
        host.portalSource.observe(event);
    }

    private MiStepPortalSource.Main portalMain() {
        if (!canReceiveContentDrag() || !canMoveSideRows() || layout == null
                || topTransition != null || swapPreview != null) return null;
        try {
            Rect bounds = contentMainBounds(layout);
            if (bounds.isEmpty() || bounds.left < 0 || bounds.top < 0
                    || bounds.right > screenW || bounds.bottom > screenH) return null;
            LiveTask task = findMainTask();
            if (task == null || task.pkg == null || !supportsTaskUser(task.userId)) return null;
            return new MiStepPortalSource.Main(task.pkg, task.id, task.userId, sceneEpoch,
                    displayRotation, bounds, DeviceProfile.statusBarHeightPx(ctx), layout.mainScale);
        } catch (Exception unavailable) {
            return null;
        }
    }

    private void publishDragSourceUser() {
        int user = canReceiveContentDrag() ? currentUserId() : -1;
        if (user == lastDragSourceUser) return;
        if (user >= 0) {
            if (portalSource == null) portalSource = new MiStepPortalSource(ctx, main, this::portalMain);
            portalSource.register();
        }
        try {
            if (android.provider.Settings.Global.putInt(ctx.getContentResolver(),
                    MiStepAppContentSource.ACTIVE_USER_SETTING, user)) lastDragSourceUser = user;
        } catch (RuntimeException unavailable) {
            log("drag source setting unavailable");
        }
    }

    /** 顶部被置顶横窗占用时，分享栏改用独立 2017 层窗口，避免被任务层遮住。 */
    /** 拖拽提示直接显示在顶栏标题上；没有顶栏时忽略。 */
    private void showDragHint(String text) {
        MiStepTopBar bar = topBar;
        if (bar != null) bar.setDragHint(text);
    }

    private boolean separateShareRail() {
        return topFace && layout != null && !layout.tabletLandscape;
    }

    /** 主动框选主窗：只在用户点击/长按时截一次主区，仅用于拖拽与识字，不参与任何窗口兜底。 */
    private void openCrop() {
        if (scene != ACTIVE || layout == null || root == null || keyguardLocked) return;
        Rect region = cropRegion();
        if (region == null || region.isEmpty()) return;
        MiStepCropPanel.open(ctx, region, null);
    }

    private Rect cropRegion() {
        if (layout == null) return null;
        Rect bounds = contentMainBounds(layout);
        int top = Math.max(bounds.top, DeviceProfile.statusBarHeightPx(ctx));
        return new Rect(bounds.left, top, bounds.right, bounds.bottom);
    }

    private Rect contentShareRailBounds() {
        if (layout == null || root == null || root.getWidth() == 0 || layout.topStrip == 0) return null;
        if (!layout.tabletLandscape && topBar != null) {
            View rail = topBar.quickRailView();
            if (rail != null && rail.getWidth() > 0 && rail.getHeight() >= dp(32)) {
                return new Rect(rail.getLeft(), rail.getTop(), rail.getRight(), rail.getBottom());
            }
        }
        // 平板横屏的四格占满顶栏带，分享栏必须避让到工具条带，避免压住副格落点。
        int[] area = layout.shareRailBounds(dp(56));
        return new Rect(0, area[1], root.getWidth(), area[3]);
    }

    private int dragTargetUser(Slot slot) {
        if (slot == null || !slot.occupied || slot.parked || slot.frozen
                || slot.controller == null || slot.taskToken == null) return -1;
        try {
            if (!controllerOwns(slot, slot.taskId, slot.taskToken)) return -1;
            Object info = XposedHelpers.getObjectField(slot.controller, "mTaskInfo");
            int taskUser = XposedHelpers.getIntField(info, "userId");
            return supportsTaskUser(taskUser) ? taskUser : -1;
        } catch (Throwable unavailable) {
            return -1;
        }
    }

    private MiStepDragTarget contentDragTarget(float x, float y, String sourcePackage) {
        if (!canReceiveContentDrag() || !canMoveSideRows() || sideArmed || sideCaptured
                || isSideMotionRunning() || promotion != null || swapPreview != null
                || topTransition != null) return null;
        Slot slot = slotAtPoint(x, y);
        boolean direct = false;
        if (slot == null && layout.tabletLandscape) {
            // 平板横屏的 TOP 独立竖窗是已可见的真实任务，可直接作为跨应用拖拽目标。
            slot = tabletTopDragSlot(x, y);
            direct = slot != null;
        }
        if (slot == null || slot.launching || slot.closing || slot.promoting || slot.carrier
                || slot.nativeReleasePending || !slot.taskVisible || slot.windowMode != 6)
            return null;
        int targetUser = dragTargetUser(slot);
        if (targetUser < 0) return null;
        int[] rect = slot.rect;
        Rect rendered = new Rect(rect[0], rect[1], rect[2], rect[3]);
        Rect visible = new Rect(rendered);
        if (direct) {
            if (!visible.intersect(0, 0, screenW, screenH)) return null;
        } else if (!clipToSideViewport(visible)) return null;
        android.os.IBinder token = (android.os.IBinder) XposedHelpers.callMethod(slot.taskToken, "asBinder");
        MiStepDragTarget target = new MiStepDragTarget(token, slot.taskId, targetUser, sceneEpoch, slot.taskEpoch,
                displayRotation, rendered, visible, false);
        return direct ? target.direct(rendered) : target;
    }

    /** 平板横屏下命中的可见 TOP 竖窗；其它形态返回 null。 */
    private Slot tabletTopDragSlot(float x, float y) {
        if (layout == null || !layout.tabletLandscape) return null;
        Slot upper = slots[SLOT_TOP];
        if (upper == null) return null;
        if (!TabletTopDragPolicy.accepts(layout.tabletLandscape, upper.occupied, upper.parked,
                upper.frozen, upper.carrier, upper.closing, upper.promoting, upper.launching,
                upper.nativeReleasePending, upper.taskVisible, upper.windowMode,
                upper.controller != null, upper.taskToken != null)) return null;
        return TabletTopDragPolicy.contains(upper.rect, x, y) ? upper : null;
    }

    private Rect promoteContentDragTarget(MiStepDragTarget target) {
        for (Slot slot : slots) {
            if (slot.taskId == target.taskId() && slot.taskEpoch == target.binding()) {
                MiStepLayout predicted = makeAdaptiveLayout(layout.tabletLandscape
                        ? layout.mainOnRight : workspaceOptions.mainOnRightAfterSwap(layout.mainOnRight));
                swapWithMain(slot.index);
                if (promotion != null && promotion.taskId == target.taskId())
                    return contentMainBounds(predicted);
                break;
            }
        }
        return null;
    }

    private boolean isCurrentDragRecipient(MiStepDragTarget target, String pkg) {
        if (!canReceiveContentDrag() || !supportsTaskUser(target.user())
                || target.scene() != sceneEpoch || target.rotation() != displayRotation) return false;
        try {
            if (target.main()) {
                LiveTask task = findMainTask();
                return task != null && task.id == target.taskId() && pkg.equals(task.pkg)
                        && target.task().equals(XposedHelpers.callMethod(task.token, "asBinder"));
            }
            MiStepDragTarget current = contentDragTarget(target.visible().exactCenterX(),
                    target.visible().exactCenterY(), null);
            if (!target.equals(current)) return false;
            for (Slot slot : slots) {
                if (slot.taskId == target.taskId() && slot.taskEpoch == target.binding())
                    return pkg.equals(slot.pkg);
            }
        } catch (Exception unavailable) {
            return false;
        }
        return false;
    }

    private static Rect contentMainBounds(MiStepLayout geometry) {
        return new Rect(geometry.mainOffsetX, geometry.mainOffsetY,
                geometry.mainOffsetX + geometry.mainDispWidth,
                geometry.mainOffsetY + geometry.mainDispHeight);
    }

    private void confirmContentDragPromotion(Promotion ticket) {
        if (contentDrag == null || layout == null) return;
        Rect bounds = contentMainBounds(layout);
        if (bounds.left >= 0 && bounds.top >= 0 && bounds.right <= screenW && bounds.bottom <= screenH)
            contentDrag.promotionReady(ticket.taskId, ticket.sceneEpoch, ticket.bindingEpoch,
                    displayRotation, bounds);
    }

    private int dp(float value) {
        return Math.round(ctx.getResources().getDisplayMetrics().density * value);
    }

    private boolean presentsSlot(Slot slot) {
        if (slot.index == SLOT_TOP) return true;
        return slot.sideRow >= 0 ? slot.sideShown : slot.index < CELL_SLOT_COUNT;
    }

    private boolean canMoveSideRows() {
        return scene == ACTIVE && screenOn && !keyguardLocked && !workspaceEntering
                && !taskCellsCovered && !transferBusy && promotion == null && cellMotion == null
                && sideDismiss == null && carrierSlotIndex < 0;
    }

    private boolean isInSideViewport(float x, float y) {
        return layout != null && layout.sideViewportContains(x, y);
    }

    private Rect sideViewportBounds() {
        return new Rect(layout.sideViewportLeft, layout.sideViewportTop,
                layout.sideViewportRight, layout.sideViewportBottom);
    }

    private boolean trackSideScroll(MotionEvent event) {
        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            recycleSideVelocity();
            sideCaptured = false;
            sideDownX = event.getX();
            sideDownY = event.getY();
            sideLastPosition = layout.tabletLandscape ? sideDownX : sideDownY;
            sideArmed = sideScrolling && canMoveSideRows()
                    && (maxSideOffset() > 0 || isSideMotionRunning())
                    && isInSideViewport(sideDownX, sideDownY);
            if (sideArmed) {
                sideVelocity = android.view.VelocityTracker.obtain();
                if (isSideMotionRunning()) {
                    if (!sideCompacting && !sideDesktopRevealing) cancelSideAnimator();
                    sideCaptured = true;
                    cancelAllSideLaunchPops();
                }
                sideVelocity.addMovement(event);
            }
            return sideCaptured;
        }
        if (!sideArmed && !sideCaptured) return false;
        if (sideVelocity != null) sideVelocity.addMovement(event);
        if (!canMoveSideRows() || action == MotionEvent.ACTION_POINTER_DOWN
                || action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) {
            boolean consumed = sideCaptured;
            int velocity = 0;
            if (consumed && action == MotionEvent.ACTION_UP && sideVelocity != null) {
                ViewConfiguration config = ViewConfiguration.get(ctx);
                sideVelocity.computeCurrentVelocity(1000, config.getScaledMaximumFlingVelocity());
                int pointer = event.getPointerId(0);
                float pixelsPerSecond = -(layout.tabletLandscape
                        ? sideVelocity.getXVelocity(pointer) : sideVelocity.getYVelocity(pointer));
                if (Math.abs(pixelsPerSecond) >= config.getScaledMinimumFlingVelocity())
                    velocity = Math.round(pixelsPerSecond);
            }
            sideArmed = sideCaptured = false;
            recycleSideVelocity();
            if (!consumed && compactPending) requestCompaction();
            if (consumed && !sideCompacting && !sideDesktopRevealing) {
                if (canMoveSideRows()) {
                    if (!flingSideRows(velocity)) settleSideScroll();
                }
                else finishSideScroll();
            }
            return consumed;
        }
        if (sideCompacting || sideDesktopRevealing) return sideCaptured;
        if (action != MotionEvent.ACTION_MOVE) return sideCaptured;
        boolean horizontal = layout.tabletLandscape;
        float position = horizontal ? event.getX() : event.getY();
        if (!sideCaptured) {
            float dx = event.getX() - sideDownX;
            float dy = event.getY() - sideDownY;
            float along = horizontal ? dx : dy;
            float across = horizontal ? dy : dx;
            int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
            if (Math.max(Math.abs(along), Math.abs(across)) <= slop) return false;
            sideArmed = false;
            if (Math.abs(along) <= Math.abs(across)) {
                recycleSideVelocity();
                return false;
            }
            sideCaptured = true;
            cancelAllSideLaunchPops();
            sideLastPosition = (horizontal ? sideDownX : sideDownY) + Math.copySign(slop, along);
        }
        setSideOffset(sideOffset + (sideLastPosition - position) / sidePitch());
        sideLastPosition = position;
        return true;
    }

    private float sidePitch() {
        return layout.sideScrollPitch();
    }

    private int maxSideOffset() {
        int rows = layout.cellCount;
        for (int i = sideOrder.size() - 1; i >= 0; i--) {
            Slot slot = sideOrder.get(i);
            if (slot.occupied || slot.launching || slot.promoting) {
                // Include one ready empty row after the final task.
                rows = Math.max(rows, Math.min(sideOrder.size(), i + 2));
                break;
            }
        }
        return rows - layout.cellCount;
    }

    private void setSideOffset(float offset) {
        float next = Math.min(maxSideOffset(), Math.max(0f, offset));
        if (next == sideOffset) return;
        sideOffset = next;
        layoutSideViewport(false);
    }

    private Runnable sideScrollCancelled;

    /** beta55（任务3）：取消滚动动画时安全释放快捷栏路由，防止 quickLaunchRouting 永久卡死。 */
    private void releaseSideScrollCancelled() {
        Runnable onCancel = sideScrollCancelled;
        sideScrollCancelled = null;
        if (onCancel != null) onCancel.run();
    }

    private void cancelSideAnimator() {
        boolean wasCompacting = sideCompacting;
        android.animation.ValueAnimator animator = sideScrollAnimator;
        sideScrollAnimator = null;
        if (animator != null) animator.cancel();
        if (sideFlingFrame != null) {
            if (root != null) root.removeCallbacks(sideFlingFrame);
            sideFlingFrame = null;
            sideFling.forceFinished(true);
        }
        sideCompacting = false;
        sideCompactionShift.clear();
        if (wasCompacting) completeSideCompactionBackdrop(root);
        if (sideDesktopRevealing) {
            sideDesktopRevealing = false;
            ++sideRevealGeneration;
        }
        releaseSideScrollCancelled();
    }

    private boolean isSideMotionRunning() {
        return sideScrollAnimator != null || sideFlingFrame != null || sideDesktopRevealing;
    }

    private void recycleSideVelocity() {
        if (sideVelocity != null) {
            sideVelocity.recycle();
            sideVelocity = null;
        }
    }

    private boolean flingSideRows(int velocity) {
        final int start = Math.round(sideOffset * sidePitch());
        final int end = Math.round(maxSideOffset() * sidePitch());
        if (velocity == 0 || root == null || end <= 0 || (velocity < 0 && start <= 0)
                || (velocity > 0 && start >= end)
                || !android.animation.ValueAnimator.areAnimatorsEnabled()) return false;
        cancelSideAnimator();
        if (sideFling == null) sideFling = new android.widget.OverScroller(ctx);
        sideFling.fling(0, start, 0, velocity, 0, 0, 0, end);
        final FrameLayout host = root;
        final long epoch = sceneEpoch;
        sideFlingFrame = new Runnable() {
            @Override public void run() {
                if (sideFlingFrame != this) return;
                if (root != host || sceneEpoch != epoch || !canMoveSideRows()) {
                    finishSideScroll();
                    return;
                }
                if (sideFling.computeScrollOffset()) {
                    setSideOffset(sideFling.getCurrY() / sidePitch());
                    host.postOnAnimation(this);
                } else {
                    sideFlingFrame = null;
                    settleSideScroll();
                }
            }
        };
        log("side fling start offset=" + sideOffset + " velocity=" + velocity
                + " projected=" + (sideFling.getFinalY() / sidePitch()));
        host.postOnAnimation(sideFlingFrame);
        return true;
    }

    private void settleSideScroll() {
        final int target = Math.min(maxSideOffset(), Math.round(sideOffset));
        if (sideOffset == target || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            finishSideScroll();
            return;
        }
        animateSideOffset(target, 160L, this::finishSideScroll);
    }

    private void animateSideOffset(int target, long duration, Runnable done) {
        if (sideOffset == target || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            sideScrollCancelled = null;
            setSideOffset(target);
            done.run();
            return;
        }
        android.animation.ValueAnimator animator = android.animation.ValueAnimator.ofFloat(sideOffset, target);
        sideScrollAnimator = animator;
        animator.setDuration(duration);
        animator.setInterpolator(new android.view.animation.DecelerateInterpolator());
        animator.addUpdateListener(frame -> {
            if (sideScrollAnimator == animator && canMoveSideRows())
                setSideOffset((float) frame.getAnimatedValue());
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (sideScrollAnimator != animator) return;
                sideScrollAnimator = null;
                sideScrollCancelled = null;
                done.run();
            }
        });
        animator.start();
    }

    private void finishSideScroll() {
        boolean compacting = sideCompacting;
        cancelSideAnimator();
        recycleSideVelocity();
        sideArmed = sideCaptured = false;
        if (!sideScrolling && !compacting) return;
        commitSideScrollPosition();
        if (compacting) for (Slot slot : sideAttached) updateHint(slot);
        if (compactPending) requestCompaction();
    }

    private void commitSideScrollPosition() {
        if (sideScrolling) {
            sideOffset = Math.min(maxSideOffset(), Math.round(sideOffset));
            mapSideSlots((int) sideOffset);
            layoutSideViewport(false);
            syncSideViewportFocus();
        } else {
            layoutSideViewport(true);
        }
        publishDesktopSideTasks();
        log("side scroll settled row=" + (int) sideOffset + describeTasks());
    }

    private boolean sideRowInPlace(Slot slot) {
        return !sideCaptured && !isSideMotionRunning()
                && slot.index < CELL_SLOT_COUNT && slot.rect != null
                && slot.rect[0] >= layout.sideViewportLeft && slot.rect[2] <= layout.sideViewportRight
                && slot.rect[1] >= layout.sideViewportTop && slot.rect[3] <= layout.sideViewportBottom;
    }

    private void revealSideTaskForDesktop(Slot slot, android.os.Bundle binding) {
        final FrameLayout host = root;
        final int old = Math.round(sideOffset);
        final long epoch = sceneEpoch;
        final int target = Math.min(maxSideOffset(), Math.max(0,
                Math.min(slot.sideRow, Math.max(old, slot.sideRow - layout.cellCount + 1))));
        cancelSideAnimator();
        recycleSideVelocity();
        sideArmed = sideCaptured = false;
        sideDesktopRevealing = true;
        final long generation = ++sideRevealGeneration;
        log("desktop side reveal start task=" + slot.taskId + " from=" + sideOffset + " to=" + target);
        animateSideOffset(target, Math.min(430L, 235L + 45L * Math.abs(target - old)), () -> {
            if (root != host || generation != sideRevealGeneration || !sideDesktopRevealing) return;
            commitSideScrollPosition();
            Runnable afterFrame = () -> {
                if (root != host || generation != sideRevealGeneration || !sideDesktopRevealing) return;
                sideDesktopRevealing = false;
                if (sceneEpoch == epoch && scene == ACTIVE && sideRowInPlace(slot)) {
                    log("desktop side reveal committed row=" + (int) sideOffset + " task=" + slot.taskId);
                    preannounceDesktopLaunch(binding);
                }
                if (compactPending) requestCompaction();
            };
            if (host.isHardwareAccelerated() && host.isAttachedToWindow()
                    && host.getViewTreeObserver().isAlive()) {
                host.getViewTreeObserver().registerFrameCommitCallback(() -> main.post(afterFrame));
                host.invalidate();
                main.postDelayed(() -> {
                    if (root == host && generation == sideRevealGeneration && sideDesktopRevealing) {
                        sideDesktopRevealing = false;
                        log("desktop side reveal frame not committed task=" + slot.taskId);
                        if (compactPending) requestCompaction();
                    }
                }, 350L);
            } else host.postOnAnimation(afterFrame);
        });
    }

    /**
     * A Slot always owns the same TaskView, controller and listener. Only after scrolling
     * settles do the visible owners take the physical indices used by swaps.
     */
    private void mapSideSlots(int firstRow) {
        Slot[] mapped = slots.clone();
        int tail = sideOrder.size() == slots.length - 2 ? CELL_SLOT_COUNT : SLOT_COUNT;
        for (int i = 0; i < sideOrder.size(); i++) {
            Slot owner = sideOrder.get(i);
            owner.sideRow = i;
            int viewportRow = i - firstRow;
            if (tail == SLOT_TOP) tail++; // TOP is independent of the scrolling row.
            int position = viewportRow >= 0 && viewportRow < layout.cellCount
                    ? 1 + viewportRow : tail++;
            mapped[position] = owner;
        }
        for (int i = 1; i < mapped.length; i++) {
            mapped[i].position(i);
            syncSlotWindowState(mapped[i]);
        }
        slots = mapped;
    }

    private void layoutSideViewport(boolean all) {
        if (root == null || layout == null || sideOrder.isEmpty()) return;
        if (all) {
            ensureSideViewport();
            for (Slot slot : sideOrder) applySideRow(slot, sideOffset, sideScrolling);
            syncSideViewportFocus();
        } else {
            for (int i = sideAttached.size() - 1; i >= 0; i--) {
                Slot slot = sideAttached.get(i);
                if (!nearSideViewport(slot.sideRow, sideOffset) && !keepsOffscreenSideAlive(slot)) {
                    sideAttached.remove(i);
                    applySideRow(slot, sideOffset, false);
                }
            }
            for (Slot slot : sideOrder) {
                if (nearSideViewport(slot.sideRow, sideOffset) || keepsOffscreenSideAlive(slot))
                    applySideRow(slot, sideOffset, true);
            }
        }
        root.invalidate();
    }

    /** Keep near rows warm without letting a clipped activity or its dialog take focus. */
    private void syncSideViewportFocus() {
        final long epoch = sceneEpoch;
        executeOnShell(() -> {
            if (sceneEpoch != epoch || (scene != ACTIVE && scene != RESUMING)
                    || !screenOn || keyguardLocked) return;
            try {
                Object wct = null;
                int clipped = 0;
                for (Slot slot : slots) {
                    if (slot.sideRow < 0 || !slot.occupied || slot.parked || slot.promoting
                            || slot.launching || slot.closing || slot.frozen) continue;
                    final int id = slot.taskId;
                    final Object token = slot.taskToken;
                    if (token == null || !controllerOwns(slot, id, token)
                            || windowModeOf(currentOrganizedTaskInfo(slot, id, token)) != 6) continue;
                    if (wct == null) wct = Class.forName("android.window.WindowContainerTransaction")
                            .getDeclaredConstructor().newInstance();
                    boolean focusable = slot.sideShown;
                    XposedHelpers.callMethod(wct, "setFocusable", token, focusable);
                    if (!focusable) clipped++;
                }
                if (sceneEpoch == epoch && wct != null)
                    applyWct("side-viewport-focus-outside-" + clipped, wct);
            } catch (Throwable error) {
                log("side viewport focus update: " + error);
            }
        });
    }

    /** Reparent in the draw transaction when ViewRootImpl replaces the native host surface. */
    private void observeSideViewportRoot(View observedRoot) {
        try {
            Object viewRoot = XposedHelpers.callMethod(observedRoot, "getViewRootImpl");
            Class<?> callback = XposedHelpers.findClass(
                    "android.view.ViewRootImpl$SurfaceChangedCallback", viewRoot.getClass().getClassLoader());
            Object observer = Proxy.newProxyInstance(callback.getClassLoader(), new Class<?>[]{callback},
                    (proxy, method, args) -> {
                        String name = method.getName();
                        if (observedRoot == root && sideViewport != null && !sideViewportCrop.isEmpty()
                                && args != null && args.length == 1
                                && ("surfaceCreated".equals(name) || "surfaceReplaced".equals(name))) {
                            try {
                                if (XposedHelpers.callMethod(observedRoot, "getViewRootImpl") != viewRoot)
                                    return null;
                                stageSideViewport(args[0], liveHostRootSurface(), sideViewportCrop);
                            } catch (Throwable error) {
                                log("side viewport host refresh failed: " + error);
                            }
                        }
                        return null;
                    });
            XposedHelpers.callMethod(viewRoot, "addSurfaceChangedCallback", observer);
            log("side viewport host callback registered");
        } catch (Throwable error) {
            log("side viewport host callback unavailable: " + error);
        }
    }

    private void stageSideViewport(Object tx, Object host, Rect crop) {
        XposedHelpers.callMethod(tx, "reparent", sideViewport, host);
        XposedHelpers.callMethod(tx, "setLayer", sideViewport, -2);
        if (!WorkspaceEntryCubeGeometry.isCoupledCubeActive(
                layout != null && layout.tabletLandscape, workspaceAlpha)) {
            XposedHelpers.callMethod(tx, "setPosition", sideViewport, 0f, 0f);
            XposedHelpers.callMethod(tx, "setMatrix", sideViewport, 1f, 0f, 0f, 1f);
        }
        XposedHelpers.callMethod(tx, "setWindowCrop", sideViewport, crop);
        if (retainedResumeStaging()) XposedHelpers.callMethod(tx, "setAlpha", sideViewport, 0f);
        XposedHelpers.callMethod(tx, "show", sideViewport);
    }

    /** Fixed in display coordinates; SurfaceView may update its child position asynchronously. */
    private boolean ensureSideViewport() {
        Object tx = null;
        try {
            Object host = liveHostRootSurface();
            if (sideViewport == null
                    || !Boolean.TRUE.equals(XposedHelpers.callMethod(sideViewport, "isValid"))) {
                closeSurfaceObject(sideViewport, "release");
                Object builder = Class.forName("android.view.SurfaceControl$Builder")
                        .getDeclaredConstructor().newInstance();
                XposedHelpers.callMethod(builder, "setName", "MiStepSideViewport");
                XposedHelpers.callMethod(builder, "setParent", host);
                XposedHelpers.callMethod(builder, "setContainerLayer");
                sideViewport = XposedHelpers.callMethod(builder, "build");
                sideViewportCrop.setEmpty();
            }
            Rect crop = sideViewportBounds();
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            stageSideViewport(tx, host, crop);
            XposedHelpers.callMethod(tx, "apply");
            sideViewportCrop.set(crop);
            return true;
        } catch (Throwable error) {
            log("side viewport unavailable: " + error);
            return false;
        } finally { closeSurfaceObject(tx, "close"); }
    }

    private void attachSideViewport(Slot slot, Object surface) {
        Object viewport = sideViewport;
        if (surface == null || viewport == null || sideViewportCrop.isEmpty()
                || surface == slot.sideViewportSurface && viewport == slot.sideViewportParent) return;
        Object tx = null;
        try {
            if (!Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"))) return;
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(tx, "reparent", surface, viewport);
            XposedHelpers.callMethod(tx, "apply");
            slot.sideViewportSurface = surface;
            slot.sideViewportParent = viewport;
        } catch (Throwable error) { log("side viewport slot=" + slot.index + ": " + error); }
        finally { closeSurfaceObject(tx, "close"); }
    }

    private boolean nearSideViewport(int row, float offset) {
        int start = (int) Math.floor(offset);
        return row >= start - 2 && row < start + layout.cellCount + 3;
    }

    private boolean clipToSideViewport(Rect rect) {
        return rect.intersect(layout.sideViewportLeft, layout.sideViewportTop,
                layout.sideViewportRight, layout.sideViewportBottom);
    }

    private boolean keepsOffscreenSideAlive(Slot slot) {
        return slot != null && SideViewportKeepAlivePolicy.keepsOffscreenAlive(sideScrolling,
                slot.sideRow, slot.occupied, slot.launching, slot.promoting, slot.parked);
    }

    private void applySideRow(Slot slot, float offset, boolean scrolling) {
        Float shiftFrom = sideCompacting ? sideCompactionShift.get(slot) : null;
        if (shiftFrom != null) offset -= shiftFrom * (1f - sideCompactionProgress);
        int row = slot.sideRow - (int) Math.floor(offset);
        int[] rect = layout.sideScrollBounds(slot.sideRow, offset);
        boolean nearViewport = scrolling && nearSideViewport(slot.sideRow, offset);
        boolean fixedVisible = row >= 0 && row < layout.cellCount;
        boolean near = SideViewportKeepAlivePolicy.keepPrepared(scrolling, sideScrolling,
                slot.occupied, slot.launching, slot.promoting, slot.parked, nearViewport, fixedVisible);
        Rect crop = new Rect(rect[0], rect[1], rect[2], rect[3]);
        boolean shown = near && clipToSideViewport(crop);
        boolean changed = shown != slot.sideShown;
        boolean preparationChanged = near != slot.sidePrepared;
        boolean preparing = near && preparationChanged;
        slot.sideShown = shown;
        slot.sidePrepared = near;
        slot.rect = rect;
        if (near) {
            if (!sideAttached.contains(slot)) sideAttached.add(slot);
        } else {
            sideAttached.remove(slot);
        }
        if (shown) crop.offset(-rect[0], -rect[1]);
        else crop.setEmpty();
        if (near) attachSideViewport(slot, getSurfaceField(slot.controller, "mSurfaceControl"));
        placeSideView(slot.view, rect, crop);
        placeSideView(slot.hint, rect, crop);
        if (slot.view != null) {
            int visibility = near ? View.VISIBLE : View.INVISIBLE;
            if (slot.view.getVisibility() != visibility) slot.view.setVisibility(visibility);
        }
        if (changed || preparationChanged) updateHint(slot);
        if (preparing && slot.occupied) reapplyScale(slot);
        if (preparing && slot.occupied && !slot.taskVisible) {
            slot.visibilityRepair.reset();
            scheduleSideVisibilityRepair(slot, true);
        }
        updateTouchRegion(slot);
    }

    private void placeSideView(View view, int[] rect, Rect crop) {
        if (view == null) return;
        view.setX(rect[0]);
        view.setY(rect[1]);
        android.view.ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params != null && (params.width != rect[2] - rect[0] || params.height != rect[3] - rect[1])) {
            params.width = rect[2] - rect[0];
            params.height = rect[3] - rect[1];
            view.setLayoutParams(params);
        }
        view.setClipBounds(crop);
    }

    /** All busy operations retain their physical slots until their final frame. */
    private boolean compactScrollingSideRows() {
        final boolean enabled = workspaceOptions.scrollSideTasks;
        if (!enabled && sideOrder.isEmpty()) return false;
        if (slots[1].view == null || slots[SLOT_TOP].view == null) return true;
        if (!ensureSideViewport()) return true;
        if (sideOrder.isEmpty()) {
            int capacity = DeviceProfile.isTablet(ctx) ? MiStepLayout.MAX_CELL_COUNT : layout.cellCount;
            for (int i = 1; i <= capacity; i++) sideOrder.add(slots[i]);
        }
        final boolean wasScrolling = sideScrolling;
        final float previousOffset = sideOffset;
        final int requestedRow = Math.round(wasScrolling ? previousOffset : savedSideOffset);
        final Slot anchor = sideOrder.get(Math.min(sideOrder.size() - 1, requestedRow));
        java.util.List<Rect> oldHintRects = new java.util.ArrayList<>();
        for (Slot s : slots) {
            if (s.index <= SLOT_MAIN || s.occupied || s.sideRow < 0
                    || !nearSideViewport(s.sideRow, previousOffset)) continue;
            Rect r = new Rect();
            int[] b = layout.sideScrollBounds(s.sideRow, previousOffset);
            r.set(b[0], b[1], b[2], b[3]);
            if (Rect.intersects(r, sideViewportBounds()) && !r.isEmpty()) oldHintRects.add(r);
        }
        // Once created, these rows keep their TaskViews across the toggle. Fixed
        // mode compacts the current physical cells and keeps the other rows parked.
        final int rowCount = enabled ? sideOrder.size() : layout.cellCount;
        sideOrder.subList(0, rowCount).sort((a, b) -> Boolean.compare(b.occupied, a.occupied));
        sideScrolling = enabled;
        if (enabled) {
            int anchorRow = anchor.occupied ? sideOrder.indexOf(anchor) : requestedRow;
            sideOffset = Math.min(maxSideOffset(), anchorRow);
        } else {
            if (wasScrolling || anchor.occupied)
                savedSideOffset = anchor.occupied ? sideOrder.indexOf(anchor) : requestedRow;
            sideOffset = 0;
        }
        if (wasScrolling == enabled && canMoveSideRows()
                && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            for (int i = 0; i < rowCount; i++) {
                Slot slot = sideOrder.get(i);
                float delta = (slot.sideRow - previousOffset) - (i - sideOffset);
                if (slot.occupied && delta != 0f && (!enabled
                        || nearSideViewport(slot.sideRow, previousOffset)
                        || nearSideViewport(i, sideOffset))) sideCompactionShift.put(slot, delta);
            }
        }
        mapSideSlots((int) sideOffset);
        if (!sideCompactionShift.isEmpty()) {
            java.util.List<Rect> union = new java.util.ArrayList<>(oldHintRects);
            for (Slot s : slots) {
                if (s.index <= SLOT_MAIN || s.occupied || s.sideRow < 0
                        || !nearSideViewport(s.sideRow, sideOffset)) continue;
                Rect r = new Rect();
                int[] b = layout.sideScrollBounds(s.sideRow, sideOffset);
                r.set(b[0], b[1], b[2], b[3]);
                if (Rect.intersects(r, sideViewportBounds()) && !r.isEmpty() && !union.contains(r)) union.add(r);
            }
            if (sideCompactionHintRects.isEmpty()) sideCompactionHintRects.addAll(union);
            animateSideCompaction();
        } else layoutSideViewport(true);
        Slot last = sideOrder.get(sideOrder.size() - 1);
        if (enabled && last.occupied) appendSideRow();
        return true;
    }

    /** Keep each original SurfaceView in motion while its row fills the gap. */
    private void animateSideCompaction() {
        cancelAllSideLaunchPops();
        final FrameLayout host = root;
        final long epoch = sceneEpoch;
        sideCompacting = true;
        sideCompactionProgress = 0f;
        beginSideCompactionBackdrop(host);
        for (Slot row : sideOrder) {
            applySideRow(row, sideOffset, sideScrolling);
            if (!row.occupied) updateHint(row);
        }
        android.animation.ValueAnimator animation = android.animation.ValueAnimator.ofFloat(0f, 1f);
        sideScrollAnimator = animation;
        animation.setDuration(240L);
        animation.setInterpolator(new android.view.animation.PathInterpolator(.22f, .7f, .12f, 1f));
        animation.addUpdateListener(frame -> {
            if (sideScrollAnimator != animation || root != host || sceneEpoch != epoch) return;
            sideCompactionProgress = (float) frame.getAnimatedValue();
            for (Slot slot : sideCompactionShift.keySet()) applySideRow(slot, sideOffset, sideScrolling);
            host.invalidate();
        });
        animation.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animator) {
                if (sideScrollAnimator != animation) return;
                finishSideScroll();
                log("side compaction settled");
            }
        });
        log("side compaction start moving=" + sideCompactionShift.size());
        animation.start();
    }

    /** Host 底层 '+' 保护：只在真实 TaskView 之下，随补位动画起止同帧挂载/释放。 */
    private void beginSideCompactionBackdrop(FrameLayout host) {
        if (sideCompactionBackdrop != null || !sideCompactionLeases.isEmpty()
                || host == null || wallpaperBackdrop == null || wallpaperBackdrop.isRecycled()
                || layout == null || sideCompactionHintRects.isEmpty() || !ensureSideViewport()) return;
        try {
            // 与 animateCellMoves 一致：底板裁切覆盖 [mainWidth..width] 含 6px 主副缝，
            // 避免补位 240ms 期间侧格 backing 被托管隐藏后，缝隙透出未模糊桌面。
            Rect strip = liveSideStrip(layout);
            sideCompactionBackdrop = MiStepLiveBackdrop.create(liveHostRootSurface(), wallpaperBackdrop,
                    screenW, screenH, strip, strip,
                    this::drawSideCompactionHints, MiStepHost::log);
        } catch (Throwable error) {
            log("side compaction live backdrop skipped: " + error);
            sideCompactionBackdrop = null;
            return;
        }
        for (int i = 1; i < CELL_SLOT_COUNT; i++) {
            if (i >= slots.length) break;
            sideCompactionLeases.add(new LiveSwapVisualLease(sideBackingViews[i], slots[i].hint));
        }
    }

    private void drawSideCompactionHints(android.graphics.Canvas canvas) {
        canvas.drawColor(HyperOsStyle.topWallpaperTint(ctx));
        if (wallpaperBackdrop == null || layout == null) return;
        int outer = canvas.save();
        try {
            canvas.scale((float) wallpaperBackdrop.getWidth() / layout.width,
                    (float) wallpaperBackdrop.getHeight() / layout.height);
            android.graphics.Paint plus = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            int color = HyperOsStyle.textSecondary(ctx);
            Rect viewport = sideViewportBounds();
            int vp = canvas.save();
            canvas.clipRect(viewport);
            try {
            for (Rect r : sideCompactionHintRects) {
                int saved = canvas.save();
                try {
                    // 原始完整格子坐标绘制，仅由外层 viewport 裁剪，避免半截空格的 '+' 偏心。
                    canvas.clipRect(r);
                    canvas.translate(r.left, r.top);
                    drawEmptyCellPlus(canvas, r.width(), r.height(), color, plus);
                } finally { canvas.restoreToCount(saved); }
            }
            } finally { canvas.restoreToCount(vp); }
        } finally { canvas.restoreToCount(outer); }
    }

    private void completeSideCompactionBackdrop(FrameLayout host) {
        boolean had = sideCompactionBackdrop != null || !sideCompactionLeases.isEmpty();
        for (LiveSwapVisualLease lease : sideCompactionLeases) lease.restore();
        sideCompactionLeases.clear();
        MiStepLiveBackdrop retiring = sideCompactionBackdrop;
        sideCompactionBackdrop = null;
        if (had) {
            // 与 '+' 可见性恢复同一主线程帧：先释放托管，再让旧的 Host draw 删底层。
            for (Slot slot : slots) if (slot.index > SLOT_MAIN) updateHint(slot);
            if (retiring != null) retiring.closeAfterFrame(host);
        }
        sideCompactionHintRects.clear();
    }

    private void appendSideRow() {
        if (pendingSideView != null) return;
        final Object request = new Object();
        pendingSideView = request;
        try {
            ShellCompat.createTaskView(factory, ctx, executor, taskView ->
                    main.post(() -> finishAppendingSideRow(request, taskView)));
        } catch (Throwable error) {
            pendingSideView = null;
            log("add side row TaskView: " + error);
            return;
        }
        main.postDelayed(() -> {
            if (pendingSideView != request) return;
            pendingSideView = null;
            log("add side row TaskView: callback timed out");
        }, LAUNCH_TIMEOUT_MS);
    }

    private void finishAppendingSideRow(Object request, Object taskView) {
        if (pendingSideView != request || root == null || sInstance != this) {
            releaseUnattachedSideView(taskView);
            return;
        }
        pendingSideView = null;
        Slot[] existing = slots;
        Slot owner = new Slot(existing.length);
        owner.sideRow = sideOrder.size();
        Slot[] expanded = java.util.Arrays.copyOf(existing, existing.length + 1);
        expanded[owner.index] = owner;
        sideOrder.add(owner);
        slots = expanded;
        if (onTaskViewCreated(owner, taskView, false)) {
            requestCompaction();
            return;
        }
        sideOrder.remove(owner);
        sideAttached.remove(owner);
        slots = existing;
        if (owner.hint != null) sideInputViewport.removeView(owner.hint);
        if (owner.view != null) sideInputViewport.removeView(owner.view);
        releaseUnattachedSideView(taskView);
    }

    private void releaseUnattachedSideView(Object taskView) {
        try { XposedHelpers.callMethod(taskView, "release"); }
        catch (Throwable error) { log("unused side TaskView release: " + error); }
    }

    private void removeCellBackground(Slot slot) {
        Object background = slot.cellBackground;
        slot.cellBackground = null;
        slot.cellBackgroundParent = null;
        if (background == null) return;
        destroyCellSurface(background);
    }

    private void destroyCellSurface(Object background) {
        Object transaction = null;
        try {
            transaction = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(transaction, "remove", background);
            XposedHelpers.callMethod(transaction, "apply");
        } catch (Throwable failure) {
            log("cell backing cleanup failed: " + failure);
        } finally {
            closeSurfaceObject(transaction, "close");
            closeSurfaceObject(background, "release");
        }
    }

    private void closeSurfaceObject(Object object, String method) {
        if (object == null) return;
        try {
            XposedHelpers.callMethod(object, method);
        } catch (Throwable failure) {
            log("cell backing " + method + " failed: " + failure);
        }
    }

    private int slotIndexOfView(View view) {
        for (Slot s : slots) {
            if (s.view == view) {
                return s.index;
            }
        }
        return -1;
    }

    private void applyRect(Slot slot) {
        if (slot.sideRow >= 0) {
            applySideRow(slot, sideScrolling ? sideOffset : 0f, sideScrolling);
            return;
        }
        if (slot.rect == null) {
            return;
        }
        if (slot.view != null) {
            slot.view.setX(slot.rect[0]);
            slot.view.setY(slot.rect[1]);
            if (slot.view.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) slot.view.getLayoutParams();
                lp.width = slot.rect[2] - slot.rect[0];
                lp.height = slot.rect[3] - slot.rect[1];
                slot.view.setLayoutParams(lp);
            }
            if (slot.index != SLOT_TOP)
                slot.view.setClipBounds(new Rect(0, 0,
                        slot.rect[2] - slot.rect[0], slot.rect[3] - slot.rect[1]));
        }
        if (slot.hint != null) {
            boolean paneLocal=slot.index==SLOT_TOP;
            slot.hint.setX(paneLocal?0:slot.rect[0]);
            slot.hint.setY(paneLocal?0:slot.rect[1]);
            if (slot.hint.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) slot.hint.getLayoutParams();
                lp.width = paneLocal?-1:slot.rect[2] - slot.rect[0];
                lp.height = paneLocal?-1:slot.rect[3] - slot.rect[1];
                slot.hint.setLayoutParams(lp);
            }
        }
        ensureCellBackground(slot);
    }

    private void moveMainFromHeader(boolean right) {
        if (scene != ACTIVE || !zoomed || !screenOn || keyguardLocked || workspaceEntering
                || root == null || layout == null || mainOnRight == right
                || promotion != null || transferBusy || liveSwapInputBlocked || swapPreview != null
                || cellMovePreview != null || cellMotion != null || sideDismiss != null
                || mainSideAnimating
                || sideCompacting || carrierSlotIndex >= 0 || topTransition != null
                || topSelectionPending || (topFace && !layout.tabletLandscape)
                || (topRoll != null && topRoll.rolling())) return;
        if (sideArmed || sideCaptured || isSideMotionRunning()) finishSideScroll();
        setMainSide(right);
    }

    /**
     * Exchange the whole main/side orientation. The official layout keeps the two
     * windows anchored to opposite edges, so the shrinking and growing panes share a
     * moving divider instead of crossing through each other's centre.
     */
    private void setMainSide(boolean right) {
        if (layout != null && mainOnRight == right) return;
        if (root != null && layout != null && !layout.tabletLandscape && scene == ACTIVE
                && !workspaceEntering && !mainSideAnimating
                && android.animation.ValueAnimator.areAnimatorsEnabled()
                && promotion == null && !transferBusy && cellMotion == null && !sideCompacting
                && sideDismiss == null && carrierSlotIndex < 0 && topTransition == null
                && !topSelectionPending && !(topFace && !layout.tabletLandscape)) {
            animateMainSide(right);
            return;
        }
        try {
            applyMainLayout(makeAdaptiveLayout(right));
            // Reopening from the opposite corner prepares Host geometry first.
            // The entry frame gate owns its animated zoom; an early steady write
            // would shrink the real main task before the backdrop is drawable.
            if (root != null && scene == ACTIVE && !workspaceEntering) writeZoom(true);
        } catch (Throwable error) {
            log("main side switch failed: " + error);
        }
    }

    /** 顶栏 ←/→：280ms 真实主屏横移 + 副格横穿 + 顶栏同拍镜像 + 物理壁纸底层。 */
    private void animateMainSide(boolean right) {
        if (mainSideAnimating || root == null || layout == null) return;
        cancelAllSideLaunchPops();
        final MiStepLayout oldLayout = layout;
        final MiStepLayout target;
        try {
            target = makeAdaptiveLayout(right);
        } catch (Throwable error) {
            log("main side switch layout unavailable: " + error);
            setMainSideInstant(right);
            return;
        }
        final Object animOwner = new Object();
        mainSideAnimOwner = animOwner;
        final boolean[] finished = {false};
        final java.util.List<Slot> moving = new java.util.ArrayList<>();
        final java.util.List<Float> baseX = new java.util.ArrayList<>();
        // 与副格实际平移 target.cellX - oldLayout.cellX 完全一致（含 6px 缝），不再用 liveSideStrip 的左缘。
        final float viewportDx = target.sideViewportLeft - oldLayout.sideViewportLeft;
        final Rect startViewportCrop = sideViewportCrop.isEmpty() ? null : new Rect(sideViewportCrop);
        for (int i = 1; i < slots.length; i++) {
            if (i == SLOT_TOP) continue;
            Slot slot = slots[i];
            if (slot == null || !slot.occupied || slot.parked || !canRender(slot) || slot.view == null) continue;
            if (!presentsSlot(slot)) continue;
            float from = slot.rect == null ? 0f : slot.rect[0];
            float to = sideCellLeft(target, slot);
            if (Math.abs(to - from) < 0.5f) continue;
            moving.add(slot);
            baseX.add(slot.view.getTranslationX());
        }
        if (!setLiveSwapInputBlocked(true)) {
            setMainSideInstant(right);
            return;
        }
        mainSideAnimating = true;
        mainSideMoving.clear();
        mainSideBaseX.clear();
        mainSideMoving.addAll(moving);
        mainSideBaseX.addAll(baseX);
        MiStepWorkspaceBackdrop.acquire(ctx, main, root.getWindowToken(), wallpaperBackdrop,
                screenW, screenH, canvas -> drawMainSideSwitchHints(canvas, oldLayout, target),
                backdrop -> {
                    if (!mainSideAnimating || scene != ACTIVE || root == null || layout != oldLayout
                            || backdrop == null) {
                        if (backdrop != null) backdrop.close();
                        if (mainSideAnimating) finishMainSideSwitch(animOwner, oldLayout, right, false, moving, baseX, viewportDx, startViewportCrop, finished);
                        return;
                    }
                    mainSideBackdrop = backdrop;
                    // 物理壁纸底层已 show() 挂载后再无缝接管：此刻才托管旧侧 hint 与侧格 backing。
                    for (int i = 1; i < slots.length; i++) {
                        if (i == SLOT_TOP) continue;
                        Slot slot = slots[i];
                        if (slot == null || !presentsSlot(slot)) continue;
                        View hint = slot.hint;
                        View backing = i < sideBackingViews.length ? sideBackingViews[i] : null;
                        if (hint == null && backing == null) continue;
                        mainSideLeases.add(new LiveSwapVisualLease(backing, hint));
                    }
                    startMainSideSwitch(animOwner, oldLayout, target, right, moving, baseX, viewportDx, startViewportCrop, finished);
                }, MiStepHost::log);
    }

    private float sideCellLeft(MiStepLayout target, Slot slot) {
        if (slot.sideRow >= 0)
            return target.sideScrollBounds(slot.sideRow, sideScrolling ? sideOffset : 0f)[0];
        return target.cellBounds(slot.index - 1)[0];
    }

    /**
     * 物理壁纸底层预画：先铺与静止态 sideBackingViews 相同的雾面底色，
     * 再把旧侧与目标侧可见空副格的 '+' 各自裁切到自己的 liveSideStrip 预画。
     * 起手交接时旧 '+' 纹丝不动，主屏滑过自然盖住旧 '+', 滑开自然露出新 '+'。
     */
    private void drawMainSideSwitchHints(android.graphics.Canvas canvas, MiStepLayout oldLayout,
            MiStepLayout target) {
        canvas.drawColor(HyperOsStyle.topWallpaperTint(ctx));
        if (wallpaperBackdrop == null || target == null) return;
        int outer = canvas.save();
        try {
            canvas.scale((float) wallpaperBackdrop.getWidth() / target.width,
                    (float) wallpaperBackdrop.getHeight() / target.height);
            int color = HyperOsStyle.textSecondary(ctx);
            android.graphics.Paint plus = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            if (oldLayout != null) drawMainSideSwitchHintsOnSide(canvas, oldLayout, color, plus, true);
            drawMainSideSwitchHintsOnSide(canvas, target, color, plus, false);
        } finally { canvas.restoreToCount(outer); }
    }

    /** 单侧预绘：遍历全部可见行（含滚动附加行），跳过 SLOT_TOP，裁切到该侧 liveSideStrip。 */
    private void drawMainSideSwitchHintsOnSide(android.graphics.Canvas canvas, MiStepLayout geometry,
            int color, android.graphics.Paint plus, boolean currentSide) {
        int saved = canvas.save();
        try {
            canvas.clipRect(liveSideStrip(geometry));
            for (int i = 1; i < slots.length; i++) {
                if (i == SLOT_TOP) continue;
                Slot slot = slots[i];
                if (slot == null || slot.occupied || slot.parked || slot.hint == null) continue;
                int[] b;
                if (slot.sideRow >= 0) {
                    b = geometry.sideScrollBounds(slot.sideRow, sideScrolling ? sideOffset : 0f);
                    boolean visible = currentSide
                            ? slot.sideShown : new Rect(b[0], b[1], b[2], b[3]).intersect(
                                    geometry.sideViewportLeft, geometry.sideViewportTop,
                                    geometry.sideViewportRight, geometry.sideViewportBottom);
                    if (!visible) continue;
                } else {
                    if (slot.index - 1 >= geometry.cellCount || slot.index < 1) continue;
                    b = geometry.cellBounds(slot.index - 1);
                    if (currentSide && !presentsSlot(slot)) continue;
                }
                int cellSave = canvas.save();
                try {
                    canvas.clipRect(b[0], b[1], b[2], b[3]);
                    canvas.translate(b[0], b[1]);
                    drawEmptyCellPlus(canvas, b[2] - b[0], b[3] - b[1], color, plus);
                } finally { canvas.restoreToCount(cellSave); }
            }
        } finally { canvas.restoreToCount(saved); }
    }

    private void startMainSideSwitch(Object owner, MiStepLayout oldLayout, MiStepLayout target,
            boolean right, java.util.List<Slot> moving, java.util.List<Float> baseX,
            float viewportDx, Rect startViewportCrop, boolean[] finished) {
        if (!mainSideAnimating || finished[0]) return;
        final long startUptime = SystemClock.uptimeMillis() + 16L;
        zoomCommandGeneration++;
        zoomAnimUntil = startUptime + 280L + 250L;
        writeZoomLine("anim " + target.mainScale + " " + target.mainOffsetY + " "
                + target.mainOffsetX + " 280 at=" + startUptime);
        if (topBar != null) topBar.beginDirectionFlip(owner, right, 280L);
        android.animation.ValueAnimator animator = android.animation.ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(280L);
        // 与 WMS 的 startUptime = uptime + 16L 同帧起步，避免 Host 提前走完截断末帧。
        animator.setStartDelay(16L);
        animator.setInterpolator(new android.view.animation.PathInterpolator(.34f, .69f, .1f, 1.0f));
        mainSideAnimator = animator;
        animator.addUpdateListener(frame -> {
            if (!mainSideAnimating || finished[0] || layout != oldLayout) return;
            float p = (float) frame.getAnimatedValue();
            for (int i = 0; i < moving.size(); i++) {
                Slot slot = moving.get(i);
                float from = slot.rect == null ? 0f : slot.rect[0];
                float to = sideCellLeft(target, slot);
                slot.view.setTranslationX(baseX.get(i) + (to - from) * p);
            }
            if (sideViewport != null && viewportDx != 0f)
                shiftSideViewportCrop(viewportDx * p, startViewportCrop);
            root.invalidate();
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                finishMainSideSwitch(owner, oldLayout, right, true, moving, baseX, viewportDx, startViewportCrop, finished);
            }
            @Override public void onAnimationCancel(android.animation.Animator animation) {
                finishMainSideSwitch(owner, oldLayout, right, false, moving, baseX, viewportDx, startViewportCrop, finished);
            }
        });
        log("main side switch start right=" + right + " moving=" + moving.size()
                + " viewportDx=" + viewportDx + " at=" + startUptime);
        animator.start();
    }

    /** sideViewport position 保持 (0,0)，仅横向平移其裁剪框，防跨越屏幕期间被旧视口裁切。 */
    private void shiftSideViewportCrop(float dxPx, Rect startViewportCrop) {
        Object tx = null;
        try {
            Rect base = startViewportCrop != null ? startViewportCrop : sideViewportBounds();
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(tx, "setWindowCrop", sideViewport,
                    new Rect(Math.round(base.left + dxPx), base.top,
                            Math.round(base.right + dxPx), base.bottom));
            XposedHelpers.callMethod(tx, "apply");
        } catch (Throwable error) {
            log("main side viewport crop shift failed: " + error);
        } finally { closeSurfaceObject(tx, "close"); }
    }

    private void finishMainSideSwitch(Object owner, MiStepLayout oldLayout, boolean right,
            boolean completed, java.util.List<Slot> moving, java.util.List<Float> baseX,
            float viewportDx, Rect startViewportCrop, boolean[] finished) {
        if (!mainSideAnimating || finished[0]) return;
        finished[0] = true;
        mainSideAnimator = null;
        // 必须先还原真实副格 translation，再落地 Host 布局。
        for (int i = 0; i < moving.size(); i++) {
            if (moving.get(i).view != null) moving.get(i).view.setTranslationX(baseX.get(i));
        }
        if (completed) {
            applyMainLayout(makeAdaptiveLayout(right));
        } else {
            if (topBar != null) topBar.cancelDirectionFlip(owner, oldLayout.mainOnRight);
            if (sideViewport != null && viewportDx != 0f)
                shiftSideViewportCrop(0f, startViewportCrop);
        }
        for (LiveSwapVisualLease lease : mainSideLeases) lease.restore();
        mainSideLeases.clear();
        for (int i = 1; i < slots.length; i++) {
            if (i == SLOT_TOP) continue;
            Slot slot = slots[i];
            if (slot == null || !presentsSlot(slot)) continue;
            updateHint(slot);
        }
        MiStepLiveBackdrop retiring = mainSideBackdrop;
        mainSideBackdrop = null;
        if (retiring != null) {
            if (completed && root != null) retiring.closeAfterFrame(root);
            else retiring.close();
        }
        mainSideMoving.clear();
        mainSideBaseX.clear();
        mainSideAnimating = false;
        setLiveSwapInputBlocked(false);
        zoomCommandGeneration++;
        zoomAnimUntil = SystemClock.uptimeMillis();
        if (completed && root != null) {
            // 动画完整走完再等 40ms，校对 generation 后补写稳态；不提前截断 WMS 末帧。
            final long generation = zoomCommandGeneration;
            zoomAnimUntil = SystemClock.uptimeMillis() + 40L;
            root.postDelayed(() -> {
                if (generation != zoomCommandGeneration) return;
                writeZoom(true);
            }, 40L);
        } else {
            writeZoom(true);
        }
        log("main side switch finish completed=" + completed);
    }

    private void setMainSideInstant(boolean right) {
        try {
            applyMainLayout(makeAdaptiveLayout(right));
            if (root != null && scene == ACTIVE && !workspaceEntering) writeZoom(true);
        } catch (Throwable error) {
            log("main side switch fallback failed: " + error);
        }
    }

    /** 退出/锁屏/挂起等互斥入口的统一收尾；由 suspendSession / retainWorkspaceForLock 调用。 */
    private void cancelMainSideSwitch() {
        if (!mainSideAnimating) return;
        if (mainSideAnimator != null) {
            // 显式取消并置空；onAnimationCancel 会走 finishMainSideSwitch(completed=false) 的清理。
            mainSideAnimator.cancel();
            mainSideAnimator = null;
        }
        if (topBar != null) topBar.cancelDirectionFlip(mainSideAnimOwner, mainOnRight);
        mainSideAnimOwner = null;
        for (int i = 0; i < mainSideMoving.size(); i++) {
            if (mainSideMoving.get(i).view != null)
                mainSideMoving.get(i).view.setTranslationX(mainSideBaseX.get(i));
        }
        mainSideMoving.clear();
        mainSideBaseX.clear();
        for (LiveSwapVisualLease lease : mainSideLeases) lease.restore();
        mainSideLeases.clear();
        MiStepLiveBackdrop retiring = mainSideBackdrop;
        mainSideBackdrop = null;
        if (retiring != null) retiring.close();
        mainSideAnimating = false;
        setLiveSwapInputBlocked(false);
        log("main side switch cancelled by scene exit");
    }

    /** Host geometry only. A live flip sends its correlated WMS zoom separately. */
    private void applyMainLayout(MiStepLayout target) {
        if (target == null || target.width != screenW || target.height != screenH)
            throw new IllegalArgumentException("stale Host layout");
        mainOnRight = target.mainOnRight;
        layout = target;
        MiStepStatusBarSampling.geometryChanged();
        if (topBar != null) topBar.setMainOnRight(mainOnRight);
        log("main side layout: " + (mainOnRight ? "right" : "left") + " " + layout.describe());
        applyWallpaperBackdrops();
        if (root == null) return;
        updateSideInputViewportBounds();
        if (layout.tabletLandscape) updateTopTaskGeometry();
        layoutSideViewport(true);
        for (int i = 1; i < CELL_SLOT_COUNT; i++) {
            Slot slot = slots[i];
            slot.rect = slotBounds(slot);
            applyRect(slot);
            updateTouchRegion(slot);
        }
        for (int i = 1; i < CELL_SLOT_COUNT; i++) {
            View backing = sideBackingViews[i];
            if (backing != null) backing.setLayoutParams(sideBackingParams(i));
        }
        root.requestLayout();
        root.invalidate();
    }

    /** Only the top strip / side column receive host input; transitions may cover the display. */
    private void installHostTouchRegion() {
        Class<?> listenerClass = XposedHelpers.findClass(
                "android.view.ViewTreeObserver$OnComputeInternalInsetsListener", ctx.getClassLoader());
        Object listener = Proxy.newProxyInstance(listenerClass.getClassLoader(),
                new Class<?>[]{listenerClass}, (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                        if ("equals".equals(method.getName())) return proxy == args[0];
                        return "MiStepHostTouchRegion";
                    }
                    if (!"onComputeInternalInsets".equals(method.getName()) || root == null) {
                        return null;
                    }
                    Object info = args[0];
                    XposedHelpers.callMethod(info, "setTouchableInsets", 3); // TOUCHABLE_INSETS_REGION
                    Region touchable = (Region) XposedHelpers.getObjectField(info, "touchableRegion");
                    touchable.setEmpty();
                    if (keyguardLocked || !screenOn) return null;
                    if (swapPreview != null || cellMovePreview != null) {
                        touchable.set(0, 0, screenW, screenH);
                    } else if (liveSwapInputBlocked) {
                        touchable.set(0, 0, screenW, screenH);
                    } else {
                        touchable.set(0, 0, screenW, layout.topStrip);
                        if(layout.tabletLandscape) {
                            int[] b=layout.interactiveBounds();
                            touchable.op(new Rect(b[0],b[1],b[2],b[3]),Region.Op.UNION);
                        } else touchable.op(new Rect(layout.cellX, layout.topStrip,
                                        layout.cellX + layout.cellWidth, screenH), Region.Op.UNION);
                        Slot upper=slots[SLOT_TOP];
                        if(topFace && topTaskPane!=null && !topTaskPane.choosing()
                                && topRoll!=null && !topRoll.rolling() && upper.occupied && !upper.parked
                                && !upper.promoting && upper.rect!=null)
                            touchable.op(new Rect(upper.rect[0],upper.rect[1],upper.rect[2],upper.rect[3]),Region.Op.DIFFERENCE);
                    }
                    return null;
                });
        XposedHelpers.callMethod(root.getViewTreeObserver(),
                "addOnComputeInternalInsetsListener", listener);
        log("host input: top/side only; system main passes through");
    }

    /** Side TaskViews return their touch areas to the host for tap/drag arbitration. */
    private void updateTouchRegion(Slot slot) {
        try {
            if (slot.view == null) {
                return;
            }
            if (legacyTaskView(slot)) return; // The exact TaskView insets hook owns the region on SDK 33.
            Method m = slot.view.getClass().getMethod("setObscuredTouchRegion", Region.class);
            // Only side cells exist. Their own scaled contents still use targeted injection.
            Region arg = null;
            if (liveSwapInputBlocked || fixedCellOutsideLayout(slot)
                    || (slot.sideRow >= 0 && !slot.sideShown)) {
                arg = new Region(0, 0, screenW, screenH);
            } else if (slot.index != SLOT_TOP && slot.rect != null) {
                int[] rect = slot.rect;
                Rect visible = new Rect(rect[0], rect[1], rect[2], rect[3]);
                arg = slot.sideRow >= 0 && !clipToSideViewport(visible)
                        ? new Region(0, 0, screenW, screenH) : new Region(visible);
            }
            m.invoke(slot.view, arg);
        } catch (Throwable t) {
            log("updateTouchRegion slot=" + slot.index + " failed: " + t);
        }
    }

    // ---------------------------------------------------------------- v0.9 触摸仲裁与定向注入

    /**
     * 触摸规则（官方Mi Step语义 + 演示需要）：
     *   主区由系统处理，宿主不接收其触摸；
     *   副格有任务 → 轻点=与主区交换；滑动取消轻点，始终不操作副任务；
     *   空槽 → 不消费，交给宿主点击处理。
     */
    private boolean onSlotTouch(int slotIndex, MotionEvent e) {
        if (slotIndex <= SLOT_MAIN || slotIndex >= CELL_SLOT_COUNT) return false;
        if (taskCellsCovered) return true;
        Slot slot = slots[slotIndex];
        // Our MOVE session owns this pointer even while the task-transfer gate is held.
        if (sideDismiss != null && sideDismissSlot == slot) return followSideDismiss(slot, e);
        if (slot.promoting || slot.launching || slot.closing || slot.frozen || slot.parked
                || transferBusy || promotion != null || cellMotion != null) {
            recycleBuffered(slot);
            slot.injecting = false;
            return true;
        }
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            log("slotTouch down slot=" + slotIndex + " occupied=" + slot.occupied
                    + " x=" + e.getRawX() + " y=" + e.getRawY());
        }
        if (!slot.occupied || slot.view == null) {
            return false;
        }
        boolean dismissUp = sideScrolling && layout.tabletLandscape;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                recycleBuffered(slot);
                slot.bufferedDown = MotionEvent.obtain(e);
                slot.touchTaskEpoch = slot.taskEpoch;
                slot.touchSceneEpoch = sceneEpoch;
                slot.injecting = false;
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (slot.bufferedDown != null && e.getPointerCount() == 1
                        && slot.touchTaskEpoch == slot.taskEpoch && slot.touchSceneEpoch == sceneEpoch) {
                    float dx = e.getRawX() - slot.bufferedDown.getRawX();
                    float dy = e.getRawY() - slot.bufferedDown.getRawY();
                    int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
                    if (Math.abs(dx) > slop || Math.abs(dy) > slop) slot.injecting = true;
                    float along = dismissUp ? dy : dx;
                    float across = dismissUp ? dx : dy;
                    if (MiStepSideDismissGesture.starts(dismissUp || mainOnRight, along, across, slop)) {
                        dismissSideToBackground(slot);
                        if (sideDismiss != null && sideDismissSlot == slot) sideDismiss.follow(along);
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_POINTER_UP:
                recycleBuffered(slot);
                slot.injecting = true;
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                MotionEvent down = slot.bufferedDown;
                boolean current = down != null && e.getActionMasked() == MotionEvent.ACTION_UP
                        && e.getPointerCount() == 1 && down.getPointerCount() == 1
                        && e.getPointerId(0) == down.getPointerId(0)
                        && slot.touchTaskEpoch == slot.taskEpoch && slot.touchSceneEpoch == sceneEpoch;
                float dx = current ? e.getRawX() - down.getRawX() : 0;
                float dy = current ? e.getRawY() - down.getRawY() : 0;
                int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
                boolean dismiss = current && acceptsSideDismiss(
                        slot, dismissUp, dx, dy, e.getEventTime() - down.getEventTime());
                boolean tap = current && !slot.injecting && Math.abs(dx) <= slop && Math.abs(dy) <= slop;
                recycleBuffered(slot);
                slot.injecting = false;
                if (dismiss) {
                    dismissSideToBackground(slot);
                    if (sideDismiss != null && sideDismissSlot == slot) {
                        sideDismiss.follow(dismissUp ? dy : dx);
                        sideDismiss.settle(true);
                    }
                } else if (tap) {
                    log("cell tap slot=" + slotIndex + " -> swap");
                    onSlotTapped(slotIndex);
                }
                if (compactPending) compactCells();
                return true;
            }
            default:
                return false;
        }
    }

    private void recycleBuffered(Slot slot) {
        if (slot.bufferedDown != null) {
            slot.bufferedDown.recycle();
            slot.bufferedDown = null;
        }
    }

    private boolean followSideDismiss(Slot slot, MotionEvent e) {
        MiStepSideDismiss run = sideDismiss;
        if (!run.isTracking()) return true;
        MotionEvent down = slot.bufferedDown;
        int action = e.getActionMasked();
        boolean current = down != null && e.getPointerCount() == 1
                && e.getPointerId(0) == down.getPointerId(0)
                && slot.touchTaskEpoch == slot.taskEpoch && slot.touchSceneEpoch == sceneEpoch;
        float dx = current ? e.getRawX() - down.getRawX() : 0f;
        float dy = current ? e.getRawY() - down.getRawY() : 0f;
        boolean dismissUp = sideScrolling && layout.tabletLandscape;
        float along = dismissUp ? dy : dx;
        if (action == MotionEvent.ACTION_MOVE && current) { run.follow(along); return true; }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || !current
                || action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            boolean commit = current && action == MotionEvent.ACTION_UP
                    && acceptsSideDismiss(slot, dismissUp, dx, dy, e.getEventTime() - down.getEventTime());
            if (current) run.follow(along);
            recycleBuffered(slot); slot.injecting = false;
            run.settle(commit);
        }
        return true;
    }

    private boolean acceptsSideDismiss(Slot slot, boolean dismissUp, float dx, float dy, long elapsed) {
        if (slot.rect == null) return false;
        int span = dismissUp ? slot.rect[3] - slot.rect[1] : slot.rect[2] - slot.rect[0];
        return MiStepSideDismissGesture.accepts(dismissUp || mainOnRight,
                dismissUp ? dy : dx, dismissUp ? dx : dy, span,
                ctx.getResources().getDisplayMetrics().density,
                ViewConfiguration.get(ctx).getScaledTouchSlop(), elapsed);
    }

    private void dismissSideToBackground(Slot slot) {
        cancelSideLaunchPop(slot, true);
        if (scene != ACTIVE || !screenOn || keyguardLocked || transferBusy || promotion != null
                || cellMotion != null || !isActive(slot) || !slot.occupied || slot.carrier
                || slot.parked || slot.frozen || slot.promoting || slot.launching || slot.closing
                || slot.taskId < 0 || slot.taskToken == null || slot.controller == null) return;
        for (Slot other : slots) if (other.launching || other.promoting || other.closing) return;
        final int taskId = slot.taskId;
        final long binding = slot.taskEpoch;
        final long epoch = sceneEpoch;
        final View hostRoot = root;
        log("side outward swipe -> background task=" + taskId + " slot=" + slot.index);
        MiStepLiveBackdrop preparing = null;
        LiveSwapVisualLease preparingVisuals = null;
        try {
            final MiStepLayout geometry = layout;
            final int emptyMask = 1 << slot.index;
            Rect strip = liveSideStrip(geometry);
            final MiStepLiveBackdrop backing = preparing = MiStepLiveBackdrop.create(liveHostRootSurface(),
                    wallpaperBackdrop, screenW, screenH, strip, strip,
                    canvas -> drawLiveEmptyHints(canvas, geometry, geometry, emptyMask), MiStepHost::log);
            final LiveSwapVisualLease visuals = preparingVisuals =
                    new LiveSwapVisualLease(sideBackingViews[slot.index], slot.hint);
            transferBusy = true;
            slot.promoting = true;
            final MiStepSideDismiss[] run = new MiStepSideDismiss[1];
            Runnable release = () -> {
                run[0].close();
                if (sideDismiss == run[0]) { sideDismiss = null; sideDismissSlot = null; }
                recycleBuffered(slot); slot.injecting = false;
                if (root == hostRoot && sceneEpoch == epoch) {
                    for (Slot cell : slots) updateCellSurfaceVisibility(cell);
                    visuals.restore();
                    hostRoot.invalidate();
                } else visuals.restore();
                backing.closeAfterFrame(hostRoot);
                if (compactPending) compactCells();
                finishPendingSuspend();
            };
            boolean dismissUp = sideScrolling && geometry.tabletLandscape;
            int span = dismissUp ? slot.rect[3] - slot.rect[1] : slot.rect[2] - slot.rect[0];
            float distance = (dismissUp || mainOnRight ? -1f : 1f)
                    * (span + HyperOsStyle.dp(ctx, 8f));
            run[0] = new MiStepSideDismiss(hostRoot, slot.view, distance, dismissUp,
                    () -> root == hostRoot && sceneEpoch == epoch && scene == ACTIVE
                            && isActive(slot) && slot.taskEpoch == binding && slot.taskId == taskId,
                    reachedEdge -> {
                        if (!reachedEdge) {
                            if (slot.taskEpoch == binding && slot.taskId == taskId) slot.promoting = slot.frozen;
                            transferBusy = false; release.run(); return;
                        }
                        returnToSystem(slot, false, () -> {
                            // Hide the empty real container before restoring its offscreen View.
                            if (slot.taskEpoch == binding && slot.taskId == taskId) clearSlot(slot);
                            log("side swipe handed back task=" + taskId + "; kept in system background");
                            release.run();
                        }, error -> {
                            log("side swipe handback stopped; binding retained task=" + taskId + ": " + error);
                            release.run();
                        });
                    }, MiStepHost::log);
            sideDismiss = run[0];
            sideDismissSlot = slot;
            log("side outward real View animation task=" + taskId + " distance=" + distance);
            // MOVE positions the real view immediately; UP completes or rebounds from it.
        } catch (Throwable error) {
            if (preparingVisuals != null) preparingVisuals.restore();
            if (preparing != null) preparing.closeAfterFrame(hostRoot);
            transferBusy = false;
            slot.promoting = slot.frozen;
            log("side outward preparation stopped: " + error);
            finishPendingSuspend();
        }
    }

    /** Keep tap-to-swap, transfer a drag to its real window without reinjecting coordinates. */
    private void transferTouchToTask(Slot slot, long eventTime) {
        if (root == null || slot.taskToken == null || !controllerOwns(slot, slot.taskId, slot.taskToken)) return;
        try {
            android.os.Bundle tokens = new android.os.Bundle();
            tokens.putBinder("host", root.getWindowToken());
            tokens.putBinder("task", (android.os.IBinder) XposedHelpers.callMethod(slot.taskToken, "asBinder"));
            Intent request = new Intent("com.jiusis.mistep.TRANSFER_TOUCH");
            request.setPackage("android");
            request.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
            request.putExtra("tokens", tokens);
            request.putExtra("taskId", slot.taskId);
            request.putExtra("eventTime", eventTime);
            ctx.sendBroadcast(request);
            log("side touch transfer requested slot=" + slot.index + " task=" + slot.taskId);
        } catch (Throwable t) {
            log("side touch transfer request failed slot=" + slot.index + ": " + t);
        }
    }

    private int uidOf(String pkg) {
        if (pkg == null) {
            return 0;
        }
        try {
            return ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
        } catch (Throwable t) {
            log("uidOf " + pkg + " failed: " + t);
            return 0;
        }
    }

    // ---------------------------------------------------------------- 点击 / 交换

    private void onSlotTapped(int slotIndex) {
        if(slotIndex==SLOT_TOP) { releaseTopTask(true,true,null); return; }
        try {
            if (slotIndex <= SLOT_MAIN || slotIndex >= slots.length) {
                return;
            }
            log("onSlotTapped slot=" + slotIndex
                    + (slots[slotIndex] != null && slots[slotIndex].carrier ? " carrier" : ""));
            if (scene != ACTIVE || transferBusy) return;
            Slot slot = slots[slotIndex];
            if (slot.closing || fixedCellOutsideLayout(slot)) return;
            if (!prepareSideRowTap(slot)) return;
            slotIndex = slot.index;
            if (slot.occupied) cancelSideLaunchPop(slot, true);
            if (slot.carrier) {
                restoreCarrierToMain();
                return;
            }
            if (slot.parked && slot.occupied && !slot.frozen) {
                adoptExisting(slot, new LiveTask(slot), this::finishPendingSuspend,
                        error -> log("explicit resume retained task: " + error));
                return;
            }
            if (!slot.occupied) {
                captureMainIntoEmptySlot(slot);
                return;
            }
            if (slotIndex == SLOT_MAIN) {
                return;
            }
            swapWithMain(slotIndex);
        } catch (Throwable t) {
            log("onSlotTapped FAILED: " + t);
            XposedBridge.log(t);
        }
    }

    private boolean prepareSideRowTap(Slot slot) {
        if (slot.sideRow < 0) return true;
        if (sideCompacting || sideDesktopRevealing) return false;
        if (sideCaptured || isSideMotionRunning()) finishSideScroll();
        if (slot.index < CELL_SLOT_COUNT) return true;
        if (!slot.occupied) return false;
        if (!sideScrolling) {
            returnToSystem(slot, true, () -> {
                clearSlot(slot);
                finishPendingSuspend();
            }, error -> log("open hidden side task=" + slot.taskId + ": " + error));
            return false;
        }
        sideOffset = Math.min(maxSideOffset(), slot.sideRow);
        mapSideSlots((int) sideOffset);
        layoutSideViewport(false);
        return true;
    }

    /** Official empty-cell flow: open an app from Home, then collect that exact task. */
    private void captureMainIntoEmptySlot(Slot requestedSlot) {
        if (requestedSlot == null) return;
        final Slot slot = requestedSlot;
        if (carrierSlotIndex >= 0) {
            android.widget.Toast.makeText(ctx, "先点副格把相机放回主区",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        if (scene != ACTIVE || !screenOn || keyguardLocked || transferBusy
                || promotion != null || swapPreview != null
                || slot.occupied || slot.launching || slot.promoting || slot.frozen
                || slot.controller == null) return;
        for (Slot other : slots) if (other.launching || other.promoting || other.closing) return;
        final long epoch = sceneEpoch;
        transferBusy = true;
        if (!executeOnShell(() -> {
            try {
                LiveTask task = findMainTask(); // Deliberately excludes Home and existing cells.
                main.post(() -> {
                    if (scene != ACTIVE || epoch != sceneEpoch || !isActive(slot)
                            || slot.occupied || promotion != null || suspendRequested) {
                        transferBusy = false;
                        finishPendingSuspend();
                        return;
                    }
                    if (task == null) {
                        transferBusy = false;
                        log("empty cell keeps Home in main; open an app there first");
                        android.widget.Toast.makeText(ctx, "先在主屏打开应用，再点此格收进来",
                                android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    hideIme();
                    startLiveCollect(slot, task);
                });
            } catch (Throwable error) {
                main.post(() -> {
                    transferBusy = false;
                    log("collect current main admission stopped: " + error);
                    finishPendingSuspend();
                });
            }
        })) {
            transferBusy = false;
            log("no Shell queue for collecting current main");
        }
    }

    /** Collect the actual fullscreen task; no captured app or desktop participates. */
    private void startLiveCollect(Slot slot, LiveTask task) {
        if (legacyTaskView(slot)) {
            if (!isActive(slot) || promotion != null) {
                transferBusy = false;
                finishPendingSuspend();
                return;
            }
            bindTask(slot, task.id, task.token);
            Promotion ticket = new Promotion(slot, slots);
            ticket.sceneEpoch = sceneEpoch;
            ticket.bindingEpoch = slot.taskEpoch;
            ticket.previousMain = task;
            ticket.nativeCollect = true;
            ticket.previousMainCandidate = ownedTasks.get(task.token);
            promotion = ticket;
            statusBar.hideFor(ticket, () -> failPromotion(ticket, "collect status-bar lease expired"));
            startLegacyPromotion(ticket, null, task, true);
            return;
        }
        final MiStepLayout geometry = layout;
        final int width = screenW, height = screenH;
        final Object hostSurface;
        try { hostSurface = liveHostRootSurface(); }
        catch (Throwable error) {
            transferBusy = false;
            log("live collect Host unavailable: " + error);
            finishPendingSuspend();
            return;
        }
        bindTask(slot, task.id, task.token);
        Promotion ticket = new Promotion(slot, slots);
        ticket.sceneEpoch = sceneEpoch;
        ticket.bindingEpoch = slot.taskEpoch;
        ticket.previousMain = task;
        ticket.previousLayout = ticket.targetLayout = geometry;
        ticket.nativeSwap = ticket.nativeCollect = true;
        slot.promoting = true;
        promotion = ticket;
        transferBusy = false;
        OwnedTask candidate = ownedTasks.computeIfAbsent(task.token, key -> new OwnedTask(task.id, key));
        candidate.recoveryController = slot.controller;
        candidate.recoveryCandidate = true;
        ticket.previousMainCandidate = candidate;
        try {
            Rect side = liveSideStrip(geometry);
            ticket.liveBackdrop = MiStepLiveBackdrop.create(hostSurface, wallpaperBackdrop, width, height,
                    side, side, canvas -> drawLiveEmptyHints(canvas, geometry, geometry,
                            1 << slot.index), MiStepHost::log);
        } catch (Throwable error) {
            failPromotion(ticket, "collect wallpaper preparation: " + error);
            return;
        }
        // Keep the empty-cell affordance until the real task occupies it.
        ticket.liveVisual = new LiveSwapVisualLease(sideBackingViews[slot.index], null);
        prepareCellSurface(slot);
        if (!setLiveSwapInputBlocked(true)) {
            failPromotion(ticket, "transition input window unavailable"); return;
        }
        statusBar.hideFor(ticket, () -> failPromotion(ticket, "collect status-bar lease expired"));
        LiveSwapGeometry.Task app = new LiveSwapGeometry.Task(task.id, task.token, width, height,
                liveMainRect(geometry), liveCellRect(geometry, slot.index));
        statusBar.runAfterHiddenFrame(ticket, () -> afterLiveHostFrame(ticket, () -> {
            if (!executeOnShell(() -> {
                boolean accepted = false;
                try {
                    if (externalPromotionCurrent(ticket) && layout == geometry) {
                        Object shell = shellTransitionsObject();
                        if (SystemClock.uptimeMillis() < zoomAnimUntil || !Boolean.TRUE.equals(
                                ShellCompat.call(shell, "isIdle")))
                            throw new IllegalStateException("workspace or native transition still animating");
                        Object info = rootInfo(task);
                        if (!ordinaryRoot(info, 1) || !mainTaskVisible(info))
                            throw new IllegalStateException("collect fullscreen identity changed");
                        candidate.userId = XposedHelpers.getIntField(info, "userId");
                        ticket.collectionHome = existingHomeForCollection(task);
                        Object homeInfo = rootInfo(ticket.collectionHome);
                        if (!isHomeRoot(homeInfo) || windowModeOf(homeInfo) != 1)
                            throw new IllegalStateException("collect Home identity changed");
                        ticket.liveMainUserId = XposedHelpers.getIntField(homeInfo, "userId");
                        resetIdleTaskView(slot);
                        accepted = MiStepLiveCollect.start(ctx.getClassLoader(), transitions,
                                slot.controller, app, ticket.collectionHome.token, candidate.userId, ticket.liveMainUserId,
                                new Rect(0, 0, width, height), hostSurface, slot.cellBackground,
                                () -> externalPromotionCurrent(ticket) && layout == geometry,
                                settled -> main.post(() -> prepareCollectHandoff(ticket, settled)),
                                result -> finishLiveResult(ticket, result), MiStepHost::log);
                        ticket.nativeSubmitted = accepted;
                    }
                } catch (Throwable error) { log("live collect refused: " + error); }
                if (!accepted) main.post(() -> finishLiveCollect(ticket, new MiStepLiveSwap.Result(false,
                        false, new IllegalStateException("live collect preflight refused"))));
            })) failPromotion(ticket, "live collect Shell queue unavailable");
        }));
    }

    private void prepareCollectHandoff(Promotion ticket, Consumer<Boolean> settled) {
        if (!externalPromotionCurrent(ticket)) { settled.accept(false); return; }
        // The real app is still above Host. Remove the opaque empty-cell drawing
        // now, commit that frame, then let Shell return the app to its TaskView.
        if (ticket.slot.hint != null) ticket.slot.hint.setVisibility(View.GONE);
        MiStepCollectFrame.await(root, () -> externalPromotionCurrent(ticket), settled);
    }

    private void finishLiveCollect(Promotion ticket, MiStepLiveSwap.Result result) {
        if (!livePromotionBound(ticket) || ticket.nativeCompleting) return;
        ticket.nativeCompleting = true;
        Slot slot = ticket.slot;
        if (result.sideOwned && result.rolesConfirmed) {
            slot.pkg = ticket.previousMain.pkg;
            slot.occupied = slot.taskVisible = true;
            slot.windowMode = 6;
            slot.promoting = slot.launching = slot.parked = slot.frozen = false;
            ticket.previousMainCandidate.recoveryCandidate = false;
            HomeTaskReturn savedHome = coveredHome;
            if (savedHome != null && savedHome.covers(ticket.taskId, ticket.token)) coveredHome = null;
        } else if (result.rolesConfirmed) {
            ownedTasks.remove(ticket.token, ticket.previousMainCandidate);
            clearSlot(slot);
        } else {
            slot.promoting = slot.launching = false;
            slot.occupied = slot.frozen = true;
        }
        if (result.sideOwned && result.rolesConfirmed) {
            finishPromotionFocus(ticket, () -> completeLiveCollect(ticket, result), 0);
        } else completeLiveCollect(ticket, result);
    }

    private void completeLiveCollect(Promotion ticket, MiStepLiveSwap.Result result) {
        if (promotion != ticket || ticket.cancelled) return;
        Slot slot = ticket.slot;
        ticket.cancelled = true;
        promotion = null;
        restoreLiveSwapVisual(ticket);
        statusBar.finish(ticket);
        updateHint(slot);
        updateTouchRegion(slot);
        publishDesktopSideTasks();
        if (ticket.legacySideRequest != null) releaseLegacySideLease(ticket, true);
        log("live collect settled task=" + ticket.taskId + " side=" + result.sideOwned
                + " confirmed=" + result.rolesConfirmed + " animated=" + result.succeeded + " error=" + result.error);
        main.post(this::compactCellsAfterCollection);
        finishPendingSuspend();
    }

    /** Promote through the existing Shell queue; retain the slot until actual detachment. */
    private void swapWithMain(int slotIndex) {
        if(slotIndex==SLOT_TOP) { releaseTopTask(true,true,null); return; }
        swapWithMain(slotIndex, false);
    }

    private void swapWithMain(int slotIndex, boolean desktopLaunch) {
        if (slotIndex <= SLOT_MAIN || slotIndex >= SLOT_COUNT) {
            return;
        }
        // 4 副格滚动中从通知/调试等旁路直接升主时，先把滚动位收敛为对应物理槽，
        // 否则 livePeers 与 cellRect 会按旧 index 计算，视口外同伴可能丢失/错位。
        if (sideScrolling) finishSideScroll();
        Slot cellSlot = slots[slotIndex];
        if (scene != ACTIVE || !screenOn || keyguardLocked || transferBusy
                || swapPreview != null || cellSlot.parked
                || promotion != null || cellSlot.launching || cellSlot.promoting) return;
        if (cellSlot.carrier) {
            // 镜像承载的任务本身仍在主区：把画面移回来即完成“升为主区”。
            restoreCarrierToMain();
            return;
        }
        for (Slot s : slots) if (s.launching || s.closing) return;
        if (!cellSlot.occupied || cellSlot.controller == null) {
            captureMainIntoEmptySlot(cellSlot);
            return;
        }
        if (cellSlot.taskToken == null) {
            log("promote: task token not ready; keep cell" + slotIndex);
            return;
        }
        final Promotion ticket = new Promotion(cellSlot, slots);
        MiStepClipboard.get(ctx).close();
        ticket.sceneEpoch = sceneEpoch;
        ticket.bindingEpoch = cellSlot.taskEpoch;
        ticket.previousMainOnRight = mainOnRight;
        ticket.targetMainOnRight = mainOnRight;
        promotion = ticket;
        if (desktopLaunch) ticket.slot.promoting = true;
        statusBar.hideFor(ticket, () -> {
            if (promotion == ticket && !ticket.cancelled) {
                failPromotion(ticket, "status-bar lease expired");
            } else if (swapPreviewStatusOwner == ticket) {
                closeSwapPreview();
            }
        });
        recycleBuffered(cellSlot);
        log("promote begin: cell" + slotIndex + " task=" + ticket.taskId);
        hideIme();
        if (!executeOnShell(() -> {
            try {
                if (ticket.cancelled) return;
                Object current = XposedHelpers.getObjectField(cellSlot.controller, "mTaskToken");
                if (!ticket.token.equals(current)) throw new IllegalStateException("task token changed");
                ticket.previousMain = desktopLaunch ? null : findMainTask();
                if (ticket.previousMain == null) ticket.homeBeforeCover = existingHomeTask();
                traceSwap(ticket);
                if (legacyTaskView(cellSlot)) {
                    main.post(() -> {
                        ticket.nativeHome = ticket.previousMain == null;
                        startLegacyPromotion(ticket, new LiveTask(cellSlot), ticket.previousMain, false);
                    });
                    return;
                }
                if (ticket.previousMain == null) {
                    // Home remains anchored. Its state is retained by its original
                    // task, rather than by animating or repainting a Home snapshot.
                    ticket.targetMainOnRight = ticket.previousMainOnRight;
                    main.post(() -> {
                        if (promotion != ticket || ticket.cancelled || !screenOn
                                || keyguardLocked || scene != ACTIVE) {
                            failPromotion(ticket, "Home promotion scene changed");
                            return;
                        }
                        if (ticket.homeBeforeCover == null) {
                            failPromotion(ticket, "exact Home task unavailable");
                            return;
                        }
                        ticket.slot.promoting = true;
                        log("cover existing Home task=" + ticket.homeBeforeCover.id
                                + " with app=" + ticket.taskId + " desktop=" + desktopLaunch
                                + " keepMainSide=" + ticket.previousMainOnRight);
                        startLiveHome(ticket);
                    });
                    return;
                }
                main.post(() -> startLiveSwap(ticket));
            } catch (Throwable t) {
                main.post(() -> failPromotion(ticket, "prepare: " + t));
            }
        })) failPromotion(ticket, "Shell executor unavailable");
    }

    private void startLegacyPromotion(Promotion ticket, LiveTask outgoing, LiveTask incoming, boolean collect) {
        if (!isActive(ticket.slot) || (promotion != null && promotion != ticket) || ticket.cancelled) return;
        final Slot slot = ticket.slot;
        final MiStepLayout geometry = layout;
        final MiStepLayout target = (!collect && outgoing != null && incoming != null
                && slot.index != SLOT_TOP && slot.index < CELL_SLOT_COUNT)
                ? makeAdaptiveLayout(geometry.tabletLandscape
                        ? geometry.mainOnRight : workspaceOptions.mainOnRightAfterSwap(geometry.mainOnRight))
                : geometry;
        final boolean flip = target.mainOnRight != geometry.mainOnRight;
        if (!collect && outgoing != null && incoming != null && slot.index != SLOT_TOP) {
            log("legacy swap mode=" + workspaceOptions.swapMode
                    + " mainRight=" + geometry.mainOnRight + " -> " + target.mainOnRight
                    + " flip=" + flip);
        }
        promotion = ticket;
        transferBusy = false;
        ticket.nativeSwap = ticket.legacyTransfer = true;
        ticket.nativeFlip = flip;
        ticket.previousLayout = geometry;
        ticket.targetLayout = target;
        ticket.targetMainOnRight = target.mainOnRight;
        slot.promoting = true;
        if (incoming != null) {
            OwnedTask candidate = ownedTasks.computeIfAbsent(incoming.token,
                    ignored -> new OwnedTask(incoming.id, incoming.token));
            candidate.recoveryCandidate = true;
            candidate.recoveryController = slot.controller;
            ticket.previousMainCandidate = candidate;
        }
        if (slot.index != SLOT_TOP) {
            if (flip) {
                for (int i = 1; i < CELL_SLOT_COUNT; i++) {
                    Slot peer = slots[i];
                    if (peer == slot || !peer.occupied) continue;
                    if (peer.parked || peer.frozen || peer.carrier || peer.launching || peer.promoting
                            || peer.windowMode != 6 || peer.taskToken == null || peer.controller == null) {
                        deliverLegacyResult(ticket, new MiStepLegacyTaskTransfer.Result(
                                false, true, false, "peer not live for legacy flip slot=" + i));
                        return;
                    }
                    ticket.livePeers.add(new LivePeerBinding(peer));
                }
            }
            // 对齐现代路径视觉租约：在真实任务借出之前挂载壁纸/空槽 '+' 底层，避免升主空白紫洞与翻边孔洞。
            if (wallpaperBackdrop != null && !wallpaperBackdrop.isRecycled()) {
                try {
                    int revealEmptySlots = (collect || ticket.nativeHome) ? (1 << slot.index) : 0;
                    Rect originalSide = liveSideStrip(geometry);
                    Rect targetSide = liveSideStrip(target);
                    ticket.liveBackdrop = MiStepLiveBackdrop.create(liveHostRootSurface(), wallpaperBackdrop,
                            screenW, screenH, originalSide, targetSide,
                            canvas -> drawLiveEmptyHints(canvas, geometry, target, revealEmptySlots),
                            MiStepHost::log);
                } catch (Throwable error) {
                    log("legacy live backdrop skipped: " + error);
                }
            }
            // 收纳期间保留 Host 空槽 '+' 直到 prepareCollectHandoff；升主/互换交由 liveBackdrop 托底。
            ticket.liveVisual = new LiveSwapVisualLease(sideBackingViews[slot.index],
                    collect ? null : slot.hint);
            if (flip) {
                for (int i = 1; i < CELL_SLOT_COUNT; i++) if (i != slot.index) {
                    ticket.peerVisuals.add(new LiveSwapVisualLease(sideBackingViews[i], slots[i].hint));
                }
            }
            if (!setLiveSwapInputBlocked(true)) {
                deliverLegacyResult(ticket, new MiStepLegacyTaskTransfer.Result(
                        false, true, false, "transition input window unavailable"));
                return;
            }
            // 仅收纳/互换需要保持目标 SurfaceView 打开以承接进入副格的应用；升主时交由 motion 隐藏旧容器。
            if (incoming != null) prepareCellSurface(slot);
        }
        // 与状态栏淡出并行发出精确 Legacy 侧格租约：提前唤醒下方 Home 并省掉起飞时的广播往返。
        if (slot.index != SLOT_TOP && incoming != null) {
            startLegacySidePrep(ticket, incoming, collect && ticket.legacyTransfer);
        }
        final Runnable beginTransfer = () -> {
            if (promotion != ticket || ticket.cancelled) return;
            if (ticket.cancelRequested || !externalPromotionCurrent(ticket)
                    || suspendRequested || layout != ticket.previousLayout
                    || (flip && !livePeerBindingsCurrent(ticket))) {
                deliverLegacyResult(ticket, new MiStepLegacyTaskTransfer.Result(
                        false, true, false, "legacy promotion cancelled before start"));
                return;
            }
            ticket.legacyTransferRunning = true;
            if (flip && topBar != null) {
                topBar.beginDirectionFlip(ticket, target.mainOnRight,
                        MiStepLegacyTaskMotion.DURATION_MS);
            }
            runLegacyTransfer(slot, outgoing, incoming, collect, true, ticket,
                    () -> externalPromotionCurrent(ticket) && !suspendRequested
                            && (layout == ticket.previousLayout
                                    || (ticket.nativeFlip && layout == ticket.targetLayout))
                            && (!ticket.nativeFlip || livePeerBindingsCurrent(ticket)),
                    result -> deliverLegacyResult(ticket, result));
        };
        if (slot.index == SLOT_TOP) {
            beginTransfer.run();
            return;
        }
        final Runnable waitHost = () -> afterLiveHostFrame(ticket, beginTransfer);
        if (statusBar.owns(ticket)) statusBar.runAfterHiddenFrame(ticket, waitHost);
        else waitHost.run();
    }

    /** 统一在主线程收敛 Legacy 任务交接结果，并在未提交时立即释放服务端临时租约与恢复原侧布局。 */
    private void deliverLegacyResult(Promotion ticket, MiStepLegacyTaskTransfer.Result result) {
        if (!result.committed) {
            releaseLegacySideLease(ticket, false);
            if (ticket.nativeFlip) {
                if (topBar != null && ticket.previousLayout != null) {
                    try { topBar.cancelDirectionFlip(ticket, ticket.previousLayout.mainOnRight); }
                    catch (Throwable error) { log("legacy flip top-bar revert skipped: " + error); }
                }
                if (ticket.previousLayout != null && layout != ticket.previousLayout) {
                    try { applyMainLayout(ticket.previousLayout); }
                    catch (Throwable error) { log("legacy flip layout recovery skipped: " + error); }
                }
                if (pendingLiveZoom == null && ticket.liveZoomGuardUntil > 0L
                        && zoomAnimUntil == ticket.liveZoomGuardUntil) {
                    zoomAnimUntil = 0L;
                    writeZoom(true);
                }
            }
        }
        ticket.nativeSubmitted = result.submitted;
        Throwable error = result.committed ? null : new IllegalStateException(result.detail);
        if (ticket.nativeCollect) finishLiveCollect(ticket, new MiStepLiveSwap.Result(
                result.animated, result.committed, result.committed || result.original, error));
        else if (ticket.nativeHome) finishLiveHome(ticket, new MiStepLiveSwap.Result(
                result.committed, !result.committed && result.original,
                result.committed || result.original, error));
        else finishLiveSwap(ticket, new MiStepLiveSwap.Result(
                result.animated, result.committed, result.committed || result.original, error));
        if (promotion == ticket && !ticket.cancelled && !ticket.nativeCompleting) {
            ticket.cancelled = true;
            promotion = null;
            restoreLiveSwapVisual(ticket);
            statusBar.finish(ticket);
            finishPendingSuspend();
        }
    }

    /** 在主线程并行等待翻边新布局帧提交与 system_server 缩放事务回放就绪（最长 900ms）。 */
    private void commitLegacyFlip(Promotion ticket, LiveSwapZoom.Zoom zoom, boolean restoring,
            java.util.concurrent.atomic.AtomicReference<Object> replayHolder,
            Consumer<Boolean> ready) {
        if (restoring) LiveSwapZoom.closeReplay(replayHolder.getAndSet(null));
        final java.util.concurrent.atomic.AtomicBoolean done = new java.util.concurrent.atomic.AtomicBoolean();
        final boolean[] seen = {false, false};
        final String[] error = {null};
        final Runnable[] timeoutRef = {null};
        final Runnable finish = () -> {
            if (!done.compareAndSet(false, true)) return;
            if (timeoutRef[0] != null) main.removeCallbacks(timeoutRef[0]);
            boolean ok = error[0] == null && seen[0] && seen[1]
                    && (restoring || externalPromotionCurrent(ticket))
                    && LiveSwapZoom.replayOpen(replayHolder.get());
            if (!ok) {
                if (!restoring) LiveSwapZoom.closeReplay(replayHolder.getAndSet(null));
                log("legacy flip commit failed restoring=" + restoring + " reason="
                        + (error[0] != null ? error[0] : "incomplete/cancelled"));
            }
            ready.accept(ok);
        };
        timeoutRef[0] = () -> {
            if (error[0] == null) error[0] = "legacy flip layout/zoom commit timeout";
            finish.run();
        };
        main.postDelayed(timeoutRef[0], 900L);
        try {
            applyLiveMainLayout(ticket, zoom, restoring, frameAck -> main.post(() -> {
                if (done.get() || seen[0]) return;
                seen[0] = true;
                if (frameAck == null || !frameAck.confirms(zoom.generation)) {
                    error[0] = frameAck == null ? "null Host layout ack" : frameAck.error;
                    finish.run();
                    return;
                }
                if (seen[1]) finish.run();
            }));
            applyLiveZoom(ticket, zoom, zoomAck -> main.post(() -> {
                if (done.get() || seen[1]) {
                    if (zoomAck != null) LiveSwapZoom.closeReplay(zoomAck.finishReplay);
                    return;
                }
                seen[1] = true;
                if (zoomAck == null || !zoomAck.confirmsFinish(zoom)) {
                    if (zoomAck != null) LiveSwapZoom.closeReplay(zoomAck.finishReplay);
                    error[0] = zoomAck == null ? "null WMS zoom ack"
                            : (zoomAck.error != null ? zoomAck.error : "WMS finish replay unconfirmed");
                    finish.run();
                    return;
                }
                LiveSwapZoom.closeReplay(replayHolder.getAndSet(zoomAck.finishReplay));
                if (seen[0]) finish.run();
            }));
        } catch (Throwable failure) {
            error[0] = failure.toString();
            finish.run();
        }
    }

    /** 翻边尾段单飞预提交：提前并行做 Host 新布局帧与 WMS ZOOM64 回放，落位时 0ms 复用结果。 */
    private final class LegacyFlipDriver {
        final Promotion ticket;
        final LiveSwapZoom.Zoom target;
        final java.util.concurrent.atomic.AtomicReference<Object> replay;
        final java.util.List<Consumer<Boolean>> waiters = new java.util.ArrayList<>();
        boolean started, done, ok;

        LegacyFlipDriver(Promotion ticket, LiveSwapZoom.Zoom target,
                java.util.concurrent.atomic.AtomicReference<Object> replay) {
            this.ticket = ticket; this.target = target; this.replay = replay;
        }

        void start() {
            if (started) return;
            started = true;
            final long at = SystemClock.uptimeMillis();
            log("legacy flip zoom stage=precommit start gen=" + target.generation + " uptime=" + at);
            commitLegacyFlip(ticket, target, false, replay, result -> {
                done = true; ok = result;
                log("legacy flip zoom stage=precommit done ok=" + result + " elapsed="
                        + (SystemClock.uptimeMillis() - at) + " uptime=" + SystemClock.uptimeMillis());
                if (!waiters.isEmpty()) {
                    java.util.List<Consumer<Boolean>> copy = new java.util.ArrayList<>(waiters);
                    waiters.clear();
                    for (Consumer<Boolean> waiter : copy) waiter.accept(result);
                }
            });
        }

        void await(Consumer<Boolean> ready) {
            if (done) { ready.accept(ok); return; }
            waiters.add(ready);
            start();
        }
    }

    private void runLegacyTransfer(Slot slot, LiveTask outgoing, LiveTask incoming, boolean collect,
            boolean front, Promotion ticket, java.util.function.BooleanSupplier current,
            Consumer<MiStepLegacyTaskTransfer.Result> completed) {
        MiStepLegacyTaskTransfer.sTrace = MiStepHost::log;
        final boolean flip = ticket != null && ticket.legacyTransfer && ticket.nativeFlip
                && slot.index != SLOT_TOP && slot.index < CELL_SLOT_COUNT;
        final MiStepLayout geometry = ticket != null && ticket.previousLayout != null
                ? ticket.previousLayout : layout;
        final MiStepLayout target = ticket != null && ticket.targetLayout != null
                ? ticket.targetLayout : geometry;
        final LiveSwapZoom.Zoom oldZoom = flip ? new LiveSwapZoom.Zoom(++zoomCommandGeneration,
                geometry.mainScale, geometry.mainOffsetX, geometry.mainOffsetY) : null;
        final LiveSwapZoom.Zoom targetZoom = flip ? new LiveSwapZoom.Zoom(++zoomCommandGeneration,
                target.mainScale, target.mainOffsetX, target.mainOffsetY) : null;
        final java.util.concurrent.atomic.AtomicReference<Object> flipReplay =
                new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicBoolean flipMutated =
                new java.util.concurrent.atomic.AtomicBoolean();
        final LegacyFlipDriver flipDriver = flip
                ? new LegacyFlipDriver(ticket, targetZoom, flipReplay) : null;
        Consumer<MiStepLegacyTaskTransfer.Result> finish = result -> main.post(() -> {
            LiveSwapZoom.closeReplay(flipReplay.getAndSet(null));
            log("legacy sync handoff slot=" + slot.index + " out=" + (outgoing == null ? "-" : outgoing.id)
                    + " in=" + (incoming == null ? "-" : incoming.id) + " flip=" + flip
                    + " committed=" + result.committed + " animated=" + result.animated
                    + " restored=" + result.original + " detail=" + result.detail);
            completed.accept(result);
        });
        final MiStepLegacyTaskMotion motion;
        final float targetSideScale = (slot.index > SLOT_MAIN && slot.index < CELL_SLOT_COUNT)
                ? target.cellScale(slot.index - 1) : scaleFor(slot);
        try {
            if (ticket != null && ticket.legacyTransfer && slot.index != SLOT_TOP) {
                final LiveSwapGeometry.Rect outStart, inEnd;
                if (slot.index < CELL_SLOT_COUNT) {
                    outStart = liveCellRect(geometry, slot.index);
                    inEnd = liveCellRect(target, slot.index);
                } else {
                    int[] rect = slot.rect;
                    if (rect == null) throw new IllegalStateException("legacy cell geometry unavailable");
                    float sideScale = scaleFor(slot);
                    LiveSwapGeometry.Rect fallbackCell = new LiveSwapGeometry.Rect(rect[0], rect[1],
                            screenW * sideScale, screenH * sideScale);
                    outStart = fallbackCell;
                    inEnd = fallbackCell;
                }
                LiveSwapGeometry.Rect outEnd = liveMainRect(target);
                LiveSwapGeometry.Rect inStart = liveMainRect(geometry);
                boolean hideSideOnFinish = !collect && incoming == null;
                Object sideContainer = hideSideOnFinish
                        ? MiStepLegacyTaskTransfer.surface(slot.controller) : null;
                MiStepLegacyTaskMotion.Peer[] motionPeers = null;
                Object[] cellBackgrounds;
                if (flip) {
                    cellBackgrounds = new Object[CELL_SLOT_COUNT - 1];
                    for (int i = 1; i < CELL_SLOT_COUNT; i++) cellBackgrounds[i - 1] = slots[i].cellBackground;
                    if (!ticket.livePeers.isEmpty()) {
                        motionPeers = new MiStepLegacyTaskMotion.Peer[ticket.livePeers.size()];
                        for (int i = 0; i < ticket.livePeers.size(); i++) {
                            Slot pSlot = ticket.livePeers.get(i).slot;
                            LiveSwapGeometry.Task pTask = new LiveSwapGeometry.Task(
                                    pSlot.taskId, pSlot.taskToken, screenW, screenH,
                                    liveCellRect(geometry, pSlot.index), liveCellRect(target, pSlot.index));
                            motionPeers[i] = new MiStepLegacyTaskMotion.Peer(pTask, pSlot.controller,
                                    logicalBounds(pSlot), geometry.cellScale(pSlot.index - 1),
                                    target.cellScale(pSlot.index - 1));
                        }
                    }
                } else {
                    cellBackgrounds = slot.cellBackground == null ? null : new Object[]{slot.cellBackground};
                }
                motion = new MiStepLegacyTaskMotion(liveHostRootSurface(),
                        outgoing == null ? null : new LiveSwapGeometry.Task(
                                outgoing.id, outgoing.token, screenW, screenH, outStart, outEnd),
                        incoming == null ? null : new LiveSwapGeometry.Task(
                                incoming.id, incoming.token, screenW, screenH, inStart, inEnd),
                        motionPeers, cellBackgrounds, sideContainer, ticket.liveBackdrop,
                        hideSideOnFinish, flip, new Rect(0, geometry.topStrip, screenW, screenH));
            } else motion = null;
        } catch (Throwable failure) {
            finish.accept(new MiStepLegacyTaskTransfer.Result(false, true, false, failure.toString()));
            return;
        }
        final java.util.concurrent.atomic.AtomicReference<MiStepLegacyTaskTransfer> transferRef =
                flip ? new java.util.concurrent.atomic.AtomicReference<>() : null;
        if (flipDriver != null) {
            final java.util.concurrent.atomic.AtomicBoolean prequeueRequested =
                    new java.util.concurrent.atomic.AtomicBoolean();
            motion.setProgress(value -> {
                if (value >= MiStepLegacyTaskMotion.PREQUEUE_VALUE
                        && prequeueRequested.compareAndSet(false, true)) {
                    executeOnShell(() -> {
                        MiStepLegacyTaskTransfer transfer = transferRef == null ? null : transferRef.get();
                        if (transfer != null) transfer.prequeue();
                    });
                }
                if (value < MiStepLegacyTaskMotion.PRECOMMIT_VALUE || flipDriver.started) return;
                if (!externalPromotionCurrent(ticket) || !current.getAsBoolean()) return;
                flipMutated.set(true);
                flipDriver.start();
            });
        }
        if (!executeOnShell(() -> {
            try {
                if (!current.getAsBoolean()) throw new IllegalStateException("stale legacy binding");
                Object fromInfo = outgoing == null ? null : rootInfo(outgoing);
                Object toInfo = incoming == null ? null : rootInfo(incoming);
                if (outgoing != null && fromInfo == null && incoming == null
                        && absentFromShellAndController(slot, outgoing)) {
                    finish.accept(new MiStepLegacyTaskTransfer.Result(true, false, false, "task already gone"));
                    return;
                }
                final int fromMode = fromInfo == null ? 0 : windowModeOf(fromInfo);
                if ((outgoing != null && (!ordinaryRoot(fromInfo, fromMode)
                        || (fromMode != 6 && fromMode != 1)))
                        || (incoming != null && (!ordinaryRoot(toInfo, 1)
                        || (collect && !mainTaskVisible(toInfo)))))
                    throw new IllegalStateException("legacy source identity or role changed");
                MiStepLegacyTaskTransfer.Key from = legacyKey(outgoing, fromInfo);
                MiStepLegacyTaskTransfer.Key to = legacyKey(incoming, toInfo);
                LiveTask home = collect ? existingHomeForCollection(incoming) : null;
                if (home != null && !isHomeRoot(rootInfo(home)))
                    throw new IllegalStateException("same Home unavailable for collection");
                if (ticket != null && home != null) {
                    ticket.collectionHome = home;
                    ticket.liveMainUserId = XposedHelpers.getIntField(rootInfo(home), "userId");
                }
                if (ticket != null && from != null) ticket.liveMainUserId = from.user;
                if (ticket != null && ticket.previousMainCandidate != null && to != null)
                    ticket.previousMainCandidate.userId = to.user;

                Object wct = newTaskWct(), undo = newTaskWct();
                if (from != null) {
                    appendLegacyFullscreen(wct, slot, from.token, front);
                    if (fromMode == 6) appendLegacySide(undo, slot, from.token, true);
                    else appendLegacyFullscreen(undo, slot, from.token, front);
                }
                if (to != null) {
                    if (home != null) XposedHelpers.callMethod(wct, "reorder", home.token, true);
                    appendLegacySide(wct, slot, to.token, false);
                    appendLegacyFullscreen(undo, slot, to.token, true);
                }
                if (ticket != null) for (Object token : ticket.otherSideTokens) {
                    XposedHelpers.callMethod(wct, "setHidden", token, false);
                    XposedHelpers.callMethod(wct, "reorder", token, true);
                }
                final Object[] revealedLeash = {null};
                MiStepTopTaskTransition reveal = ticket == null ? null : ticket.revealTransition;
                // 收纳到达 100% 后先隐藏 '+' 并等待一帧；原地放大翻边到达 100% 后并行提交新侧布局帧与 WMS 缩放回放。
                final Consumer<Consumer<Boolean>> beforeCommit;
                final Consumer<Consumer<Boolean>> beforeRollback;
                final java.util.function.BiConsumer<Object, Boolean> onSurfaceCommit;
                if (flip) {
                    beforeCommit = ready -> main.post(() -> {
                        flipMutated.set(true);
                        final long waitAt = SystemClock.uptimeMillis();
                        log("legacy flip zoom stage=animEnd preStarted=" + flipDriver.started
                                + " preDone=" + flipDriver.done + " uptime=" + waitAt);
                        flipDriver.await(ok -> {
                            log("legacy flip zoom stage=gate ok=" + ok + " waited="
                                    + (SystemClock.uptimeMillis() - waitAt)
                                    + " preDone=" + flipDriver.done + " uptime=" + SystemClock.uptimeMillis());
                            if (ok) {
                                ready.accept(true);
                            } else {
                                flipMutated.set(false);
                                LiveSwapZoom.Zoom restoreZoom = oldZoom.withNewGeneration(++zoomCommandGeneration);
                                commitLegacyFlip(ticket, restoreZoom, true, flipReplay,
                                        ignored -> ready.accept(false));
                            }
                        });
                    });
                    beforeRollback = ready -> main.post(() -> {
                        if (!flipMutated.get()) { ready.accept(true); return; }
                        Runnable restore = () -> {
                            if (!flipMutated.compareAndSet(true, false)) {
                                ready.accept(true);
                                return;
                            }
                            LiveSwapZoom.Zoom restoreZoom = oldZoom.withNewGeneration(++zoomCommandGeneration);
                            commitLegacyFlip(ticket, restoreZoom, true, flipReplay, ready);
                        };
                        if (flipDriver != null && flipDriver.started && !flipDriver.done)
                            flipDriver.await(ignored -> main.post(restore));
                        else restore.run();
                    });
                    onSurfaceCommit = (tx, rollback) -> {
                        Object replay = flipReplay.getAndSet(null);
                        if (LiveSwapZoom.replayOpen(replay)) {
                            try { XposedHelpers.callMethod(tx, "merge", replay); }
                            finally { LiveSwapZoom.closeReplay(replay); }
                        } else if (!rollback) {
                            LiveSwapZoom.closeReplay(replay);
                            throw new IllegalStateException("legacy flip WMS finish replay missing");
                        }
                    };
                } else {
                    beforeCommit = (collect && ticket != null
                            && ticket.legacyTransfer && slot.index != SLOT_TOP)
                            ? ready -> main.post(() -> prepareCollectHandoff(ticket, ready)) : null;
                    beforeRollback = null;
                    if (ticket == null && incoming != null && !collect && slot.launchPopPending) {
                        // beta54（任务3）：adoption 的 giveView() 在同一条 tx 里会把 leash 写成满格 alpha=1；
                        // 在这条即将提交的原子事务末尾立即改回 0.65× 居中 + alpha=0，并锁 parent alpha=0。
                        onSurfaceCommit = (tx, rollback) -> {
                            if (rollback || !slot.launchPopPending) return;
                            try {
                                Object popLeash = getSurfaceField(slot.controller, "mTaskLeash");
                                if (popLeash != null)
                                    writeSideLaunchPopTransform(tx, slot, popLeash,
                                            SideLaunchZoomGeometry.START_SCALE, 0f);
                                Object popParent = getSurfaceField(slot.controller, "mSurfaceControl");
                                if (popParent != null)
                                    XposedHelpers.callMethod(tx, "setAlpha", popParent, 0f);
                            } catch (Throwable maskError) {
                                log("legacy launch pop precommit mask failed: " + maskError);
                            }
                        };
                    } else onSurfaceCommit = null;
                }
                Runnable submit = () -> {
                    try {
                        log("legacy takeoff zoom stage=submit flip=" + flip + " uptime="
                                + SystemClock.uptimeMillis());
                        MiStepLegacyTaskTransfer transfer = new MiStepLegacyTaskTransfer(slot.controller, from, fromMode, to,
                                logicalBounds(slot), targetSideScale, wct, undo, key -> {
                                    try { return rootInfo(new LiveTask(key.id, key.token, null)); }
                                    catch (Exception error) { throw new IllegalStateException(error); }
                                }, current, action -> main.postDelayed(() -> executeOnShell(action), 48L),
                                action -> main.post(() -> executeOnShell(action)),
                                reveal == null ? null : (tx, leash) -> {
                                    TopTaskReturnPolicy.RevealFrame frame = reveal.initialRevealFrame();
                                    if (frame == null) return;
                                    XposedHelpers.callMethod(tx, "setMatrix", leash, frame.scaleX, 0f, 0f, frame.scaleY);
                                    XposedHelpers.callMethod(tx, "setPosition", leash, frame.x, frame.y);
                                    revealedLeash[0] = leash;
                                }, motion, beforeCommit, beforeRollback, onSurfaceCommit, result -> {
                                    if (result.committed && reveal != null && revealedLeash[0] != null)
                                        reveal.setLiveSurface(revealedLeash[0]);
                                    // 对齐 HyperOS finishLiveResult：在 Shell 完成回调就地交接主区焦点并置位
                                    // liveMainFocusPrepared，根治收纳焦点卡死副格及 120ms 收尾僵停。
                                    if (result.committed && ticket != null && ticket.legacyTransfer
                                            && externalPromotionCurrent(ticket)) {
                                        try { ticket.liveMainFocusResult = requestLiveMainFocus(ticket); }
                                        catch (Throwable error) {
                                            ticket.liveMainFocusResult = PromotionFocusTransfer.Result.UNAVAILABLE;
                                            log("legacy live main focus request unavailable: " + error);
                                        }
                                        ticket.liveMainFocusPrepared = true;
                                        log("legacy live main focus result=" + ticket.liveMainFocusResult + " task="
                                                + (ticket.nativeCollect ? (ticket.collectionHome == null ? -1
                                                        : ticket.collectionHome.id) : ticket.taskId)
                                                + " uptime=" + SystemClock.uptimeMillis());
                                    }
                                    finish.accept(result);
                                });
                        transfer.hideOutgoingOnReturn(ticket != null && ticket.background);
                        if (transferRef != null) transferRef.set(transfer);
                        transfer.start();
                    } catch (Throwable failure) {
                        finish.accept(new MiStepLegacyTaskTransfer.Result(false, true, false, failure.toString()));
                    }
                };
                if (to == null) submit.run();
                else if (ticket != null && ticket.legacySidePrep != null)
                    awaitLegacySidePrep(ticket, ticket.legacySidePrep, home,
                            collect && ticket.legacyTransfer && slot.index != SLOT_TOP,
                            current, submit, finish);
                else prepareLegacySide(to, collect && ticket != null && ticket.legacyTransfer
                        && slot.index != SLOT_TOP, home, ticket, current, submit, finish);
            } catch (Throwable failure) {
                finish.accept(new MiStepLegacyTaskTransfer.Result(false, true, false, failure.toString()));
            }
        })) finish.accept(new MiStepLegacyTaskTransfer.Result(false, true, false, "no Shell queue"));
    }

    private MiStepLegacyTaskTransfer.Key legacyKey(LiveTask task, Object info) {
        return task == null ? null : new MiStepLegacyTaskTransfer.Key(
                task.id, XposedHelpers.getIntField(info, "userId"), task.token);
    }

    private static Object newTaskWct() {
        return ShellCompat.construct(XposedHelpers.findClass("android.window.WindowContainerTransaction",
                MiStepHost.class.getClassLoader()));
    }

    private void appendLegacySide(Object wct, Slot slot, Object token, boolean restoreCaption) {
        XposedHelpers.callMethod(wct, "setWindowingMode", token, 6);
        XposedHelpers.callMethod(wct, "setBounds", token, logicalBounds(slot));
        applyTopConfiguration(wct, token, slot);
        if (restoreCaption && slot.index != SLOT_TOP && slot.controller != null) {
            try {
                ShellCompat.addTaskViewCaptionInsets(wct, token, slot.controller,
                        android.view.WindowInsets.Type.captionBar());
            } catch (Throwable error) { log("legacy side caption restore skipped: " + error); }
        }
        XposedHelpers.callMethod(wct, "setFocusable", token, true);
        XposedHelpers.callMethod(wct, "setHidden", token, false);
        XposedHelpers.callMethod(wct, "reorder", token, true);
    }

    private void appendLegacyFullscreen(Object wct, Slot slot, Object token, boolean front) {
        XposedHelpers.callMethod(wct, "setWindowingMode", token, 0);
        XposedHelpers.callMethod(wct, "setBounds", token, new Rect());
        if (slot.index != SLOT_TOP && slot.controller != null) {
            try {
                ShellCompat.removeTaskViewCaptionInsets(wct, token, slot.controller,
                        android.view.WindowInsets.Type.captionBar());
            } catch (Throwable error) { log("legacy fullscreen caption removal skipped: " + error); }
        }
        if (slot.index == SLOT_TOP) {
            XposedHelpers.callMethod(wct, "setAppBounds", token, (Object) null);
            XposedHelpers.callMethod(wct, "setScreenSizeDp", token, 0, 0);
            XposedHelpers.callMethod(wct, "setSmallestScreenWidthDp", token, 0);
        }
        XposedHelpers.callMethod(wct, "setFocusable", token, true);
        XposedHelpers.callMethod(wct, "setHidden", token, !front);
        XposedHelpers.callMethod(wct, "reorder", token, front);
    }

    /** 与状态栏隐藏并行申请精确侧格租约；Home 的 visible/3帧验收仍留在起飞 gate 之后。 */
    private void startLegacySidePrep(Promotion ticket, LiveTask incoming, boolean collectReveal) {
        if (ticket == null || incoming == null || ticket.legacySidePrep != null) return;
        final LegacySidePrep prep = new LegacySidePrep();
        ticket.legacySidePrep = prep;
        ticket.legacySideRequest = prep.request;
        if (!executeOnShell(() -> {
            try {
                Object info = rootInfo(incoming);
                if (info == null || !ordinaryRoot(info, 1) || !externalPromotionCurrent(ticket)) {
                    settleLegacySidePrep(ticket, prep, false, "legacy side source identity unavailable");
                    return;
                }
                MiStepLegacyTaskTransfer.Key task = legacyKey(incoming, info);
                final android.os.Bundle row = new android.os.Bundle();
                row.putBinder("owner", desktopSceneOwner);
                row.putBinder("task", (android.os.IBinder) XposedHelpers.callMethod(task.token, "asBinder"));
                row.putBinder("request", prep.request);
                row.putInt("taskId", task.id);
                row.putInt("displayId", 0);
                row.putInt("userId", task.user);
                row.putBoolean("collectReveal", collectReveal);
                Runnable timeout = () -> settleLegacySidePrep(ticket, prep, false,
                        "legacy side lease timed out");
                synchronized (prep) { prep.timeout = timeout; }
                main.postDelayed(timeout, 1500L);
                ctx.sendOrderedBroadcast(new Intent(MiStepDesktopLaunchBridge.ACTION)
                                .setPackage("android").putExtra("legacySide", row),
                        android.Manifest.permission.WRITE_SECURE_SETTINGS,
                        new BroadcastReceiver() {
                            @Override public void onReceive(Context context, Intent intent) {
                                if (getResultCode() != -1)
                                    settleLegacySidePrep(ticket, prep, false, "legacy side lease refused");
                                else settleLegacySidePrep(ticket, prep, true, null);
                            }
                        }, main, 0, null, null);
            } catch (Throwable unavailable) {
                settleLegacySidePrep(ticket, prep, false, unavailable.toString());
            }
        })) settleLegacySidePrep(ticket, prep, false, "legacy side Shell queue unavailable");
    }

    private void settleLegacySidePrep(Promotion ticket, LegacySidePrep prep, boolean ok, String error) {
        java.util.List<Consumer<Boolean>> copy = null;
        boolean release = false;
        synchronized (prep) {
            if (prep.settled) return;
            prep.settled = true;
            prep.ok = ok;
            prep.error = error;
            if (prep.timeout != null) main.removeCallbacks(prep.timeout);
            if (!prep.waiters.isEmpty()) {
                copy = new java.util.ArrayList<>(prep.waiters);
                prep.waiters.clear();
            }
            if (prep.releaseRequested) {
                release = true;
                prep.releaseRequested = false;
            }
            log("legacy takeoff zoom stage=sidePrep ok=" + ok + " uptime=" + SystemClock.uptimeMillis()
                    + (error == null ? "" : " reason=" + error));
        }
        if (release) {
            if (ticket.legacySideRequest == prep.request) ticket.legacySideRequest = null;
            sendLegacySideRelease(prep.request);
        }
        if (copy != null) {
            final java.util.List<Consumer<Boolean>> waiters = copy;
            main.post(() -> { for (Consumer<Boolean> waiter : waiters) waiter.accept(ok); });
        }
    }

    private void awaitLegacySidePrep(Promotion ticket, LegacySidePrep prep, LiveTask home,
            boolean collectReveal, java.util.function.BooleanSupplier current,
            Runnable submit, Consumer<MiStepLegacyTaskTransfer.Result> failed) {
        Runnable resume = () -> {
            boolean ok;
            String error;
            synchronized (prep) { ok = prep.ok; error = prep.error; }
            if (!externalPromotionCurrent(ticket) || !current.getAsBoolean()) {
                failed.accept(new MiStepLegacyTaskTransfer.Result(
                        false, true, false, "cancelled after legacy side lease"));
                return;
            }
            if (!ok) {
                failed.accept(new MiStepLegacyTaskTransfer.Result(false, true, false,
                        error == null ? "legacy side lease refused" : error));
                return;
            }
            if (collectReveal && home != null) {
                awaitLegacyCollectHome(home, current, submit, failed, 0);
                return;
            }
            if (!executeOnShell(submit))
                failed.accept(new MiStepLegacyTaskTransfer.Result(
                        false, true, false, "legacy side Shell queue unavailable"));
        };
        boolean settled;
        synchronized (prep) {
            settled = prep.settled;
            if (!settled) prep.waiters.add(ignored -> resume.run());
        }
        if (settled) main.post(resume);
    }

    private void sendLegacySideRelease(android.os.IBinder request) {
        if (request == null) return;
        try {
            android.os.Bundle row = new android.os.Bundle();
            row.putBinder("owner", desktopSceneOwner);
            row.putBinder("request", request);
            ctx.sendBroadcast(new Intent(MiStepDesktopLaunchBridge.ACTION).setPackage("android")
                    .putExtra("legacySideRelease", row), android.Manifest.permission.WRITE_SECURE_SETTINGS);
        } catch (Throwable ignored) { }
    }

    private void prepareLegacySide(MiStepLegacyTaskTransfer.Key task, boolean collectReveal,
            LiveTask home, Promotion ticket, java.util.function.BooleanSupplier current,
            Runnable submit, Consumer<MiStepLegacyTaskTransfer.Result> failed) {
        java.util.concurrent.atomic.AtomicBoolean delivered = new java.util.concurrent.atomic.AtomicBoolean();
        final android.os.IBinder request = new android.os.Binder();
        if (ticket != null) ticket.legacySideRequest = request;
        Runnable timeout = () -> {
            if (delivered.compareAndSet(false, true))
                failed.accept(new MiStepLegacyTaskTransfer.Result(false, true, false, "legacy side lease timed out"));
        };
        final android.os.Bundle row = new android.os.Bundle();
        row.putBinder("owner", desktopSceneOwner);
        row.putBinder("task", (android.os.IBinder) XposedHelpers.callMethod(task.token, "asBinder"));
        row.putBinder("request", request);
        row.putInt("taskId", task.id);
        row.putInt("displayId", 0);
        row.putInt("userId", task.user);
        row.putBoolean("collectReveal", collectReveal);
        main.postDelayed(timeout, 1500L);
        try {
            ctx.sendOrderedBroadcast(new Intent(MiStepDesktopLaunchBridge.ACTION).setPackage("android")
                    .putExtra("legacySide", row), android.Manifest.permission.WRITE_SECURE_SETTINGS,
                    new BroadcastReceiver() {
                        @Override public void onReceive(Context context, Intent intent) {
                            if (!delivered.compareAndSet(false, true)) return;
                            main.removeCallbacks(timeout);
                            if (getResultCode() != -1) {
                                failed.accept(new MiStepLegacyTaskTransfer.Result(
                                        false, true, false, "legacy side lease refused"));
                                return;
                            }
                            if (collectReveal && home != null) {
                                awaitLegacyCollectHome(home, current, submit, failed, 0);
                                return;
                            }
                            if (!executeOnShell(submit))
                                failed.accept(new MiStepLegacyTaskTransfer.Result(
                                        false, true, false, "legacy side Shell queue unavailable"));
                        }
                    }, main, 0, null, null);
        } catch (Throwable unavailable) {
            main.removeCallbacks(timeout);
            if (delivered.compareAndSet(false, true))
                failed.accept(new MiStepLegacyTaskTransfer.Result(false, true, false, unavailable.toString()));
        }
    }

    /** 收纳起飞前等待被预唤醒的真实 Home 进入 visible=true 并完成两帧绘制提交，消除 420ms 裸壁纸。 */
    private void awaitLegacyCollectHome(LiveTask home, java.util.function.BooleanSupplier current,
            Runnable submit, Consumer<MiStepLegacyTaskTransfer.Result> failed, int attempt) {
        if (!executeOnShell(() -> {
            if (!current.getAsBoolean()) {
                failed.accept(new MiStepLegacyTaskTransfer.Result(
                        false, true, false, "cancelled while awaiting Home reveal"));
                return;
            }
            boolean visible = false;
            try {
                Object homeInfo = rootInfo(home);
                visible = homeInfo != null && isHomeRoot(homeInfo) && mainTaskVisible(homeInfo);
            } catch (Throwable ignored) { }
            if (visible) {
                final View drawingRoot = root;
                if (drawingRoot != null && drawingRoot.isAttachedToWindow()) {
                    // 等待 3 帧（144Hz 约 21ms）确保刚被唤醒的 Launcher 首帧完成合成，避免起飞首帧闪空白。
                    main.post(() -> drawingRoot.postOnAnimation(() -> drawingRoot.postOnAnimation(
                            () -> drawingRoot.postOnAnimation(() -> {
                                if (!executeOnShell(submit))
                                    failed.accept(new MiStepLegacyTaskTransfer.Result(
                                            false, true, false, "legacy collect Shell queue unavailable"));
                            }))));
                } else {
                    submit.run();
                }
                return;
            }
            if (attempt < 15) {
                main.postDelayed(() -> awaitLegacyCollectHome(home, current, submit, failed, attempt + 1), 16L);
            } else {
                log("legacy collect Home visible wait timed out after " + attempt + " checks; continuing");
                submit.run();
            }
        })) {
            failed.accept(new MiStepLegacyTaskTransfer.Result(
                    false, true, false, "legacy collect Home check queue unavailable"));
        }
    }

    /** 释放 system_server 侧精确 Legacy 临时租约；成功路径排在 publishDesktopSideTasks 之后发送以防空窗。 */
    private void releaseLegacySideLease(Promotion ticket, boolean afterPublish) {
        if (ticket == null) return;
        final LegacySidePrep prep = ticket.legacySidePrep;
        if (prep != null) {
            boolean settled;
            synchronized (prep) {
                settled = prep.settled;
                if (!settled) prep.releaseRequested = true;
            }
            if (!settled) return;
        }
        final android.os.IBinder request = ticket.legacySideRequest;
        if (request == null) return;
        ticket.legacySideRequest = null;
        Runnable dispatch = () -> sendLegacySideRelease(request);
        if (afterPublish) {
            if (!executeOnShell(dispatch)) dispatch.run();
        } else {
            dispatch.run();
        }
    }

    private boolean setLiveSwapInputBlocked(boolean on) {
        if (transitionInput == null) return !on;
        if (on) {
            boolean acquired = transitionInput.block();
            if (acquired && transitionInputStartedAt == 0L) {
                transitionInputStartedAt = SystemClock.uptimeMillis();
                log("live input acquired uptime=" + transitionInputStartedAt);
            }
            return acquired;
        }
        transitionInputReleaseRequestedAt = SystemClock.uptimeMillis();
        log("live input final frame requested uptime=" + transitionInputReleaseRequestedAt);
        transitionInput.releaseAfterFrame();
        return true;
    }

    private long transitionInputStartedAt, transitionInputReleaseRequestedAt;

    private void acquireTransitionInputWindow() {
        if (transitionInputWindow != null) return;
        View blocker = new View(ctx);
        blocker.setOnTouchListener((view, event) -> true);
        blocker.setOnDragListener((view, event) -> contentDrag != null
                && contentDrag.dispatchTransition(event, view));
        blocker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams();
        params.copyFrom(lp);
        params.setTitle("MiStepTransitionInput");
        // A sibling window sits above the borrowed app surfaces under Host's root.
        // Merely widening Host's own touch region cannot cover its higher children.
        wm.addView(blocker, params);
        transitionInputWindow = blocker;
    }

    private void releaseTransitionInputWindow() {
        View blocker = transitionInputWindow;
        transitionInputWindow = null;
        if (blocker == null) return;
        blocker.setVisibility(View.GONE);
        try { wm.removeViewImmediate(blocker); }
        catch (Throwable error) { log("live input window release: " + error); }
        if (transitionInputStartedAt != 0L) {
            long now = SystemClock.uptimeMillis();
            log("live input released uptime=" + now + " heldMs=" + (now - transitionInputStartedAt)
                    + " finalFrameMs=" + (transitionInputReleaseRequestedAt == 0L
                            ? -1L : now - transitionInputReleaseRequestedAt));
            transitionInputStartedAt = transitionInputReleaseRequestedAt = 0L;
        }
    }

    private Object liveHostRootSurface() {
        if (root == null || !root.isAttachedToWindow() || !root.isHardwareAccelerated())
            throw new IllegalStateException("live Host window unavailable");
        Object viewRoot = XposedHelpers.callMethod(root, "getViewRootImpl");
        Object surface = viewRoot == null ? null : XposedHelpers.callMethod(viewRoot, "getSurfaceControl");
        if (surface == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid")))
            throw new IllegalStateException("live Host root surface unavailable");
        return surface;
    }

    private static LiveSwapGeometry.Rect liveMainRect(MiStepLayout geometry) {
        return new LiveSwapGeometry.Rect(geometry.mainOffsetX, geometry.mainOffsetY,
                geometry.width * geometry.mainScale, geometry.height * geometry.mainScale);
    }

    private static LiveSwapGeometry.Rect liveCellRect(MiStepLayout geometry, int index) {
        int[] bounds = geometry.cellBounds(index - 1);
        float scale = geometry.cellScale(index - 1);
        return new LiveSwapGeometry.Rect(bounds[0], bounds[1],
                geometry.width * scale, geometry.height * scale);
    }

    private static Rect liveSideStrip(MiStepLayout geometry) {
        if(geometry.tabletLandscape)return new Rect(0,geometry.toolHeight,geometry.width,geometry.topStrip);
        return new Rect(geometry.mainOnRight ? 0 : geometry.mainWidth, geometry.topStrip,
                geometry.mainOnRight ? geometry.sideWidth : geometry.width, geometry.height);
    }

    private boolean livePeerBindingsCurrent(Promotion ticket) {
        for (LivePeerBinding peer : ticket.livePeers) {
            Slot slot = peer.slot;
            if (!isActive(slot) || slot.taskEpoch != peer.epoch || slot.taskId != peer.id
                    || slot.controller != peer.controller || !peer.token.equals(slot.taskToken)
                    || !slot.occupied || slot.parked || slot.frozen || slot.promoting || slot.launching)
                return false;
        }
        return true;
    }

    /** Real A/B leashes stay in their original columns as their roles expand/shrink. */
    private void startLiveSwap(Promotion ticket) {
        if (!externalPromotionCurrent(ticket) || ticket.previousMain == null) {
            failPromotion(ticket, "live swap scene changed before preparation");
            return;
        }
        final MiStepLayout geometry = layout;
        final WorkspaceOptions options = workspaceOptions;
        final MiStepLayout target = makeAdaptiveLayout(geometry.tabletLandscape
                ? geometry.mainOnRight : options.mainOnRightAfterSwap(geometry.mainOnRight));
        log("live swap mode=" + options.swapMode + " mainRight=" + geometry.mainOnRight + " -> " + target.mainOnRight);
        final int width = screenW, height = screenH;
        final LiveTask first = ticket.previousMain;
        LiveSwapGeometry.Task a = new LiveSwapGeometry.Task(first.id, first.token, width, height,
                liveMainRect(geometry), liveCellRect(target, ticket.slot.index));
        LiveSwapGeometry.Task b = new LiveSwapGeometry.Task(ticket.taskId, ticket.token, width, height,
                liveCellRect(geometry, ticket.slot.index), liveMainRect(target));
        final Object hostSurface;
        final java.util.List<LiveTaskSwapDriver.Peer> peers = new java.util.ArrayList<>();
        final Object[] cellBackgrounds = new Object[CELL_SLOT_COUNT - 1];
        try {
            hostSurface = liveHostRootSurface();
            for (int i = 1; i < CELL_SLOT_COUNT; i++) {
                Slot peer = slots[i];
                cellBackgrounds[i - 1] = peer.cellBackground;
                if (peer == ticket.slot || !peer.occupied) continue;
                if (peer.parked || peer.frozen || peer.carrier || peer.launching || peer.promoting
                        || peer.windowMode != 6 || peer.taskToken == null || peer.controller == null)
                    throw new IllegalStateException("peer not live for flip slot=" + i);
                ticket.livePeers.add(new LivePeerBinding(peer));
                Object peerInfo = rootInfo(new LiveTask(peer));
                if (!ordinaryRoot(peerInfo, 6))
                    throw new IllegalStateException("peer user or identity changed slot=" + i);
                peers.add(new LiveTaskSwapDriver.Peer(new LiveSwapGeometry.Task(peer.taskId,
                        peer.taskToken, width, height, liveCellRect(geometry, i), liveCellRect(target, i)),
                        peer.controller, XposedHelpers.getIntField(peerInfo, "userId")));
            }
            ticket.liveBackdrop = MiStepLiveBackdrop.create(hostSurface, wallpaperBackdrop, width, height,
                    // Include the main/side gap while its normal Host backing is hidden.
                    liveSideStrip(geometry), liveSideStrip(target),
                    canvas -> drawLiveEmptyHints(canvas, geometry, target, 0), MiStepHost::log);
        } catch (Throwable error) { failPromotion(ticket, "live flip Host preparation: " + error); return; }
        ticket.nativeSwap = true;
        ticket.nativeFlip = true;
        ticket.previousLayout = geometry;
        ticket.targetLayout = target;
        ticket.targetMainOnRight = target.mainOnRight;
        final LiveSwapZoom.Zoom oldZoom = new LiveSwapZoom.Zoom(++zoomCommandGeneration,
                geometry.mainScale, geometry.mainOffsetX, geometry.mainOffsetY);
        final LiveSwapZoom.Zoom targetZoom = new LiveSwapZoom.Zoom(++zoomCommandGeneration,
                target.mainScale, target.mainOffsetX, target.mainOffsetY);
        ticket.slot.promoting = true;
        OwnedTask candidate = ownedTasks.computeIfAbsent(first.token, token -> new OwnedTask(first.id, token));
        candidate.recoveryController = ticket.slot.controller;
        candidate.recoveryCandidate = true;
        ticket.previousMainCandidate = candidate;
        OwnedTask oldSide = ownedTasks.get(ticket.token);
        if (oldSide != null) {
            oldSide.recoveryController = ticket.slot.controller;
            oldSide.recoveryCandidate = true;
        }
        ticket.liveVisual = new LiveSwapVisualLease(sideBackingViews[ticket.slot.index], ticket.slot.hint);
        for (int i = 1; i < CELL_SLOT_COUNT; i++) if (i != ticket.slot.index)
            ticket.peerVisuals.add(new LiveSwapVisualLease(sideBackingViews[i], slots[i].hint));
        if (!setLiveSwapInputBlocked(true)) {
            failPromotion(ticket, "transition input window unavailable"); return;
        }
        // Hold the full input region until the final Host draw. App gestures while
        // these tasks are borrowed can start another transition and overwrite their matrices.
        statusBar.runAfterHiddenFrame(ticket, () -> afterLiveHostFrame(ticket, () -> {
            if (!externalPromotionCurrent(ticket) || layout != geometry) {
                failPromotion(ticket, "live swap input frame scene changed");
                return;
            }
            MiStepSwapOverlayBridge.acquire(ctx,main,oldZoom,targetZoom,overlays->{
            if(!externalPromotionCurrent(ticket) || layout!=geometry) {
                overlays.close();failPromotion(ticket,"live toolbox preparation scene changed");return;
            }
            if (!executeOnShell(() -> {
                boolean accepted = false;
                try {
                    if (externalPromotionCurrent(ticket) && layout == geometry && livePeerBindingsCurrent(ticket)) {
                        Object shellTransitions = shellTransitionsObject();
                        if (SystemClock.uptimeMillis() < zoomAnimUntil || !Boolean.TRUE.equals(
                                ShellCompat.call(shellTransitions, "isIdle")))
                            throw new IllegalStateException("workspace or native transition still animating");
                        Object info = rootInfo(first);
                        Object sideInfo = rootInfo(new LiveTask(ticket.slot));
                        if (!ordinaryRoot(info, 1) || !ordinaryRoot(sideInfo, 6))
                            throw new IllegalStateException("live main/side identity changed");
                        int user = XposedHelpers.getIntField(info, "userId");
                        int sideUser = XposedHelpers.getIntField(sideInfo, "userId");
                        ticket.previousMainCandidate.userId = user;
                        if (oldSide != null) oldSide.userId = sideUser;
                        ticket.liveMainUserId = sideUser;
                        traceSwapEvent("before-single-native-transition");
                        LiveTaskSwapDriver.Flip request = new LiveTaskSwapDriver.Flip(a, b, user, sideUser,
                                new Rect(0, 0, width, height), hostSurface, oldZoom, targetZoom,
                                (zoom, done) -> applyLiveZoom(ticket, zoom, done),
                                (zoom, restoring, done) -> applyLiveMainLayout(ticket, zoom, restoring, done),
                                peers.toArray(new LiveTaskSwapDriver.Peer[0]), cellBackgrounds, ticket.liveBackdrop);
                        request.overlays=overlays;
                        accepted = LiveTaskSwapDriver.startFlip(ctx.getClassLoader(), transitions,
                                ticket.slot.controller, request,
                                () -> externalPromotionCurrent(ticket) && livePeerBindingsCurrent(ticket)
                                        && (layout == geometry || layout == target),
                                frames -> { /* Native input follows these real task surfaces. */ },
                                result -> finishLiveResult(ticket, result), MiStepHost::log);
                        ticket.nativeSubmitted = accepted;
                    }
                } catch (Throwable error) { log("native live swap rejected: " + error); }
                if(!accepted)overlays.close();
                if (!accepted) main.post(() -> finishLiveSwap(ticket,
                        new MiStepLiveSwap.Result(false, false,
                                new IllegalStateException("native preflight refused; no fallback transition"))));
            })) {overlays.close();failPromotion(ticket, "live swap Shell queue unavailable");}
            },error->failPromotion(ticket,error));
        }));
    }

    /** 空格提示只画加号，避免动画中重复绘制副格背景。 */
    private void drawLiveEmptyHints(android.graphics.Canvas canvas, MiStepLayout original,
            MiStepLayout target, int revealEmptySlots) {
        // The live backdrop already holds the same Gaussian wallpaper as the resting cells.
        canvas.drawColor(HyperOsStyle.topWallpaperTint(ctx));
        int outer = canvas.save();
        try {
            canvas.scale((float) wallpaperBackdrop.getWidth() / original.width,
                    (float) wallpaperBackdrop.getHeight() / original.height);
            int color = HyperOsStyle.textSecondary(ctx);
            android.graphics.Paint plus = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            for (int i = 1; i < CELL_SLOT_COUNT; i++) {
                Slot slot = slots[i];
                boolean revealed = (revealEmptySlots & (1 << i)) != 0;
                if (slot.hint == null || (!revealed
                        && (slot.occupied || slot.hint.getVisibility() != View.VISIBLE))) continue;
                // Old cells remain until naturally covered by the growing app; target
                // cells emerge below the shrinking app. Finish crops to the target side.
                // A revealed cell paints only its Host hint underneath the moving task.
                int[] before = original.cellBounds(i - 1), after = target.cellBounds(i - 1);
                int[][] positions = java.util.Arrays.equals(before, after)
                        ? new int[][]{before} : new int[][]{before, after};
                for (int[] rect : positions) {
                    int saved = canvas.save();
                    try {
                        canvas.translate(rect[0], rect[1]);
                        canvas.clipRect(0, 0, rect[2] - rect[0], rect[3] - rect[1]);
                        drawEmptyCellPlus(canvas, rect[2] - rect[0], rect[3] - rect[1], color, plus);
                    } finally { canvas.restoreToCount(saved); }
                }
            }
        } finally { canvas.restoreToCount(outer); }
    }

    /** B covers the existing Home; Home, Host direction and WMS Z do not participate. */
    private void startLiveHome(Promotion ticket) {
        if (!externalPromotionCurrent(ticket) || ticket.previousMain != null || ticket.homeBeforeCover == null) {
            failPromotion(ticket, "live Home scene/identity changed before preparation");
            return;
        }
        final MiStepLayout geometry = layout;
        final int width = screenW, height = screenH;
        final Object hostSurface;
        try {
            hostSurface = liveHostRootSurface();
            Rect side = liveSideStrip(geometry);
            ticket.liveBackdrop = MiStepLiveBackdrop.create(hostSurface, wallpaperBackdrop, width, height,
                    side, side, canvas -> drawLiveEmptyHints(canvas, geometry, geometry,
                            1 << ticket.slot.index), MiStepHost::log);
        }
        catch (Throwable error) { failPromotion(ticket, "live Home Host preparation: " + error); return; }
        LiveSwapGeometry.Task app = new LiveSwapGeometry.Task(ticket.taskId, ticket.token, width, height,
                liveCellRect(geometry, ticket.slot.index), liveMainRect(geometry));
        final LiveSwapZoom.Zoom zoom = new LiveSwapZoom.Zoom(++zoomCommandGeneration,
                geometry.mainScale, geometry.mainOffsetX, geometry.mainOffsetY);
        ticket.nativeSwap = true;
        ticket.nativeHome = true;
        ticket.previousLayout = ticket.targetLayout = geometry;
        ticket.slot.promoting = true;
        OwnedTask owned = ownedTasks.get(ticket.token);
        if (owned != null) { owned.recoveryController = ticket.slot.controller; owned.recoveryCandidate = true; }
        ticket.liveVisual = new LiveSwapVisualLease(sideBackingViews[ticket.slot.index], ticket.slot.hint);
        if (!setLiveSwapInputBlocked(true)) {
            failPromotion(ticket, "transition input window unavailable"); return;
        }
        statusBar.runAfterHiddenFrame(ticket, () -> afterLiveHostFrame(ticket, () -> {
            if (!externalPromotionCurrent(ticket) || layout != geometry) {
                failPromotion(ticket, "live Home input frame scene changed");
                return;
            }
            if (!executeOnShell(() -> {
                boolean accepted = false;
                try {
                    if (externalPromotionCurrent(ticket) && layout == geometry) {
                        Object shell = shellTransitionsObject();
                        if (SystemClock.uptimeMillis() < zoomAnimUntil || !Boolean.TRUE.equals(
                                ShellCompat.call(shell, "isIdle")))
                            throw new IllegalStateException("workspace or native transition still animating");
                        java.util.List<?> roots = rootInfos();
                        Object info = null, homeInfo = null;
                        LiveTask appIdentity = new LiveTask(ticket.slot);
                        for (Object task : roots) {
                            if (appIdentity.matches(task)) info = task;
                            else if (ticket.homeBeforeCover.matches(task)) homeInfo = task;
                        }
                        if (!ordinaryRoot(info, 6) || !isHomeRoot(homeInfo) || windowModeOf(homeInfo) != 1)
                            throw new IllegalStateException("live Home/app identity changed");
                        int user = XposedHelpers.getIntField(info, "userId");
                        int homeUser = XposedHelpers.getIntField(homeInfo, "userId");
                        ticket.liveMainUserId = user;
                        if (owned != null) owned.userId = user;
                        java.util.List<LiveTaskSwapDriver.SideRoot> sideRoots = new java.util.ArrayList<>();
                        for (Slot peer : slots) {
                            if (peer == ticket.slot || !canRender(peer) || !presentsSlot(peer)
                                    || !peer.occupied || peer.carrier || peer.frozen || peer.promoting
                                    || peer.launching || peer.closing || peer.taskToken == null || peer.controller == null
                                    || (peer.index == SLOT_TOP && !topFace)) continue;
                            LiveTask identity = new LiveTask(peer);
                            for (Object task : roots) {
                                if (identity.matches(task) && ordinaryRoot(task, 6)) {
                                    sideRoots.add(new LiveTaskSwapDriver.SideRoot(identity.id,
                                            XposedHelpers.getIntField(task, "userId"),
                                            identity.token, peer.controller));
                                    break;
                                }
                            }
                        }
                        LiveTaskSwapDriver.Home request = new LiveTaskSwapDriver.Home(app,
                                ticket.homeBeforeCover.id, ticket.homeBeforeCover.token, user, homeUser,
                                new Rect(0, 0, width, height), hostSurface, zoom,
                                sideRoots.toArray(new LiveTaskSwapDriver.SideRoot[0]),
                                new Object[]{ticket.slot.cellBackground}, ticket.liveBackdrop);
                        accepted = LiveTaskSwapDriver.startHome(ctx.getClassLoader(), transitions,
                                ticket.slot.controller, request,
                                () -> externalPromotionCurrent(ticket) && layout == geometry,
                                frames -> { /* Real task input follows the same surface transaction. */ },
                                result -> finishLiveResult(ticket, result), MiStepHost::log);
                        ticket.nativeSubmitted = accepted;
                    }
                } catch (Throwable error) { log("native Home promotion rejected: " + error); }
                if (!accepted) main.post(() -> finishLiveHome(ticket, new MiStepLiveSwap.Result(false,
                        true, new IllegalStateException("native Home preflight refused; no fallback transition"))));
            })) failPromotion(ticket, "live Home Shell queue unavailable");
        }));
    }

    /** Commit the Host visual/input hole itself before moving real tasks below its window. */
    private void afterLiveHostFrame(Promotion ticket, Runnable action) {
        final View drawingRoot = root;
        if (!externalPromotionCurrent(ticket) || drawingRoot == null
                || !drawingRoot.isAttachedToWindow() || !drawingRoot.isHardwareAccelerated()) {
            failPromotion(ticket, "live Host draw cannot commit");
            return;
        }
        try {
            drawingRoot.getViewTreeObserver().registerFrameCommitCallback(() -> main.post(() -> {
                if (root == drawingRoot && externalPromotionCurrent(ticket)) action.run();
                else failPromotion(ticket, "live Host frame scene changed");
            }));
            drawingRoot.invalidate();
        } catch (Throwable error) { failPromotion(ticket, "live Host frame registration: " + error); }
    }

    private boolean holdsLiveFlipZoom() {
        Promotion active = promotion;
        return active != null && active.nativeFlip && !active.cancelled;
    }

    /** Recovery may run after screen-off, so this deliberately omits entry-only guards. */
    private boolean livePromotionBound(Promotion ticket) {
        return promotion == ticket && !ticket.cancelled && isActive(ticket.slot)
                && sceneEpoch == ticket.sceneEpoch && ticket.slot.taskEpoch == ticket.bindingEpoch
                && ticket.slot.taskId == ticket.taskId && ticket.token.equals(ticket.slot.taskToken);
    }

    private final class LiveZoomRequest implements Runnable {
        final Promotion ticket;
        final LiveSwapZoom.Zoom expected;
        final java.util.function.Consumer<LiveSwapZoom.Ack> completed;
        boolean delivered;
        LiveZoomRequest(Promotion ticket, LiveSwapZoom.Zoom expected,
                java.util.function.Consumer<LiveSwapZoom.Ack> completed) {
            this.ticket = ticket; this.expected = expected; this.completed = completed;
        }
        void complete(LiveSwapZoom.Ack ack) {
            if (delivered) return;
            delivered = true;
            main.removeCallbacks(this);
            if (pendingLiveZoom == this) pendingLiveZoom = null;
            completed.accept(ack);
        }
        void failed(String reason) {
            complete(new LiveSwapZoom.Ack(expected.generation, 0L,
                    expected.scale, expected.x, expected.y, false, reason));
        }
        @Override public void run() { failed("WMS live zoom commit timed out"); }
    }

    private boolean registerLiveZoomReceiver() {
        if (liveZoomReceiver != null) return true;
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                LiveZoomRequest pending = pendingLiveZoom;
                if (intent == null || !LiveSwapZoomProtocol.ACK.equals(intent.getAction())) return;
                Object replay;
                try {
                    replay = intent.getParcelableExtra(LiveSwapZoomProtocol.FINISH_REPLAY,
                            android.view.SurfaceControl.Transaction.class);
                } catch (RuntimeException unreadable) {
                    if (pending != null) pending.failed("WMS finish replay parcel unreadable");
                    return;
                }
            if (pending == null || intent == null
                        || !LiveSwapZoomProtocol.ACK.equals(intent.getAction())
                        || intent.getLongExtra(LiveSwapZoomProtocol.GENERATION, -1L)
                                != pending.expected.generation) {
                LiveSwapZoom.closeReplay(replay); return;
            }
                log("legacy flip zoom stage=ack gen=" + pending.expected.generation + " committed="
                        + intent.getBooleanExtra(LiveSwapZoomProtocol.COMMITTED, false) + " uptime="
                        + SystemClock.uptimeMillis());
                if (!livePromotionBound(pending.ticket)) {
                    LiveSwapZoom.closeReplay(replay);
                    pending.failed("live zoom ticket changed before WMS commit");
                    return;
                }
                pending.complete(new LiveSwapZoom.Ack(pending.expected.generation,
                        intent.getLongExtra(LiveSwapZoomProtocol.TRANSACTION, 0L),
                        Float.intBitsToFloat(intent.getIntExtra(LiveSwapZoomProtocol.SCALE, 0)),
                        Float.intBitsToFloat(intent.getIntExtra(LiveSwapZoomProtocol.X, 0)),
                        Float.intBitsToFloat(intent.getIntExtra(LiveSwapZoomProtocol.Y, 0)),
                        intent.getBooleanExtra(LiveSwapZoomProtocol.COMMITTED, false),
                        intent.getStringExtra(LiveSwapZoomProtocol.ERROR), replay));
            }
        };
        try {
            ctx.registerReceiver(receiver, new IntentFilter(LiveSwapZoomProtocol.ACK),
                    LiveSwapZoomProtocol.PERMISSION, main, Context.RECEIVER_EXPORTED);
            liveZoomReceiver = receiver;
            return true;
        } catch (Throwable error) {
            log("live zoom receiver unavailable: " + error);
            return false;
        }
    }

    /** WMS acknowledgement only; the native driver separately awaits the Host layout frame. */
    private void applyLiveZoom(Promotion ticket, LiveSwapZoom.Zoom target,
            java.util.function.Consumer<LiveSwapZoom.Ack> completed) {
        main.post(() -> {
            LiveZoomRequest request = new LiveZoomRequest(ticket, target, completed);
            if (keyguardLocked || !screenOn || !livePromotionBound(ticket) || !ticket.nativeFlip
                    || !registerLiveZoomReceiver()) {
                request.failed("live zoom ticket/receiver unavailable");
                return;
            }
            if (pendingLiveZoom != null) pendingLiveZoom.failed("live zoom superseded by recovery");
            pendingLiveZoom = request;
            zoomCommandGeneration = Math.max(zoomCommandGeneration, target.generation);
            zoomAnimUntil = SystemClock.uptimeMillis() + LiveSwapZoomProtocol.REQUEST_TIMEOUT_MS;
            ticket.liveZoomGuardUntil = zoomAnimUntil;
            long issuedAt = System.currentTimeMillis();
            log("legacy flip zoom stage=send gen=" + target.generation + " scale=" + target.scale
                    + " x=" + target.x + " y=" + target.y + " uptime=" + SystemClock.uptimeMillis());
            // ZOOM64 renews the WM lease itself. Ordinary transports would eagerly
            // reset the leashes while they still belong to the animation parent.
            // Publish their steady tuple only after the native finish commits.
            Intent intent = new Intent(LiveSwapZoomProtocol.APPLY).setPackage("android");
            intent.putExtra(LiveSwapZoomProtocol.GENERATION, target.generation);
            intent.putExtra(LiveSwapZoomProtocol.SCALE, Float.floatToIntBits(target.scale));
            intent.putExtra(LiveSwapZoomProtocol.X, Float.floatToIntBits(target.x));
            intent.putExtra(LiveSwapZoomProtocol.Y, Float.floatToIntBits(target.y));
            intent.putExtra(LiveSwapZoomProtocol.ISSUED, issuedAt);
            intent.addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY);
            main.postDelayed(request, LiveSwapZoomProtocol.REQUEST_TIMEOUT_MS);
            try { ctx.sendBroadcast(intent, LiveSwapZoomProtocol.PERMISSION); }
            catch (Throwable error) { request.failed("live zoom dispatch failed: " + error); }
        });
    }

    /** This callback confirms only the target Host frame, never the WMS scaling transaction. */
    private void applyLiveMainLayout(Promotion ticket, LiveSwapZoom.Zoom zoom, boolean restoring,
            java.util.function.Consumer<LiveSwapZoom.FrameAck> completed) {
        main.post(() -> {
            MiStepLayout target = restoring ? ticket.previousLayout : ticket.targetLayout;
            View drawingRoot = root;
            java.util.concurrent.atomic.AtomicBoolean delivered = new java.util.concurrent.atomic.AtomicBoolean();
            java.util.function.Consumer<String> fail = error -> {
                if (delivered.compareAndSet(false, true))
                    completed.accept(new LiveSwapZoom.FrameAck(zoom.generation, false, error));
            };
            if (!livePromotionBound(ticket) || !ticket.nativeFlip || target == null
                    || !zoom.sameTuple(target.mainScale, target.mainOffsetX, target.mainOffsetY)
                    || drawingRoot == null || !drawingRoot.isAttachedToWindow()
                    || !drawingRoot.isHardwareAccelerated()) {
                fail.accept("live Host layout generation/scene unavailable");
                return;
            }
            Runnable timeout = () -> fail.accept("live Host layout frame timed out");
            try {
                drawingRoot.getViewTreeObserver().registerFrameCommitCallback(() -> main.post(() -> {
                    if (!livePromotionBound(ticket) || root != drawingRoot || layout != target) {
                        fail.accept("live Host layout changed before frame commit");
                    } else if (delivered.compareAndSet(false, true)) {
                        main.removeCallbacks(timeout);
                        completed.accept(new LiveSwapZoom.FrameAck(zoom.generation, true, null));
                    }
                }));
                main.postDelayed(timeout, LiveSwapZoomProtocol.REQUEST_TIMEOUT_MS);
                applyMainLayout(target);
            } catch (Throwable error) {
                main.removeCallbacks(timeout);
                fail.accept("live Host layout failed: " + error);
            }
        });
    }

    /** Already on Shell's completion turn, after exact roles and the finish Surface commit. */
    private void finishLiveResult(Promotion ticket, MiStepLiveSwap.Result result) {
        boolean mainReady = result.rolesConfirmed && (ticket.nativeCollect ? result.sideOwned
                : ticket.nativeHome ? result.succeeded && !result.sideOwned : result.sideOwned);
        if (mainReady && externalPromotionCurrent(ticket)) {
            try { ticket.liveMainFocusResult = requestLiveMainFocus(ticket); }
            catch (Throwable error) {
                ticket.liveMainFocusResult = PromotionFocusTransfer.Result.UNAVAILABLE;
                log("live main focus request unavailable: " + error);
            }
            ticket.liveMainFocusPrepared = true;
            log("live main focus result=" + ticket.liveMainFocusResult + " task="
                    + (ticket.nativeCollect ? ticket.collectionHome == null ? -1
                            : ticket.collectionHome.id : ticket.taskId)
                    + " uptime=" + SystemClock.uptimeMillis());
        }
        main.post(() -> {
            if (ticket.nativeCollect) finishLiveCollect(ticket, result);
            else if (ticket.nativeHome) finishLiveHome(ticket, result);
            else finishLiveSwap(ticket, result);
        });
    }

    private PromotionFocusTransfer.Result requestLiveMainFocus(Promotion ticket) throws Exception {
        final LiveTask home = ticket.nativeCollect ? ticket.collectionHome : null;
        if (ticket.nativeCollect && home == null) return PromotionFocusTransfer.Result.UNAVAILABLE;
        final int id = home == null ? ticket.taskId : home.id;
        final Object token = home == null ? ticket.token : home.token;
        final int user = ticket.liveMainUserId;
        if (user < 0) return PromotionFocusTransfer.Result.UNAVAILABLE;
        Object service = XposedHelpers.callStaticMethod(
                Class.forName("android.app.ActivityTaskManager"), "getService");
        java.util.List<?> roots = (java.util.List<?>) XposedHelpers.callMethod(service, "getAllRootTaskInfos");
        if (home != null) for (Object info : roots) {
            if (XposedHelpers.getIntField(info, "displayId") != 0
                    || !XposedHelpers.getBooleanField(info, "isFocused")) continue;
            Object focused = XposedHelpers.getObjectField(info, "token");
            // A new main app or native freeform has priority over returning Home.
            // The collected task and other exact side tasks never own main input.
            if (!token.equals(focused) && !ticket.token.equals(focused)
                    && !ticket.otherSideTokens.contains(focused))
                return PromotionFocusTransfer.Result.UNAVAILABLE;
        }
        return PromotionFocusTransfer.request(new PromotionFocusTransfer.Tasks() {
            public PromotionFocusTransfer.State read(int taskId) {
                for (Object info : roots) {
                    if (XposedHelpers.getIntField(info, "taskId") != taskId
                            || (home == null ? !ordinaryRoot(info, 1)
                                    : !isHomeRoot(info) || windowModeOf(info) != 1)) continue;
                    return new PromotionFocusTransfer.State(XposedHelpers.getObjectField(info, "token"),
                            XposedHelpers.getIntField(info, "displayId"),
                            XposedHelpers.getIntField(info, "userId"), windowModeOf(info),
                            mainTaskVisible(info),
                            XposedHelpers.getBooleanField(info, "isFocused"));
                }
                return null;
            }
            public void focus(int taskId) { XposedHelpers.callMethod(service, "setFocusedTask", taskId); }
        }, id, token, user);
    }

    private void finishLiveSwap(Promotion ticket, MiStepLiveSwap.Result result) {
        if (promotion != ticket || ticket.cancelled || ticket.nativeCompleting || !isActive(ticket.slot)) return;
        if (sceneEpoch != ticket.sceneEpoch || ticket.slot.taskEpoch != ticket.bindingEpoch
                || ticket.slot.taskId != ticket.taskId || !ticket.token.equals(ticket.slot.taskToken)) {
            log("stale native completion rejected; scene or original slot binding changed");
            return;
        }
        ticket.nativeCompleting = true;
        // This is a confirmed native finish, after the exact WMS/Host commits.
        // REQUEST_TIMEOUT_MS is a pending-request deadline, not a tap cooldown.
        if (result.rolesConfirmed && ticket.nativeFlip && pendingLiveZoom == null
                && ticket.liveZoomGuardUntil > 0L && zoomAnimUntil == ticket.liveZoomGuardUntil) {
            zoomAnimUntil = 0L;
            writeZoom(true);
        }
        Slot slot = ticket.slot;
        if (result.sideOwned) {
            // 翻边落位事务已提交：焦点请求前即释放状态栏租约开始柔和淡入，
            // 不再等 focus 回调串行结束；finish() 幂等，后续原调用保留作兜底。
        if (ticket.nativeFlip) statusBar.finish(ticket);
            // Facade has retired B and bound the same controller to A already.
            // Clear only the old logical slot; never adopt/relaunch A a second time.
            ownedTasks.remove(ticket.token);
            clearSlot(slot);
            bindTask(slot, ticket.previousMain.id, ticket.previousMain.token);
            if (ticket.previousMainCandidate != null) ticket.previousMainCandidate.recoveryCandidate = false;
            slot.pkg = ticket.previousMain.pkg;
            slot.occupied = true;
            slot.taskVisible = true;
            slot.windowMode = 6;
            slot.promoting = false;
            slot.launching = false;
            slot.parked = false;
            updateHint(slot);
            finishPromotionFocus(ticket, () -> {
                if (promotion != ticket || ticket.cancelled) return;
                traceSwapEvent("single-native-finish-and-focus");
                ticket.cancelled = true;
                promotion = null;
                coveredHome = null;
                restoreLiveSwapVisual(ticket);
                statusBar.finish(ticket);
                publishDesktopSideTasks();
                if (ticket.legacySideRequest != null) releaseLegacySideLease(ticket, true);
                if (result.rolesConfirmed) confirmContentDragPromotion(ticket);
                log("single native swap roles settled main=" + ticket.taskId + " side="
                        + slot.taskId + " animated=" + result.succeeded + " error=" + result.error);
                finishPendingSuspend();
            }, 0);
        } else {
            ticket.cancelled = true;
            promotion = null;
            boolean original = controllerOwns(slot, ticket.taskId, ticket.token)
                    && mayWriteSideSurface(slot) && result.rolesConfirmed;
            if (original) {
                if (ticket.previousMainCandidate != null)
                    ownedTasks.remove(ticket.previousMainCandidate.token, ticket.previousMainCandidate);
                OwnedTask retained = ownedTasks.get(ticket.token);
                if (retained != null) retained.recoveryCandidate = false;
            } else if (!ticket.nativeSubmitted && ticket.previousMainCandidate != null) {
                // Facade refused before a WCT, so this fullscreen A was never ours.
                ownedTasks.remove(ticket.previousMainCandidate.token, ticket.previousMainCandidate);
            }
            slot.promoting = !original;
            slot.frozen = !original;
            restoreLiveSwapVisual(ticket);
            statusBar.finish(ticket);
            publishDesktopSideTasks();
            log("single native swap unconfirmed; original side retained=" + original + " error=" + result.error);
            finishPendingSuspend();
        }
    }

    private void finishLiveHome(Promotion ticket, MiStepLiveSwap.Result result) {
        if (!livePromotionBound(ticket) || ticket.nativeCompleting) return;
        ticket.nativeCompleting = true;
        Slot slot = ticket.slot;
        if (result.succeeded && !result.sideOwned && result.rolesConfirmed) {
            // The facade already gave B to the existing fullscreen listener and committed finishT.
            ticket.handoffAttempted = ticket.handoffComplete = true;
            ownedTasks.remove(ticket.token);
            clearSlot(slot);
            finishPromotionFocus(ticket, () -> completeHomePromotion(ticket), 0);
        } else {
            boolean original = result.sideOwned && result.rolesConfirmed
                    && controllerOwns(slot, ticket.taskId, ticket.token) && mayWriteSideSurface(slot);
            OwnedTask retained = ownedTasks.get(ticket.token);
            if (retained != null && original) retained.recoveryCandidate = false;
            ticket.cancelled = true;
            promotion = null;
            slot.promoting = !original;
            slot.frozen = !original;
            restoreLiveSwapVisual(ticket);
            statusBar.finish(ticket);
            publishDesktopSideTasks();
            log("live Home promotion unconfirmed; original side retained=" + original + " error=" + result.error);
            finishPendingSuspend();
        }
    }

    private void restoreLiveSwapVisual(Promotion ticket) {
        LiveSwapVisualLease visual = ticket.liveVisual;
        ticket.liveVisual = null;
        if (visual != null) visual.restore();
        for (LiveSwapVisualLease peer : ticket.peerVisuals) peer.restore();
        ticket.peerVisuals.clear();
        // Native ownership and the final logical bindings now agree. Reconcile
        // once, after the replacement, rather than hiding between clear/bind.
        for (Slot cell : slots) if (cell.index > SLOT_MAIN) updateCellSurfaceVisibility(cell);
        if (root != null) { root.requestLayout(); root.invalidate(); }
        if (ticket.liveBackdrop != null) {
            ticket.liveBackdrop.closeAfterFrame(root); ticket.liveBackdrop = null;
        }
        if (geometryRefreshAfterLive) {
            geometryRefreshAfterLive = false;
            scheduleDisplayGeometryRefresh();
        }
        if (compactPending && sideScrolling) requestCompaction();
        // The draw also restores backing/hints and removes the wallpaper lease.
        // A gesture begun while the real tasks were borrowed remains consumed to UP.
        setLiveSwapInputBlocked(false);
        resumeNotificationLaunch(ticket);
    }

    private void enqueuePromotion(Promotion ticket) {
        if (promotion != ticket || ticket.cancelled) return;
        if (!executeOnShell(() -> {
            NativeObservation observation = null;
            try {
                if (ticket.cancelled) return;
                Object wct = fullscreenExitTransaction(ticket);
                traceSwapEvent("before-fullscreen-enqueue");
                // Our independent root is not a BubbleHelper child. Use the native queue with
                // the verified non-bubble transaction, without changing the global helper.
                // Keep the side matrix until the native mode change has settled. The actual
                // parent/matrix handoff is one atomic surface transaction in checkPromotion.
                observation = observeNativeCommit(ticket.token, () -> checkPromotion(ticket, 0));
                ShellCompat.call(transitions, "lambda$moveTaskViewToFullscreen$5",
                        wct, ticket.slot.controller);
            } catch (Throwable t) {
                cancelNativeObservation(observation);
                main.post(() -> failPromotion(ticket, "enqueue: " + t));
            }
        })) {
            failPromotion(ticket, "Shell executor unavailable");
        }
    }

    private void closeSwapPreview() {
        closeSwapPreview(null);
    }

    private void closeSwapPreview(Object fallbackStatusOwner) {
        if (promotion != null) stopLiveLift(promotion);
        if (swapPreview == null) {
            statusBar.finish(fallbackStatusOwner);
            return;
        }
        Object statusOwner = swapPreviewStatusOwner;
        SwapPreview closing = swapPreview;
        swapPreview = null;
        swapPreviewStatusOwner = null;
        // removeView can defer teardown: restore only after the matching root detaches.
        closing.close(() -> {
            statusBar.finish(statusOwner);
            statusBar.finish(fallbackStatusOwner);
        });
        if (root != null) root.requestLayout();
    }

    private void stopLiveLift(Promotion ticket) {
        if (ticket == null) return;
        if (ticket.liveLift != null) {
            if (swapPreview != null) swapPreview.seal();
            int[] current = ticket.slot.rect;
            Rect restore = current == null ? null
                    : new Rect(current[0], current[1], current[2], current[3]);
            ticket.liveLift.closeAndRestore(restore);
            ticket.liveLift = null;
        }
        if (ticket.slot.view != null) {
            ticket.slot.view.setElevation(0f);
            ticket.slot.view.requestLayout();
        }
    }

    private void closeCellMovePreview() {
        if (cellMovePreview == null) return;
        cellMovePreview.close();
        cellMovePreview = null;
        if (root != null) root.requestLayout();
    }

    private static void releaseCompactSnapshot(Promotion ticket) {
        if (ticket == null) return;
        if (ticket.compactSnapshot != null && !ticket.compactSnapshot.isRecycled()) {
            ticket.compactSnapshot.recycle();
        }
        ticket.compactSnapshot = null;
        ticket.compactSnapshotRect = null;
    }

    private void finishSwapPreview() {
        finishSwapPreview(0L);
    }

    private void finishSwapPreview(long settleMs) {
        finishSwapPreview(null, settleMs);
    }

    private void finishSwapPreview(Object statusOwner, long settleMs) {
        // Two host frames settle the replacement SurfaceView before revealing it.
        SwapPreview expected = swapPreview;
        Runnable reveal = () -> {
            // A no-preview completion also owns a lease. Old callbacks may never
            // restore a newer exchange, even when both captured a null bridge.
            if (swapPreview == expected) closeSwapPreview(statusOwner);
        };
        if (root != null) root.postOnAnimation(() -> root.postOnAnimation(() -> {
            if (settleMs <= 0L) reveal.run();
            else main.postDelayed(reveal, settleMs);
        }));
        else reveal.run();
    }

    private Object fullscreenExitTransaction(Promotion ticket) throws Exception {
        Object wct = Class.forName("android.window.WindowContainerTransaction")
                .getDeclaredConstructor().newInstance();
        Object token = ticket.token;
        XposedHelpers.callMethod(wct, "setWindowingMode", token, 0);
        XposedHelpers.callMethod(wct, "setBounds", token, new Rect());
        XposedHelpers.callMethod(wct, "setHidden", token, false);
        appendTaskViewExitOverrides(wct, ticket);
        XposedHelpers.callMethod(wct, "reorder", token, !ticket.background);
        // Side roots must remain above the opaque main task in WM's visibility traversal.
        // Their surfaces stay inside their TaskViews and do not cover the main area.
        for (Object sideToken : ticket.otherSideTokens) {
            roleWct(wct, "setForceTranslucent", sideToken, true, ticket.slot);
            roleWct(wct, "setAlwaysOnTop", sideToken, true, ticket.slot);
            XposedHelpers.callMethod(wct, "setFocusable", sideToken, true);
            XposedHelpers.callMethod(wct, "reorder", sideToken, true);
        }
        return wct;
    }

    private void appendTaskViewExitOverrides(Object wct, Promotion ticket) throws Exception {
        Object token = ticket.token;
        ShellCompat.transaction(XposedHelpers.getObjectField(ticket.slot.controller, "mTaskOrganizer"),
                wct, "setInterceptBackPressedOnTaskRoot", token, false);
        ShellCompat.transaction(XposedHelpers.getObjectField(ticket.slot.controller, "mTaskOrganizer"),
                wct, "setTaskForceExcludedFromRecents", token, false);
        ShellCompat.transaction(XposedHelpers.getObjectField(ticket.slot.controller, "mTaskOrganizer"),
                wct, "setDisablePip", token, false);
        ShellCompat.transaction(XposedHelpers.getObjectField(ticket.slot.controller, "mTaskOrganizer"),
                wct, "setDisableLaunchAdjacent", token, false);
        roleWct(wct, "setAlwaysOnTop", token, false, ticket.slot);
        XposedHelpers.callMethod(wct, "setFocusable", token, true);
        if (ticket.slot.index == SLOT_TOP) {
            XposedHelpers.callMethod(wct, "setAppBounds", token, (Object) null);
            XposedHelpers.callMethod(wct, "setScreenSizeDp", token, 0, 0);
            XposedHelpers.callMethod(wct, "setSmallestScreenWidthDp", token, 0);
            roleWct(wct, "setDensityDpi", token, 0, ticket.slot);
        }
        // Keep the actual desktop/app below visible while the returning live surface is small.
        // Surface scaling alone does not prevent WM from occluding that underlying task.
        roleWct(wct, "setForceTranslucent", token,
                ticket.liveMainReveal || ticket.restoreMainOpacityAfterHandoff, ticket.slot);
        ShellCompat.transaction(XposedHelpers.getObjectField(ticket.slot.controller, "mTaskOrganizer"),
                wct, "setTaskTrimmableFromRecents", token, true);
        ShellCompat.removeTaskViewCaptionInsets(
                wct, token, ticket.slot.controller, android.view.WindowInsets.Type.captionBar());
    }

    private void resetTaskMatrix(Object leash) throws Exception {
        if (leash == null) return;
        if (!Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) return;
        Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                .getDeclaredConstructor().newInstance();
        try {
            XposedHelpers.callMethod(tx, "setMatrix", leash, 1f, 0f, 0f, 1f);
            XposedHelpers.callMethod(tx, "setPosition", leash, 0f, 0f);
            XposedHelpers.callMethod(tx, "setWindowCrop", leash, new Rect(0, 0, screenW, screenH));
            XposedHelpers.callMethod(tx, "apply");
        } finally {
            closeSurfaceObject(tx, "close");
        }
    }

    private void restoreTopMainOpacity(Promotion ticket) {
        restoreMainOpacity(ticket, "upper-live-main-opacity-restore", false);
    }

    private void restoreMainOpacity(Promotion ticket, String operation, boolean retainedReturn) {
        if(!executeOnShell(()->{
            try {
                if (retainedReturn && (!ticket.restoreMainOpacityAfterHandoff || !ticket.handoffComplete)) return;
                Object info=rootInfo(new LiveTask(ticket.taskId,ticket.token,ticket.slot.pkg));
                if (!ordinaryRoot(info, 1)
                        || (retainedReturn && isSideToken(ticket.token) && !returnTicketCurrent(ticket))) return;
                Object wct=Class.forName("android.window.WindowContainerTransaction")
                        .getDeclaredConstructor().newInstance();
                roleWct(wct, "setForceTranslucent", ticket.token, false, ticket.slot);
                if (applyWct(operation, wct)) ticket.restoreMainOpacityAfterHandoff = false;
                else log(operation + " not committed task=" + ticket.taskId);
            } catch(Throwable error) {log(operation + ": " + error);}
        }))log(operation + " unavailable: no Shell queue");
    }

    /** Retire only our binding, then return its canonical task surface to the existing DA. */
    private void handoffPromotedTask(Promotion ticket) throws Throwable {
        if (ticket.handoffAttempted || ticket.cancelled) return;
        Object controller = ticket.slot.controller;
        Object organizer = XposedHelpers.getObjectField(controller, "mTaskOrganizer");
        Object lock = XposedHelpers.getObjectField(organizer, "mLock");
        synchronized (lock) {
            Object appeared = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(
                    organizer, "mTasks")).get(ticket.taskId);
            if (appeared == null) return;
            Object info = XposedHelpers.callMethod(appeared, "getTaskInfo");
            Object token = XposedHelpers.getObjectField(info, "token");
            Object current = XposedHelpers.getObjectField(controller, "mTaskToken");
            if (!ticket.token.equals(token)
                    || XposedHelpers.getIntField(info, "taskId") != ticket.taskId
                    || XposedHelpers.getIntField(info, "displayId") != 0
                    || !supportsTaskUser(XposedHelpers.getIntField(info, "userId"))
                    || !Integer.valueOf(1).equals(XposedHelpers.callMethod(info, "getWindowingMode"))
                    || (!ticket.background && !XposedHelpers.getBooleanField(info, "isVisible"))
                    || Boolean.TRUE.equals(XposedHelpers.callMethod(info, "hasParentTask"))) return;
            Object assigned = XposedHelpers.callMethod(organizer, "getTaskListener", info, false);
            Object fallback = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(
                    organizer, "mTaskListeners")).get(-2); // target fullscreen listener type
            TaskHandoffPolicy.Owner owner = TaskHandoffPolicy.owner(
                    ticket.token, current, assigned, controller, fallback);
            if (ticket.candidateRecovery && assigned == fallback && fallback != null
                    && fallback != controller && !ticket.token.equals(current))
                owner = TaskHandoffPolicy.Owner.NATIVE_FULLSCREEN;
            if (owner == TaskHandoffPolicy.Owner.UNAVAILABLE) {
                throw new IllegalStateException("native fullscreen route is unavailable");
            }
            Object area = ShellCompat.rootArea(organizer);
            Object areaInfo = ShellCompat.call(area, "getDisplayAreaInfo", 0);
            Object parent = ShellCompat.call(area, "getDisplayAreaLeash", 0);
            Object canonical = XposedHelpers.callMethod(appeared, "getLeash");
            Object copy = getSurfaceField(controller, "mTaskLeash");
            if (areaInfo == null || XposedHelpers.getIntField(areaInfo, "featureId") != 1
                    || XposedHelpers.getIntField(areaInfo, "displayId") != 0
                    || parent == null || canonical == null
                    || (owner == TaskHandoffPolicy.Owner.OUR_CONTROLLER
                            && (copy == null || canonical == copy))
                    || !Boolean.TRUE.equals(XposedHelpers.callMethod(parent, "isValid"))
                    || !Boolean.TRUE.equals(XposedHelpers.callMethod(canonical, "isValid"))) {
                throw new IllegalStateException("native parent/canonical surface is unavailable");
            }
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            boolean unregistered = false;
            try {
                MiStepTopTaskTransition reveal=ticket.revealTransition;
                TopTaskReturnPolicy.RevealFrame staged=ticket.liveMainReveal && reveal!=null
                        ? reveal.initialRevealFrame() : null;
                if(staged==null)ticket.liveMainReveal=false;
                TopTaskReturnPolicy.RevealFrame initial=staged!=null
                        ? staged : TopTaskReturnPolicy.RevealFrame.FULL;
                // Prepare every surface operation before changing listener ownership.
                try {
                    XposedHelpers.callMethod(area, "reparentToDisplayArea", 0, canonical, tx);
                } catch (Throwable unavailable) {
                    // MIUI14 V9.18 的 RootTaskDisplayAreaOrganizer 没有现代
                    // reparentToDisplayArea(int, SurfaceControl, Transaction) 重载。
                    // 后台归还在 legacy transfer 已把 canonical 交给 display area 的
                    // fullscreen owner，这里只需按原父层 hide；前台升主仍必须报错。
                    if (!ticket.background) throw unavailable;
                    log("background handoff: reparent unavailable; canonical already transfer-owned: " + unavailable);
                }
                XposedHelpers.callMethod(tx, "setMatrix", canonical,
                        initial.scaleX, 0f, 0f, initial.scaleY);
                XposedHelpers.callMethod(tx, "setPosition", canonical, initial.x, initial.y);
                XposedHelpers.callMethod(tx, "setWindowCrop", canonical,
                        new Rect(0, 0, screenW, screenH));
                XposedHelpers.callMethod(tx, "setAlpha", canonical, 1f);
                XposedHelpers.callMethod(tx, ticket.background ? "hide" : "show", canonical);
                ticket.handoffAttempted = true;
                if (owner == TaskHandoffPolicy.Owner.OUR_CONTROLLER) {
                    ShellCompat.call(transitions, "unregisterTaskView", controller);
                    unregistered = true;
                    ShellCompat.call(organizer, "removeListener", controller);
                    if (XposedHelpers.callMethod(organizer, "getTaskListener", info, false) != fallback) {
                        throw new IllegalStateException("native fullscreen listener did not take ownership");
                    }
                }
                // Copied handles still name the same native layer. OS2's vanished
                // callback detaches it, so finish old-owner cleanup before the
                // final canonical reparent transaction can become visible.
                if (owner == TaskHandoffPolicy.Owner.OUR_CONTROLLER) {
                    XposedHelpers.callMethod(controller, "onTaskVanished", info);
                    ShellCompat.call(transitions, "registerTaskView", controller);
                }
                boolean waitForCommit = ticket.restoreMainOpacityAfterHandoff;
                if (waitForCommit) {
                    try {
                        MiStepTransactionCommit.add(tx, (Executor) main::post,
                                () -> restoreRetainedMainOpacityAfterHandoff(ticket));
                    } catch (Throwable unavailable) {
                        waitForCommit = false;
                    }
                }
                XposedHelpers.callMethod(tx, "apply");
                if(staged!=null)reveal.setLiveSurface(canonical);
                unregistered = false;
                ticket.handoffComplete = true;
                if (ticket.restoreMainOpacityAfterHandoff && !waitForCommit)
                    main.post(() -> restoreRetainedMainOpacityAfterHandoff(ticket));
                traceSwapEvent("after-native-handoff");
                log("promote native handoff task=" + ticket.taskId + " owner="
                        + fallback.getClass().getName() + " parent=default-task-display-area");
            } finally {
                closeSurfaceObject(tx, "close");
                // A completed native detach may leave an empty view if re-registration failed.
                // Keep it frozen for exit rather than restoring a task now owned by fullscreen.
                if (unregistered) log("promote handoff interrupted; keep target frozen until exit");
            }
        }
    }

    /** At most three observations; notification or transaction submission alone is insufficient. */
    private void checkPromotion(Promotion ticket, int attempt) {
        if (promotion != ticket || ticket.cancelled || !isActive(ticket.slot)) return;
        if (!executeOnShell(() -> {
            boolean success = false;
            String detail;
            try {
                Object current = XposedHelpers.getObjectField(ticket.slot.controller, "mTaskToken");
                Object service = XposedHelpers.callStaticMethod(
                        Class.forName("android.app.ActivityTaskManager"), "getService");
                java.util.List<?> roots = (java.util.List<?>) XposedHelpers.callMethod(
                        service, "getAllRootTaskInfos");
                detail = "detached=" + (current == null);
                int visibleSides = 0;
                for (Object info : roots) {
                    Object rootToken = XposedHelpers.getObjectField(info, "token");
                    if (ticket.otherSideTokens.contains(rootToken)
                            && XposedHelpers.getBooleanField(info, "isVisible")) visibleSides++;
                }
                detail += " otherSidesVisible=" + visibleSides + "/" + ticket.otherSideTokens.size();
                for (Object info : roots) {
                    if (XposedHelpers.getIntField(info, "taskId") != ticket.taskId) continue;
                    Object config = XposedHelpers.getObjectField(info, "configuration");
                    Object winConfig = XposedHelpers.getObjectField(config, "windowConfiguration");
                    int mode = (Integer) XposedHelpers.callMethod(winConfig, "getWindowingMode");
                    boolean visible = XposedHelpers.getBooleanField(info, "isVisible");
                    boolean ready = ticket.token.equals(XposedHelpers.getObjectField(info, "token"))
                            && mode == 1 && visible
                            && visibleSides == ticket.otherSideTokens.size();
                    if (ready && current != null && !ticket.handoffAttempted) {
                        handoffPromotedTask(ticket);
                        current = XposedHelpers.getObjectField(ticket.slot.controller, "mTaskToken");
                    }
                    success = current == null && mode == 1 && visible
                            && ready && (!ticket.handoffAttempted || ticket.handoffComplete);
                    detail += " mode=" + mode + " visible=" + visible
                            + " detachedNow=" + (current == null)
                            + " nativeHandoff=" + ticket.handoffComplete;
                    break;
                }
            } catch (Throwable t) {
                detail = "observe: " + t;
            }
            final boolean done = success;
            final String result = detail;
            main.post(() -> {
                if (promotion != ticket || ticket.cancelled || !isActive(ticket.slot)) return;
                log("promote observation task=" + ticket.taskId + " attempt=" + attempt + " " + result);
                if (done) {
                    traceSwapEvent("promotion-mode1-confirmed");
                    stopLiveLift(ticket);
                    ownedTasks.remove(ticket.token);
                    clearSlot(ticket.slot);
                    if (ticket.previousMain != null) {
                        releaseCompactSnapshot(ticket);
                        adoptExisting(ticket.slot, ticket.previousMain, () -> finishPromotionFocus(ticket, () -> {
                            traceSwapEvent("backfill-mode6-and-focus-confirmed");
                            ticket.cancelled = true;
                            promotion = null;
                            resumeNotificationLaunch(ticket);
                            // Keep the final captured frame opaque across the task-surface
                            // handoff; closing immediately exposed one black host frame.
                            coveredHome = null;
                            finishSwapPreview(ticket, 120L);
                            log("swap confirmed main=" + ticket.taskId + " side="
                                    + ticket.previousMain.id + " sameSlot=" + ticket.slot.index);
                            // 提升后的新主任务之前在副格里被设过 crop，必须清掉；否则主区顶部会残一条应用画面。
                            resetMainTaskLeash(ticket.taskId);
                            scheduleMainCropClear(400L);
                            finishPendingSuspend();
                        }, 0), error -> finishPromotionFocus(ticket, () -> {
                            ticket.cancelled = true;
                            promotion = null;
                            resumeNotificationLaunch(ticket);
                            closeSwapPreview(ticket);
                            log("swap backfill failed; both system tasks retained, no relaunch: " + error);
                            finishPendingSuspend();
                        }, 0));
                    } else {
                        finishPromotionFocus(ticket, () -> completeHomePromotion(ticket), 0);
                    }
                } else if (attempt < 2) {
                    main.postDelayed(() -> checkPromotion(ticket, attempt + 1), 700L);
                } else {
                    failPromotion(ticket, result);
                }
            });
        })) failPromotion(ticket, "Shell executor unavailable during observation");
    }

    /** The promoted binding is already retired; move the remaining owners into its gap. */
    private void completeHomePromotion(Promotion ticket) {
        if (promotion != ticket || ticket.cancelled) return;
        traceSwapEvent("Home-cover-and-focus-confirmed");
        ticket.cancelled = true;
        promotion = null;
        if (ticket.nativeHome) {
            // 先结束 Shell 交接再更新空格，否则可见性门禁会留下旧 TaskView 的挖孔。
            restoreLiveSwapVisual(ticket);
            statusBar.finish(ticket);
        } else {
            resumeNotificationLaunch(ticket);
        }
        if (ticket.homeBeforeCover != null) {
            coveredHome = new HomeTaskReturn(ticket.taskId, ticket.token,
                    ticket.homeBeforeCover.id, ticket.homeBeforeCover.token);
        }
        releaseCompactSnapshot(ticket);
        finishSwapPreview(ticket, 0L);
        // Home and main geometry remain anchored. Only side owner positions change;
        // their controllers, task tokens and window/input state travel together.
        compactCells();
        if (root != null) root.requestLayout();
        confirmContentDragPromotion(ticket);
        log("home promotion confirmed task=" + ticket.taskId + "; side gap compacted");
        finishPendingSuspend();
    }

    /** Backfill can take focus again; make the focus request after that last WCT. */
    private void finishPromotionFocus(Promotion ticket, Runnable complete, int attempt) {
        if (promotion != ticket || ticket.cancelled) return;
        if (ticket.liveMainFocusPrepared) {
            // The live Shell callback already requested the exact main task.
            // Restore Host now; final-frame ownership still protects the handoff.
            complete.run();
            return;
        }
        final long epoch = sceneEpoch;
        final LiveTask home = ticket.nativeCollect ? ticket.collectionHome : null;
        if (ticket.nativeCollect && home == null) { complete.run(); return; }
        final int focusId = home == null ? ticket.taskId : home.id;
        final Object focusToken = home == null ? ticket.token : home.token;
        final int focusUser = ticket.liveMainUserId >= 0 ? ticket.liveMainUserId : currentUserId();
        if (scene != ACTIVE || suspendRequested || !screenOn) {
            complete.run();
            return;
        }
        if (!executeOnShell(() -> {
            PromotionFocusTransfer.Result result = PromotionFocusTransfer.Result.UNAVAILABLE;
            try {
                if (promotion == ticket && !ticket.cancelled && sceneEpoch == epoch
                        && scene == ACTIVE && !suspendRequested && screenOn) {
                    Object service = XposedHelpers.callStaticMethod(
                            Class.forName("android.app.ActivityTaskManager"), "getService");
                    PromotionFocusTransfer.Tasks tasks = new PromotionFocusTransfer.Tasks() {
                        public PromotionFocusTransfer.State read(int id) {
                            java.util.List<?> roots = (java.util.List<?>) XposedHelpers.callMethod(
                                    service, "getAllRootTaskInfos");
                            for (Object info : roots) {
                                if (XposedHelpers.getIntField(info, "taskId") != id
                                        || (home == null ? !ordinaryRoot(info, 1)
                                                : !isHomeRoot(info) || windowModeOf(info) != 1)) continue;
                                return new PromotionFocusTransfer.State(
                                        XposedHelpers.getObjectField(info, "token"),
                                        XposedHelpers.getIntField(info, "displayId"),
                                        XposedHelpers.getIntField(info, "userId"), windowModeOf(info),
                                        mainTaskVisible(info),
                                        XposedHelpers.getBooleanField(info, "isFocused"));
                            }
                            return null;
                        }
                        public void focus(int id) {
                            XposedHelpers.callMethod(service, "setFocusedTask", id);
                        }
                    };
                    PromotionFocusTransfer.State initial = tasks.read(focusId);
                    if (initial != null) {
                        // Collection already revealed Home in its WCT. Never refocus it here:
                        // a new main app or native freeform may have taken focus during finish.
                        result = attempt == 0 && home == null
                                ? PromotionFocusTransfer.transfer(tasks, focusId,
                                        focusToken, focusUser)
                                : PromotionFocusTransfer.observe(tasks, focusId,
                                        focusToken, focusUser);
                    }
                }
            } catch (Throwable error) {
                log("promotion focus request failed task=" + focusId + ": " + error);
            }
            final PromotionFocusTransfer.Result observed = result;
            main.post(() -> {
                if (promotion != ticket || ticket.cancelled) return;
                log("promotion focus task=" + focusId + " attempt=" + attempt
                        + " result=" + observed + " afterBackfill=true");
                if (observed == PromotionFocusTransfer.Result.PENDING && attempt == 0
                        && sceneEpoch == epoch && scene == ACTIVE && !suspendRequested && screenOn) {
                    main.postDelayed(() -> finishPromotionFocus(ticket, complete, 1), 120L);
                } else complete.run();
            });
        })) {
            log("promotion focus unavailable: no Shell queue task=" + focusId);
            complete.run();
        }
    }

    private void failPromotion(Promotion ticket, String reason) {
        traceSwapEvent("promotion-failure");
        if (promotion != ticket || ticket.cancelled) return;
        if (ticket.legacyTransfer) {
            ticket.cancelRequested = true;
            log("legacy handoff cancellation requested: " + reason);
            if (!ticket.legacyTransferRunning) {
                deliverLegacyResult(ticket, new MiStepLegacyTaskTransfer.Result(false, true, false, reason));
            }
            return;
        }
        if (ticket.nativeSwap) {
            requestLiveSwapCancellation(ticket, reason);
            return;
        }
        ticket.cancelled = true;
        promotion = null;
        releaseCompactSnapshot(ticket);
        if (ticket.liveBackdrop != null) { ticket.liveBackdrop.close(); ticket.liveBackdrop = null; }
        stopLiveLift(ticket);
        // 桥没有把主任务交给系统就失败时，必须把 view 级动画的变换还原，避免主窗留在格子里。
        if (ticket.mainLeash != null && !ticket.handoffAttempted) {
            try {
                if (Boolean.TRUE.equals(XposedHelpers.callMethod(ticket.mainLeash, "isValid"))) {
                    applyLeashTransform(ticket.mainLeash, 0f, 0f, 1f, 1f);
                    log("live main shrink restored after failure task=" + ticket.taskId);
                }
            } catch (Throwable error) {
                log("live main shrink restore failed: " + error);
            }
        }
        ticket.mainLeash = null;
        if (!ticket.handoffAttempted && ticket.targetMainOnRight != ticket.previousMainOnRight
                && mainOnRight != ticket.previousMainOnRight) {
            setMainSide(ticket.previousMainOnRight);
        }
        closeSwapPreview(ticket);
        Slot slot = ticket.slot;
        resumeNotificationLaunch(ticket);
        log("promote unconfirmed task=" + ticket.taskId + "; retain all slots: " + reason);
        if (ticket.externalLaunch) {
            // The native Launcher launch must never be undone by a mode6 rollback.
            // Retain the exact binding for the ordinary exit recovery path.
            slot.frozen = true;
            slot.promoting = true;
            log("external fullscreen handoff unconfirmed; retain binding for exit, no mode6 rollback");
            main.post(this::finishPendingSuspend);
            return;
        }
        if (ticket.handoffAttempted) {
            slot.frozen = true;
            log("promote native handoff was attempted; freeze until exit, without reclaiming task");
            main.post(this::finishPendingSuspend);
            return;
        }
        // Only restore a task still owned by this controller. Never remove/relaunch other cells.
        try {
            Object current = XposedHelpers.getObjectField(slot.controller, "mTaskToken");
            if (ticket.token.equals(current) && isActive(slot)) {
                Object rollback = Class.forName("android.window.WindowContainerTransaction")
                        .getDeclaredConstructor().newInstance();
                XposedHelpers.callMethod(rollback, "setWindowingMode", ticket.token, 6);
                XposedHelpers.callMethod(rollback, "setBounds", ticket.token, logicalBounds(slot));
                applyTopConfiguration(rollback, ticket.token, slot);
                roleWct(rollback, "setForceTranslucent", ticket.token, true, slot);
                roleWct(rollback, "setAlwaysOnTop", ticket.token, true, slot);
                XposedHelpers.callMethod(rollback, "setFocusable", ticket.token, true);
                applyWct("swap-rollback-same-task", rollback);
                slot.promoting = false;
                slot.scaleSurface = null;
                slot.scaleTaskId = Integer.MIN_VALUE;
                slot.scaleApplied = -1f;
                applyFullscreenBounds(slot);
                applySlotScale(slot);
            } else {
                log("promote task already detached; freeze cell until exit, without relaunching task");
            }
        } catch (Throwable t) {
            log("promote restore side failed: " + t);
        }
        main.post(this::finishPendingSuspend);
    }

    private void clearSlot(Slot slot) {
        cancelSideLaunchPop(slot, false);
        if(slot.index==SLOT_TOP && topTaskState.owner()!=null) {
            topTaskState.release(topTaskState.owner(),false); topOriginalSlot=null;
        }

        slot.taskEpoch++;
        slot.removalCheckTask = -1;
        slot.retiredTaskId = slot.taskId;
        slot.occupied = false;
        slot.parked = false;
        slot.frozen = false;
        slot.promoting = false;
        slot.taskVisible = false;
        slot.taskId = -1;
        slot.taskToken = null;
        slot.windowMode = -1;
        slot.nativeReleasePending = false;
        slot.pendingSidePromotion = null;
        slot.launching = false;
        slot.injecting = false;
        slot.modeGuardUntil = 0L;
        if (slot.windowState != null) {
            slot.windowState.clear();
            synchronized (taskWindowStatesLock) {
                taskWindowStates.remove(slot.windowState.taskId);
            }
            slot.windowState = null;
        }
        slot.taskUid = 0;
        slot.pkg = null;
        slot.modeAdmissionPending = false;
        slot.modeRepairAttempts = 0;
        slot.scaleSurface = null;
        slot.scaleOnLeash = false;
        slot.scaleTaskId = Integer.MIN_VALUE;
        slot.scaleApplied = -1f;
        slot.scaleAttempts = 0;
        slot.reassertPending = false;
        slot.visibilityRepair.reset();
        recycleBuffered(slot);
        updateHint(slot);
        updateTouchRegion(slot);
        publishDesktopSideTasks();
        requestCompaction();
    }

    private boolean isActive(Slot slot) {
        Slot[] current = slots;
        return root != null && sInstance == this && slot.index > 0
                && slot.index < current.length && current[slot.index] == slot
                && (slot.index == SLOT_TOP || slot.index < CELL_SLOT_COUNT || slot.sideRow >= 0
                        || (slot.occupied && fixedCellOutsideLayout(slot)));
    }

    /** The tablet's fourth fixed cell keeps its task binding when portrait has only three cells. */
    private boolean fixedCellOutsideLayout(Slot slot) {
        return slot.sideRow < 0 && slot.index == MiStepLayout.MAX_CELL_COUNT && slot.index >= CELL_SLOT_COUNT;
    }

    private boolean canRender(Slot slot) {
        return isActive(slot) && !fixedCellOutsideLayout(slot) && (slot.sideRow < 0 || slot.sidePrepared)
                && !slot.parked && screenOn && !keyguardLocked
                && (scene == ACTIVE || scene == RESUMING)
                && root.getVisibility() == View.VISIBLE;
    }

    private void postForSlot(Slot slot, Consumer<Slot> callback) {
        main.post(() -> { if (isActive(slot)) callback.accept(slot); });
    }

    /** Reject late callbacks from a task the native controller has already relinquished. */
    private boolean controllerOwns(Slot slot, int taskId, Object token) {
        try {
            Object info = XposedHelpers.getObjectField(slot.controller, "mTaskInfo");
            Object current = XposedHelpers.getObjectField(slot.controller, "mTaskToken");
            if (info != null) {
                ComponentName base = (ComponentName) XposedHelpers.getObjectField(info, "baseActivity");
                if (base != null && HomePackages.isHome(base.getPackageName())) return false;
            }
            return info != null && current != null
                    && XposedHelpers.getIntField(info, "taskId") == taskId
                    && (token == null || token.equals(current));
        } catch (Throwable t) {
            return false;
        }
    }

    private void requestLiveSwapCancellation(Promotion ticket, String reason) {
        if (promotion != ticket || ticket.cancelled || ticket.cancelRequested || ticket.nativeCompleting) return;
        // WCT may already be applied while Shell still waits for onTransitionReady.
        // Keep this binding/ticket until the facade's unique recovery completion.
        ticket.cancelRequested = true;
        log("native swap cancellation requested; retain owner until recovery: " + reason);
        if (!executeOnShell(() -> {
            if (promotion != ticket || ticket.cancelled || ticket.nativeCompleting) return;
            if (ticket.nativeSubmitted) MiStepLiveSwap.cancel(ticket.slot.controller);
            else main.post(() -> {
                MiStepLiveSwap.Result result = new MiStepLiveSwap.Result(false, ticket.nativeHome,
                        new IllegalStateException("native swap cancelled before submission: " + reason));
                if (ticket.nativeCollect) finishLiveCollect(ticket, result);
                else if (ticket.nativeHome) finishLiveHome(ticket, result);
                else finishLiveSwap(ticket, result);
            });
        })) {
            // cancel() serializes itself on the original Shell executor.
            if (ticket.nativeSubmitted) MiStepLiveSwap.cancel(ticket.slot.controller);
            else {
                MiStepLiveSwap.Result result = new MiStepLiveSwap.Result(false, ticket.nativeHome,
                        new IllegalStateException("native cancellation Shell queue unavailable"));
                if (ticket.nativeCollect) finishLiveCollect(ticket, result);
                else if (ticket.nativeHome) finishLiveHome(ticket, result);
                else finishLiveSwap(ticket, result);
            }
        }
    }

    private void bindTask(Slot slot, int taskId, Object token) {
        if (slot.taskId != taskId || !java.util.Objects.equals(slot.taskToken, token)) {
            slot.pendingSidePromotion = null;
            slot.taskEpoch++;
            slot.removalCheckTask = -1;
            slot.visibilityRepair.reset();
            slot.scaleSurface = null;
            slot.scaleOnLeash = false;
            slot.scaleTaskId = Integer.MIN_VALUE;
            slot.scaleApplied = -1f;
            slot.scaleAttempts = 0;
            slot.taskUid = 0;
            slot.reassertPending = false;
            slot.windowMode = -1;
            slot.modeRepairAttempts = 0;
            recycleBuffered(slot);
        }
        slot.taskId = taskId;
        slot.taskToken = token;
        synchronized (taskWindowStatesLock) {
            slot.windowState = taskWindowStates.get(taskId);
            if (slot.windowState == null) {
                slot.windowState = new TaskWindowState(taskId);
                taskWindowStates.put(taskId, slot.windowState);
            }
        }
        slot.windowState.slotIndex = slot.index;
        OwnedTask retained = ownedTasks.computeIfAbsent(token, ignored -> new OwnedTask(taskId, token));
        retained.recoveryController = slot.controller;
    }

    private static int windowModeOf(Object info) {
        try {
            Object config = XposedHelpers.getObjectField(info, "configuration");
            Object winConfig = XposedHelpers.getObjectField(config, "windowConfiguration");
            return (Integer) XposedHelpers.callMethod(winConfig, "getWindowingMode");
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static int configurationOrientationOf(Object info) {
        try {
            Object config = XposedHelpers.getObjectField(info, "configuration");
            return XposedHelpers.getIntField(config, "orientation");
        } catch (Throwable ignored) {
            return TaskWindowState.UNKNOWN_ORIENTATION;
        }
    }

    private static int requestedOrientationOf(Object info) {
        try {
            return XposedHelpers.getIntField(info, "requestedOrientation");
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private void updateTaskWindowState(int slotIndex, Object info, int taskId, boolean active) {
        if (info == null || taskId < 0) return;
        try {
            int mode = windowModeOf(info);
            int configurationOrientation = configurationOrientationOf(info);
            int requestedOrientation = requestedOrientationOf(info);
            TaskWindowState state;
            synchronized (taskWindowStatesLock) {
                state = taskWindowStates.get(taskId);
                if (state == null) {
                    state = new TaskWindowState(taskId);
                    taskWindowStates.put(taskId, state);
                }
            }
            state.update(slotIndex, configurationOrientation, requestedOrientation,
                    TaskWindowState.UNKNOWN_ROTATION, mode, mode == 1, active);
            if (slotIndex > SLOT_MAIN && slotIndex < SLOT_COUNT) {
                slots[slotIndex].windowState = state;
            }
        } catch (Throwable error) {
            log("task window state update failed task=" + taskId + ": " + error);
        }
    }

    private void syncSlotWindowState(Slot slot) {
        if (slot != null && slot.windowState != null) {
            slot.windowState.slotIndex = slot.index;
        }
    }

    /**
     * TaskInfo 的多窗口能力标记：不支持的（例如相机）不是拒绝，而是走 mirror 承载。
     * 普通应用仍按原路线进 TaskView。
     */
    /** 规则：除桌面外都可进副格；系统标志不预拒绝，交给 native adoption 结果。 */
    private boolean launchActivitySupportsSide(Intent launch) {
        return true;
    }

    private void keepUnsupportedInMain(Slot slot, String pkg, String reason) {
        if (slot != null) {
            slot.launching = false;
            updateHint(slot);
            updateTouchRegion(slot);
        }
        log("side launch rejected slot=" + (slot == null ? -1 : slot.index)
                + " pkg=" + pkg + ": " + reason + "; task remains in main");
        android.widget.Toast.makeText(ctx, "该应用不支持副格，已在主区打开",
                android.widget.Toast.LENGTH_SHORT).show();
    }

    /**
     * TaskViewTaskController keeps mTaskNotFound after an idle task vanished without a token.
     * Reusing that controller otherwise makes the framework remove the next task immediately.
     */
    private void resetIdleTaskView(Slot slot) {
        if (slot == null || slot.controller == null) return;
        try {
            MiStepIdleTaskView.reset(slot.controller, text -> log(text + " slot=" + slot.index));
        } catch (Throwable error) {
            log("reset idle TaskView slot=" + (slot == null ? -1 : slot.index) + " failed: " + error);
        }
    }

    private void promoteExternalLaunch(Slot slot) {
        if (slot != null && retainedOnExit && scene == SUSPENDED) {
            releaseRetainedTaskToMain(slot, true);
            return;
        }
        if (slot == null || slot.index <= SLOT_MAIN || !isActive(slot)) return;
        log("external launcher launch detected slot=" + slot.index
                + " task=" + slot.taskId + " mode=" + slot.windowMode + "; promote");
        queueSidePromotion(slot, false);
    }

    private void releaseRetainedTaskToMain(Slot slot) {
        releaseRetainedTaskToMain(slot, false);
    }

    private void releaseRetainedTaskToMain(Slot slot, boolean nativeAlreadyFullscreen) {
        if (!retainedOnExit || scene != SUSPENDED || slot == null || !slot.occupied
                || slot.parked || slot.promoting || transferBusy || slot.taskId < 0 || slot.taskToken == null) return;
        int taskId = slot.taskId;
        Object token = slot.taskToken;
        log("desktop opened retained task=" + taskId + "; keep it in the main area");
        returnToSystem(slot, true, false, nativeAlreadyFullscreen, () -> {
            if (slot.taskId == taskId && token.equals(slot.taskToken)) clearSlot(slot);
            retainedOnExit = hasBoundTasks();
            log("desktop task released from hidden workspace id=" + taskId);
            publishDesktopSideTasks();
        }, error -> log("desktop task remains bound after handoff failure id=" + taskId + ": " + error));
    }

    private void finishExternalTopLaunch(Slot upper) {
        if (scene != ACTIVE || promotion != null || transferBusy || upper.promoting) return;
        returnToSystem(upper, true, false, true, () -> {
            clearSlot(upper);
            if (topFace && topRoll != null) {
                topRoll.reset(false);
                topRollSettled(false);
            }
            finishPendingSuspend();
        }, error -> {
            log("native TOP launch handback failed: " + error);
            finishPendingSuspend();
        });
    }

    /**
     * Some system apps reject WINDOWING_MODE_MULTI_WINDOW and remain fullscreen.
     * Keep their task alive by opening it in the main pane instead of forcing a mode
     * change, which makes the framework destroy the task.
     */
    private void promoteUnsupportedSide(Slot slot) {
        if (slot == null || slot.index <= SLOT_MAIN || !isActive(slot)
                || slot.promoting || promotion != null || transferBusy) return;
        String pkg = slot.pkg == null ? "" : slot.pkg;
        slot.modeAdmissionPending = false;
        log("side mode unsupported slot=" + slot.index + " task=" + slot.taskId
                + " mode=" + slot.windowMode + " pkg=" + pkg + "; open in main");
        android.widget.Toast.makeText(ctx, "该应用不支持副格，已在主区打开",
                android.widget.Toast.LENGTH_SHORT).show();
        slot.modeGuardUntil = 0L;
        onSlotTapped(slot.index);
    }

    private void scheduleSideModeResolution(Slot slot, int taskId) {
        long delay = Math.max(220L,
                slot.modeGuardUntil - SystemClock.uptimeMillis() + 150L);
        main.postDelayed(() -> {
            if (!isActive(slot) || slot.taskId != taskId || slot.promoting
                    || slot.launching || slot.parked || !slot.occupied) return;
            if (slot.windowMode == 6) {
                slot.modeAdmissionPending = false;
                slot.modeRepairAttempts = 0;
                reapplyScale(slot);
            } else if (slot.windowMode == 1 && slot.modeAdmissionPending) {
                repairSideWindowMode(slot, taskId);
            }
        }, delay);
    }

    private void repairSideWindowMode(Slot slot, int taskId) {
        if (!isActive(slot) || slot.taskId != taskId || slot.promoting
                || slot.launching || slot.parked || !slot.modeAdmissionPending) return;
        long now = SystemClock.uptimeMillis();
        if (now < slot.modeGuardUntil) return;
        if (slot.modeRepairAttempts >= 2) {
            promoteUnsupportedSide(slot);
            return;
        }
        slot.modeRepairAttempts++;
        slot.modeGuardUntil = now + 850L;
        try {
            Object wct = Class.forName("android.window.WindowContainerTransaction")
                    .getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(wct, "setWindowingMode", slot.taskToken, 6);
            XposedHelpers.callMethod(wct, "setBounds", slot.taskToken, logicalBounds(slot));
            applyTopConfiguration(wct, slot.taskToken, slot);
            roleWct(wct, "setForceTranslucent", slot.taskToken, true, slot);
            roleWct(wct, "setAlwaysOnTop", slot.taskToken, true, slot);
            XposedHelpers.callMethod(wct, "setFocusable", slot.taskToken, true);
            XposedHelpers.callMethod(wct, "setHidden", slot.taskToken, false);
            XposedHelpers.callMethod(wct, "reorder", slot.taskToken, true);
            boolean applied = applyWct("initial-side-mode-repair-" + slot.modeRepairAttempts, wct);
            log("initial side mode repair slot=" + slot.index + " task=" + taskId
                    + " attempt=" + slot.modeRepairAttempts + " applied=" + applied);
        } catch (Throwable error) {
            log("initial side mode repair failed slot=" + slot.index + ": " + error);
        }
        main.postDelayed(() -> scheduleSideModeResolution(slot, taskId), 900L);
    }

    /** 与气泡同原语：IStatusBarService.hideCurrentInputMethodForBubbles(displayId)（BC L776）。 */
    private void hideIme() {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Object binder = sm.getMethod("getService", String.class).invoke(null, "statusbar");
            Class<?> stub = Class.forName("com.android.internal.statusbar.IStatusBarService$Stub");
            Object svc = stub.getMethod("asInterface", android.os.IBinder.class).invoke(null, binder);
            Method m = null;
            for (Class<?> c = svc.getClass(); c != null && m == null; c = c.getSuperclass()) {
                try {
                    m = c.getDeclaredMethod("hideCurrentInputMethodForBubbles", int.class);
                } catch (NoSuchMethodException ignored) {
                    // 继续往父类找
                }
            }
            if (m == null) {
                log("hideIme: method not found");
                return;
            }
            m.setAccessible(true);
            m.invoke(svc, 0);
            log("hideIme invoked");
        } catch (Throwable t) {
            log("hideIme failed: " + t);
        }
    }

    // ---------------------------------------------------------------- 启动 / 关闭任务

    private void launchPackage(int slotIndex, String pkg) {
        if (slotIndex <= SLOT_MAIN || slotIndex >= SLOT_COUNT) {
            log("launchPackage bad slot=" + slotIndex);
            return;
        }
        Intent i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null && pkg.contains("home")) {
            // 桌面（home）没有普通 LAUNCHER intent，用 CATEGORY_HOME 显式构造。
            i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_HOME);
            i.setPackage(pkg);
            log("launchPackage: using CATEGORY_HOME for " + pkg);
        }
        if (i == null) {
            log("launchPackage: no launcher for " + pkg);
            return;
        }
        launchIntoSlot(slotIndex, i, pkg);
    }

    private void launchComponent(int slotIndex, ComponentName cn) {
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.addCategory(Intent.CATEGORY_LAUNCHER);
        i.setComponent(cn);
        launchIntoSlot(slotIndex, i, cn.flattenToShortString());
    }

    private void launchIntoSlot(final int slotIndex, Intent launch, String label) {
        final Slot slot = slots[slotIndex];
        if (!isActive(slot) || fixedCellOutsideLayout(slot) || slot.view == null
                || slot.launching || slot.promoting || promotion != null) {
            log("launchIntoSlot " + slotIndex + ": no view");
            return;
        }
        final String pkg = launch.getComponent() != null
                ? launch.getComponent().getPackageName() : launch.getPackage();
        if (pkg == null || HomePackages.isHome(pkg)) return;
        for (Slot other : slots) {
            if (other != slot && pkg.equals(other.pkg)
                    && (other.launching || sideTaskMatchesEntry(other, currentUserId(), launch.getComponent()))) {
                log("launch rejected: application entry already in side slot=" + other.index);
                return;
            }
        }
        if (!boundsHooksReady || scene != ACTIVE || transferBusy) return;
        Runnable choose = () -> chooseExistingOrLaunch(slot, launch, label, pkg);
        if (slot.occupied) {
            returnToSystem(slot, false, () -> { clearSlot(slot); choose.run(); },
                    error -> log("replacement stopped; previous live task retained: " + error));
        } else choose.run();
    }

    private void chooseExistingOrLaunch(Slot slot, Intent launch, String label, String pkg) {
        if (!isActive(slot) || scene != ACTIVE) { cancelSideLaunchPop(slot, true); return; }
        slot.launching = true;
        if (!executeOnShell(() -> {
            try {
                LiveTask existing = findPackageTask(pkg, launch.getComponent());
                LiveTask currentMain = null;
                try { currentMain = findMainTask(); } catch (Throwable ignored) { }
                final boolean mainCollision = existing != null && currentMain != null
                        && existing.id == currentMain.id && existing.token.equals(currentMain.token);
                main.post(() -> {
                    if (!isActive(slot) || scene != ACTIVE) {
                        slot.launching = false; cancelSideLaunchPop(slot, true); return;
                    }
                    if (mainCollision) {
                        // 快捷栏同包应用 == 当前主区任务：不能把主任务搬进副格后留下空主区。
                        slot.launching = false;
                        cancelSideLaunchPop(slot, true);
                        log("launch into slot rejected: application is the current main task=" + existing.id);
                        android.widget.Toast.makeText(ctx, "该应用已在主区显示，请直接使用主区",
                                android.widget.Toast.LENGTH_SHORT).show();
                        finishPendingSuspend();
                        return;
                    }
                    // beta53：只有 launchIntoSlot 的两条直接打开路径（冷启动/后台接管）才挂起首帧中心放大。
                    armSideLaunchPop(slot);
                    if (existing == null) {
                        startSlot(slot, launch, label);
                    } else {
                        slot.launching = false;
                        adoptExisting(slot, existing, this::finishPendingSuspend,
                                error -> {
                                    log("existing task admission failed; no launcher fallback: " + error);
                                    finishPendingSuspend();
                                });
                    }
                });
            } catch (Throwable error) {
                main.post(() -> { slot.launching = false; cancelSideLaunchPop(slot, true);
                    log("choose task stopped: " + error); finishPendingSuspend(); });
            }
        })) { slot.launching = false; cancelSideLaunchPop(slot, true); log("no Shell queue for selection"); }
    }

    private void startSlot(final Slot slot, Intent launch, String label) {
        if (!isActive(slot) || scene != ACTIVE || slot.promoting) {
            slot.launching = false; cancelSideLaunchPop(slot, true); return;
        }
        final int index = slot.index;
        resetIdleTaskView(slot);
        prepareCellSurface(slot);
        slot.modeGuardUntil = SystemClock.uptimeMillis() + 2500L;
        slot.modeRepairAttempts = 0;
        slot.modeAdmissionPending = true;
        slot.pkg = launch.getComponent() != null
                ? launch.getComponent().getPackageName() : launch.getPackage();
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // v0.9：任务一律按"整屏手机"起（1080×2460），完整 UI 不受窗口最小宽限制；
        // 显示时用矩阵缩放塞进格子（官方Mi Step的等比缩小语义）。
        Rect rect = new Rect(0, 0, screenW, screenH);
        ActivityOptions creator = ActivityOptionsCompat.allowPendingIntentBackgroundStart(
                ActivityOptions.makeBasic(), true);
        PendingIntent pi = PendingIntent.getActivity(ctx, 1000 + index, launch,
                PendingIntent.FLAG_IMMUTABLE, creator.toBundle());
        ActivityOptions options = ActivityOptionsCompat.allowPendingIntentBackgroundStart(
                ActivityOptions.makeBasic(), false);
        callHidden(options, "setLaunchWindowingMode", 6);          // WINDOWING_MODE_MULTI_WINDOW
        callHidden(options, "setRemoveWithTaskOrganizer", Boolean.FALSE);
        try {
            Method start = findStartActivity(slot.view.getClass());
            if (start == null) {
                slot.launching = false; cancelSideLaunchPop(slot, true);
                log("startSlot " + index + ": startActivity not found");
                return;
            }
            start.setAccessible(true);
            start.invoke(slot.view, pi, launch, options, rect);
            launchCurrentSlot = slot;
            main.postDelayed(() -> {
                if (launchCurrentSlot == slot) {
                    launchCurrentSlot = null;
                    slot.launching = false;
                    cancelSideLaunchPop(slot, true);
                    log("launch watchdog fired slot=" + index + " label=" + label);
                    finishPendingSuspend();
                }
            }, LAUNCH_TIMEOUT_MS);
            log("startActivity slot=" + index + " label=" + label
                    + " pkg=" + launch.getPackage() + " rect=" + rect);
        } catch (Throwable t) {
            slot.launching = false; cancelSideLaunchPop(slot, true);
            log("startSlot " + index + " FAILED: " + t);
            XposedBridge.log(t);
        }
    }

    private static void callHidden(Object target, String name, Object... args) {
        try {
            XposedHelpers.callMethod(target, name, args);
        } catch (Throwable t) {
            log("hidden " + name + " failed: " + t);
        }
    }

    private static Method findStartActivity(Class<?> cls) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                return c.getDeclaredMethod("startActivity",
                        PendingIntent.class, Intent.class, ActivityOptions.class, Rect.class);
            } catch (NoSuchMethodException ignored) {
                // 继续往父类找
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- 任务状态 / 密度 / 可见性

    private Object makeListener(final int slotIndex) {
        final Slot owner = slots[slotIndex];
        try {
            Class<?> iface = ShellCompat.taskViewListenerClass(ctx.getClassLoader());
            return Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            try {
                                String name = method.getName();
                                if ("onTaskCreated".equals(name) && args != null && args.length >= 1) {
                                    final int taskId = (Integer) args[0];
                                    postForSlot(owner, s -> onTaskIdKnown(s.index, taskId));
                                } else if ("onTaskInfoChanged".equals(name)
                                        && args != null && args.length >= 1) {
                                    final Object info = args[0];
                                    postForSlot(owner, s -> onTaskInfo(s.index, info));
                                } else if ("onTaskVisibilityChanged".equals(name)
                                        && args != null && args.length >= 1) {
                                    final boolean visible = (Boolean) args[args.length >= 2 ? 1 : 0];
                                    postForSlot(owner, s -> {
                                        // OS1 省略了 ID。等前一个 onTaskCreated 在主线程完成绑定。
                                        int taskId = args.length >= 2 ? (Integer) args[0] : s.taskId;
                                        if (taskId >= 0) onTaskVisibility(s.index, taskId, visible);
                                    });
                                } else if ("onTaskRemovalStarted".equals(name)) {
                                    postForSlot(owner, s -> {
                                        int taskId = args == null || args.length == 0
                                                ? s.taskId : (Integer) args[0];
                                        if (taskId >= 0) onTaskRemovalStarted(s.index, taskId);
                                    });
                                } else if ("onInitialized".equals(name)) {
                                    log("listener#onInitialized slot=" + owner.index);
                                    postForSlot(owner, s -> { updateHint(s); setWorkspaceAlpha(workspaceAlpha); });
                                } else {
                                    log("listener#" + name + " slot=" + slotIndex);
                                }
                            } catch (Throwable t) {
                                log("listener dispatch failed: " + t);
                            }
                            return null;
                        }
                    });
        } catch (Throwable t) {
            log("makeListener failed: " + t);
            return null;
        }
    }

    private void onTaskIdKnown(int slotIndex, int taskId) {
        Slot slot = slots[slotIndex];
        if (slot.promoting || slot.parked || slot.retiredTaskId == taskId || !controllerOwns(slot, taskId, null)) return;
        Object token = XposedHelpers.getObjectField(slot.controller, "mTaskToken");
        if (token == null || !controllerOwns(slot, taskId, token)) return;
        bindTask(slot, taskId, token);
        slot.occupied = true;
        if (slotIndex == SLOT_MAIN) {
            slot.launching = false;
        } else if (slot.launching) {
            // 副格快捷启动：先保留 launching，等 onTaskInfo 证实 running && mode6 && visible
            // 后才允许补位/迁移 owner；420ms 内无可见回调再释放，避免永久卡住。
            final long epoch = slot.taskEpoch;
            main.postDelayed(() -> {
                if (isActive(slot) && slot.taskEpoch == epoch && slot.taskId == taskId && slot.launching) {
                    slot.launching = false;
                    log("side launch admission timeout; release gate task=" + taskId);
                    if (slot.launchPopPending) {
                        Object popLeash = getSurfaceField(slot.controller, "mTaskLeash");
                        if (slot.occupied && slot.windowMode == 6 && popLeash != null) {
                            slot.launchPopDeferCompact = true;
                            startSideLaunchPop(slot, 0);
                            if (!slot.launchPopPending) {
                                slot.launchPopDeferCompact = false;
                                compactCellsAfterCollection();
                            }
                        } else {
                            cancelSideLaunchPop(slot, true);
                            compactCellsAfterCollection();
                        }
                    } else compactCellsAfterCollection();
                    finishPendingSuspend();
                }
            }, 420L);
        }
        if (slot == launchCurrentSlot) {
            launchCurrentSlot = null;
        }
        log("onTaskCreated slot=" + slotIndex + " taskId=" + taskId);
        if (legacyTaskInfoCallbacks) {
            Object info = ShellCompat.currentTaskInfo(slot.controller, taskId);
            if (info != null) onTaskInfo(slotIndex, info);
        }
        if(slotIndex==SLOT_TOP)MiStepTopNativeCaption.refresh();
        updateHint(slot);
        updateTouchRegion(slot);
        finishPendingSuspend();
        main.postDelayed(this::compactCellsAfterCollection, 120L);
        if (slotIndex > SLOT_MAIN) scheduleSideModeResolution(slot, taskId);
    }

    /** 目标机 TaskView 的主要状态回调：taskId / token / 可见性都从这里取。 */
    private void onTaskInfo(int slotIndex, Object info) {
        Slot slot = slots[slotIndex];
        try {
            int taskId = XposedHelpers.getIntField(info, "taskId");
            if (slot.promoting || slot.parked || slot.retiredTaskId == taskId) return;
            Object token = XposedHelpers.getObjectField(info, "token");
            if (slot.sideRow >= 0 && taskId == slot.taskId && token != null
                    && token.equals(slot.taskToken) && windowModeOf(info) == 1) {
                // A fullscreen callback can still be queued when the collect transaction
                // has already given the same task back to this TaskView.
                Object current = currentOrganizedTaskInfo(slot, taskId, token);
                if (windowModeOf(current) == 6) info = current;
            }
            boolean visible = XposedHelpers.getBooleanField(info, "isVisible");
            boolean running = XposedHelpers.getBooleanField(info, "isRunning");
            int mode = windowModeOf(info);
            if (retainedOnExit && (scene == SUSPENDING || scene == SUSPENDED) && running && mode == 1
                    && slot.occupied && taskId == slot.taskId && token != null
                    && token.equals(slot.taskToken)) {
                if (scene == SUSPENDED) releaseRetainedTaskToMain(slot, true);
                return;
            }
            if(slotIndex==SLOT_TOP && mode==1 && slot.occupied && taskId==slot.taskId
                    && token!=null && token.equals(slot.taskToken)) {
                if (running && visible) finishExternalTopLaunch(slot);
                return;
            }
            if (slotIndex > SLOT_MAIN && mode == 5 && slot.occupied
                    && taskId == slot.taskId && token != null && token.equals(slot.taskToken)) {
                releaseNativeFreeformSide(slot, taskId, token);
                return;
            }
            if (token == null || !controllerOwns(slot, taskId, token)) return;
            boolean surfaceGeometryChanged = slot.taskId != taskId || slot.windowMode != mode;
            boolean changed = slot.taskId != taskId || slot.occupied != running
                    || slot.taskVisible != visible || slot.windowMode != mode;
            bindTask(slot, taskId, token);
            ComponentName actual = (ComponentName) XposedHelpers.getObjectField(info, "baseActivity");
            if (actual != null) slot.pkg = actual.getPackageName();
            slot.occupied = running;
            slot.taskVisible = visible;
            slot.windowMode = mode;
            if(slotIndex==SLOT_TOP && running && mode==6)MiStepTopNativeCaption.refresh();
            if (!running && changed) requestCompaction();
            if (slotIndex > SLOT_MAIN && mode == 6) {
                slot.modeAdmissionPending = false;
                slot.modeRepairAttempts = 0;
            }
            updateTaskWindowState(slotIndex, info, taskId, running);
            if (changed) {
                log("taskInfo slot=" + slotIndex + " task=" + taskId
                        + " running=" + running + " visible=" + visible
                        + " mode=" + mode
                        + " appBounds=" + appBoundsOf(info));
                updateHint(slot);
                updateTouchRegion(slot);
            }
            if (running) {
                // Wait for the native leash first. Early bounds writes can interrupt prepareOpen.
                reapplyScale(slot);
            }
            if (slotIndex > SLOT_MAIN && running && visible && mode == 6 && slot.launching) {
                slot.launching = false;
                log("side launch admitted visible mode6 task=" + taskId + " slot=" + slotIndex);
                if (slot.launchPopPending) {
                    slot.launchPopDeferCompact = true;
                    startSideLaunchPop(slot, 0);
                    if (!slot.launchPopPending) {
                        slot.launchPopDeferCompact = false;
                        main.post(this::compactCellsAfterCollection);
                    }
                } else main.post(this::compactCellsAfterCollection);
                finishPendingSuspend();
            }
            if (running && slotIndex > SLOT_MAIN && mode == 6 && surfaceGeometryChanged) {
                scheduleSideSurfaceRestore(slot, taskId, token, slot.taskEpoch, sceneEpoch);
            }
            if (running && !visible) scheduleSideVisibilityRepair(slot);
            if (running && mode == 1 && slotIndex > SLOT_MAIN
                    && !slot.promoting && !slot.launching && !slot.parked) {
                if (slot.modeAdmissionPending) {
                    if (SystemClock.uptimeMillis() >= slot.modeGuardUntil)
                        repairSideWindowMode(slot, taskId);
                    else scheduleSideModeResolution(slot, taskId);
                } else promoteExternalLaunch(slot);
            } else if (slot.pendingSidePromotion != null
                    && !slot.pendingSidePromotion.desktopLaunch && mode != 1) {
                slot.pendingSidePromotion = null;
            }
            if (changed) publishDesktopSideTasks();
        } catch (Throwable t) {
            log("onTaskInfo slot=" + slotIndex + " failed: " + t);
        }
    }

    private Object currentOrganizedTaskInfo(Slot slot, int taskId, Object token) {
        try {
            Object organizer = XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
            synchronized (XposedHelpers.getObjectField(organizer, "mLock")) {
                Object tasks = XposedHelpers.getObjectField(organizer, "mTasks");
                Object appeared = XposedHelpers.callMethod(tasks, "get", taskId);
                Object info = appeared == null ? null : XposedHelpers.callMethod(appeared, "getTaskInfo");
                if (info != null && XposedHelpers.getIntField(info, "taskId") == taskId
                        && token.equals(XposedHelpers.getObjectField(info, "token"))) return info;
            }
        } catch (Throwable unavailable) { /* Ignore stale or unsupported organizer state. */ }
        return null;
    }

    private void releaseNativeFreeformSide(Slot slot, int taskId, Object token) {
        if (slot.nativeReleasePending) return;
        final long binding = slot.taskEpoch;
        final Object controller = slot.controller;
        slot.nativeReleasePending = true;
        slot.frozen = true;
        slot.windowMode = 5;
        slot.pendingSidePromotion = null;
        recycleBuffered(slot);
        if (!executeOnShell(() -> {
            boolean released = false;
            try {
                if (slot.taskEpoch == binding && slot.taskId == taskId && token.equals(slot.taskToken))
                    released = MiStepNativeSideRelease.release(controller, transitions, taskId, token);
            } catch (Throwable error) { log("native side release task=" + taskId + " failed: " + error); }
            final boolean done = released;
            postForSlot(slot, owner -> {
                if (owner.taskEpoch != binding || owner.taskId != taskId
                        || !token.equals(owner.taskToken) || owner.controller != controller) return;
                owner.nativeReleasePending = false;
                owner.frozen = false;
                if (done) {
                    ownedTasks.remove(token);
                    clearSlot(owner);
                    compactCells();
                    log("native freeform released side task=" + taskId + "; slot cleared, task retained");
                }
            });
        })) {
            slot.nativeReleasePending = false;
            slot.frozen = false;
        }
    }

    private void onTaskVisibility(int slotIndex, int taskId, boolean visible) {
        Slot slot = slots[slotIndex];
        if (slot.taskId != taskId || slot.promoting || slot.parked) return;
        slot.taskVisible = visible;
        log("taskVisibility slot=" + slotIndex + " task=" + taskId + " visible=" + visible);
        if (!visible) scheduleSideVisibilityRepair(slot);
    }

    private java.util.List<MiStepSideClose> closingTasks(Object info) {
        java.util.List<MiStepSideClose> result = new java.util.ArrayList<>();
        if (scene != ACTIVE || promotion != null || transferBusy || cellMotion != null || root == null) return result;
        try {
            MiStepLiveSwapSession.ShellBackend backend = new MiStepLiveSwapSession.ShellBackend(
                    shellTransitionsObject(), ctx.getClassLoader());
            backend.assertShellThread();
            for (Object change : (java.util.List<?>) XposedHelpers.callMethod(info, "getChanges")) {
                if ((Integer) XposedHelpers.callMethod(change, "getMode") != 2) continue;
                Object task = XposedHelpers.callMethod(change, "getTaskInfo");
                if (task == null) continue;
                int id = XposedHelpers.getIntField(task, "taskId");
                Object token = XposedHelpers.getObjectField(task, "token");
                for (Slot slot : slots) {
                    if (slot.index == 0 || !presentsSlot(slot) || slot.index >= SLOT_COUNT
                            || slot.taskId != id || !java.util.Objects.equals(slot.taskToken, token)
                            || !slot.occupied || slot.promoting || slot.parked || slot.closing || slot.frozen
                            || !controllerOwns(slot, id, token)) continue;
                    Object parent = getSurfaceField(slot.controller, "mSurfaceControl");
                    Object leash = XposedHelpers.callMethod(change, "getLeash");
                    if (parent == null || leash == null || slot.rect == null) continue;
                    long epoch = slot.taskEpoch;
                    FrameLayout closeRoot = root;
                    final MiStepLayout closeGeometry = layout;
                    Rect strip = liveSideStrip(closeGeometry);
                    MiStepLiveBackdrop wallpaper = MiStepLiveBackdrop.create(liveHostRootSurface(), wallpaperBackdrop,
                            screenW, screenH, strip, strip,
                            canvas -> drawLiveEmptyHints(canvas, closeGeometry, closeGeometry,
                                    1 << slot.index), MiStepHost::log);
                    slot.closing = true;
                    result.add(new MiStepSideClose(backend, slot.controller, leash, parent, slot.cellBackground, scaleFor(slot),
                            slot.rect[2] - slot.rect[0], slot.rect[3] - slot.rect[1],
                            () -> isActive(slot) && scene == ACTIVE && slot.taskId == id && slot.taskEpoch == epoch,
                            () -> { slot.closing = false; main.post(() -> {
                                if (!isActive(slot) || slot.taskId != id || slot.taskEpoch != epoch) {
                                    wallpaper.closeAfterFrame(closeRoot);
                                    return;
                                }
                                if (!executeOnShell(() -> {
                                    boolean stillOwned = controllerOwns(slot, id, token);
                                    if (!stillOwned) resetIdleTaskView(slot);
                                    main.post(() -> {
                                        if (isActive(slot) && slot.taskId == id && slot.taskEpoch == epoch) {
                                            if (stillOwned) onTaskRemovalStarted(slot.index, id);
                                            else { clearSlot(slot); compactCells(); }
                                        }
                                        wallpaper.closeAfterFrame(closeRoot);
                                    });
                                })) {
                                    onTaskRemovalStarted(slot.index, id);
                                    wallpaper.closeAfterFrame(closeRoot);
                                }
                            }); }, MiStepHost::log));
                    log("real side close task=" + id + " slot=" + slot.index);
                }
            }
        } catch (Throwable error) {
            for (MiStepSideClose close : result) close.abandon();
            result.clear();
            log("side close admission: " + error);
        }
        return result;
    }

    private void onTaskRemovalStarted(int slotIndex, int taskId) {
        Slot slot = slots[slotIndex];
        log("onTaskRemovalStarted slot=" + slotIndex + " taskId=" + taskId
                + " current=" + slot.taskId);
        if (slot.closing || slot.nativeReleasePending) return;
        if (slot.promoting || slot.parked) {
            log("early removal notification retained for promotion task=" + taskId);
            return;
        }
        if (slot.taskId != taskId || slot.removalCheckTask == taskId) return;
        slot.removalCheckTask = taskId;
        final long expectedEpoch = slot.taskEpoch;
        main.postDelayed(() -> {
            if (!isActive(slot) || slot.promoting || slot.taskId != taskId
                    || slot.taskEpoch != expectedEpoch) return;
            executeOnShell(() -> {
                boolean stillOwned = controllerOwns(slot, taskId, slot.taskToken);
                if (!stillOwned) resetIdleTaskView(slot);
                postForSlot(slot, owner -> {
                    if (owner.taskId != taskId || owner.taskEpoch != expectedEpoch || owner.promoting) return;
                    owner.removalCheckTask = -1;
                    if (stillOwned) {
                        log("removal not detached; retain task=" + taskId);
                        return;
                    }
                    clearSlot(owner);
                    compactCells();
                });
            });
        }, 250L);
    }

    private void compactCellsAfterCollection() {
        // Collection has committed its real task binding. Fill earlier empty
        // cells now instead of waiting for the next workspace resume.
        compactCells();
    }

    /**
     * v0.9.9：副格是"栈"——某个格子空了，后面的占用格子自动往上排（官方 SideAreaStackView 的紧凑排列）。
     * 平板顶排同样保持连续；独立的竖屏副窗 SLOT_TOP 位于 CELL_SLOT_COUNT 之后，
     * 不参与这条补位链。
     */
    private void compactCells() {
        if (root == null || layout == null) return;
        if (scene != ACTIVE || promotion != null || transferBusy || cellMotion != null
                || sideArmed || sideCaptured || isSideMotionRunning()) {
            compactPending = true;
            return;
        }
        // Pending callbacks and an active host gesture keep their owner geometry fixed.
        for (Slot s : slots) {
            if (s.promoting || s.launching || s.closing || s.nativeReleasePending
                    || s.bufferedDown != null || s.injecting) {
                compactPending = true;
                return;
            }
        }
        compactPending = false;
        if (compactScrollingSideRows()) {
            publishDesktopSideTasks();
            return;
        }
        publishDesktopSideTasks();
        java.util.List<CellMovePlan> moves = new java.util.ArrayList<>();
        int initialEmptySlots = 0;
        for (Slot slot : slots) if (slot.index > SLOT_MAIN && !slot.occupied)
            initialEmptySlots |= 1 << slot.index;
        for (int i = 1; i < CELL_SLOT_COUNT - 1; i++) {
            Slot cur = slots[i];
            if (cur.occupied) {
                continue;
            }
            for (int j = i + 1; j < CELL_SLOT_COUNT; j++) {
                Slot next = slots[j];
                if (!next.occupied) {
                    continue;
                }
                log("compactCells: slot" + j + " -> slot" + i + " (" + next.pkg + ")");
                recycleBuffered(cur);
                recycleBuffered(next);
                Rect oldRect = next.rect == null ? null : new Rect(
                        next.rect[0], next.rect[1], next.rect[2], next.rect[3]);
                SlotPositions.swap(slots, i, j);
                syncSlotWindowState(slots[i]);
                syncSlotWindowState(slots[j]);
                cur.rect = layout.cellBounds(cur.index - 1);
                next.rect = layout.cellBounds(next.index - 1);
                if (oldRect != null) {
                    moves.add(new CellMovePlan(next, oldRect));
                }
                break;
            }
        }
        if (!moves.isEmpty()) animateCellMoves(moves, initialEmptySlots);
    }

    private void requestCompaction() {
        if (scene != ACTIVE || root == null) return;
        compactPending = true;
        main.post(this::compactCells);
    }

    private void finishCellLayout() {
        updateTopTaskGeometry();
        for (int i = 1; i < SLOT_COUNT; i++) {
            Slot slot = slots[i];
            applyRect(slot);
            updateHint(slot);
            updateTouchRegion(slot);
            reapplyScale(slot);
        }
        applyWallpaperBackdrops();
        publishDesktopSideTasks();
        if (root != null) { root.requestLayout(); root.invalidate(); }
    }

    private boolean cellMoveCurrent(Slot slot, FrameLayout movingRoot, long epoch, long binding,
            int id, Object token, Object controller, View movingView, Object surface) {
        String changed = root != movingRoot ? "root" : sceneEpoch != epoch ? "scene"
                : !isActive(slot) ? "slot" : slot.taskEpoch != binding ? "binding"
                : slot.taskId != id ? "task" : !java.util.Objects.equals(slot.taskToken, token) ? "token"
                : slot.controller != controller ? "controller" : slot.view != movingView ? "view"
                : getSurfaceField(controller, "mSurfaceControl") != surface ? "surface"
                : !Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid")) ? "invalid surface" : null;
        if (changed != null) log("real cell motion binding changed: " + changed + " slot=" + slot.index
                + " task=" + id + " current=" + slot.taskId);
        return changed == null;
    }

    private static int compactionHintMask(int initialEmptySlots, int occupiedSlots) {
        return (initialEmptySlots | ~occupiedSlots) & ((1 << SLOT_COUNT) - 2);
    }

    private void animateCellMoves(java.util.List<CellMovePlan> plans, int initialEmptySlots) {
        final FrameLayout movingRoot = root;
        final long epoch = sceneEpoch;
        final java.util.List<MiStepCellMotion.Move> moves = new java.util.ArrayList<>();
        final java.util.List<LiveSwapVisualLease> hints = new java.util.ArrayList<>();
        MiStepLiveBackdrop wallpaper = null;
        try {
            int occupiedSlots = 0;
            for (Slot slot : slots) if (slot.index > SLOT_MAIN && slot.occupied)
                occupiedSlots |= 1 << slot.index;
            for (CellMovePlan plan : plans) {
                Slot slot = plan.slot;
                final long binding = slot.taskEpoch;
                final int id = slot.taskId;
                final Object token = slot.taskToken, controller = slot.controller;
                final Object surface = getSurfaceField(controller, "mSurfaceControl");
                if (!canRender(slot) || surface == null) continue;
                final View movingView = slot.view;
                moves.add(new MiStepCellMotion.Move(movingView, plan.from.left, plan.from.top,
                        slot.rect[0], slot.rect[1], () -> cellMoveCurrent(slot, movingRoot, epoch, binding,
                        id, token, controller, movingView, surface)));
            }
            if (moves.isEmpty()) { finishCellLayout(); return; }
            // Preserve existing empty pluses and reveal vacated sources. An occupied
            // intermediate destination never acquires a one-frame '+' during travel.
            final int revealEmptySlots = compactionHintMask(initialEmptySlots, occupiedSlots);
            final MiStepLayout motionGeometry = layout;
            Rect strip = liveSideStrip(motionGeometry);
            wallpaper = MiStepLiveBackdrop.create(liveHostRootSurface(), wallpaperBackdrop, screenW, screenH,
                    strip, strip, canvas -> drawLiveEmptyHints(canvas, motionGeometry, motionGeometry,
                            revealEmptySlots), MiStepHost::log);
            // One wallpaper/plus owner covers the complete strip during compaction.
            // Static backings otherwise cover its pluses and reappear between layouts.
            for (Slot slot : slots) if (slot.index > SLOT_MAIN && slot.index < CELL_SLOT_COUNT)
                hints.add(new LiveSwapVisualLease(sideBackingViews[slot.index], slot.hint));
            final MiStepLiveBackdrop backing = wallpaper;
            final MiStepCellMotion[] run = new MiStepCellMotion[1];
            run[0] = new MiStepCellMotion(movingRoot, moves,
                    () -> {
                        if (root != movingRoot || sceneEpoch != epoch) return;
                        finishCellLayout();
                        // Restore Host chrome in the SAME draw that retires the temporary
                        // layer, before waiting for that frame's committed callback.
                        for (LiveSwapVisualLease hint : hints) hint.restore();
                        backing.closeAfterFrame(movingRoot);
                    },
                    () -> {
                        for (LiveSwapVisualLease hint : hints) hint.restore();
                        movingRoot.invalidate();
                        backing.closeAfterFrame(movingRoot);
                        if (cellMotion != run[0]) return;
                        cellMotion = null;
                        transferBusy = false;
                        // finishCellLayout ran while cellMotion still owned visibility.
                        // Reconcile now, including the empty old source's resize background.
                        for (Slot cell : slots) updateCellSurfaceVisibility(cell);
                        if (compactPending) compactCells();
                        finishPendingSuspend();
                    }, MiStepHost::log);
            cellMotion = run[0];
            transferBusy = true;
            run[0].start();
        } catch (Throwable error) {
            for (LiveSwapVisualLease hint : hints) hint.restore();
            if (wallpaper != null) wallpaper.closeAfterFrame(movingRoot);
            cellMotion = null;
            transferBusy = false;
            finishCellLayout();
            log("real cell motion unavailable: " + error);
        }
    }

    /** 诊断用：从 RunningTaskInfo 里取 appCompatTaskInfo.topActivityAppBounds（px）。 */
    private static String appBoundsOf(Object info) {
        try {
            Object compat = XposedHelpers.getObjectField(info, "appCompatTaskInfo");
            if (compat == null) {
                return "null";
            }
            Object bounds = XposedHelpers.getObjectField(compat, "topActivityAppBounds");
            return String.valueOf(bounds);
        } catch (Throwable t) {
            return "unreadable(" + t + ")";
        }
    }

    /** An external fullscreen task can be reordered above our roots without killing them. */
    private void scheduleSideVisibilityRepair(Slot slot) {
        scheduleSideVisibilityRepair(slot, false);
    }

    private void scheduleSideVisibilityRepair(Slot slot, boolean warming) {
        if (!warming && !presentsSlot(slot) && !keepsOffscreenSideAlive(slot)) return;
        if (!canRender(slot) || scene != ACTIVE || !screenOn || keyguardLocked
                || slot.promoting || slot.launching
                || slot.frozen || !slot.occupied || slot.taskVisible || slot.reassertPending) return;
        final long epoch = sceneEpoch, binding = slot.taskEpoch;
        final int taskId = slot.taskId;
        final Object token = slot.taskToken;
        slot.reassertPending = true;
        main.postDelayed(() -> {
            slot.reassertPending = false;
            if (!visibilityRepairCurrent(slot, epoch, binding, taskId, token, warming)) return;
            for (Slot side : slots) if (side.promoting || side.launching || side.frozen) return;
            executeOnShell(() -> {
                try {
                    if (!visibilityRepairCurrent(slot, epoch, binding, taskId, token, warming)
                            || !controllerOwns(slot, taskId, token)) return;
                    Object foreground = null;
                    java.util.List<?> roots = rootInfos();
                    for (Object info : roots) {
                        if (!XposedHelpers.getBooleanField(info, "isVisible")
                                || !Integer.valueOf(1).equals(XposedHelpers.callMethod(info, "getWindowingMode"))
                                || isSideToken(XposedHelpers.getObjectField(info, "token"))) continue;
                        int type = (Integer) XposedHelpers.callMethod(info, "getActivityType");
                        if (type != 1 && type != 2) continue;
                        if (foreground != null) return; // Ambiguous split/overlay scene: do not guess.
                        foreground = XposedHelpers.getObjectField(info, "token");
                    }
                    if (!slot.visibilityRepair.admit(epoch, foreground)) return;
                    Object wct = Class.forName("android.window.WindowContainerTransaction")
                            .getDeclaredConstructor().newInstance();
                    int count = 0;
                    for (Slot side : slots) {
                        if (((!presentsSlot(side) && !keepsOffscreenSideAlive(side)) && (!warming || side != slot))
                                || !canRender(side) || side.promoting || side.launching || side.frozen
                                || !side.occupied || !controllerOwns(side, side.taskId, side.taskToken)) continue;
                        Object core = null;
                        for (Object info : roots) if (new LiveTask(side).matches(info)) { core = info; break; }
                        if (!ordinaryRoot(core, 6)) continue;
                        XposedHelpers.callMethod(wct, "setHidden", side.taskToken, false);
                        roleWct(wct, "setForceTranslucent", side.taskToken, true, side);
                        XposedHelpers.callMethod(wct, "setFocusable", side.taskToken,
                                side.sideRow < 0 || side.sideShown);
                        XposedHelpers.callMethod(wct, "reorder", side.taskToken, true);
                        count++;
                    }
                    if (count == 0 || !visibilityRepairCurrent(slot, epoch, binding, taskId, token, warming)) return;
                    boolean applied = applyWct("retain-side-order", wct);
                    if (applied) {
                        for (Slot side : slots) {
                            if ((presentsSlot(side) || keepsOffscreenSideAlive(side) || (warming && side == slot))
                                    && canRender(side) && side.occupied && !side.promoting && !side.frozen
                                    && controllerOwns(side, side.taskId, side.taskToken))
                                ShellCompat.setTaskViewVisible(transitions, side.controller, true);
                        }
                    }
                    log("side order repair kept live tasks=" + count + " foreground=" + foreground
                            + " applied=" + applied + "; no remove/relaunch");
                } catch (Throwable error) {
                    log("side order repair stopped; retain original task: " + error);
                }
            });
        }, warming ? 48L : 160L);
    }

    /** Idempotently show every live side TaskView after a task-set change. */
    private void reassertSideTaskViews(String reason) {
        final long epoch = sceneEpoch;
        if (!executeOnShell(() -> {
            if (!screenOn || (scene != ACTIVE && scene != RESUMING)
                    || root == null || epoch != sceneEpoch) return;
            int count = 0;
            java.util.List<RenderBinding> frames = new java.util.ArrayList<>();
            for (Slot side : slots) {
                // 包括副格滚动后离屏的已保留 owner：它们不在 presentsSlot() 的可见行内，
                // 但 native root 可能仍 hidden；setTaskViewVisible 对离屏 TaskView 安全且幂等。
                if (side.index <= SLOT_MAIN
                        || (!legacyTaskView(side) && !presentsSlot(side) && !keepsOffscreenSideAlive(side))
                        || !canRender(side) || !side.occupied
                        || (side.index==SLOT_TOP && !topFace) || side.parked || side.promoting || side.launching || side.frozen
                        || side.controller == null
                        || !controllerOwns(side, side.taskId, side.taskToken)) continue;
                try {
                    ShellCompat.setTaskViewVisible(transitions, side.controller, true);
                    Object leash = getSurfaceField(side.controller, "mTaskLeash");
                    Object parent = getSurfaceField(side.controller, "mSurfaceControl");
                    if (leash != null && parent != null && leash != parent)
                        frames.add(new RenderBinding(side, epoch, leash, parent));
                    count++;
                } catch (Throwable error) {
                    log("side reassert failed slot=" + side.index + ": " + error);
                }
            }
            if (!frames.isEmpty()) {
                Object tx = null;
                try {
                    tx = Class.forName("android.view.SurfaceControl$Transaction")
                            .getDeclaredConstructor().newInstance();
                    appendRetainedSurfaces(tx, frames);
                    XposedHelpers.callMethod(tx, "apply");
                } catch (Throwable error) {
                    log("side parent reassert failed reason=" + reason + ": " + error);
                } finally { closeSurfaceObject(tx, "close"); }
            }
            final int visible = count;
            main.post(() -> {
                for (Slot side : slots) {
                    if (side.index > SLOT_MAIN && side.occupied && !side.promoting && !side.parked)
                        reapplyScale(side);
                }
                log("side TaskViews reasserted reason=" + reason + " count=" + visible);
            });
        })) log("side TaskView reassert skipped reason=" + reason + ": no Shell queue");
    }

    private boolean visibilityRepairCurrent(Slot slot, long epoch, long binding, int id, Object token,
            boolean warming) {
        return (warming || presentsSlot(slot) || keepsOffscreenSideAlive(slot)) && canRender(slot) && scene == ACTIVE
                && !slot.promoting && !slot.launching && !slot.frozen
                && sceneEpoch == epoch && slot.taskEpoch == binding && slot.taskId == id
                && token != null && token.equals(slot.taskToken);
    }

    private String describeTasks() {
        StringBuilder sb = new StringBuilder();
        for (Slot s : slots) {
            sb.append(" [").append(s.index).append(':')
                    .append(s.taskId).append(s.occupied ? "" : "(empty)")
                    .append(s.taskVisible ? "/vis" : "/hid");
            if (s.windowState != null) {
                sb.append("/o").append(s.windowState.configurationOrientation)
                        .append("/r").append(s.windowState.resolvedRotation)
                        .append("/m").append(s.windowState.windowingMode)
                        .append(s.windowState.fullscreen ? "/full" : "/windowed");
            }
            sb.append(']');
        }
        return sb.toString();
    }

    private boolean executeOnShell(Runnable task) {
        if (executor != null) {
            try { executor.execute(task); return true; }
            catch (Throwable error) { log("Host executor failed: " + error); }
        }
        try {
            Object shell = XposedHelpers.getObjectField(transitions, "mShellExecutor");
            if (shell instanceof Executor) {
                ((Executor) shell).execute(task);
                return true;
            }
        } catch (Throwable t) {
            log("Shell executor failed: " + t);
        }
        return false;
    }

    // ---------------------------------------------------------------- v0.9 等比缩小（自绘矩阵）

    private float mainScale() {
        return layout.mainScale;
    }

    private float cellScale() {
        return layout.cellScale(0);
    }

    /** Only side tasks are hosted; the system handles main-screen scaling. */
    private float scaleFor(Slot slot) {
        if (slot.sideRow >= 0 && slot.rect != null)
            return Math.min((slot.rect[2] - slot.rect[0]) / (float) screenW,
                    (slot.rect[3] - slot.rect[1]) / (float) screenH);
        return slot.index == SLOT_TOP ? topGeometry().scale : layout.cellScale(slot.index - 1);
    }

    /**
     * 把任务内容按 k 等比缩放显示到槽位里（官方 DisplayContentSmtEx.applyZoomedMatrixSmt 的等价做法）。
     * 任务窗口保持满屏（应用按整屏手机排版），只对承载表面做矩阵缩放，视觉就是"整屏缩小"。
     */
    private void applySlotScale(Slot slot) {
        if (holdsLiveFlipZoom() || !canRender(slot) || slot.promoting || !slot.occupied || slot.view == null
                || !mayWriteSideSurface(slot)) {
            return;
        }
        float k = scaleFor(slot);
        Object liveLeash = getSurfaceField(slot.controller, "mTaskLeash");
        if (!controllerOwns(slot, slot.taskId, slot.taskToken)) return;
        if (liveLeash != null && slot.scaleSurface == liveLeash
                && slot.scaleTaskId == slot.taskId && Math.abs(slot.scaleApplied - k) < 0.0005f) {
            return;
        }
        // 顺序很重要（真机实测）：先读 leash 做缩放，再改整屏边界 —— 反过来会让
        // TaskViewTransitions 把 mTaskLeash 清空重建，900ms 内都读不到。
        if (liveLeash == null) {
            if (slot.scaleAttempts >= 8) return;
            slot.scaleAttempts++;
            log("applySlotScale slot=" + slot.index + " leash not ready, retry #" + slot.scaleAttempts);
            main.postDelayed(() -> applySlotScale(slot), 200L);
            return;
        }
        slot.scaleAttempts = 0;
        Object sc = liveLeash;
        slot.scaleOnLeash = true;
        if (applyScaleTransform(slot, sc)) {
            slot.scaleSurface = sc;
            slot.scaleTaskId = slot.taskId;
            slot.scaleApplied = k;
            OwnedTask accepted = ownedTasks.get(slot.taskToken);
            if (accepted != null) accepted.surface = sc;
            log("applySlotScale slot=" + slot.index + " task=" + slot.taskId
                    + " k=" + k + " onLeash=" + slot.scaleOnLeash + " surface=" + sc);
        }
        // TaskView 会把任务边界同步成视图大小（真机实测 DeepSeek=[0,622][807,2460]、设置=550
        // 宽右对齐）→ 改回整屏 1080×2460，应用才按"整屏手机"排版。放在缩放之后执行。
        // The opening/bounds guards already enforce logical full-screen sizing.
        // 转场/可见性变化可能覆盖矩阵：在几个延迟点重发。
        main.postDelayed(() -> reapplyScale(slot), 300L);
        main.postDelayed(() -> reapplyScale(slot), 1200L);
    }

    private void reapplyScale(Slot slot) {
        if (holdsLiveFlipZoom() || !canRender(slot) || slot.promoting || !slot.occupied || !mayWriteSideSurface(slot)) {
            return;
        }
        if (!controllerOwns(slot, slot.taskId, slot.taskToken)) return;
        Object current = getSurfaceField(slot.controller, "mTaskLeash");
        if (current == null || current != slot.scaleSurface) {
            applySlotScale(slot);
            return;
        }
        if (!applyScaleTransform(slot, slot.scaleSurface)) {
            // 表面可能已失效（任务重启/改边界后转场重建）：清缓存 + 放开去重门槛，
            // 下次 TaskInfo 变化时重新解析并整套重来。
            slot.scaleSurface = null;
            slot.scaleTaskId = Integer.MIN_VALUE;
            slot.scaleApplied = -1f;
        }
    }

    /** 把任务边界改回整屏（0,0,1080,2460），应用即按"整屏手机"排版。 */
    private void applyFullscreenBounds(Slot slot) {
        if (holdsLiveFlipZoom() || !canRender(slot) || slot.promoting || slot.taskToken == null
                || !mayWriteSideSurface(slot)) {
            return;
        }
        if (!controllerOwns(slot, slot.taskId, slot.taskToken)
                || getSurfaceField(slot.controller, "mTaskLeash") == null) return;
        try {
            Object wct = Class.forName("android.window.WindowContainerTransaction")
                    .getDeclaredConstructor().newInstance();
            roleWct(wct, "setForceTranslucent", slot.taskToken, true, slot);
            XposedHelpers.callMethod(wct, "setBounds", slot.taskToken,
                    logicalBounds(slot));
            applyTopConfiguration(wct, slot.taskToken, slot);
            boolean ok = applyWct("fullscreenBounds(slot=" + slot.index + ")", wct);
            log("fullscreenBounds slot=" + slot.index + " task=" + slot.taskId + " ok=" + ok);
        } catch (Throwable t) {
            log("fullscreenBounds slot=" + slot.index + " failed: " + t);
        }
    }

    /** Clip in the unrotated SurfaceView's local pixels, outside the task animation. */
    private void appendSlotViewport(Object tx, Slot slot) {
        if (holdsLiveFlipZoom() || slot == null || slot.index <= SLOT_MAIN
                || slot.view == null || !canRender(slot) || slot.promoting || slot.launching
                || slot.frozen || !mayWriteSideSurface(slot)
                || !controllerOwns(slot, slot.taskId, slot.taskToken)) return;
        Object parent = getSurfaceField(slot.controller, "mSurfaceControl");
        if (parent == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(parent, "isValid"))) return;
        Rect crop = new Rect(0, 0, slot.view.getWidth(), slot.view.getHeight());
        Rect viewClip = slot.view.getClipBounds();
        if (crop.isEmpty() || viewClip != null && !crop.intersect(viewClip)) return;
        // Never rotate, move or scale this parent. TaskView's own render thread
        // continues to place it, including TOP's live roll/collection clipping.
        XposedHelpers.callMethod(tx, "setWindowCrop", parent, crop);
    }

    /** 统一施加"缩放 + 归位"：leash 需要 setPosition(0,0)，容器表面不能动位置。 */
    private boolean applyScaleTransform(Slot slot, Object sc) {
        if (MiStepLiveSwapGuard.isGuardedSurface(sc)) {
            log("live swap zoom guard blocked applyScaleTransform slot=" + slot.index + " task=" + slot.taskId);
            return false;
        }
        if (holdsLiveFlipZoom() || !canRender(slot) || slot.promoting || !mayWriteSideSurface(slot)) return false;
        float k = scaleFor(slot);
        Object tx = null;
        try {
            tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            if (slot.launchPopPending || slot.launchPopAnimator != null) {
                // beta53：动画期间 onTaskInfo/心跳/300ms 重试只能重发当前动画帧，绝不打断或覆写。
                writeSideLaunchPopTransform(tx, slot, sc, slot.launchPopFactor, slot.launchPopAlpha);
                appendSlotViewport(tx, slot);
                XposedHelpers.callMethod(tx, "apply");
                return true;
            }
            if (slot.scaleOnLeash) {
                XposedHelpers.callMethod(tx, "setPosition", sc, 0f, 0f);
                // v1.1.3：视口也要对齐 —— 只缩不放位置会"比例对但只显示一部分"（真机反馈）。
                try {
                    XposedHelpers.callMethod(tx, "setWindowCrop", sc,
                            logicalBounds(slot));
                } catch (Throwable ignored) {
                    // 裁剪失败也继续，位置+矩阵仍是主体
                }
            }
            XposedHelpers.callMethod(tx, "setMatrix", sc, k, 0f, 0f, k);
            // beta53 保护性补写：取消/兜底路径绝不留半透明任务或半缩放底板。
            XposedHelpers.callMethod(tx, "setAlpha", sc, 1f);
            resetCellBackgroundTransform(tx, slot);
            appendSlotViewport(tx, slot);
            XposedHelpers.callMethod(tx, "apply");
            return true;
        } catch (Throwable t) {
            log("applyScaleTransform slot=" + slot.index + " failed: " + t);
            return false;
        } finally {
            closeSurfaceObject(tx, "close");
        }
    }

    /** A late mode6 finish must never pull a task selected by Launcher back into a cell. */
    private boolean mayWriteSideSurface(Slot slot) {
        if(slot!=null && slot.index==SLOT_TOP && !topFace
                && (topRoll==null || !topRoll.rolling()))return false;
        if (slot == null || fixedCellOutsideLayout(slot)
                || slot.windowMode != 6 || slot.controller == null) return false;
        PendingSidePromotion pending = slot.pendingSidePromotion;
        if (pending != null && pending.desktopLaunch) return false;
        try {
            // Controller.onTaskInfoChanged forwards info without replacing its
            // mTaskInfo on this ROM. Read the organizer's current canonical info.
            Object organizer = XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
            Object lock = XposedHelpers.getObjectField(organizer, "mLock");
            synchronized (lock) {
                Object tasks = XposedHelpers.getObjectField(organizer, "mTasks");
                Object appeared = XposedHelpers.callMethod(tasks, "get", slot.taskId);
                Object info = appeared == null ? null : XposedHelpers.callMethod(appeared, "getTaskInfo");
                return info != null && XposedHelpers.getIntField(info, "taskId") == slot.taskId
                        && slot.taskToken != null && slot.taskToken.equals(
                                XposedHelpers.getObjectField(info, "token"))
                        && Integer.valueOf(6).equals(XposedHelpers.callMethod(info, "getWindowingMode"));
            }
        } catch (Throwable unavailable) { return false; }
    }

    /** 按字段名取 SurfaceControl（先本类后父类；取不到返回 null）。 */
    private static Object getSurfaceField(Object target, String name) {
        if (target == null) {
            return null;
        }
        for (Class<?> c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                if (!"android.view.SurfaceControl".equals(f.getType().getName())) {
                    continue;
                }
                f.setAccessible(true);
                Object surface = f.get(target);
                return surface != null && Boolean.TRUE.equals(
                        XposedHelpers.callMethod(surface, "isValid")) ? surface : null;
            } catch (NoSuchFieldException ignored) {
                // 继续往父类找
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    private boolean applyWct(String what, Object wct) {
        Throwable first = null;
        // 路线 A：框架公开类 WindowOrganizer（SystemUI 里可直接 new，真机已验证）。
        try {
            Class<?> c = Class.forName("android.window.WindowOrganizer");
            Object organizer = c.getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(organizer, "applyTransaction", wct);
            log("wct(" + what + ") via WindowOrganizer");
            return true;
        } catch (Throwable t) {
            first = t;
        }
        // 路线 B：从已捕获的 Shell 对象（transitions / controller）里找能 applyTransaction 的字段。
        try {
            Object applier = findWctApplier(wct);
            if (applier != null) {
                log("wct(" + what + ") via " + applier.getClass().getName());
                return true;
            }
        } catch (Throwable t) {
            log("wct fallback failed: " + t);
        }
        log("wct(" + what + ") FAILED: " + first);
        return false;
    }

    private Object findWctApplier(Object wct) {
        Class<?> wctCls;
        try {
            wctCls = Class.forName("android.window.WindowContainerTransaction");
        } catch (Throwable t) {
            return null;
        }
        Object[] roots = new Object[SLOT_COUNT+1];
        roots[0]=transitions;
        for(int i=0;i<SLOT_COUNT;i++)roots[i+1]=slots[i].controller;
        for (Object r : roots) {
            if (r == null) {
                continue;
            }
            for (Class<?> c = r.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    try {
                        f.setAccessible(true);
                        Object v = f.get(r);
                        if (v == null || v == wct) {
                            continue;
                        }
                        Method m;
                        try {
                            m = v.getClass().getMethod("applyTransaction", wctCls);
                        } catch (NoSuchMethodException e) {
                            continue;
                        }
                        m.invoke(v, wct);
                        return v;
                    } catch (Throwable ignored) {
                        // 该字段不可读或不可用，继续找
                    }
                }
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- beta53：应用直接打开到副格 · 中心放大

    /** 挂起意图：仅 launchIntoSlot 的两条子路径（冷启动/接管）会调用，主屏收纳等不经过此处。 */
    private void armSideLaunchPop(Slot slot) {
        if (slot == null) return;
        if (!SideLaunchZoomGeometry.shouldAnimate(slot.index, SLOT_MAIN, SLOT_TOP, false,
                scene == ACTIVE, android.animation.ValueAnimator.areAnimatorsEnabled())) return;
        cancelSideLaunchPop(slot, false);
        slot.launchPopPending = true;
        slot.launchPopDeferCompact = false;
        slot.launchPopGeneration++;
        slot.launchPopFactor = SideLaunchZoomGeometry.START_SCALE;
        slot.launchPopAlpha = 0f;
    }

    /** Z=-100 的单格雾面底板：只覆盖 slot.rect 与副格视口的交集，不碰 6px 主副缝。 */
    private void beginSideLaunchPopBackdrop(Slot slot) {
        if (slot == null || slot.launchPopBackdrop != null || root == null || layout == null
                || slot.rect == null || wallpaperBackdrop == null || wallpaperBackdrop.isRecycled()) return;
        Rect clip = new Rect(slot.rect[0], slot.rect[1], slot.rect[2], slot.rect[3]);
        Rect viewport = sideViewportBounds();
        if (!Rect.intersects(clip, viewport)) {
            log("side launch zoom pop backdrop skipped: outside viewport slot=" + slot.index);
            return;
        }
        Rect fullCell = new Rect(clip);
        if (!clip.intersect(viewport)) return;
        try {
            MiStepLiveBackdrop backdrop = MiStepLiveBackdrop.create(liveHostRootSurface(), wallpaperBackdrop,
                    screenW, screenH, clip, clip,
                    canvas -> drawSingleSlotLaunchBackdrop(canvas, clip, fullCell), MiStepHost::log);
            if (backdrop == null) return;
            slot.launchPopBackdrop = backdrop;
            // 只托管 hint；严禁传入 sideBackingViews[slot.index]（它涵盖 6px 主副缝且会与底板双 '+' 重叠）。
            slot.launchPopLease = new LiveSwapVisualLease(null, slot.hint);
            log("side launch zoom pop backdrop slot=" + slot.index);
        } catch (Throwable error) {
            log("side launch zoom pop backdrop skipped slot=" + slot.index + ": " + error);
        }
    }

    private void drawSingleSlotLaunchBackdrop(android.graphics.Canvas canvas, Rect clip, Rect fullCell) {
        canvas.drawColor(HyperOsStyle.topWallpaperTint(ctx));
        if (wallpaperBackdrop == null || layout == null) return;
        int outer = canvas.save();
        try {
            canvas.scale((float) wallpaperBackdrop.getWidth() / layout.width,
                    (float) wallpaperBackdrop.getHeight() / layout.height);
            int clipped = canvas.save();
            try {
                canvas.clipRect(clip);
                android.graphics.Paint plus = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                int color = HyperOsStyle.textSecondary(ctx);
                int inner = canvas.save();
                try {
                    canvas.translate(fullCell.left, fullCell.top);
                    canvas.clipRect(0, 0, fullCell.width(), fullCell.height());
                    drawEmptyCellPlus(canvas, fullCell.width(), fullCell.height(), color, plus);
                } finally { canvas.restoreToCount(inner); }
            } finally { canvas.restoreToCount(clipped); }
        } finally { canvas.restoreToCount(outer); }
    }

    /** 把 leash 与 cellBackground 同拍设在中心 factor 倍、alpha；只动任务层/子色层，绝不改父表面几何。 */
    private void writeSideLaunchPopTransform(Object tx, Slot slot, Object leash, float factor, float alpha) {
        float base = scaleFor(slot);
        Rect logical = logicalBounds(slot);
        int slotW = slot.rect == null ? 0 : slot.rect[2] - slot.rect[0];
        int slotH = slot.rect == null ? 0 : slot.rect[3] - slot.rect[1];
        float leashScale = base * factor;
        float leashX = logical.width() * base * (1f - factor) * 0.5f;
        float leashY = logical.height() * base * (1f - factor) * 0.5f;
        float bgX = slotW * (1f - factor) * 0.5f;
        float bgY = slotH * (1f - factor) * 0.5f;
        XposedHelpers.callMethod(tx, "setPosition", leash, leashX, leashY);
        XposedHelpers.callMethod(tx, "setMatrix", leash, leashScale, 0f, 0f, leashScale);
        XposedHelpers.callMethod(tx, "setAlpha", leash, alpha);
        try { XposedHelpers.callMethod(tx, "setWindowCrop", leash, logical); } catch (Throwable ignored) {}
        XposedHelpers.callMethod(tx, "show", leash);
        Object bg = slot.cellBackground;
        if (bg != null) {
            XposedHelpers.callMethod(tx, "setPosition", bg, bgX, bgY);
            XposedHelpers.callMethod(tx, "setMatrix", bg, factor, 0f, 0f, factor);
            XposedHelpers.callMethod(tx, "setAlpha", bg, alpha);
            try { XposedHelpers.callMethod(tx, "setWindowCrop", bg, new Rect(0, 0, slotW, slotH)); } catch (Throwable ignored) {}
            XposedHelpers.callMethod(tx, "show", bg);
        }
    }

    /** 非动画态保护性复位：绝不让取消路径留下半透明/半缩放底板。 */
    private void resetCellBackgroundTransform(Object tx, Slot slot) {
        Object bg = slot.cellBackground;
        if (bg == null) return;
        try {
            XposedHelpers.callMethod(tx, "setPosition", bg, 0f, 0f);
            XposedHelpers.callMethod(tx, "setMatrix", bg, 1f, 0f, 0f, 1f);
            XposedHelpers.callMethod(tx, "setAlpha", bg, 1f);
            if (slot.rect != null)
                XposedHelpers.callMethod(tx, "setWindowCrop", bg,
                        new Rect(0, 0, slot.rect[2] - slot.rect[0], slot.rect[3] - slot.rect[1]));
        } catch (Throwable ignored) {}
    }

    private void restoreSideLaunchPopSurface(Slot slot) {
        if (slot == null || holdsLiveFlipZoom() || slot.promoting || !mayWriteSideSurface(slot)) return;
        Object leash = getSurfaceField(slot.controller, "mTaskLeash");
        if (leash == null || MiStepLiveSwapGuard.isGuardedSurface(leash)) return;
        Object tx = null;
        try {
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            writeSideLaunchPopTransform(tx, slot, leash, 1f, 1f);
            XposedHelpers.callMethod(tx, "apply");
        } catch (Throwable error) {
            log("side launch zoom pop restore failed slot=" + slot.index + ": " + error);
        } finally { closeSurfaceObject(tx, "close"); }
    }

    private void startSideLaunchPop(final Slot slot, final int retry) {
        if (!isActive(slot) || scene != ACTIVE || !slot.occupied || slot.parked
                || slot.promoting || !slot.launchPopPending || slot.rect == null) {
            cancelSideLaunchPop(slot, true);
            return;
        }
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
            cancelSideLaunchPop(slot, true);
            return;
        }
        final Object liveLeash = getSurfaceField(slot.controller, "mTaskLeash");
        final Object container = getSurfaceField(slot.controller, "mSurfaceControl");
        if (liveLeash == null || container == null) {
            if (retry < 10) {
                final long gen = slot.launchPopGeneration;
                final long epoch = sceneEpoch;
                main.postDelayed(() -> {
                    if (sceneEpoch == epoch && slot.launchPopGeneration == gen)
                        startSideLaunchPop(slot, retry + 1);
                }, 16L);
            } else {
                log("side launch zoom pop leash unavailable slot=" + slot.index);
                cancelSideLaunchPop(slot, true);
            }
            return;
        }
        if (slot.launchPopBackdrop == null) beginSideLaunchPopBackdrop(slot);
        ensureCellBackground(slot);

        final long gen = slot.launchPopGeneration;
        final long epoch = sceneEpoch;
        final int slotW = slot.rect[2] - slot.rect[0];
        final int slotH = slot.rect[3] - slot.rect[1];

        // 原子第 0 帧：leash + cellBackground 中心 0.65×、alpha=0；同拍 container 恢复 workspaceAlpha 并 show。
        Object tx = null;
        try {
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            writeSideLaunchPopTransform(tx, slot, liveLeash, SideLaunchZoomGeometry.START_SCALE, 0f);
            XposedHelpers.callMethod(tx, "setAlpha", container, workspaceAlpha);
            XposedHelpers.callMethod(tx, "show", container);
            appendSlotViewport(tx, slot);
            XposedHelpers.callMethod(tx, "apply");
            slot.scaleSurface = liveLeash;
            slot.scaleOnLeash = true;
            slot.scaleTaskId = slot.taskId;
            slot.scaleApplied = scaleFor(slot);
        } catch (Throwable error) {
            log("side launch zoom pop first frame failed slot=" + slot.index + ": " + error);
            cancelSideLaunchPop(slot, true);
            return;
        } finally { closeSurfaceObject(tx, "close"); }

        final android.view.animation.PathInterpolator ease =
                new android.view.animation.PathInterpolator(0.22f, 0.85f, 0.18f, 1.0f);
        final android.animation.ValueAnimator anim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        slot.launchPopAnimator = anim;
        anim.setDuration(SideLaunchZoomGeometry.DURATION_MS);
        anim.setStartDelay(SideLaunchZoomGeometry.START_DELAY_MS);
        anim.setInterpolator(null);
        anim.addUpdateListener(frame -> {
            if (slot.launchPopAnimator != anim || slot.launchPopGeneration != gen
                    || sceneEpoch != epoch || !isActive(slot) || !slot.occupied || slot.promoting) return;
            try {
                float raw = (Float) frame.getAnimatedValue();
                float eased = ease.getInterpolation(raw);
                Object current = getSurfaceField(slot.controller, "mTaskLeash");
                if (current == null) return;
                Rect logical = logicalBounds(slot);
                SideLaunchZoomGeometry.Frame f = SideLaunchZoomGeometry.sample(raw, eased, scaleFor(slot),
                        logical.width(), logical.height(), slotW, slotH);
                slot.launchPopFactor = f.factor;
                slot.launchPopAlpha = f.alpha;
                Object t = null;
                try {
                    t = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
                    writeSideLaunchPopTransform(t, slot, current, f.factor, f.alpha);
                    appendSlotViewport(t, slot);
                    XposedHelpers.callMethod(t, "apply");
                } catch (Throwable error) {
                    log("side launch zoom pop frame failed slot=" + slot.index + ": " + error);
                } finally { closeSurfaceObject(t, "close"); }
            } catch (Throwable error) {
                log("side launch zoom pop frame failed slot=" + slot.index + ": " + error);
            }
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (slot.launchPopAnimator != anim) return;
                finishSideLaunchPop(slot, gen);
            }
        });
        log("side launch zoom pop start slot=" + slot.index + " task=" + slot.taskId
                + " duration=" + SideLaunchZoomGeometry.DURATION_MS);
        anim.start();
    }

    private void finishSideLaunchPop(Slot slot, long gen) {
        if (slot == null || slot.launchPopGeneration != gen) return;
        slot.launchPopAnimator = null;
        slot.launchPopPending = false;
        slot.launchPopFactor = 1f;
        slot.launchPopAlpha = 1f;
        restoreSideLaunchPopSurface(slot);
        if (slot.launchPopLease != null) { slot.launchPopLease.restore(); slot.launchPopLease = null; }
        updateHint(slot);
        updateCellSurfaceVisibility(slot);
        MiStepLiveBackdrop retiring = slot.launchPopBackdrop;
        slot.launchPopBackdrop = null;
        if (retiring != null) {
            if (root != null) retiring.closeAfterFrame(root); else retiring.close();
        }
        log("side launch zoom pop finish slot=" + slot.index + " task=" + slot.taskId);
        boolean defer = slot.launchPopDeferCompact;
        slot.launchPopDeferCompact = false;
        if (defer) main.post(this::compactCellsAfterCollection);
    }

    private void cancelSideLaunchPop(Slot slot, boolean restoreSurface) {
        if (slot == null) return;
        boolean hadPop = slot.launchPopPending || slot.launchPopAnimator != null
                || slot.launchPopBackdrop != null || slot.launchPopLease != null;
        if (!hadPop) return;
        slot.launchPopGeneration++;
        android.animation.ValueAnimator animator = slot.launchPopAnimator;
        slot.launchPopAnimator = null;
        if (animator != null) animator.cancel();
        slot.launchPopPending = false;
        slot.launchPopDeferCompact = false;
        slot.launchPopFactor = 1f;
        slot.launchPopAlpha = 1f;
        if (slot.launchPopLease != null) { slot.launchPopLease.restore(); slot.launchPopLease = null; }
        if (slot.launchPopBackdrop != null) {
            slot.launchPopBackdrop.close();
            slot.launchPopBackdrop = null;
        }
        if (restoreSurface && slot.occupied && !slot.parked) {
            restoreSideLaunchPopSurface(slot);
            updateHint(slot);
            updateCellSurfaceVisibility(slot);
        } else if (slot.hint != null) updateHint(slot);
    }

    private void cancelAllSideLaunchPops() {
        for (Slot slot : slots) cancelSideLaunchPop(slot, true);
    }

    private static void log(String msg) {
        try { RuntimeDiagnosticEvents.fromHostLog(msg); } catch(Throwable ignored) {}
        android.util.Log.i(TAG, msg);
        try {
            XposedBridge.log(TAG + ": " + msg);
        } catch (Throwable ignored) {
            // 至少保留 logcat
        }
    }
}
