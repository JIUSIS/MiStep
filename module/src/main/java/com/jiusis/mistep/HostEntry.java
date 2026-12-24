package com.jiusis.mistep;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Binder;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.os.Build;
import android.os.FileObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Mi Step宿主模块。
 *
 * v0.1 能力探针（已完成）：核对类/方法签名，确认能拿到 TaskViewTransitions / TaskViewFactory。
 * v0.2 加窗口（已完成）：在 SystemUI 进程内用常规 WindowManager 加一个自己的窗口。
 * v0.3-v0.5（已完成）：单个 TaskView 内渲染真实应用，含 PendingIntent 与自锁修正。
 * v0.6（inc4）：4 个 TaskView（主区+3 格）+ MiStepLayout 几何 + 点击副格交换。
 * v0.7：角部内滑热区（R2 参数）+ 广播触发；首次触发再启动宿主，之后切换显示。
 * v0.8：修 inset 偏移、onTaskInfoChanged 状态、格子密度自适应、亮屏重断言。
 * v0.8.1（本版）：cutout 模式 ALWAYS（去掉 122px 状态栏偏移）、工作区不透明底、
 *                任务边界直发 WCT、热区提到宿主窗口之上。
 * 规格：research/rea分析/10-最少实现规格冻结.md、11-体验移植路线图.md；仍只启动我们自己的新任务。
 */
public class HostEntry implements IXposedHookLoadPackage {

    private static final String TAG = "MiStepProbe";
    private static final String SYSTEMUI = "com.android.systemui";
    private static final String DESKTOP_ICON_LAUNCH_ACTION =
            "com.jiusis.mistep.DESKTOP_ICON_LAUNCH";
    private static final long LAUNCH_DELAY_MS = 12_000L;   // 等开机稳定
    private static final long AFTER_ADD_MS = 2_500L;       // 等 TaskView 表面就绪再启动

    /** 试验方框的位置与尺寸（后面要换成自适应布局）。 */
    private static final int BOX_W = 600;
    private static final int BOX_H = 900;
    private static final int BOX_X = 40;
    private static final int BOX_Y = 520;

    private static final String TARGET_PKG = "com.android.settings";

    private static volatile Context sContext;
    private static volatile Object sTaskViewFactory;
    private static volatile Object sTaskViewTransitions;
    private static volatile Executor sShellExecutor;
    private static volatile boolean sStarted;

    private static View sWindowRoot;
    private static Object sTaskView;
    private final MiStepTopFocusNotification topFocusNotification = new MiStepTopFocusNotification();

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (MiStepPortalExtraction.CATCHER.equals(lpparam.packageName)) {
            MiStepPortalExtraction.installCatcher(lpparam.classLoader);
            return;
        }
        if (MiStepPortalExtraction.PORTAL.equals(lpparam.packageName)) {
            MiStepPortalExtraction.installPortal(lpparam.classLoader);
            return;
        }
        if ("com.android.settings".equals(lpparam.packageName)) {
            SystemSettingsEntry.install(lpparam.classLoader);
            return;
        }
        if ("android".equals(lpparam.packageName)) {
            NativeMultiWindowUnlock.install(lpparam.classLoader, true);
            hookSystemServer(lpparam.classLoader);
            return;
        }
        if ("com.xiaomi.type".equals(lpparam.packageName)) {
            // Optional keyboard policy only; ordinary app layout/input uses the system hooks.
            hookMiTypeAutoFloating(lpparam.classLoader);
            return;
        }
        if (!SYSTEMUI.equals(lpparam.packageName)) {
            // Raw correction is owned by the system publisher; never invert it twice in apps.
            if (lpparam.isFirstApplication && lpparam.appInfo != null
                    && MiStepAppContentSource.supports(lpparam.packageName, lpparam.appInfo.uid))
                MiStepAppContentSource.install();
            return;
        }
        final ClassLoader cl = lpparam.classLoader;
        log("cross-app drag exit observer available=" + MiStepContentDrag.installExitObserver(cl));
        MiStepPortalInput.installViewRoot(cl);
        log("=== attached to " + SYSTEMUI + " build=1.1.0 upper-task upper-lock upper-adaptive two-finger composed-top top-effective-dpi readable-top upper-config-v3 upper-manual-center upper-dpi242 upper-no-native-caption-v3 upper-roll-return upper-no-main-roll-v1 upper-uniform242 upper-top-raw main-panel-touch whole-app entry-fullscreen clone-launch-users main-reveal transient-entry main-stable-frame recents-coexist fullscreen-entry-parent quick-app-pins quick-app-dialog quick-app-glass system-scope fixed-cc-icons-v6-local-slider-theme upper-live-background-v1 status-island-swap-v1 corner-terminal-v3 swap-panel-stays-collapsed-v2 os3-shell-v5 top-live-roll-v2 ime-focus-v5 top-live-collect-v2 top-insets-v2-first-layout touch-focus-v6 swap-live-overlay-v1 top-native-bars-return-v1 top-direction-no-taskinfo-v1 top-pointer-focus-v1 main-composition-sampling-v1 main-bars-owner-v1 top-live-surface-v3 top-horizontal-dismiss-v1 cc-two-pages-v1 side-preflight-diagnostics-v1 side-launch-bal-v1 top-collect-admission-reveal-v1 lyrics-session-token-v1 lyrics-kugou-album-id-v1 lyrics-miui-qq-id-v1 lyrics-miui-joined-fallback-v1 phone-top-live-config-scope-v2 phone-top-metrics-activity-stack-v1 phone-live-rotation-fit-v1 settings-live-resize-v1 top-portrait-native-dpi-v1 top-local-config-shared-state-v1 top-shared-live-leash-v1 inactive-rotation-cleanup-v1 native-finish-activity-gate-v1 top-independent-pages-v1 top-preserved-window-relaunch-v1 top-portrait-original-density-v1 top-close-surface-lifetime-v1 desktop-top-retained-launch-v2 desktop-top-retained-launch-v4 desktop-top-retained-launch-v5 multiside-swap-visible-v2 rail-fling-v1 side-scroll-v13 donor-feed-v1 fixed-side-compaction-v1 donor-grid-v2 side-touch-viewport-v1 retained-resume-group-v2 tablet-side-scroll-v1 tablet-portrait-tools-v1 tablet-push-reveal-v1 phone-top-back-leash-v2 1.1.0-1010000 ===");
        try {
            NativeMultiWindowUnlock.install(cl, false);
            MiStepSystemActions.install(cl);
            MiStepNativeRecents.install(cl);
            MiStepNativeMedia.install(cl);
            MiStepIslandMonitorInput.install(cl, () -> sContext);
            MiStepStatusBarSampling.install(cl);
            MiStepStatusBar.install(cl);
            MiStepShadeBlur.install(cl, MiStepHost::workspaceShadeBlurActive);
            MiStepTopNativeCaption.install(cl);
            MiStepPanelInput.install(cl);
            MiStepBiometricWindow.install(cl);
            MiStepMainUiConfiguration.install(cl);
            MiStepNotificationLaunch.install(cl, () -> sContext);
            installRetainedWorkspaceWakeHooks(cl);
            NativeFreeformCoordinates.install(cl);
            NativeFreeformPreview.install(cl);
            hookApplication(cl);
            hookShellProviders(cl);
            hookRecentsWallpaper(cl);
            hookBackGestureDiagnostics(cl);
            hookTransitionBounds(cl);
            MiStepLiveSwapGuard.setLogger(HostEntry::log);
            MiStepLiveSwapGuard.install(cl);
        } catch (Throwable t) {
            log("hooks failed: " + t);
        }
    }

    /**
     * Keep the established tablet attached-keyboard policy. Phones retain MiType's
     * native transient auto-floating admission and restoration when space is tight.
     * Manual floating preferences remain owned by the keyboard.
     */
    private static void hookMiTypeAutoFloating(ClassLoader cl) {
        log("=== attached to com.xiaomi.type build=1.1.0 upper-task upper-lock upper-adaptive two-finger composed-top top-effective-dpi readable-top upper-config-v3 upper-manual-center upper-dpi242 upper-no-native-caption-v3 upper-roll-return upper-no-main-roll-v1 upper-uniform242 upper-top-raw main-panel-touch whole-app entry-fullscreen clone-launch-users main-reveal transient-entry main-stable-frame recents-coexist fullscreen-entry-parent quick-app-pins quick-app-dialog quick-app-glass system-scope fixed-cc-icons-v6-local-slider-theme upper-live-background-v1 status-island-swap-v1 corner-terminal-v3 swap-panel-stays-collapsed-v2 os3-shell-v5 top-live-roll-v2 ime-focus-v5 top-live-collect-v2 top-insets-v2-first-layout touch-focus-v6 swap-live-overlay-v1 top-native-bars-return-v1 top-direction-no-taskinfo-v1 top-pointer-focus-v1 main-composition-sampling-v1 main-bars-owner-v1 top-live-surface-v3 top-horizontal-dismiss-v1 cc-two-pages-v1 side-preflight-diagnostics-v1 side-launch-bal-v1 top-collect-admission-reveal-v1 lyrics-session-token-v1 lyrics-kugou-album-id-v1 lyrics-miui-qq-id-v1 lyrics-miui-joined-fallback-v1 phone-top-live-config-scope-v2 phone-top-metrics-activity-stack-v1 phone-live-rotation-fit-v1 settings-live-resize-v1 top-portrait-native-dpi-v1 top-local-config-shared-state-v1 top-shared-live-leash-v1 inactive-rotation-cleanup-v1 native-finish-activity-gate-v1 top-independent-pages-v1 top-preserved-window-relaunch-v1 top-portrait-original-density-v1 top-close-surface-lifetime-v1 desktop-top-retained-launch-v2 desktop-top-retained-launch-v4 desktop-top-retained-launch-v5 multiside-swap-visible-v2 rail-fling-v1 side-scroll-v13 donor-feed-v1 fixed-side-compaction-v1 donor-grid-v2 side-touch-viewport-v1 retained-resume-group-v2 tablet-side-scroll-v1 tablet-portrait-tools-v1 tablet-push-reveal-v1 phone-top-back-leash-v2 1.1.0-1010000 ===");
        try {
            Class<?> service = XposedHelpers.findClass("com.mi.ime.MiInputMethodService", cl);
            XposedHelpers.findAndHookMethod(service, "handleSpacePressureAutoFloating",
                    android.view.inputmethod.EditorInfo.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (!(param.thisObject instanceof Context)) return;
                    Context context = (Context) param.thisObject;
                    try {
                        if (!DeviceProfile.isTablet(context)) return;
                        long now = System.currentTimeMillis();
                        String encoded = android.provider.Settings.Global.getString(
                                context.getContentResolver(), "mistep_zoom");
                        if (!MiStepImePolicy.suppressAutomaticFloating(encoded,
                                now - android.os.SystemClock.elapsedRealtime(), now)) return;
                    } catch (Throwable unavailable) {
                        // Missing/denied/stale host state must leave the keyboard alone.
                        return;
                    }
                    // The original method only replaces the normal input view
                    // with MiType's floating placeholder and PopupWindow.  A
                    // no-op keeps the IME attached to the native landscape
                    // window configuration already supplied by WM.
                    param.setResult(null);
                    log("MiType automatic landscape floating suppressed");
                }
            });
            log("MiType auto-floating decision hook installed");
        } catch (Throwable error) {
            log("MiType auto-floating hook unavailable: " + error);
        }
    }

    // ---------------------------------------------------------------- v1.1.0：系统框架整屏缩放（R2 同款）

    private static volatile Object sDisplayContent;
    private static volatile Object sSystemContext;
    private static volatile boolean sZoomed;
    private static volatile boolean sConversationRegistered;
    private static volatile boolean sPasteRegistered;
    private static final ThreadLocal<Boolean> sAdjustingLegacyAlwaysOnTop = new ThreadLocal<>();
    private static volatile ZoomTarget sZoomTarget;
    /** 缩放动画只在 WM handler 上创建/取消；帧内矩阵仍在 mGlobalLock 内应用。 */
    private static volatile ValueAnimator sZoomAnimator;
    private static volatile String sZoomAnimKey;
    private static volatile boolean sZoomFrameApply;
    /** 标记本模块自己下发的 applyMagnificationSpec，避免被外部重置拦截误伤。 */
    private static final ThreadLocal<Boolean> sApplyingOwnMagnificationSpec = new ThreadLocal<>();
    private static volatile long sExternalResetLogAt;
    private static volatile PathInterpolator zoomAnimInterpolator;
    private static volatile float sZoomScale = 1f, sZoomOffset, sZoomOffsetX;
    private static final MiStepKeyguardZoom sKeyguardZoom = new MiStepKeyguardZoom();
    private static final ZoomChannelState sZoomChannels = new ZoomChannelState(System.currentTimeMillis());
    private static final Runnable ZOOM_LEASE_EXPIRY = HostEntry::dispatchCurrentZoom;
    private static final String ZOOM_SETTING = "mistep_zoom";
    private static final String ZOOM_FILE = "mistep-zoom";
    private static final File SYSTEM_ZOOM_DIR = new File("/data/system");
    private static final File SYSTEM_UI_ZOOM_DIR = new File("/data/user_de/0/com.android.systemui/files");
    // Transport registration and file reads are confined to the bridge handler.
    private static boolean sZoomSettingsObserved;
    private static FileObserver sSystemZoomObserver, sSystemUiZoomObserver, sSystemUiZoomParentObserver;
    private static volatile Handler sZoomBridgeHandler;
    private static volatile boolean sHostZoomed;
    private static volatile long sUnlockPhysicalShadeGeneration, sUnlockPhysicalShadeUntil;
    private static final MiStepRetainedWindow sRetainedWindow = new MiStepRetainedWindow();
    private static volatile String sZoomReadError;
    private static volatile String sZoomLastSeen;
    private static volatile String sZoomLastDispatched;
    private static volatile String sZoomLastTargetNull;
    private static ZoomCommit sLiveZoomCommit;
    private static long sLiveZoomIssued;
    private static volatile boolean sFullscreenRotationActive;
    private static volatile int sHeldDisplayRotation;
    private static volatile Object sMiStepFixedRotationApp;
    private static volatile int sNativeLandscapeState = NativeLandscapePolicy.INACTIVE;
    /** Accessed only under the WMS global lock; these are per-token, not display launches. */
    private static final java.util.Map<Object, Integer> sTaskRotations =
            new java.util.WeakHashMap<>();
    private static final java.util.Map<Object, java.lang.ref.WeakReference<Object>> sTaskRotationTransforms =
            new java.util.WeakHashMap<>();
    /** Only surfaces actually written by our WM magnification, under its global lock. */
    private static final java.util.Map<Object, Object> sMagnifiedSurfaces =
            new java.util.WeakHashMap<>();
    private static final java.util.Map<Object, Object> sMagnificationFinishReplays =
            new java.util.WeakHashMap<>();
    private static final java.util.Map<Object, Object> sHomeTransitionInfos =
            new java.util.WeakHashMap<>();
    private static final ThreadLocal<Boolean> sFinalMagnificationSnapshot = new ThreadLocal<>();
    private static final ThreadLocal<Object> sMagnificationFinishInfo = new ThreadLocal<>();
    private static final NativeFreeformStartGate sNativeFreeformStart = new NativeFreeformStartGate();
    private static final NativeFreeformStartGate sLiveSwapZoomSurfaces = new NativeFreeformStartGate();
    /** Per-task state survives top-activity changes and main/side ownership swaps. */
    private static final java.util.Map<Object, TaskWindowState> sTaskWindowStates =
            new java.util.WeakHashMap<>();
    private static java.lang.reflect.Method sTaskRotationResolver;
    private static boolean sUpdatingTaskRotation;
    private static final java.util.Map<Object, String> sGestureSurfaces =
            new java.util.WeakHashMap<>();

    static void setHostZoomed(boolean zoomed) {
        boolean changed = sHostZoomed != zoomed;
        sHostZoomed = zoomed;
        if (changed && sContext != null) {
            try {
                // 工作区开合状态变化时主动通知状态栏磁贴刷新激活态，未添加磁贴时为空操作。
                android.service.quicksettings.TileService.requestListeningState(sContext,
                        new android.content.ComponentName("com.jiusis.mistep",
                                EntryPortalPolicy.TILE_SERVICE_CLASS));
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class ZoomTarget {
        final HostEntry owner;
        final Object display;
        final Object globalLock;
        final Handler handler;
        final ZoomDispatch dispatch;

        ZoomTarget(HostEntry owner, Object display, Object globalLock, Handler handler) {
            this.owner = owner;
            this.display = display;
            this.globalLock = java.util.Objects.requireNonNull(globalLock);
            this.handler = handler;
            this.dispatch = new ZoomDispatch(handler::post, globalLock,
                    (identity, scale, offsetY, offsetX) -> {
                        if (sZoomTarget == identity) {
                            // 静态状态请求优先于动画：先取消动画，避免结束回调把旧目标写回去。
                            owner.cancelZoomAnimation(this);
                            owner.applyDisplayZoomLocked(this, scale, offsetY, offsetX);
                        }
                    }, error -> {
                        log("WM zoom request stopped; no same-state retry: " + error);
                        XposedBridge.log(error);
                    });
        }

        /** 动画命令必须回到 WM handler 上创建，与普通请求共用同一串行化路径。 */
        void submitAnim(ZoomAnimCommand.Plan plan, String key) {
            handler.post(() -> {
                if (sZoomTarget != this) return;
                owner.startZoomAnimation(this, plan, key);
            });
        }
    }

    /**
     * 系统框架作用域（LSPosed 里要勾"系统框架"）：
     * 捕获默认显示器的 DisplayContent，收到 com.jiusis.mistep.ZOOM 广播时调用
     * DisplayContent.applyMagnificationSpec(scale/offset) —— 目标机自带的整屏缩放原语，
     * 与锤子Mi Step的 MagnificationSpecSmt / applyZoomedMatrixSmt 是同一机制的官方版本。
     */
    private void hookSystemServer(ClassLoader cl) {
        sZoomChannels.startClock(System.currentTimeMillis(), android.os.SystemClock.elapsedRealtime());
        log("=== attached to system_server (android) build=1.1.0 upper-task upper-lock upper-adaptive two-finger composed-top top-effective-dpi readable-top upper-config-v3 upper-manual-center upper-dpi242 upper-no-native-caption-v3 upper-roll-return upper-no-main-roll-v1 upper-uniform242 upper-top-raw main-panel-touch whole-app entry-fullscreen clone-launch-users main-reveal transient-entry main-stable-frame recents-coexist fullscreen-entry-parent quick-app-pins quick-app-dialog quick-app-glass system-scope fixed-cc-icons-v6-local-slider-theme upper-live-background-v1 status-island-swap-v1 corner-terminal-v3 swap-panel-stays-collapsed-v2 os3-shell-v5 top-live-roll-v2 ime-focus-v5 top-live-collect-v2 top-insets-v2-first-layout touch-focus-v6 swap-live-overlay-v1 top-native-bars-return-v1 top-direction-no-taskinfo-v1 top-pointer-focus-v1 main-composition-sampling-v1 main-bars-owner-v1 top-live-surface-v3 top-horizontal-dismiss-v1 cc-two-pages-v1 side-preflight-diagnostics-v1 side-launch-bal-v1 top-collect-admission-reveal-v1 lyrics-session-token-v1 lyrics-kugou-album-id-v1 lyrics-miui-qq-id-v1 lyrics-miui-joined-fallback-v1 phone-top-live-config-scope-v2 phone-top-metrics-activity-stack-v1 phone-live-rotation-fit-v1 settings-live-resize-v1 top-portrait-native-dpi-v1 top-local-config-shared-state-v1 top-shared-live-leash-v1 inactive-rotation-cleanup-v1 native-finish-activity-gate-v1 top-independent-pages-v1 top-preserved-window-relaunch-v1 top-portrait-original-density-v1 top-close-surface-lifetime-v1 desktop-top-retained-launch-v2 desktop-top-retained-launch-v4 desktop-top-retained-launch-v5 multiside-swap-visible-v2 rail-fling-v1 side-scroll-v13 donor-feed-v1 fixed-side-compaction-v1 donor-grid-v2 side-touch-viewport-v1 retained-resume-group-v2 tablet-side-scroll-v1 tablet-portrait-tools-v1 tablet-push-reveal-v1 phone-top-back-leash-v2 1.1.0-1010000 ===");
        MiStepRecents.install(cl);
        MiStepRecents.keepManagerDuringNavigation(cl, () -> sZoomed && !sKeyguardZoom.blocked());
        log("cross-app drag native route available=" + MiStepContentDrop.install(cl, () -> sZoomed));
        log("cross-app drop permission bridge available="
                + MiStepContentPermissionBridge.install(cl, () -> sDisplayContent, () -> sZoomed));
        log("editor paste hook available="
                + MiStepEditorPaste.install(cl, () -> sDisplayContent, () -> sZoomed));
        MiStepPortalInput.installServer(cl, () -> sDisplayContent, () -> sZoomed);
        NativeRawInputBridge.install();
        installZoomCapture(cl);
        MiStepRecentsInput.install(cl, () -> sZoomed
                ? new float[]{sZoomScale, sZoomOffset, sZoomOffsetX} : null);
        MiStepWallpaperScale.install(cl, () -> {
            ZoomTarget target = sZoomTarget;
            return sZoomed && target != null && target.display == sDisplayContent
                    ? target.display : null;
        });
        installMagnificationSurfaceTracking(cl);
        try {
            sKeyguardZoom.install(cl, () -> {
                ZoomTarget target = sZoomTarget;
                if (target == null) return;
                synchronized (target.globalLock) {
                    if (target != sZoomTarget || target.display != sDisplayContent) return;
                    synchronized (sZoomChannels) {
                        long now = zoomClockNow();
                        sZoomChannels.offer("1 0 0", now, now);
                        scheduleZoomExpiryLocked(now);
                    }
                    target.dispatch.invalidateLastAttempt();
                    target.owner.cancelZoomAnimation(target);
                    if (!sZoomed) return;
                    Object tx = XposedHelpers.callMethod(target.display, "getPendingTransaction");
                    if (!sLiveSwapZoomSurfaces.begin(target.display, tx))
                        throw new IllegalStateException("native lock-entry surface scope busy");
                    try {
                        target.owner.applyDisplayZoomLocked(target, 1f, 0f, 0f, null, true);
                        reapplyFinalMagnification(target.display, tx);
                    } finally { sLiveSwapZoomSurfaces.finish(target.display, tx); }
                    log("native keyguard entry restored physical geometry before visibility");
                }
            });
            log("native keyguard zoom barrier armed");
        } catch (Throwable unavailable) { log("native keyguard zoom barrier unavailable: " + unavailable); }
        try {
            sRetainedWindow.install(cl, () -> sDisplayContent,
                    () -> MiStepEntryGuard.canOpen(sWmsContext), (tx, generation, scale, x, y) -> {
                ZoomTarget target = sZoomTarget;
                if (target == null || target.display != sDisplayContent || !Thread.holdsLock(target.globalLock))
                    throw new IllegalStateException("native visibility lost WM lock/display");
                // Some ROMs retain the controller's showing bit through going-away.
                // This exact Host is natively visible/drawn and admission rechecks
                // interactive, both native lock states and the unlocked user.
                if (!sKeyguardZoom.onAuthenticatedReveal(MiStepEntryGuard.canOpen(sWmsContext)))
                    throw new IllegalStateException("native visibility lost authentication");
                sUnlockPhysicalShadeGeneration = generation;
                sUnlockPhysicalShadeUntil = android.os.SystemClock.uptimeMillis() + 1500L;
                synchronized (sZoomChannels) {
                    long issued = zoomClockNow();
                    if (sZoomChannels.offer(scale + " " + y + " " + x, issued, issued)) {
                        scheduleZoomExpiryLocked(issued);
                    }
                }
                target.owner.cancelZoomAnimation(target);
                if (!sLiveSwapZoomSurfaces.begin(target.display, tx))
                    throw new IllegalStateException("native visibility surface scope busy");
                try {
                    target.owner.applyDisplayZoomLocked(target, scale, y, x, null, true);
                    reapplyFinalMagnification(target.display, tx);
                } finally { sLiveSwapZoomSurfaces.finish(target.display, tx); }
                MiStepTransactionCommit.add(tx, action -> target.handler.post(action), () -> {
                    synchronized (target.globalLock) {
                        if (sZoomTarget != target || sUnlockPhysicalShadeGeneration != generation) return;
                        sUnlockPhysicalShadeGeneration = 0;
                        Object pending = XposedHelpers.callMethod(target.display, "getPendingTransaction");
                        reapplyFinalMagnification(target.display, pending);
                        XposedHelpers.callMethod(target.display, "scheduleAnimation");
                    }
                });
            });
        } catch (Throwable error) { log("native retained visibility hook unavailable: " + error); }
        hookMagnificationReplayAfterTransition(cl);
        installNativeFreeformCoexistence(cl);
        installFixedMainRotationHooks(cl);
        installMainSystemUiRotation(cl);
        installClipboardImeLayerPolicy(cl);
        installFixedMainTouchableCropHook(cl);
        installSideSystemBarPolicy(cl);
        installMainStatusBarSwipe(cl);
        installWorkspaceFocus(cl);
        installWorkspaceRunningTasks(cl);
        installLegacySideAlwaysOnTop(cl);
        // Use WM's own visual AND input-window magnification path for system input UI.
        // The target normally excludes IME and conditionally excludes the navigation bar.
        // Do not change accessibility settings or pretend that a mouse is connected.
        try {
            Class<?> window = XposedHelpers.findClass("com.android.server.wm.WindowState", cl);
            XposedHelpers.findAndHookMethod(window, "shouldMagnify", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!sZoomed || sDisplayContent == null) return;
                    try {
                        if (XposedHelpers.callMethod(p.thisObject, "getDisplayContent") != sDisplayContent) return;
                        WindowManager.LayoutParams attrs = (WindowManager.LayoutParams)
                                XposedHelpers.getObjectField(p.thisObject, "mAttrs");
                        if (sUnlockPhysicalShadeGeneration != 0
                                && android.os.SystemClock.uptimeMillis() < sUnlockPhysicalShadeUntil
                                && attrs.type == 2040 && SYSTEMUI.equals(attrs.packageName)
                                && "NotificationShade".contentEquals(attrs.getTitle())) {
                            p.setResult(Boolean.FALSE);
                            return;
                        }
                        if (MiStepImeViewport.imeWindow(p.thisObject)
                                && MiStepImeViewport.target(sDisplayContent,
                                        MiStepDesktopLaunchBridge::ownsTopTask) != null) {
                            p.setResult(Boolean.FALSE);
                            return;
                        }
                        if (InputMagnificationPolicy.shouldExcludeFromMagnification(attrs.type,
                                attrs.packageName, attrs.getTitle())) {
                            p.setResult(Boolean.FALSE);
                            return;
                        }
                        // Native freeforms inherit the same WM parent transform as main apps.
                        // Their canonical leash retains the OEM's own mini/freeform scale.
                        int flags = XposedHelpers.getIntField(attrs, "privateFlags");
                        // Native gesture windows keep the ROM's own magnification policy.
                        if (InputMagnificationPolicy.shouldForceMagnification(attrs.type, flags,
                                attrs.packageName, attrs.getTitle()))
                            p.setResult(Boolean.TRUE);
                    } catch (Throwable error) { log("input UI magnification skipped: " + error); }
                }
            });
            log("scoped IME/navigation magnification admitted on default display");
        } catch (Throwable error) { log("input UI magnification unavailable: " + error); }
        try {
            Class<?> window = XposedHelpers.findClass("com.android.server.wm.WindowState", cl);
            XposedHelpers.findAndHookMethod(window, ShellCompat.hasMethod(window, "canBeImeLayeringTarget", 0)
                    ? "canBeImeLayeringTarget" : "canBeImeTarget",
                    new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!sZoomed || !Boolean.TRUE.equals(p.getResult())) return;
                    try {
                        if (MiStepImeViewport.skipOtherTask(p.thisObject, sDisplayContent,
                                MiStepDesktopLaunchBridge::ownsTopTask)) {
                            p.setResult(Boolean.FALSE);
                            return;
                        }
                        Object task = XposedHelpers.callMethod(p.thisObject, "getTask");
                        if (task != null
                                && MiStepSideRoleChange.isSide(task)
                                && !MiStepImePolicy.isFocusedTopWindow(p.thisObject,sDisplayContent,
                                        MiStepDesktopLaunchBridge::ownsTopTask)) {
                            p.setResult(Boolean.FALSE);
                        }
                    } catch (Throwable error) {
                        log("side IME exclusion skipped: " + error);
                    }
                }
            });
            XposedHelpers.findAndHookMethod(window,"shouldControlIme",new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if(!sZoomed || !Boolean.FALSE.equals(p.getResult()))return;
                    try {
                        if(MiStepImePolicy.isFocusedTopWindow(p.thisObject,sDisplayContent,
                                MiStepDesktopLaunchBridge::ownsTopTask)
                                && MiStepDesktopLaunchBridge.ownsTopTask(XposedHelpers.callMethod(p.thisObject,"getTask")))
                            p.setResult(Boolean.TRUE);
                    } catch(Throwable unavailable) {log("TOP IME control skipped: "+unavailable);}
                }
            });
            log("passive side TaskViews excluded from IME layering; focused TOP keeps native eligibility");
        } catch (Throwable error) { log("side IME exclusion unavailable: " + error); }
        try {
            Class<?> spy = XposedHelpers.findClass("com.android.server.input.GestureMonitorSpyWindow", cl);
            XposedBridge.hookAllConstructors(spy, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.args.length != 7 || !Integer.valueOf(0).equals(p.args[2])) return;
                    String name = String.valueOf(p.args[1]);
                    try {
                        Context context = (Context) sSystemContext;
                        String[] packages = context == null ? null
                                : context.getPackageManager().getPackagesForUid((Integer) p.args[4]);
                        String kind = NativeFreeformPolicy.gestureKind((Integer) p.args[2],
                                name, (Integer) p.args[4], packages);
                        if (kind == null) return;
                        Object surface = XposedHelpers.getObjectField(p.thisObject, "mInputSurface");
                        synchronized (sGestureSurfaces) {
                            sGestureSurfaces.put(surface, kind);
                        }
                        ZoomTarget target = sZoomTarget;
                        if (target != null) target.handler.post(() -> {
                            synchronized (target.globalLock) {
                                if (sZoomTarget == target)
                                    applyGestureSurfacesLocked(target, sZoomScale,
                                            sZoomOffset, sZoomOffsetX);
                            }
                        });
                        log("captured gesture monitor name=" + name + " pid=" + p.args[3]
                                + " uid=" + p.args[4] + " packages="
                                + (packages == null ? "unknown" : java.util.Arrays.toString(packages)));
                        if ("return".equals(kind)) {
                            StackTraceElement[] frames = Thread.currentThread().getStackTrace();
                            StringBuilder callers = new StringBuilder();
                            for (int i = 1; i < frames.length && i < 9; i++) {
                                if (callers.length() > 0) callers.append(" <- ");
                                callers.append(frames[i].getClassName()).append('.')
                                        .append(frames[i].getMethodName());
                            }
                            log("return gesture monitor creator " + callers);
                        }
                    } catch (Throwable error) { log("navigation surface admission skipped: " + error); }
                }
            });
        } catch (Throwable error) { log("navigation input geometry unavailable: " + error); }
        // Keep the non-resizable override inside Mi Step-owned side tasks. A process-wide
        // override also changes Home and unrelated windowing decisions.
        try {
            Class<?> taskCls = XposedHelpers.findClass("com.android.server.wm.Task", cl);
            XposedBridge.hookAllMethods(taskCls, "isResizeable", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!sFullscreenRotationActive) return;
                    try {
                        if (isMiStepSideTask(param.thisObject)) param.setResult(Boolean.TRUE);
                    } catch (Throwable error) {
                        log("scoped resizeability check skipped: " + error);
                    }
                }
            });
            log("Task#isResizeable override scoped to active Mi Step side tasks");
        } catch (Throwable t) {
            log("Task#isResizeable hook failed: " + t);
        }
        try {
            Class<?> at = XposedHelpers.findClass("android.app.ActivityThread", cl);
            Object thread = XposedHelpers.callStaticMethod(at, "currentActivityThread");
            Object ctx = thread == null ? null
                    : XposedHelpers.callMethod(thread, "getSystemContext");
            sSystemContext = ctx;
            if (ctx instanceof Context) {
                RuntimeDiagnosticEvents.initialize((Context) ctx, true);
                DefaultLauncher.attach((Context) ctx);
            }
            log("system context -> " + ctx);
        } catch (Throwable t) {
            log("system context failed: " + t);
        }
        installDesktopIconLaunchBridge(cl);
    }

    private static volatile boolean sZoomBridgeArmed;
    private static volatile boolean sPortalInputEnabled;
    private static volatile android.content.Context sWmsContext;

    private void installZoomCapture(ClassLoader loader) {
        try {
            Class<?> display = XposedHelpers.findClass("com.android.server.wm.DisplayContent", loader);
            var installed = XposedBridge.hookAllMethods(display, "configureSurfaces", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable()) return;
                    try {
                        Object dc = param.thisObject;
                        if (!Integer.valueOf(0).equals(XposedHelpers.callMethod(dc, "getDisplayId"))) return;
                        Object service = XposedHelpers.getObjectField(dc, "mWmService");
                        Object lock = XposedHelpers.getObjectField(service, "mGlobalLock");
                        Handler handler = (Handler) XposedHelpers.getObjectField(service, "mH");
                        ZoomTarget target;
                        synchronized (lock) {
                            // 同一个 DisplayContent 重建 Surface 后仍需重放当前缩放。
                            target = captureZoomTarget(dc, lock, handler);
                        }
                        handler.post(() -> finishZoomCapture(service, target, "configureSurfaces"));
                    } catch (Throwable error) { log("configureSurfaces zoom capture failed: " + error); }
                }
            });
            log("DisplayContent#configureSurfaces hook count=" + installed.size());
        } catch (Throwable error) { log("configureSurfaces zoom capture unavailable: " + error); }
        try {
            Class<?> service = XposedHelpers.findClass("com.android.server.wm.WindowManagerService", loader);
            XposedBridge.hookAllMethods(service, "systemReady", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!param.hasThrowable()) queueDefaultZoomCapture(param.thisObject);
                }
            });
            Class<?> manager = XposedHelpers.findClass("android.os.ServiceManager", loader);
            Object local = XposedHelpers.callStaticMethod(manager, "checkService", Context.WINDOW_SERVICE);
            if (service.isInstance(local)) queueDefaultZoomCapture(local);
        } catch (Throwable error) { log("default display zoom capture hook unavailable: " + error); }
    }

    private void queueDefaultZoomCapture(Object service) {
        try {
            Handler handler = (Handler) XposedHelpers.getObjectField(service, "mH");
            Object lock = XposedHelpers.getObjectField(service, "mGlobalLock");
            handler.post(() -> {
                ZoomTarget target = null;
                try {
                    synchronized (lock) {
                        if (sZoomTarget != null) return; // 正常捕获优先。
                        Object display = XposedHelpers.callMethod(service, "getDefaultDisplayContentLocked");
                        if (display != null
                                && Integer.valueOf(0).equals(XposedHelpers.callMethod(display, "getDisplayId")))
                            target = captureZoomTarget(display, lock, handler);
                    }
                } catch (Throwable error) { log("default display zoom capture failed: " + error); }
                if (target == null) {
                    armZoomBridge(service);
                    RuntimeDiagnosticEvents.event("ZOOM_DEFAULT_DISPLAY_UNAVAILABLE");
                    return;
                }
                finishZoomCapture(service, target, "default display fallback");
            });
        } catch (Throwable error) { log("default display zoom capture scheduling failed: " + error); }
    }

    private ZoomTarget captureZoomTarget(Object display, Object lock, Handler handler) {
        ZoomTarget target = new ZoomTarget(this, display, lock, handler);
        sDisplayContent = display;
        sZoomTarget = target;
        return target;
    }

    private void finishZoomCapture(Object service, ZoomTarget target, String source) {
        if (target != sZoomTarget) return;
        cancelZoomAnimation(target);
        sZoomAnimKey = null;
        MiStepPortalInput.observeDisplay(target.display, target.display.getClass().getClassLoader(),
                () -> sZoomed && sPortalInputEnabled);
        // 注册广播、诊断和 Provider IPC 不持有 WM 全局锁。
        armZoomBridge(service);
        dispatchCurrentZoom();
        RuntimeDiagnosticEvents.event("ZOOM_DEFAULT_DISPLAY_READY");
        log("captured DisplayContent(display 0) via " + source);
    }

    private static long zoomClockNow() {
        long now = System.currentTimeMillis();
        if (sZoomChannels.sampleClock(now, android.os.SystemClock.elapsedRealtime()))
            log("zoom lease clock re-anchored");
        return now;
    }

    private static void readZoomSetting(Context context) {
        try {
            String value = Settings.Global.getString(context.getContentResolver(), ZOOM_SETTING);
            synchronized (sZoomChannels) {
                if (sZoomChannels.offerEncoded(value, zoomClockNow())) {
                    log("zoom settings received: " + value);
                    dispatchCurrentZoom();
                }
            }
        } catch (Throwable error) {
            log("zoom settings read failed: " + error);
        }
    }

    private static void refreshZoomSources(Context context, Handler handler) {
        if (!sZoomSettingsObserved) {
            try {
                context.getContentResolver().registerContentObserver(Settings.Global.getUriFor(ZOOM_SETTING),
                        false, new ContentObserver(handler) {
                            @Override public void onChange(boolean selfChange) { readZoomSetting(context); }
                        });
                sZoomSettingsObserved = true;
                log("zoom settings observer armed");
            } catch (Throwable error) {
                log("zoom settings observer unavailable: " + error);
            }
        }
        readZoomSetting(context);
        if (sSystemZoomObserver == null) sSystemZoomObserver = watchZoomFile(SYSTEM_ZOOM_DIR, handler);
        watchSystemUiZoomParent(handler);
        if (sSystemUiZoomObserver == null) sSystemUiZoomObserver = watchZoomFile(SYSTEM_UI_ZOOM_DIR, handler);
        readAndDispatchZoom(new File(SYSTEM_ZOOM_DIR, ZOOM_FILE));
        readAndDispatchZoom(new File(SYSTEM_UI_ZOOM_DIR, ZOOM_FILE));
    }

    /** 通过模块 Provider 把联系人会话中继端点交给 SystemUI；force=true 用于模块进程被杀后重连。 */
    private static void registerConversationEndpoint(Context context, boolean force) {
        if ((!force && sConversationRegistered) || context == null) return;
        try {
            android.os.Bundle request = new android.os.Bundle();
            request.putBinder("endpoint", MiStepConversationShare.endpoint(context));
            android.os.Bundle reply = context.getContentResolver().call(MiStepDragImageProvider.ROOT,
                    "conversation_register", null, request);
            boolean ok = MiStepPortalRelay.isAccepted(reply);
            if (!sConversationRegistered || !ok) log("conversation share endpoint registered=" + ok);
            sConversationRegistered = ok;
        } catch (Throwable unavailable) {
            sConversationRegistered = false;
            log("conversation share endpoint unavailable: " + unavailable);
        }
    }

    /** 解锁/重新进入工作区时补注两个端点；始终在 bridge 后台线程执行。 */
    private static void retryBridgeRegistrations(Context context) {
        if (context == null) return;
        Runnable retry = () -> {
            registerConversationEndpoint(context, true);
            registerPasteEndpoint(context, true);
        };
        Handler handler = sZoomBridgeHandler;
        if (handler != null) handler.post(retry); else retry.run();
    }

    /** 注册剪贴板直贴端点；force=true 用于解锁或模块进程重启后幂等补注。 */
    private static void registerPasteEndpoint(Context context, boolean force) {
        if ((!force && sPasteRegistered) || context == null) return;
        try {
            android.os.Bundle request = new android.os.Bundle();
            request.putBinder("endpoint", MiStepEditorPaste.endpoint(context));
            android.os.Bundle reply = context.getContentResolver().call(
                    MiStepDragImageProvider.ROOT, "paste_register", null, request);
            boolean ok = MiStepPortalRelay.isAccepted(reply);
            if (!sPasteRegistered || !ok) log("editor paste endpoint registered=" + ok);
            sPasteRegistered = ok;
        } catch (Throwable unavailable) {
            sPasteRegistered = false;
            log("editor paste endpoint unavailable: " + unavailable);
        }
    }

    private static Handler getOrStartZoomBridgeHandler(Context context) {
        if (sZoomBridgeHandler != null) return sZoomBridgeHandler;
        android.os.HandlerThread thread = new android.os.HandlerThread("mistep-zoom-bridge");
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        sZoomBridgeHandler = handler;
        sRetainedWindow.setHandler(handler);
        IntentFilter lifecycle = new IntentFilter(Intent.ACTION_USER_UNLOCKED);
        lifecycle.addAction(Intent.ACTION_SCREEN_ON);
        lifecycle.addAction(Intent.ACTION_TIME_CHANGED);
        try {
            // Leases carry wall time; recheck after sleep or clock changes without polling.
            context.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent intent) {
                    if (Intent.ACTION_USER_UNLOCKED.equals(intent.getAction())) {
                        refreshZoomSources(context, handler);
                        retryBridgeRegistrations(context);
                    }
                    dispatchCurrentZoom();
                }
            }, lifecycle, null, handler, Context.RECEIVER_NOT_EXPORTED);
        } catch (Throwable error) {
            log("zoom lifecycle receiver unavailable: " + error);
        }
        return handler;
    }

    /** File permissions vary by ROM. Keep Settings and the privileged broadcast independent. */
    private static synchronized void armZoomBridge(Object service) {
        try {
            final Context context = (Context) XposedHelpers.getObjectField(service, "mContext");
            sWmsContext = context;
            Handler handler = getOrStartZoomBridgeHandler(context);
            handler.post(() -> refreshZoomSources(context, handler));
            registerConversationEndpoint(context, false);
            registerPasteEndpoint(context, false);
            RuntimeDiagnosticEvents.initialize(context, true);
            if (sZoomBridgeArmed) return;
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    if (intent == null) return;
                    if (MiStepRetainedWindow.ACTION.equals(intent.getAction())) {
                        ZoomTarget target = sZoomTarget;
                        android.os.Bundle reply = null;
                        if (target != null) synchronized (target.globalLock) {
                            if (target == sZoomTarget && !MiStepEntryGuard.canOpen(context))
                                reply = sRetainedWindow.retain(target.display, intent);
                        }
                        setResultExtras(reply); setResultCode(reply == null ? 0 : -1);
                        return;
                    }
                    if (MiStepUnlockHandoff.RELEASE.equals(intent.getAction())) {
                        ZoomTarget target = sZoomTarget;
                        long generation = intent.getLongExtra(LiveSwapZoomProtocol.GENERATION, 0);
                        if (target != null) target.handler.post(() -> {
                            synchronized (target.globalLock) {
                                if (target != sZoomTarget || generation == 0
                                        || generation != sUnlockPhysicalShadeGeneration) return;
                                sUnlockPhysicalShadeGeneration = 0;
                                try {
                                    Object tx = XposedHelpers.callMethod(target.display, "getPendingTransaction");
                                    reapplyFinalMagnification(target.display, tx);
                                    XposedHelpers.callMethod(tx, "apply");
                                } catch (Throwable error) { log("unlock shade release unavailable: " + error); }
                            }
                        });
                        return;
                    }
                    if (MiStepBottomReplayInput.ACTION.equals(intent.getAction())) {
                        MiStepBottomReplayInput.setMode(intent.getIntExtra("mode", 0));
                        return;
                    }
                    if (MiStepCodes.ACTION.equals(intent.getAction())) {
                        setResultCode(MiStepCodes.receive(context, service.getClass().getClassLoader(), intent));
                        return;
                    }
                    if (MiStepSystemActions.DND_ACTION.equals(intent.getAction())) {
                        MiStepSystemActions.receiveDnd(context);
                        return;
                    }
                    if (MiStepTopBack.ACTION.equals(intent.getAction())) {
                        ZoomTarget target=sZoomTarget;
                        if(!sZoomed || target==null)return;
                        target.handler.post(()->{
                            if(!sZoomed || target!=sZoomTarget)return;
                            try {
                                Runnable dispatch;
                                synchronized(target.globalLock) {
                                    dispatch=MiStepTopBack.prepare(context,target.display,intent);
                                }
                                if(dispatch!=null) {dispatch.run();log("tablet inner-edge back dispatched");}
                            } catch(Throwable error) {log("tablet inner-edge back rejected: "+error);}
                        });
                        return;
                    }
                    if (MiStepWorkspaceBackdrop.ACTION.equals(intent.getAction())) {
                        ZoomTarget target=sZoomTarget;
                        if(target==null || target.display!=sDisplayContent)return;
                        try {
                            synchronized(target.globalLock) {
                                android.os.Bundle reply=MiStepWorkspaceBackdrop.capture(target.display,intent);
                                if(reply!=null) {setResultExtras(reply);setResultCode(-1);}
                            }
                        } catch(Throwable error) {log("workspace wallpaper parent rejected: "+error);}
                        return;
                    }
                    if(MiStepSwapOverlayBridge.ACTION.equals(intent.getAction())) {
                        try {
                            if(!sZoomed || sZoomTarget==null || sDisplayContent==null)return;
                            synchronized(sZoomTarget.globalLock) {
                                setResultExtras(MiStepSwapOverlayBridge.capture(sDisplayContent,intent));
                                setResultCode(-1);
                            }
                        } catch(Throwable unavailable) {log("live toolbox native capture refused: "+unavailable);}
                        return;
                    }
                    if (LiveSwapZoomProtocol.APPLY.equals(intent.getAction())) {
                        receiveLiveZoom(context, intent);
                        return;
                    }
                    if (MiStepInputTrace.ACTION.equals(intent.getAction())) {
                        if(intent.hasExtra("diagnosticRequest")) {
                            RuntimeDiagnosticEvents.request(intent.getStringExtra("diagnosticRequest"),intent.getBooleanExtra("diagnosticStart",false),intent.getStringExtra("diagnosticBootId"));
                            return;
                        }
                        if (intent.getBooleanExtra("stopInputTrace", false)) {
                            MiStepInputTrace.stop();
                            return;
                        }
                        ZoomTarget target = sZoomTarget;
                        if (target != null) target.handler.post(() -> {
                            if (target != sZoomTarget) return;
                            MiStepInputTrace.arm(context, true, target.display.getClass().getClassLoader());
                            synchronized (target.globalLock) {
                                MiStepInputTrace.captureDisplay(target.display);
                            }
                        });
                        return;
                    }
                    if (MiStepDesktopLaunchBridge.PREPARE_TOP.equals(intent.getAction())) {
                        boolean prepared=false;
                        if(sZoomed && sFullscreenRotationActive && sDisplayContent!=null)
                            synchronized(XposedHelpers.getObjectField(service,"mGlobalLock")) {
                                prepared=MiStepDesktopLaunchBridge.prepareTop(service,intent);
                            }
                        setResultCode(prepared ? -1 : 0);
                        return;
                    }
                    if (MiStepDesktopLaunchBridge.ACTION.equals(intent.getAction())) {
                        if (Build.VERSION.SDK_INT == 33 && intent.hasExtra("legacySide")) {
                            android.os.Bundle row = intent.getBundleExtra("legacySide");
                            if (row == null) return;
                            Object lock = XposedHelpers.getObjectField(service, "mGlobalLock");
                            synchronized (lock) {
                                if (sZoomed && MiStepDesktopLaunchBridge.prepareLegacySide(service, row)) {
                                    // 收纳预唤醒：通过精确全屏任务的透底租约配合标准 WM 可见性刷新，
                                    // 在缩窗动画起飞前把下层真实桌面唤醒并绘制就绪。
                                    if (row.getBoolean("collectReveal", false)) {
                                        ensureLegacyDisplayActivitiesVisibleLocked();
                                    }
                                    setResultCode(-1);
                                    handler.postDelayed(() -> {
                                        synchronized (lock) {
                                            boolean revealed = MiStepDesktopLaunchBridge.releaseLegacySide(
                                                    row.getBinder("owner"), row.getBinder("request"));
                                            if (revealed) ensureLegacyDisplayActivitiesVisibleLocked();
                                            refreshLegacySideLeases(service);
                                        }
                                    }, 5050L);
                                }
                            }
                            return;
                        }
                        if (Build.VERSION.SDK_INT == 33 && intent.hasExtra("legacySideRelease")) {
                            android.os.Bundle row = intent.getBundleExtra("legacySideRelease");
                            if (row == null) return;
                            Object lock = XposedHelpers.getObjectField(service, "mGlobalLock");
                            synchronized (lock) {
                                boolean revealed = MiStepDesktopLaunchBridge.releaseLegacySide(
                                        row.getBinder("owner"), row.getBinder("request"));
                                if (revealed) ensureLegacyDisplayActivitiesVisibleLocked();
                                refreshLegacySideLeases(service);
                            }
                            return;
                        }
                        if (Build.VERSION.SDK_INT == 33 && intent.hasExtra("legacySideLaunch")) {
                            android.os.Bundle row = intent.getBundleExtra("legacySideLaunch");
                            if (row == null) return;
                            Object lock = XposedHelpers.getObjectField(service, "mGlobalLock");
                            synchronized (lock) {
                                if (sZoomed && MiStepDesktopLaunchBridge.prepareLegacySideLaunch(service, row)) {
                                    setResultCode(-1);
                                    handler.postDelayed(() -> {
                                        synchronized (lock) {
                                            MiStepDesktopLaunchBridge.releaseLegacySideLaunch(
                                                    row.getBinder("owner"), row.getBinder("request"));
                                            refreshLegacySideLeases(service);
                                        }
                                    }, 5050L);
                                }
                            }
                            return;
                        }
                        if (MiStepDesktopLaunchBridge.update(intent)) {
                            MiStepDesktopLaunchBridge.refreshTopInput(service);
                            try {
                                if (Build.VERSION.SDK_INT == 33)
                                    synchronized (XposedHelpers.getObjectField(service, "mGlobalLock")) {
                                        refreshLegacySideLeases(service);
                                    }
                                if (sZoomed) synchronized (XposedHelpers.getObjectField(service, "mGlobalLock")) {
                                    MiStepTopInsets.refresh(sDisplayContent, MiStepDesktopLaunchBridge::ownsTopTask);
                                    ZoomTarget target = sZoomTarget;
                                    if (sFullscreenRotationActive && target != null
                                            && target.display == sDisplayContent)
                                        target.owner.refreshMiStepTaskRotationLocked(sDisplayContent);
                                    XposedHelpers.callMethod(service, "updateFocusedWindowLocked", 0, true);
                                }
                            } catch (Throwable unavailable) {log("workspace lease focus refresh skipped: "+unavailable);}
                        }
                        return;
                    }
                    if (MiStepContentDrop.ACTION.equals(intent.getAction())) {
                        MiStepContentDrop.update(intent);
                        return;
                    }
                    if ("com.jiusis.mistep.TRANSFER_TOUCH".equals(intent.getAction())) {
                        transferSideTouch(intent);
                        return;
                    }
                    try {
                        synchronized (sZoomChannels) {
                            long now = zoomClockNow();
                            String encoded = intent.getStringExtra("request");
                            boolean accepted;
                            if (encoded != null) {
                                long elapsed = intent.getLongExtra("issuedElapsed", -1L);
                                accepted = elapsed >= 0L
                                        ? sZoomChannels.offerBroadcast(encoded, elapsed, now,
                                                android.os.SystemClock.elapsedRealtime())
                                        : sZoomChannels.offerEncoded(encoded, now);
                            } else {
                                // Preserve explicit adb diagnostics and older host senders.
                                float scale = intent.getFloatExtra("scale", 1f);
                                float y = intent.getFloatExtra("offsetY", 0f);
                                float x = intent.getFloatExtra("offsetX", 0f);
                                accepted = sZoomChannels.offer(scale + " " + y + " " + x, now, now);
                            }
                            if (accepted) dispatchCurrentZoom();
                        }
                    } catch (Throwable error) {
                        log("zoom broadcast submit failed: " + error);
                    }
                }
            };
            IntentFilter filter = new IntentFilter("com.jiusis.mistep.ZOOM");
            filter.addAction(LiveSwapZoomProtocol.APPLY);
            filter.addAction(MiStepUnlockHandoff.RELEASE);
            filter.addAction(MiStepRetainedWindow.ACTION);
            filter.addAction(MiStepSwapOverlayBridge.ACTION);
            filter.addAction("com.jiusis.mistep.TRANSFER_TOUCH");
            filter.addAction(MiStepInputTrace.ACTION);
            filter.addAction(MiStepBottomReplayInput.ACTION);
            filter.addAction(MiStepDesktopLaunchBridge.ACTION);
            filter.addAction(MiStepContentDrop.ACTION);
                filter.addAction(MiStepDesktopLaunchBridge.PREPARE_TOP);
            filter.addAction(MiStepCodes.ACTION);
            filter.addAction(MiStepSystemActions.DND_ACTION);
            filter.addAction(MiStepTopBack.ACTION);
            filter.addAction(MiStepWorkspaceBackdrop.ACTION);
            if (Build.VERSION.SDK_INT >= 33) {
                // SystemUI / shell can send; ordinary apps cannot change display magnification.
                context.registerReceiver(receiver, filter, android.Manifest.permission.WRITE_SECURE_SETTINGS,
                        handler, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter, android.Manifest.permission.WRITE_SECURE_SETTINGS, handler);
            }
            sZoomBridgeArmed = true;
            MiStepBottomReplayInput.install(context, service.getClass().getClassLoader(), handler);
            try {
                Runnable refresh = () -> sPortalInputEnabled = android.provider.Settings.Global.getInt(
                        context.getContentResolver(), MiStepAppContentSource.ACTIVE_USER_SETTING, -1) >= 0;
                context.getContentResolver().registerContentObserver(android.provider.Settings.Global.getUriFor(
                        MiStepAppContentSource.ACTIVE_USER_SETTING), false, new android.database.ContentObserver(handler) {
                            @Override public void onChange(boolean selfChange) { refresh.run(); }
                        });
                refresh.run();
            } catch (RuntimeException unavailable) {
                log("portal touch setting unavailable: " + unavailable);
            }
            log("zoom broadcast bridge armed");
        } catch (Throwable error) {
            log("zoom broadcast bridge failed: " + error);
        }
    }
    /** The captured transaction is the one DisplayContent applies, never a separate crop transaction. */
    private static final class ZoomCommit {
        final Context context;
        final ZoomTarget target;
        final LiveSwapZoom.Zoom zoom;
        long transactionId;
        float actualScale = Float.NaN, actualX = Float.NaN, actualY = Float.NaN;
        boolean complete;
        boolean applied;

        ZoomCommit(Context context, ZoomTarget target, LiveSwapZoom.Zoom zoom) {
            this.context = context; this.target = target; this.zoom = zoom;
        }

        void finish(boolean committed, String error) {
            if (complete) return;
            Object replay = null;
            if (committed) {
                try {
                    synchronized (target.globalLock) {
                        if (target != sZoomTarget || !zoom.sameTuple(sZoomScale, sZoomOffsetX, sZoomOffset))
                            throw new IllegalStateException("zoom changed before finish snapshot");
                        replay = createMagnificationFinishReplay(target.display);
                    }
                } catch (Throwable failure) {
                    LiveSwapZoom.closeReplay(replay); replay = null;
                    committed = false; error = "WMS finish snapshot failed: " + failure.getClass().getSimpleName();
                }
            }
            complete = true;
            if (sLiveZoomCommit == this) sLiveZoomCommit = null;
            Intent ack = new Intent(LiveSwapZoomProtocol.ACK).setPackage(SYSTEMUI);
            ack.putExtra(LiveSwapZoomProtocol.GENERATION, zoom.generation);
            ack.putExtra(LiveSwapZoomProtocol.TRANSACTION, transactionId);
            ack.putExtra(LiveSwapZoomProtocol.SCALE, Float.floatToIntBits(actualScale));
            ack.putExtra(LiveSwapZoomProtocol.X, Float.floatToIntBits(actualX));
            ack.putExtra(LiveSwapZoomProtocol.Y, Float.floatToIntBits(actualY));
            ack.putExtra(LiveSwapZoomProtocol.COMMITTED, committed);
            if (replay != null) ack.putExtra(LiveSwapZoomProtocol.FINISH_REPLAY, (android.os.Parcelable) replay);
            if (error != null) ack.putExtra(LiveSwapZoomProtocol.ERROR, error);
            final Object sentReplay = replay;
            try {
                // We run inside system_server: AMS can retain the Intent locally and parcel
                // it later. Keep native operations alive until actual receiver dispatch ends.
                context.sendOrderedBroadcast(ack, LiveSwapZoomProtocol.PERMISSION,
                        new BroadcastReceiver() {
                            @Override public void onReceive(Context c, Intent result) {
                                LiveSwapZoom.closeReplay(sentReplay);
                            }
                        }, target.handler, 0, null, null);
            } catch (Throwable failure) {
                LiveSwapZoom.closeReplay(sentReplay);
                log("live zoom acknowledgement failed: " + failure);
            }
        }
    }

    /** Snapshot operations only. Shell merges and applies them with the task handoff. */
    private static Object createMagnificationFinishReplay(Object display) throws Exception {
        Object replay = Class.forName("android.view.SurfaceControl$Transaction")
                .getDeclaredConstructor().newInstance();
        try {
            reapplyFinalMagnification(display, replay);
            return replay;
        } catch (Throwable failure) {
            LiveSwapZoom.closeReplay(replay);
            throw new IllegalStateException("current magnification snapshot failed", failure);
        }
    }

    private static void reapplyFinalMagnification(Object display, Object transaction) {
        reapplyFinalMagnification(display, transaction, null);
    }

    private static void reapplyFinalMagnification(Object display, Object transaction, Object info) {
        ensureMagnificationSpec(display);
        Boolean previous = sFinalMagnificationSnapshot.get();
        Object previousInfo = sMagnificationFinishInfo.get();
        sFinalMagnificationSnapshot.set(Boolean.TRUE);
        if (info == null) sMagnificationFinishInfo.remove();
        else sMagnificationFinishInfo.set(info);
        try { ShellCompat.call(display, "reapplyMagnificationSpec", transaction); }
        finally {
            if (previous == null) sFinalMagnificationSnapshot.remove();
            else sFinalMagnificationSnapshot.set(previous);
            if (previousInfo == null) sMagnificationFinishInfo.remove();
            else sMagnificationFinishInfo.set(previousInfo);
        }
    }

    /**
     * 转场重放前兜底：Shell 读到 null spec 会直接空转，这里在已持 globalLock 时补回上次缩放。
     */
    private static void ensureMagnificationSpec(Object display) {
        try {
            if (!sZoomed || display != sDisplayContent || sZoomScale <= 0f || sZoomScale >= 1f) return;
            if (XposedHelpers.getObjectField(display, "mMagnificationSpec") != null) return;
            ZoomTarget target = sZoomTarget;
            if (target == null || !Thread.holdsLock(target.globalLock)) return;
            Class<?> specType = XposedHelpers.findClass("android.view.MagnificationSpec",
                    display.getClass().getClassLoader());
            Object restored = XposedHelpers.newInstance(specType);
            XposedHelpers.setFloatField(restored, "scale", sZoomScale);
            XposedHelpers.setFloatField(restored, "offsetX", sZoomOffsetX);
            XposedHelpers.setFloatField(restored, "offsetY", sZoomOffset);
            XposedHelpers.setObjectField(display, "mMagnificationSpec", restored);
            log("restored null magnification spec before transition replay");
        } catch (Throwable unavailable) {
            log("magnification spec restore unavailable: " + unavailable);
        }
    }

    private static void receiveLiveZoom(Context context, Intent intent) {
        long generation = intent.getLongExtra(LiveSwapZoomProtocol.GENERATION, 0L);
        long issued = intent.getLongExtra(LiveSwapZoomProtocol.ISSUED, 0L);
        float scale = Float.intBitsToFloat(intent.getIntExtra(LiveSwapZoomProtocol.SCALE, 0));
        float x = Float.intBitsToFloat(intent.getIntExtra(LiveSwapZoomProtocol.X, 0));
        float y = Float.intBitsToFloat(intent.getIntExtra(LiveSwapZoomProtocol.Y, 0));
        ZoomTarget target = sZoomTarget;
        if (target == null || !LiveSwapZoomProtocol.valid(generation, scale, x, y,
                issued, System.currentTimeMillis())) return;
        LiveSwapZoom.Zoom zoom = new LiveSwapZoom.Zoom(generation, scale, x, y);
        target.handler.post(() -> {
            ZoomCommit commit = new ZoomCommit(context, target, zoom);
            try {
                synchronized (target.globalLock) {
                    if (target != sZoomTarget) {
                        commit.finish(false, "stale zoom target or lease"); return;
                    }
                    long issuedElapsed;
                    synchronized (sZoomChannels) {
                        long now = zoomClockNow();
                        issuedElapsed = android.os.SystemClock.elapsedRealtime() - (now - issued);
                        if (!LiveSwapZoomProtocol.valid(generation, scale, x, y, issued, now)
                                || !sZoomChannels.inCurrentClock(issued, now) || issuedElapsed < sLiveZoomIssued) {
                            commit.finish(false, "expired zoom lease"); return;
                        }
                        String command = scale + " " + y + " " + x;
                        if (sZoomChannels.offer(command, issued, now)) scheduleZoomExpiryLocked(now);
                        ZoomChannelState.Request current = sZoomChannels.current(now);
                        if (current.modified > issued && !command.equals(current.command)) {
                            commit.finish(false, "superseded zoom lease"); return;
                        }
                    }
                    if (sLiveZoomCommit != null) sLiveZoomCommit.finish(false, "superseded generation");
                    if (intent.getBooleanExtra(MiStepUnlockHandoff.PHYSICAL_KEYGUARD, false)) {
                        if (!MiStepEntryGuard.canOpen(context)) {
                            commit.finish(false, "unlock admission changed"); return;
                        }
                        sUnlockPhysicalShadeGeneration = generation;
                        sUnlockPhysicalShadeUntil = android.os.SystemClock.uptimeMillis()
                                + LiveSwapZoomProtocol.REQUEST_TIMEOUT_MS;
                    }
                    sLiveZoomIssued = issuedElapsed;
                    sLiveZoomCommit = commit;
                    target.dispatch.takeOver(target, scale, y, x);
                    target.owner.cancelZoomAnimation(target);
                    // Logical WM parents already have their final roles, while the real
                    // leashes still animate under Host. Applying this traversal's clear
                    // operations now exposes an identity/fullscreen task for one frame.
                    // Commit the WM spec/input state; the exact visual traversal is already
                    // regenerated by ZoomCommit.finish and merged with Shell's reparent.
                    Object staged = Class.forName("android.view.SurfaceControl$Transaction")
                            .getDeclaredConstructor().newInstance();
                    if (!sLiveSwapZoomSurfaces.begin(target.display, staged)) {
                        LiveSwapZoom.closeReplay(staged);
                        throw new IllegalStateException("live zoom surface scope already active");
                    }
                    try { target.owner.applyDisplayZoomLocked(target, scale, y, x, commit); }
                    finally {
                        sLiveSwapZoomSurfaces.finish(target.display, staged);
                        LiveSwapZoom.closeReplay(staged);
                    }
                }
                target.handler.postDelayed(() -> commit.finish(false, "WMS transaction commit timeout"),
                        LiveSwapZoomProtocol.REQUEST_TIMEOUT_MS - 100L);
            } catch (Throwable failure) {
                target.dispatch.invalidateLastAttempt();
                commit.finish(false, "WMS zoom apply failed: " + failure.getClass().getSimpleName());
            }
        });
    }
    /** Transfer the existing physical gesture; InputDispatcher maps task coordinates once. */
    private static void transferSideTouch(Intent intent) {
        ZoomTarget target = sZoomTarget;
        android.os.Bundle tokens = intent.getBundleExtra("tokens");
        if (target == null || tokens == null) return;
        android.os.IBinder hostToken = tokens.getBinder("host");
        android.os.IBinder taskToken = tokens.getBinder("task");
        int taskId = intent.getIntExtra("taskId", -1);
        long eventTime = intent.getLongExtra("eventTime", 0L);
        target.handler.post(() -> {
            long age = android.os.SystemClock.uptimeMillis() - eventTime;
            if (sZoomTarget != target || sZoomScale >= 1f || age < 0 || age > 500
                    || hostToken == null || taskToken == null || taskId < 0) return;
            try {
                Object from;
                Object to;
                Object input;
                synchronized (target.globalLock) {
                    Object service = XposedHelpers.getObjectField(target.display, "mWmService");
                    java.util.Map<?, ?> windows = (java.util.Map<?, ?>)
                            XposedHelpers.getObjectField(service, "mWindowMap");
                    Object host = windows.get(hostToken);
                    if (host == null) return;
                    WindowManager.LayoutParams attrs = (WindowManager.LayoutParams)
                            XposedHelpers.getObjectField(host, "mAttrs");
                    if (!"MiStepHost".contentEquals(attrs.getTitle())
                            || !SYSTEMUI.equals(attrs.packageName)
                            || !Boolean.TRUE.equals(XposedHelpers.callMethod(host, "isVisible"))) return;
                    Class<?> container = XposedHelpers.findClass(
                            "com.android.server.wm.WindowContainer", target.display.getClass().getClassLoader());
                    Object task = XposedHelpers.callStaticMethod(container, "fromBinder", taskToken);
                    if (task == null || XposedHelpers.getIntField(task, "mTaskId") != taskId
                            || !Integer.valueOf(6).equals(XposedHelpers.callMethod(task, "getWindowingMode"))
                            || XposedHelpers.callMethod(task, "getDisplayContent") != target.display) return;
                    Object[] app = {null};
                    Consumer<Object> pick = window -> {
                        if (app[0] != null) return;
                        WindowManager.LayoutParams wa = (WindowManager.LayoutParams)
                                XposedHelpers.getObjectField(window, "mAttrs");
                        if ((wa.type == WindowManager.LayoutParams.TYPE_BASE_APPLICATION
                                || wa.type == WindowManager.LayoutParams.TYPE_APPLICATION)
                                && Boolean.TRUE.equals(XposedHelpers.callMethod(window, "isVisible"))
                                && XposedHelpers.getObjectField(window, "mInputChannelToken") != null) {
                            app[0] = window;
                        }
                    };
                    XposedHelpers.callMethod(task, "forAllWindows", pick, true);
                    if (app[0] == null) return;
                    from = XposedHelpers.getObjectField(host, "mInputChannelToken");
                    to = XposedHelpers.getObjectField(app[0], "mInputChannelToken");
                    input = XposedHelpers.getObjectField(service, "mInputManager");
                }
                if (from == null || to == null) return;
                Object result;
                try {
                    result = XposedHelpers.callMethod(input, "transferTouchGesture", from, to, true);
                } catch (NoSuchMethodError olderApi) {
                    result = XposedHelpers.callMethod(input, "transferTouchGesture", from, to);
                }
                log("side touch transferred task=" + taskId + " result=" + result + " age=" + age);
            } catch (Throwable error) {
                log("side touch transfer failed task=" + taskId + ": " + error);
            }
        });
    }
    private static void readAndDispatchZoom(File file) {
        try {
            long modified = file.lastModified();
            if (modified == 0L) return;
            String command;
            try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
                command = reader.readLine();
            }
            synchronized (sZoomChannels) {
                if (!sZoomChannels.offer(command, modified, zoomClockNow())) return;
                if (!command.equals(sZoomLastSeen)) {
                    sZoomLastSeen = command;
                    log("zoom cmd seen: '" + command + "' modified=" + modified + " source=" + file);
                }
                dispatchCurrentZoom();
            }
        } catch (Throwable error) {
            if (!String.valueOf(error).equals(sZoomReadError)) {
                sZoomReadError = String.valueOf(error);
                log("zoom read error: " + error);
            }
        }
    }

    private static void scheduleZoomExpiryLocked(long now) {
        Handler handler = sZoomBridgeHandler;
        if (handler == null) return;
        handler.removeCallbacks(ZOOM_LEASE_EXPIRY);
        long delay = sZoomChannels.expiryDelayMillis(now);
        if (delay > 0L) handler.postDelayed(ZOOM_LEASE_EXPIRY, delay);
    }

    /** Replay on target creation and restore only when the shared host lease expires. */
    private static void dispatchCurrentZoom() {
        synchronized (sZoomChannels) {
            long now = zoomClockNow();
            ZoomChannelState.Request selected = sZoomChannels.current(now);
            scheduleZoomExpiryLocked(now);
            ZoomTarget target = sZoomTarget;
            if (target == null) {
                if (!selected.command.equals(sZoomLastTargetNull)) {
                    sZoomLastTargetNull = selected.command;
                    log("zoom request retained until display ready: " + selected.command);
                }
                return;
            }
            ZoomAnimCommand.Plan anim = ZoomAnimCommand.parse(selected.command,
                    selected.modified, 0L, now);
            if (anim != null) {
                target.submitAnim(anim, selected.animationKey);
            } else {
                float[] request = ZoomCommand.read(selected.command,
                        selected.modified, 0L, now);
                if (!selected.command.equals(sZoomLastDispatched)) {
                    sZoomLastDispatched = selected.command;
                    log("zoom dispatch " + java.util.Arrays.toString(request)
                            + " from leased request '" + selected.command + "'");
                }
                if (sZoomed && target.display == sDisplayContent
                        && request[0] > 0f && request[0] < 1f) {
                    // 不新加锁：只读一次真实 spec，判断是否已被外部抹空/漂移。
                    boolean nullSpec = true;
                    float actualScale = 1f, actualX = 0f, actualY = 0f;
                    try {
                        Object actual = XposedHelpers.getObjectField(target.display,
                                "mMagnificationSpec");
                        if (actual != null) {
                            nullSpec = false;
                            actualScale = XposedHelpers.getFloatField(actual, "scale");
                            actualX = XposedHelpers.getFloatField(actual, "offsetX");
                            actualY = XposedHelpers.getFloatField(actual, "offsetY");
                        }
                    } catch (Throwable unreadable) {
                        nullSpec = true;
                    }
                    // 注意：request 顺序为 [scale, offsetY, offsetX]，specDrifted 顺序为 (scale, x, y)。
                    if (ExternalMagnificationGuardPolicy.specDrifted(true, request[0], request[2],
                            request[1], nullSpec, actualScale, actualX, actualY)) {
                        target.dispatch.invalidateLastAttempt();
                        log("detected magnification drift; forcing zoom re-apply");
                    }
                }
                target.dispatch.submit(target, request[0], request[1], request[2]);
            }
        }
    }

    /** Preserve active WM magnification after Shell resets its transition targets. */
    private void hookMagnificationReplayAfterTransition(ClassLoader cl) {
        try {
            Class<?> transition = XposedHelpers.findClass(
                    "com.android.server.wm.Transition", cl);
            XposedBridge.hookAllMethods(transition, "calculateTransitionInfo", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    ZoomTarget target = sZoomTarget;
                    if (p.hasThrowable() || !sZoomed || target == null
                            || target.display != sDisplayContent || !Thread.holdsLock(target.globalLock)
                            || !TransitionMagnificationCompat.isStart(p.args)) return;
                    try {
                        if (NativeFreeformReturn.change(p.getResult()) != null) {
                            Object nativeTask = null;
                            for (Object change : (java.util.List<?>) p.args[2]) {
                                Object container = XposedHelpers.getObjectField(change, "mContainer");
                                Object task = XposedHelpers.callMethod(container, "asTask");
                                if (task != null && XposedHelpers.getIntField(change, "mWindowingMode") == 5
                                        && Integer.valueOf(1).equals(XposedHelpers.callMethod(task, "getWindowingMode"))
                                        && XposedHelpers.callMethod(task, "getDisplayContent") == target.display)
                                    nativeTask = task;
                            }
                            Object start = p.args[3];
                            if (nativeTask == null || !sNativeFreeformStart.begin(target.display, start)) return;
                            try {
                                MiStepTransactionCommit.add(start, command -> target.handler.post(command),
                                        () -> finishNativeFreeformStart(target, start));
                                if (!NativeFreeformHandoff.markNativePrepared(nativeTask))
                                    throw new IllegalStateException("native return source identity changed");
                                reapplyFinalMagnification(target.display, start);
                                if (!HomeTransitionMagnification.prepare(p.getResult(), (java.util.List<?>) p.args[2],
                                        target.display, start, sZoomScale, sZoomOffsetX, sZoomOffset))
                                    throw new IllegalStateException("native return Root scene changed");
                                log("native return Root/start magnification transferred atomically");
                            } catch (Throwable error) {
                                sNativeFreeformStart.finish(target.display, start); throw error;
                            }
                            return;
                        }
                        for (Object change : (java.util.List<?>) p.args[2]) {
                            if (XposedHelpers.getIntField(change, "mWindowingMode") != 1
                                    || !Boolean.TRUE.equals(XposedHelpers.getObjectField(change, "mVisible"))) continue;
                            Object container = XposedHelpers.getObjectField(change, "mContainer");
                            Object task = XposedHelpers.callMethod(container, "asTask");
                            if (task == null || XposedHelpers.callMethod(task, "getDisplayContent") != target.display
                                    || ((Number) XposedHelpers.callMethod(task, "getWindowingMode")).intValue() != 5)
                                continue;
                            Object start = p.args[3];
                            if (!sNativeFreeformStart.begin(target.display, start)) return;
                            try {
                                android.view.SurfaceControl.Transaction tx =
                                        (android.view.SurfaceControl.Transaction) start;
                                MiStepTransactionCommit.add(tx, command -> target.handler.post(command),
                                        () -> finishNativeFreeformStart(target, start));
                                if (!NativeFreeformHandoff.markPrepared(task))
                                    throw new IllegalStateException("native fullscreen source identity changed");
                                reapplyFinalMagnification(target.display, start);
                                log("native freeform main transform transferred in start transaction");
                            } catch (Throwable error) {
                                sNativeFreeformStart.finish(target.display, start);
                                throw error;
                            }
                            return;
                        }
                        for (Object change : (java.util.List<?>) p.args[2]) {
                            Object container = XposedHelpers.getObjectField(change, "mContainer");
                            Object task = XposedHelpers.callMethod(container, "asTask");
                            if (task == null) continue;
                            int transitMode = (Integer) XposedHelpers.callMethod(
                                    change, "getTransitMode", container);
                            if (!MainLaunchMagnification.shouldApply(sZoomed, target.display,
                                    XposedHelpers.callMethod(task, "getDisplayContent"),
                                    XposedHelpers.callMethod(task, "getRootTask") == task,
                                    Boolean.TRUE.equals(XposedHelpers.callMethod(
                                            task, "isVisibleRequested")),
                                    (Integer) XposedHelpers.callMethod(task, "getWindowingMode"),
                                    transitMode)) continue;
                            reapplyFinalMagnification(target.display, p.args[3]);
                            if (HomeTransitionMagnification.prepare(p.getResult(),
                                    (java.util.List<?>) p.args[2], target.display, p.args[3],
                                    sZoomScale, sZoomOffsetX, sZoomOffset))
                                log("Home transition root retains workspace transform");
                            log("main launch magnification included in transition start task="
                                    + XposedHelpers.getIntField(task, "mTaskId")
                                    + " transit=" + transitMode);
                            return;
                        }
                    } catch (Throwable error) { log("transition start magnification skipped: " + error); }
                }
            });
            XposedBridge.hookAllMethods(transition, "buildFinishTransaction", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable()) return;
                    ZoomTarget target = sZoomTarget;
                        if (target == null) return;
                    try {
                        Object[] participantDisplays = TransitionMagnificationCompat.finishDisplays(
                                p.thisObject, p.args);
                        if (participantDisplays == null) return;
                        if (HomeTransitionMagnification.hasInfo(p.args[1]))
                            sHomeTransitionInfos.put(p.thisObject, p.args[1]);
                        boolean replayed = TransitionMagnificationReplay.reapplyIfActive(
                                sZoomed, target.display, Thread.holdsLock(target.globalLock),
                                participantDisplays, p.args[0],
                                (display, transaction) -> reapplyFinalMagnification(
                                        display, transaction, p.args[1]));
                        if (replayed) {
                            // A closing native task can stop normal child-layer assignment.
                            // Detach our windows before its leash becomes hidden, and include
                            // the same restoration in the transition's finish transaction.
                            placeHostBelowNativeFreeforms(target.display, p.args[0]);
                            sMagnificationFinishReplays.put(p.thisObject, target.display);
                            log("display magnification reasserted in transition finish");
                        }
                    } catch (Throwable error) {
                        log("transition magnification replay unavailable: " + error);
                    }
                }
            });
            XposedBridge.hookAllMethods(transition, "finishTransition", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    ZoomTarget target = sZoomTarget;
                    if (target == null || !Thread.holdsLock(target.globalLock)) return;
                    HomeTransitionMagnification.finish(sHomeTransitionInfos.remove(p.thisObject));
                    try {
                        Object start = XposedHelpers.getObjectField(p.thisObject, "mStartTransaction");
                        sNativeFreeformStart.finish(target.display, start);
                    } catch (Throwable ignored) { }
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    ZoomTarget target = sZoomTarget;
                    if (target == null || !Thread.holdsLock(target.globalLock)) return;
                    Object display = sMagnificationFinishReplays.remove(p.thisObject);
                    if (p.hasThrowable() || display == null || target == null
                            || display != target.display) return;
                    target.handler.post(() -> {
                        synchronized (target.globalLock) {
                            if (target != sZoomTarget || target.display != sDisplayContent) return;
                            try {
                                if (sZoomed) {
                                    // A new session may have started since this finish was built.
                                    Object transaction = XposedHelpers.callMethod(display,
                                            "getPendingTransaction");
                                    ShellCompat.call(display, "reapplyMagnificationSpec",
                                            transaction);
                                    placeHostBelowNativeFreeforms(display, transaction);
                                    XposedHelpers.callMethod(transaction, "apply");
                                } else {
                                    restoreExitedMagnificationLocked(target);
                                }
                            } catch (Throwable error) {
                                log("transition zoom reconciliation skipped: " + error);
                            }
                        }
                    });
                }
            });
            XC_MethodHook topRotationEnd = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!p.hasThrowable()) onTopRotationTransitionEnd();
                }
            };
            XposedBridge.hookAllMethods(transition, "finishTransition", topRotationEnd);
            XposedBridge.hookAllMethods(transition, "abort", topRotationEnd);
            XposedBridge.hookAllMethods(transition, "getLeashSurface", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args.length != 2 || p.args[0] == null) return;
                    Object page = p.args[0];
                    if (!MiStepRotationAnimation.owns(page) || !sTopRotationBounds.containsKey(page))
                        return;
                    try {
                        if (!ownsTaskRotationTransform(page)
                                || !isUpperLandscapeTask(XposedHelpers.callMethod(page, "getTask"))
                                || !MiStepRotationAnimation.inTransition(page)) return;
                        // Give the native transition the fixed carrier before it builds its reparent.
                        topRotationHandoffs.add(page);
                        MiStepRotationAnimation.cancel(page);
                    } catch (Throwable error) { log("TOP native surface handoff unavailable: " + error); }
                }
            });
            log("Transition#buildFinishTransaction magnification replay hooked");
        } catch (Throwable error) {
            log("transition magnification replay hook unavailable: " + error);
        }
    }

    private static void finishNativeFreeformStart(ZoomTarget target, Object start) {
        synchronized (target.globalLock) {
            if (!sNativeFreeformStart.finish(target.display, start) || target != sZoomTarget) return;
            try {
                if (sZoomed) {
                    Object transaction = XposedHelpers.callMethod(target.display, "getPendingTransaction");
                    ShellCompat.call(target.display, "reapplyMagnificationSpec", transaction);
                    XposedHelpers.callMethod(transaction, "apply");
                } else restoreExitedMagnificationLocked(target);
                log("native freeform start committed; normal magnification writes resumed");
            } catch (Throwable error) { log("native freeform committed handoff skipped: " + error); }
        }
    }

    private static final MiStepSystemUiRotation sMainSystemUiRotation = new MiStepSystemUiRotation();
    private static final MiStepStatusBarClip sMainStatusBarClip = new MiStepStatusBarClip();
    private static final MiStepTopSystemBars sTopSystemBars = new MiStepTopSystemBars();
    private static final MiStepImeProcessConfiguration sMainImeProcessConfiguration =
            new MiStepImeProcessConfiguration();
    private static final MiStepImeViewport sInteractiveImeViewport = new MiStepImeViewport();
    private static Object sPublishedMainUiState;
    private boolean systemUiRotationFailureLogged;
    private final MiStepImeTargetRefresh imeTargetRefresh = new MiStepImeTargetRefresh();

    private void updateMainSystemUiRotation(Object window) {
        if (!sFullscreenRotationActive || !sZoomed) return;
        try {
            Object app = sMiStepFixedRotationApp;
            if (app != null && !sTaskRotations.containsKey(app)) app = null;
            publishMainUiConfiguration(app);
            boolean phone = MiStepTopRotation.phone(sDisplayContent);
            if (phone && MiStepImeViewport.imeWindow(window)) {
                Object imeOwner = sMainSystemUiRotation.updatePhoneIme(window, sDisplayContent,
                        this::ownsTaskRotationTransform, w -> MiStepImePolicy.isFocusedTopWindow(
                                w, sDisplayContent, MiStepDesktopLaunchBridge::ownsTopTask), HostEntry::log);
                sMainImeProcessConfiguration.update(window, sDisplayContent, imeOwner, HostEntry::log);
                return;
            }
            sMainSystemUiRotation.update(window, sDisplayContent, app,
                    phone && android.os.Build.VERSION.SDK_INT <= 34, HostEntry::log);
            Object imeApp = sInteractiveImeViewport.update(window, sDisplayContent,
                    MiStepDesktopLaunchBridge::ownsTopTask, HostEntry::log);
            sMainStatusBarClip.update(window, sDisplayContent, HostEntry::log);
            sMainImeProcessConfiguration.update(window, sDisplayContent,
                    imeApp == null ? app : imeApp, HostEntry::log);
        } catch (Throwable error) {
            if (!systemUiRotationFailureLogged) {
                systemUiRotationFailureLogged = true;
                log("main system UI rotation unavailable: " + error);
            }
        }
    }

    private static void publishMainUiConfiguration(Object app) {
        try {
            Object state = app == null ? null : XposedHelpers.getObjectField(app, "mFixedRotationTransformState");
            if (state == sPublishedMainUiState) return;
            sPublishedMainUiState = state;
            final android.content.res.Configuration config = state == null ? null
                    : new android.content.res.Configuration((android.content.res.Configuration)
                            XposedHelpers.getObjectField(state, "mRotatedOverrideConfiguration"));
            Context context = (Context) (sSystemContext != null ? sSystemContext : sWmsContext);
            Handler bridge = sZoomBridgeHandler;
            if (context == null || bridge == null) return;
            // Never broadcast synchronously while holding WMS's global lock.
            bridge.post(() -> context.sendBroadcast(new Intent(MiStepMainUiConfiguration.ACTION)
                    .setPackage(SYSTEMUI).putExtra("configuration", config),
                    android.Manifest.permission.WRITE_SECURE_SETTINGS));
        } catch (Throwable error) { log("main UI configuration publication unavailable: " + error); }
    }

    private void installMainSystemUiRotation(ClassLoader cl) {
        installTopSystemBarReturn(cl);
        try {
            sMainImeProcessConfiguration.install(cl);
            Class<?> display = XposedHelpers.findClass("com.android.server.wm.DisplayContent", cl);
            XposedHelpers.findAndHookMethod(display, "shouldImeAttachedToApp", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!sZoomed || p.thisObject != sDisplayContent || p.hasThrowable()) return;
                    try {
                        if (MiStepImeViewport.target(p.thisObject,
                                MiStepDesktopLaunchBridge::ownsTopTask) != null
                                && Boolean.TRUE.equals(XposedHelpers.callMethod(
                                        p.thisObject, "isImeControlledByApp"))) p.setResult(Boolean.TRUE);
                    } catch (Throwable error) { log("interactive native IME parent unavailable: " + error); }
                }
            });
            XposedBridge.hookAllMethods(display, "updateImeInputAndControlTarget", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!sZoomed || p.thisObject != sDisplayContent || p.hasThrowable()) return;
                    try {
                        imeTargetRefresh.update(p.thisObject,
                                MiStepDesktopLaunchBridge::ownsTopTask, HostEntry.this::updateMainSystemUiRotation);
                    } catch (Throwable error) { log("interactive IME layering refresh unavailable: " + error); }
                }
            });
            Class<?> organizer = XposedHelpers.findClass("com.android.server.wm.WindowOrganizerController", cl);
            XposedBridge.hookAllMethods(organizer, "applyTaskChanges", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (!sFullscreenRotationActive || p.args.length < 2) return;
                    try { p.setObjectExtra("mistep.sideRole", MiStepSideRoleChange.enter(
                            p.args[0], p.args[1], sDisplayContent)); }
                    catch (Throwable error) { log("side role change observation unavailable: " + error); }
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.args.length > 0) reconcileLegacySideAlwaysOnTop(p.args[0]);
                    MiStepSideRoleChange.exit(p.getObjectExtra("mistep.sideRole"));
                }
            });
            Class<?> policy = XposedHelpers.findClass("com.android.server.wm.DisplayPolicy", cl);
            XposedBridge.hookAllMethods(policy, "layoutWindowLw", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args.length > 0) updateMainSystemUiRotation(p.args[0]);
                }
            });
            Class<?> window = XposedHelpers.findClass("com.android.server.wm.WindowState", cl);
            XposedHelpers.findAndHookMethod(window, "getSurfaceTouchableRegion",
                    android.graphics.Region.class, WindowManager.LayoutParams.class,
                    new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    ZoomTarget target = sZoomTarget;
                    if (p.hasThrowable() || !sZoomed || !sFullscreenRotationActive
                            || target == null || target.display != sDisplayContent
                            || !Thread.holdsLock(target.globalLock)) return;
                    try {
                        MiStepMainPanelTouchRegion.crop(p.thisObject, target.display,
                                (android.graphics.Region) p.args[0],
                                (WindowManager.LayoutParams) p.args[1]);
                    } catch (Throwable error) {
                        log("main panel touch boundary unavailable: " + error);
                    }
                }
            });
            log("main notification shade modal touch limited to its own surface");
            XposedBridge.hookAllMethods(window, "prepareSurfaces", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    updateMainSystemUiRotation(p.thisObject);
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || !sZoomed || sDisplayContent == null) return;
                    try {
                        Object spec = XposedHelpers.getObjectField(sDisplayContent, "mMagnificationSpec");
                        if (spec != null) MiStepSystemUiRotation.magnifyPrivacy(p.thisObject,
                                sDisplayContent, spec,
                                XposedHelpers.callMethod(sDisplayContent, "getPendingTransaction"));
                    } catch (Throwable error) {
                        if (!systemUiRotationFailureLogged) {
                            systemUiRotationFailureLogged = true;
                            log("permission window zoom unavailable: " + error);
                        }
                    }
                }
            });
            log("main system UI native token rotation and late permission-window zoom hooked");
        } catch (Throwable error) { log("main system UI rotation hooks unavailable: " + error); }
    }

    private void installClipboardImeLayerPolicy(ClassLoader cl) {
        if (android.os.Build.VERSION.SDK_INT > 34) return;
        try {
            Class<?> window = XposedHelpers.findClass("com.android.server.wm.WindowState", cl);
            XposedHelpers.findAndHookMethod(window, "needsRelativeLayeringToIme", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    ZoomTarget target = sZoomTarget;
                    if (p.hasThrowable() || !Boolean.TRUE.equals(p.getResult()) || !sZoomed
                            || target == null || target.display != sDisplayContent || sKeyguardZoom.blocked()
                            || !Thread.holdsLock(target.globalLock)) return;
                    try {
                        WindowManager.LayoutParams attrs = (WindowManager.LayoutParams)
                                XposedHelpers.getObjectField(p.thisObject, "mAttrs");
                        // SDK 34 的 IME 相对层会把内容面板放到状态栏和副格宿主下方，保留原生绝对层级。
                        if (attrs.type == MiStepWindowLayers.SYSTEM_UI_DIALOG
                                && MiStepWindowIdentity.ownsOverlay(p.thisObject, target.display, "MiStepClipboard"))
                            p.setResult(false);
                    } catch (Throwable unavailable) { /* Keep the native result if ownership is uncertain. */ }
                }
            });
            log("SDK 34 clipboard dialog preserves native absolute layer");
        } catch (Throwable unavailable) {
            log("clipboard IME layer policy unavailable: " + unavailable);
        }
    }

    private void installMagnificationSurfaceTracking(ClassLoader cl) {
        try {
            Class<?> container = XposedHelpers.findClass("com.android.server.wm.WindowContainer", cl);
            Class<?> transaction = XposedHelpers.findClass("android.view.SurfaceControl$Transaction", cl);
            Class<?> spec = XposedHelpers.findClass("android.view.MagnificationSpec", cl);
            // 无障碍服务绑定/截图会调用单参版本把 Display 0 重置成 1.0/null，必须拦下；独立 try/catch 防影响下方钩子。
            try {
                Class<?> displayContent = XposedHelpers.findClass(
                        "com.android.server.wm.DisplayContent", cl);
                XposedHelpers.findAndHookMethod(displayContent, "applyMagnificationSpec", spec,
                        new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        Object incoming = p.args[0];
                        boolean nullSpec = incoming == null;
                        float scale = 1f;
                        if (!nullSpec) try {
                            scale = XposedHelpers.getFloatField(incoming, "scale");
                        } catch (Throwable unreadable) {
                            scale = 1f;
                        }
                        if (!ExternalMagnificationGuardPolicy.shouldBlockExternalReset(sZoomed,
                                p.thisObject == sDisplayContent,
                                Boolean.TRUE.equals(sApplyingOwnMagnificationSpec.get()), nullSpec, scale))
                            return;
                        p.setResult(null);
                        long now = System.currentTimeMillis();
                        if (now - sExternalResetLogAt >= 5_000L) {
                            sExternalResetLogAt = now;
                            log("blocked external magnification reset while workspace active");
                        }
                    }
                });
                log("external magnification reset guard armed");
            } catch (Throwable unavailable) {
                log("external magnification reset guard unavailable: " + unavailable);
            }
            XposedHelpers.findAndHookMethod(container, "applyMagnificationSpec", transaction,
                    spec, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    ZoomTarget target = sZoomTarget;
                    if (!sZoomed || target == null || target.display != sDisplayContent
                            || !Thread.holdsLock(target.globalLock)) return;
                    try {
                        boolean finalSnapshot = Boolean.TRUE.equals(sFinalMagnificationSnapshot.get());
                        // Even an empty concurrent transition builds a display-wide finish.
                        // Only Home's own delayed finish may restore children below its Root.
                        boolean homeFinish = finalSnapshot && HomeTransitionMagnification.hasInfo(
                                sMagnificationFinishInfo.get());
                        if (!homeFinish && HomeTransitionMagnification.owns(
                                p.thisObject, target.display)) {
                            p.setObjectExtra("mistep.sideMagnification", Boolean.TRUE);
                            p.setResult(null);
                            return;
                        }
                        if (MiStepSideMagnification.ownsGeometry(p.thisObject, target.display)) {
                            p.setObjectExtra("mistep.sideMagnification", Boolean.TRUE);
                            p.setResult(null);
                            return;
                        }
                        p.args[0] = sNativeFreeformStart.route(p.thisObject, target.display,
                                p.args[0], Boolean.TRUE.equals(sFinalMagnificationSnapshot.get()));
                        p.args[0] = sLiveSwapZoomSurfaces.route(p.thisObject, target.display,
                                p.args[0], Boolean.TRUE.equals(sFinalMagnificationSnapshot.get()));
                        java.util.Map<Object, Object> tracked = sMagnifiedSurfaces;
                        if (!homeFinish && HomeTransitionMagnification.activeOn(target.display)) {
                            tracked = new java.util.IdentityHashMap<>(tracked);
                            tracked.entrySet().removeIf(entry ->
                                    HomeTransitionMagnification.owns(entry.getKey(), target.display));
                        }
                        MiStepMagnificationTree.prepare(p.thisObject, target.display,
                                p.args[0], p.args[1], tracked);
                    } catch (Throwable error) {
                        log("magnification replay surface cleanup skipped: " + error);
                    }
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!p.hasThrowable()
                            && !Boolean.TRUE.equals(p.getObjectExtra("mistep.sideMagnification")))
                        rememberMagnifiedSurface(p.thisObject, p.args[1]);
                    if (!p.hasThrowable()) stagePassBlurCoordinates(p.thisObject, p.args[0], p.args[1]);
                }
            });
            XposedHelpers.findAndHookMethod(container, "clearMagnificationSpec", transaction,
                    new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    ZoomTarget target = sZoomTarget;
                    if (!sZoomed || target == null || target.display != sDisplayContent
                            || !Thread.holdsLock(target.globalLock)) return;
                    try {
                        // Native clear recurses before apply. Skipping apply alone lets
                        // an older WM spec reset the TaskView leash to identity first.
                        boolean homeFinish = Boolean.TRUE.equals(sFinalMagnificationSnapshot.get())
                                && HomeTransitionMagnification.hasInfo(sMagnificationFinishInfo.get());
                        if (!homeFinish
                                && HomeTransitionMagnification.owns(p.thisObject, target.display)) {
                            p.setResult(null);
                            return;
                        }
                        if (MiStepSideMagnification.ownsGeometry(p.thisObject, target.display))
                            p.setResult(null);
                    } catch (Throwable error) {
                        log("side magnification clear guard unavailable: " + error);
                    }
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!p.hasThrowable()) stagePassBlurCoordinates(p.thisObject, p.args[0], null);
                }
            });
            log("WM magnification surface identities tracked for exit reconciliation");
        } catch (Throwable error) {
            log("WM magnification surface tracking unavailable: " + error);
        }
    }

    private static final MiStepPassBlurCoordinates sPassBlurCoordinates = new MiStepPassBlurCoordinates();

    private static void stagePassBlurCoordinates(Object display, Object transaction, Object spec) {
        ZoomTarget target = sZoomTarget;
        if (target == null || display != target.display || display != sDisplayContent
                || !Thread.holdsLock(target.globalLock)) return;
        try {
            sPassBlurCoordinates.stage(display, transaction,
                    spec == null ? 1f : XposedHelpers.getFloatField(spec, "scale"),
                    spec == null ? 0f : XposedHelpers.getFloatField(spec, "offsetX"),
                    spec == null ? 0f : XposedHelpers.getFloatField(spec, "offsetY"));
        } catch (Throwable error) {
            log("passblur coordinate publication unavailable: " + error.getClass().getSimpleName());
        }
    }

    private static void rememberMagnifiedSurface(Object container, Object spec) {
        ZoomTarget target = sZoomTarget;
        if (!sZoomed || target == null || spec == null
                || target.display != sDisplayContent || !Thread.holdsLock(target.globalLock)) return;
        try {
            if (XposedHelpers.callMethod(container, "getDisplayContent") != target.display
                    || XposedHelpers.getObjectField(target.display, "mMagnificationSpec") != spec
                    || XposedHelpers.getObjectField(container, "mLastMagnificationSpec") != spec) return;
            Object surface = XposedHelpers.getObjectField(container, "mSurfaceControl");
            if (surface != null && Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid")))
                sMagnifiedSurfaces.put(container, surface);
        } catch (Throwable error) {
            log("magnified surface identity skipped: " + error);
        }
    }

    private static int restoreExitedMagnificationLocked(ZoomTarget target) {
        if (target == null || target != sZoomTarget || target.display != sDisplayContent
                || sZoomed || !Thread.holdsLock(target.globalLock)) return 0;
        int restored = 0;
        try {
            if (XposedHelpers.getObjectField(target.display, "mMagnificationSpec") != null) return 0;
            Object transaction = XposedHelpers.callMethod(target.display, "getPendingTransaction");
            java.util.Iterator<java.util.Map.Entry<Object, Object>> entries =
                    sMagnifiedSurfaces.entrySet().iterator();
            while (entries.hasNext()) {
                java.util.Map.Entry<Object, Object> entry = entries.next();
                Object container = entry.getKey(), surface = entry.getValue();
                try {
                    if (XposedHelpers.callMethod(container, "getDisplayContent") != target.display
                            || XposedHelpers.getObjectField(container, "mSurfaceControl") != surface
                            || !Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"))) {
                        entries.remove();
                        continue;
                    }
                    if (XposedHelpers.getObjectField(container, "mLastMagnificationSpec") != null)
                        continue;
                    if (Integer.valueOf(5).equals(XposedHelpers.callMethod(container,
                                    "getWindowingMode"))
                            && XposedHelpers.callMethod(container, "asTask") != null) {
                        // WM has already released this canonical task leash. An OEM
                        // mini/freeform animation now owns its scale and position;
                        // an old main-region record must not reset it on entry/exit.
                        entries.remove();
                        continue;
                    }
                    Object position = XposedHelpers.getObjectField(container, "mLastSurfacePosition");
                    XposedHelpers.callMethod(transaction, "setMatrix", surface, 1f, 0f, 0f, 1f);
                    XposedHelpers.callMethod(transaction, "setPosition", surface,
                            (float) XposedHelpers.getIntField(position, "x"),
                            (float) XposedHelpers.getIntField(position, "y"));
                    restored++;
                } catch (Throwable error) {
                    entries.remove();
                    log("exit surface restoration skipped: " + error);
                }
            }
            if (restored > 0) {
                XposedHelpers.callMethod(transaction, "apply");
                log("exit magnification surfaces restored=" + restored);
            }
        } catch (Throwable error) {
            log("exit magnification reconciliation unavailable: " + error);
        }
        return restored;
    }

    private static FileObserver watchZoomFile(File dir, Handler handler) {
        try {
            if (!dir.isDirectory()) return null;
            File zoom = new File(dir, ZOOM_FILE);
            // AtomicFile can rename before SystemUI grants the final file read permission.
            FileObserver observer = new FileObserver(dir, FileObserver.CLOSE_WRITE
                    | FileObserver.MOVED_TO | FileObserver.ATTRIB) {
                @Override public void onEvent(int event, String path) {
                    if (ZOOM_FILE.equals(path)) handler.post(() -> readAndDispatchZoom(zoom));
                }
            };
            observer.startWatching();
            log("zoom file observer requested: " + dir);
            return observer;
        } catch (Throwable t) {
            log("zoom file observer unavailable: " + dir + ": " + t);
            return null;
        }
    }

    private static void watchSystemUiZoomParent(Handler handler) {
        if (sSystemUiZoomParentObserver != null) return;
        try {
            File parent = SYSTEM_UI_ZOOM_DIR.getParentFile();
            if (parent == null || !parent.isDirectory()) return;
            FileObserver observer = new FileObserver(parent, FileObserver.CREATE | FileObserver.MOVED_TO
                    | FileObserver.DELETE | FileObserver.MOVED_FROM) {
                @Override public void onEvent(int event, String path) {
                    if (!SYSTEM_UI_ZOOM_DIR.getName().equals(path)) return;
                    handler.post(() -> {
                        if (sSystemUiZoomObserver != null) sSystemUiZoomObserver.stopWatching();
                        sSystemUiZoomObserver = watchZoomFile(SYSTEM_UI_ZOOM_DIR, handler);
                        if (sSystemUiZoomObserver != null) {
                            readAndDispatchZoom(new File(SYSTEM_UI_ZOOM_DIR, ZOOM_FILE));
                        }
                    });
                }
            };
            observer.startWatching();
            sSystemUiZoomParentObserver = observer;
        } catch (Throwable error) {
            log("zoom parent directory observer unavailable: " + error);
        }
    }

    private void installTopSystemBarReturn(ClassLoader cl) {
        try {
            Class<?> controller = XposedHelpers.findClass("com.android.server.wm.MiuiStatusBarController", cl);
            if (!MiStepTopSystemBars.supported(controller)) {
                log("upper native system bar return uses ROM transition lifecycle; no task-owner replay API");
                return;
            }
            Class<?> follow = XposedHelpers.findClass("com.android.server.wm.BarFollowAnimationImpl", cl);
            // ROM 私有方法名存在 oT 拼写漂移（Chaned/Changed），两种拼写都接，避免 R8 或 OTA 改名后失联。
            XC_MethodHook caption = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || p.args.length != 1) return;
                    topSystemBarsChanged(XposedHelpers.getObjectField(p.thisObject, "mStatusBarController"), p.args[0]);
                }
            };
            XposedBridge.hookAllMethods(follow, "onTaskInfoChanedForCaptionBar", caption);
            XposedBridge.hookAllMethods(follow, "onTaskInfoChangedForCaptionBar", caption);
            XposedBridge.hookAllMethods(controller, "resetStatusBarState", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!p.hasThrowable()) topSystemBarsChanged(p.thisObject,
                            XposedHelpers.getObjectField(p.thisObject, "mCurrentTopTask"));
                }
            });
            Class<?> display = XposedHelpers.findClass("com.android.server.wm.DisplayContent", cl);
            XposedBridge.hookAllMethods(display, "updateFocusedWindowLocked", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    ZoomTarget target = sZoomTarget;
                    if (p.hasThrowable() || target == null || p.thisObject != target.display
                            || !sZoomed || !sFullscreenRotationActive) return;
                    synchronized (target.globalLock) {
                        sTopSystemBars.focused(target.display, target.globalLock,
                                () -> sZoomed && sFullscreenRotationActive && sZoomTarget == target,
                                HostEntry::log);
                    }
                }
            });
            log("upper native system bar return follows task/focus/transition lifecycle");
        } catch (Throwable unavailable) { log("upper native system bar return hooks unavailable: " + unavailable); }
    }

    private static void topSystemBarsChanged(Object controller, Object task) {
        ZoomTarget target = sZoomTarget;
        if (target == null || !sZoomed || !sFullscreenRotationActive) return;
        synchronized (target.globalLock) {
            if (sZoomTarget != target) return;
            sTopSystemBars.changed(controller, task, target.display, target.globalLock,
                    () -> sZoomed && sFullscreenRotationActive && sZoomTarget == target,
                    HostEntry::log);
        }
    }

    /** Hold the workspace portrait; app transforms must never announce display rotation. */
    private void installFixedMainRotationHooks(ClassLoader cl) {
        try {
            Class<?> policy = XposedHelpers.findClass("com.android.server.wm.InsetsPolicy", cl);
            XposedBridge.hookAllMethods(policy, "adjustInsetsForWindow", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || p.args.length != 3 || !sZoomed
                            || !sFullscreenRotationActive || sDisplayContent == null) return;
                    try {
                        Object original = p.getResult();
                        Object adjusted = MiStepTopInsets.adjust(p.args[0], sDisplayContent,
                                original, MiStepDesktopLaunchBridge::ownsTopViewport);
                        if (adjusted != original) sTopSystemBars.remember(p.args[0], sDisplayContent);
                        p.setResult(adjusted);
                    }
                    catch (Throwable unavailable) { log("upper insets viewport unavailable: " + unavailable); }
                }
            });
            XposedBridge.hookAllMethods(policy, "getInsetsForWindowMetrics", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if(p.hasThrowable() || p.args.length!=2 || !sZoomed || !sFullscreenRotationActive
                            || sDisplayContent==null || p.args[0]==null)return;
                    try {
                        Object adjusted=MiStepTopInsets.adjustMetrics(p.args[0],sDisplayContent,p.args[1],
                                MiStepDesktopLaunchBridge::ownsTopViewport);
                        if(adjusted!=p.args[1]) {
                            sTopSystemBars.remember(p.args[0],sDisplayContent);
                            XposedHelpers.callMethod(p.args[1],"set",adjusted,true);
                        }
                    } catch(Throwable unavailable) {log("upper metrics insets unavailable: "+unavailable);}
                }
            });
            log("upper leased viewport insets installed; native IME retained");
        } catch (Throwable unavailable) { log("upper viewport insets hook unavailable: " + unavailable); }
        try {
            Class<?> activityRecord = XposedHelpers.findClass(
                    "com.android.server.wm.ActivityRecord", cl);
            XposedBridge.hookAllMethods(activityRecord, "resolveOverrideConfiguration",
                    new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || !sZoomed || !sFullscreenRotationActive
                            || p.args.length != 1
                            || !(p.args[0] instanceof android.content.res.Configuration)) return;
                    try {
                        if (XposedHelpers.getObjectField(p.thisObject, "mDisplayContent")
                                != sDisplayContent) return;
                        Object task = XposedHelpers.callMethod(p.thisObject, "getTask");
                        android.content.res.Configuration local =
                                ownedTopRotationConfigurationLocked(p.thisObject, task);
                        if (MiStepTopConfiguration.applyRotated(p.thisObject, task, local)) return;
                        MiStepTopConfiguration.apply(p.thisObject, task,
                                (android.content.res.Configuration) p.args[0]);
                    } catch (Throwable error) {
                        log("upper Activity configuration unavailable: " + error);
                    }
                }
            });
            log("upper Activity configuration follows full task viewport");
        } catch (Throwable error) {
            log("upper Activity configuration hook unavailable: " + error);
        }
        try {
            Class<?> activityRecord = XposedHelpers.findClass(
                    "com.android.server.wm.ActivityRecord", cl);
            XposedBridge.hookAllMethods(activityRecord, "shouldRelaunchLocked",
                    new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || !Boolean.TRUE.equals(p.getResult())
                            || p.args.length != 2 || !(p.args[0] instanceof Integer)
                            || !(p.args[1] instanceof android.content.res.Configuration)) return;
                    try {
                        TopRelaunchScope scope = sTopRotationRelaunchScopes.get(p.thisObject);
                        if (scope == null || !keepTopActivityForRotationConfig(p.thisObject,
                                (Integer) p.args[0], p.args[1])) return;
                        scope.previous = new android.content.res.Configuration(
                                (android.content.res.Configuration) p.args[1]);
                    } catch (Throwable error) {
                        log("TOP rotation relaunch guard unavailable: " + error);
                    }
                }
            });
            XposedBridge.hookAllMethods(activityRecord, "updateReportedConfigurationAndSend",
                    new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    p.setObjectExtra("mistep.previousRelaunchScope",
                            sTopRotationRelaunchScopes.put(p.thisObject, new TopRelaunchScope()));
                    p.setObjectExtra("mistep.relaunchScope", Boolean.TRUE);
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!Boolean.TRUE.equals(p.getObjectExtra("mistep.relaunchScope"))) return;
                    TopRelaunchScope previous =
                            (TopRelaunchScope) p.getObjectExtra("mistep.previousRelaunchScope");
                    if (previous == null) sTopRotationRelaunchScopes.remove(p.thisObject);
                    else sTopRotationRelaunchScopes.put(p.thisObject, previous);
                }
            });
            XposedBridge.hookAllMethods(activityRecord, "relaunchActivityLocked",
                    new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args.length != 2 || !(p.args[1] instanceof Integer)) return;
                    try {
                        if (preserveTopWindowForRelaunch(p.thisObject, (Integer) p.args[1])) {
                            p.args[0] = true;
                            log("TOP rebuilds Activity layout with its real Window preserved");
                        }
                    } catch (Throwable error) {
                        log("TOP preserved Window relaunch unavailable: " + error);
                    }
                }
            });
            XposedBridge.hookAllMethods(activityRecord, "startFreezingScreenLocked",
                    new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args.length < 1 || !(p.args[0] instanceof Integer)) return;
                    try {
                        if (preserveTopWindowForRelaunch(p.thisObject, (Integer) p.args[0]))
                            p.setResult(null);
                    } catch (Throwable error) {
                        log("TOP local configuration freeze check unavailable: " + error);
                    }
                }
            });
            XposedBridge.hookAllMethods(activityRecord, "prepareSurfaces", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || p.args.length != 0 || !sZoomed || !sFullscreenRotationActive
                            || sUpdatingTaskRotation || !sTopRotationBounds.containsKey(p.thisObject)) return;
                    try {
                        restoreTopRotationVisibilityLocked(p.thisObject);
                    } catch (Throwable error) {
                        log("TOP rotation visibility unavailable: " + error);
                    }
                }
            });
            log("TOP owned rotation rebuilds layouts while preserving the real Window");
        } catch (Throwable error) {
            log("TOP rotation relaunch hook unavailable: " + error);
        }
        try {
            Class<?> displayContent = XposedHelpers.findClass(
                    "com.android.server.wm.DisplayContent", cl);
            XposedBridge.hookAllMethods(displayContent,
                    "handleTopActivityLaunchingInDifferentOrientation", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args.length < 1 || p.args[0] == null) return;
                    Boolean decision = applyMiStepFixedRotationLocked(
                            p.thisObject, p.args[0], "activity-orientation");
                    if (decision != null) p.setResult(decision);
                }
            });
            log("task rotation: activity path intercepted before display launch");
        } catch (Throwable error) {
            log("fixed rotation top-activity hook unavailable: " + error);
        }
        try {
            Class<?> activityRecord = XposedHelpers.findClass(
                    "com.android.server.wm.ActivityRecord", cl);
            XposedBridge.hookAllMethods(activityRecord, "setRequestedOrientation",
                    new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args.length > 0 && p.args[0] instanceof Integer) {
                        beforeApplicationOrientationRequest(p.thisObject, (Integer) p.args[0]);
                    }
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!sFullscreenRotationActive || p.thisObject == null) return;
                    try {
                        Object display = XposedHelpers.getObjectField(
                                p.thisObject, "mDisplayContent");
                        // This path also covers non-top Mi Step side tasks. The stock
                        // DisplayContent hook only sees the current top activity.
                        applyMiStepFixedRotationLocked(display, p.thisObject,
                                "activity-requested-orientation");
                    } catch (Throwable error) {
                        log("task rotation requested-orientation refresh failed: " + error);
                    }
                }
            });
            log("task rotation: ActivityRecord requests hooked for side tasks");
        } catch (Throwable error) {
            log("fixed rotation ActivityRecord hook unavailable: " + error);
        }
        try {
            Class<?> activityRecord = XposedHelpers.findClass(
                    "com.android.server.wm.ActivityRecord", cl);
            XposedBridge.hookAllMethods(activityRecord, "onConfigurationChanged",
                    new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!sFullscreenRotationActive || p.thisObject == null
                            || sUpdatingTaskRotation) return;
                    try {
                        Object display = XposedHelpers.getObjectField(
                                p.thisObject, "mDisplayContent");
                        applyMiStepFixedRotationLocked(display, p.thisObject,
                                "activity-configuration-changed");
                    } catch (Throwable error) {
                        log("task rotation configuration refresh failed: " + error);
                    }
                }
            });
            log("task rotation: configuration changes re-evaluate token orientation");
        } catch (Throwable error) {
            log("fixed rotation configuration hook unavailable: " + error);
        }
        try {
            Class<?> displayContent = XposedHelpers.findClass(
                    "com.android.server.wm.DisplayContent", cl);
            for (String name : new String[]{"setFixedRotationLaunchingApp",
                    "setFixedRotationLaunchingAppUnchecked"}) {
                XposedBridge.hookAllMethods(displayContent, name, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        if (sFullscreenRotationActive && p.thisObject == sDisplayContent
                                && p.args.length > 0 && p.args[0] != null
                                && sTaskRotations.containsKey(p.args[0])) {
                            // OEM promotion paths also try to register an already transformed
                            // token as a display launch. Keep our transform local to that token.
                            p.setResult(null);
                        }
                    }
                });
            }
            log("task rotation: owned tokens excluded from display launch notifications");
        } catch (Throwable error) {
            log("task rotation display-launch exclusion unavailable: " + error);
        }
        try {
            Class<?> windowToken = XposedHelpers.findClass(
                    "com.android.server.wm.WindowToken", cl);
            XposedBridge.hookAllMethods(windowToken, "finishFixedRotationTransform",
                    new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    // A non-null action is a real display rotation, not cancellation.
                    if (p.args.length > 1 || p.args.length == 1 && p.args[0] != null) return;
                    if (retainTaskRotationOnNativeFinishLocked(p.thisObject)) p.setResult(null);
                }
            });
            log("task rotation: owned token transform retained across native transition finish");
        } catch (Throwable error) {
            log("task rotation lifetime hook unavailable: " + error);
        }
        try {
            Class<?> displayRotation = XposedHelpers.findClass(
                    "com.android.server.wm.DisplayRotation", cl);
            sTaskRotationResolver = XposedHelpers.findMethodExact(displayRotation,
                    "rotationForOrientation", int.class, int.class);
            XposedBridge.hookMethod(sTaskRotationResolver, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        Object display = XposedHelpers.getObjectField(p.thisObject,
                                "mDisplayContent");
                        int displayId = (Integer) XposedHelpers.callMethod(display, "getDisplayId");
                        if (FullscreenRotationPolicy.shouldHoldDisplay(
                                sFullscreenRotationActive, displayId)
                                && display == sDisplayContent) {
                            p.setResult(sHeldDisplayRotation);
                        }
                    } catch (Throwable error) {
                        log("fixed rotation display hold skipped: " + error);
                    }
                }
            });
            log("fixed rotation: display 0 hold hooked");
            try {
                XposedHelpers.findAndHookMethod(displayRotation, "dispatchProposedRotation", int.class,
                    new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    queueWorkspaceRotationRefresh(p.thisObject);
                }
                });
            } catch (Throwable unavailable) {
                log("workspace direction proposal unavailable: " + unavailable);
            }
            XposedBridge.hookAllMethods(displayRotation, "updateRotationUnchecked",
                    new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (sUpdatingTaskRotation) return;
                    try {
                        Object display = XposedHelpers.getObjectField(p.thisObject,
                                "mDisplayContent");
                        if (display != sDisplayContent) return;
                        evaluateNativeLandscapeLocked(display,
                                "display rotation updated");
                        if (!sFullscreenRotationActive) return;
                        refreshMiStepTaskRotationLocked(display);
                    } catch (Throwable error) {
                        log("task rotation policy refresh failed: " + error);
                    }
                }
            });
        } catch (Throwable error) {
            log("fixed rotation display hold unavailable: " + error);
        }
    }

    /** Root-task bounds remain in display orientation while our main token is rotated. */
    private void installMainStatusBarSwipe(ClassLoader cl) {
        try {
            Class<?> gestures = XposedHelpers.findClass(
                    "com.android.server.wm.SystemGesturesPointerEventListener", cl);
            int none = XposedHelpers.getStaticIntField(gestures, "SWIPE_NONE");
            int top = XposedHelpers.getStaticIntField(gestures, "SWIPE_FROM_TOP");
            long timeout = XposedHelpers.getStaticLongField(gestures, "SWIPE_TIMEOUT_MS");
            // HyperOS 4 dispatches its real transient-bar callback with the hit coordinates.
            Method detector = XposedHelpers.findMethodExactIfExists(gestures, "detectSwipe",
                    android.view.MotionEvent.class, float[].class);
            final boolean reportsHit = detector != null;
            if (!reportsHit) detector = XposedHelpers.findMethodExact(gestures, "detectSwipe",
                    android.view.MotionEvent.class);
            java.util.concurrent.atomic.AtomicBoolean warned = new java.util.concurrent.atomic.AtomicBoolean();
            XposedBridge.hookMethod(detector, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    ZoomTarget target = sZoomTarget;
                    if (!sZoomed || target == null || sKeyguardZoom.blocked()
                            || p.hasThrowable() || !(p.getResult() instanceof Integer result)
                            || (result != none && result != top)) return;
                    android.view.MotionEvent move = (android.view.MotionEvent) p.args[0];
                    if (!move.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN)
                            || move.getPointerCount() != 1) return;
                    try {
                        Object listener = p.thisObject;
                        if (XposedHelpers.getIntField(listener, "mDownPointers") != 1
                                || ((int[]) XposedHelpers.getObjectField(listener, "mDownPointerId"))[0]
                                        != move.getPointerId(0)) return;
                        float downY = ((float[]) XposedHelpers.getObjectField(listener, "mDownY"))[0];
                        Rect start = (Rect) XposedHelpers.getObjectField(listener, "mSwipeStartThreshold");
                        synchronized (target.globalLock) {
                            if (!sZoomed || target != sZoomTarget || target.display != sDisplayContent
                                    || sKeyguardZoom.blocked()) return;
                            // Only override the native top result that would reveal the projected bars.
                            if (result == top) {
                                if (MainStatusBarSwipe.startsAboveMain(sZoomOffset, start.top, downY)
                                        && immersiveMainOwnsStatusBar(target.display, listener))
                                    p.setResult(none);
                                return;
                            }
                            // These offsets are published under this lock after WMS applies the spec.
                            if (downY < sZoomOffset || downY > sZoomOffset + start.top * sZoomScale) return;
                            float downX = ((float[]) XposedHelpers.getObjectField(listener, "mDownX"))[0];
                            long downTime = ((long[]) XposedHelpers.getObjectField(listener, "mDownTime"))[0];
                            int distance = XposedHelpers.getIntField(listener, "mSwipeDistanceThreshold");
                            Rect bounds = (Rect) XposedHelpers.callMethod(target.display, "getBounds");
                            int history = move.getHistorySize();
                            for (int i = 0; i <= history; i++) {
                                float x = i == history ? move.getX() : move.getHistoricalX(i);
                                float y = i == history ? move.getY() : move.getHistoricalY(i);
                                long time = i == history ? move.getEventTime() : move.getHistoricalEventTime(i);
                                if (!MainStatusBarSwipe.matches(sZoomOffsetX, sZoomOffset, sZoomScale,
                                        bounds.width(), start.top, distance, downX, downY, x, y,
                                        time - downTime, timeout)) continue;
                                if (immersiveMainOwnsStatusBar(target.display, listener)) {
                                    if (reportsHit) {
                                        float[] out = (float[]) p.args[1];
                                        if (out == null || out.length < 2) return;
                                        out[0] = x;
                                        out[1] = y;
                                    }
                                    // Continue through the ROM's own onSwipeFromTop / transient insets.
                                    p.setResult(top);
                                    log("main edge swipe routed to native transient bars");
                                }
                                return;
                            }
                        }
                    } catch (Throwable failure) {
                        if (warned.compareAndSet(false, true))
                            log("main status bar swipe unavailable: " + failure);
                    }
                }
            });
            log("main status bar swipe hook installed hitCoordinates=" + reportsHit);
        } catch (Throwable unavailable) { log("main status bar swipe hook unavailable: " + unavailable); }
    }

    private static boolean immersiveMainOwnsStatusBar(Object display, Object listener) {
        Object policy = XposedHelpers.callMethod(display, "getDisplayPolicy");
        if (listener != XposedHelpers.getObjectField(policy, "mSystemGestures")) return false;
        Object focus = XposedHelpers.getObjectField(display, "mCurrentFocus");
        if (focus == null) return false;
        Object task = XposedHelpers.callMethod(focus, "getTask");
        if (task == null || !Integer.valueOf(1).equals(
                XposedHelpers.callMethod(task, "getWindowingMode"))) return false;
        int statusType = android.view.WindowInsets.Type.statusBars();
        if (((Integer) XposedHelpers.callMethod(focus, "getRequestedVisibleTypes") & statusType) != 0)
            return false;
        Object host = XposedHelpers.getObjectField(policy, "mTopGestureHost");
        if (host == null) return false;
        Object provider = XposedHelpers.callMethod(host, "getControllableInsetProvider");
        if (provider == null) return false;
        Object source = XposedHelpers.callMethod(provider, "getSource");
        return Integer.valueOf(statusType).equals(XposedHelpers.callMethod(source, "getType"))
                && Boolean.FALSE.equals(XposedHelpers.callMethod(source, "isVisible"));
    }

    private void installFixedMainTouchableCropHook(ClassLoader cl) {
        try {
            Class<?> window = XposedHelpers.findClass("com.android.server.wm.WindowState", cl);
            XposedHelpers.findAndHookMethod(window, "cropRegionToRootTaskBoundsIfNeeded",
                    android.graphics.Region.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args.length == 1 && p.args[0] instanceof android.graphics.Region
                            && cropFixedMainTouchableRegion(p.thisObject,
                                    (android.graphics.Region) p.args[0])) p.setResult(null);
                }
            });
            log("owned fixed main: root touch crop uses rotated display coordinates");
        } catch (Throwable error) {
            log("fixed main touch crop hook unavailable: " + error);
        }
    }

    private static boolean cropFixedMainTouchableRegion(Object window,
            android.graphics.Region region) {
        ZoomTarget target = sZoomTarget;
        if (!sZoomed || !sFullscreenRotationActive || window == null || region == null
                || target == null || target.display != sDisplayContent
                || !Thread.holdsLock(target.globalLock)) return false;
        try {
            if (XposedHelpers.callMethod(window, "getDisplayContent") != sDisplayContent)
                return false;
            Object activity = XposedHelpers.getObjectField(window, "mActivityRecord");
            if (activity == null || activity != sMiStepFixedRotationApp) return false;
            Integer rotation = sTaskRotations.get(activity);
            if (rotation == null || ((rotation - sHeldDisplayRotation) & 1) != 1) return false;
            Object task = XposedHelpers.callMethod(window, "getTask");
            if (task == null || !Integer.valueOf(1).equals(
                    XposedHelpers.callMethod(task, "getWindowingMode"))) return false;
            Object root = XposedHelpers.callMethod(task, "getRootTask");
            if (root == null || !Integer.valueOf(1).equals(
                    XposedHelpers.callMethod(root, "getWindowingMode"))) return false;
            Rect displayBounds = (Rect) XposedHelpers.callMethod(sDisplayContent, "getBounds");
            Rect rootBounds = (Rect) XposedHelpers.callMethod(root, "getBounds");
            Rect rotatedBounds = (Rect) XposedHelpers.callMethod(activity,
                    "getFixedRotationTransformDisplayBounds");
            if (displayBounds == null || !displayBounds.equals(rootBounds)
                    || rotatedBounds == null || rotatedBounds.isEmpty()
                    || rotatedBounds.width() != displayBounds.height()
                    || rotatedBounds.height() != displayBounds.width()) return false;
            // Keep letterbox exclusions and nonrectangular regions. Only change the
            // coordinate system of this full-display root intersection.
            region.op(rotatedBounds, android.graphics.Region.Op.INTERSECT);
            return true;
        } catch (Throwable error) {
            log("fixed main touch crop skipped: " + error);
            return false;
        }
    }

    private void beforeApplicationOrientationRequest(Object activity, int request) {
        if (!sFullscreenRotationActive || sUpdatingTaskRotation || activity == null
                || FullscreenRotationPolicy.requestsLandscape(request) || request == 14) return;
        try {
            if (XposedHelpers.getObjectField(activity, "mDisplayContent") != sDisplayContent) return;
            Object task = XposedHelpers.callMethod(activity, "getTask");
            if (task == null || Integer.valueOf(5).equals(
                    XposedHelpers.callMethod(task, "getWindowingMode"))) return;
            if (XposedHelpers.callMethod(task, "topRunningActivity") != activity) return;
            TaskWindowState state = sTaskWindowStates.get(task);
            if (state != null) state.forgetRememberedRotation();
        } catch (Throwable error) {
            log("application orientation history reset unavailable: " + error);
        }
    }

    private Boolean applyMiStepFixedRotationLocked(Object display, Object activity, String source) {
        if (!sFullscreenRotationActive || display == null || display != sDisplayContent
                || activity == null) return null;
        if (sUpdatingTaskRotation) return Boolean.FALSE;
        sUpdatingTaskRotation = true;
        try {
            boolean home = Boolean.TRUE.equals(XposedHelpers.callMethod(
                    activity, "isActivityTypeHome"));
            boolean multiWindow = Boolean.TRUE.equals(XposedHelpers.callMethod(
                    activity, "inMultiWindowMode"));
            boolean sideTask = isSideFixedTask(activity);
            Object task = XposedHelpers.callMethod(activity, "getTask");
            int windowingMode = task == null ? 1
                    : (Integer) XposedHelpers.callMethod(task, "getWindowingMode");
            if (isUpperLandscapeTask(task)) {
                if (XposedHelpers.callMethod(task,"topRunningActivity")==activity) {
                    RotationResolution upper=resolveTaskRotationLocked(display,activity,task,windowingMode,source);
                    recordTaskWindowState(activity,upper.overrideOrientation,upper.resolvedRotation,
                            upper.taskRotation,6,source+" upper-landscape");
                }
                if (retainSharedTopRotationLocked(activity)) return Boolean.FALSE;
                if (retainClosingTopRotationLocked(activity, task)) return Boolean.FALSE;
                if (isLiveTopPageLocked(activity, task))
                    return applyTopRotationLocked(display, activity, task, source);
                releaseTaskRotationLocked(activity,"upper task uses native landscape bounds");
                return Boolean.FALSE;
            }
            if (windowingMode == FullscreenRotationPolicy.WINDOWING_MODE_FREEFORM) {
                // HyperOS owns native freeform configuration, surfaces and rotation.
                // Never turn its orientation callback into our fullscreen/TaskView path.
                captureTaskWindowState(display, activity, source + " native-freeform");
                releaseTaskRotationLocked(activity, "returned to native freeform owner");
                return null;
            }
            if (sTopRotationBounds.containsKey(activity)
                    && !releaseTaskRotationLocked(activity, "TOP returned to main/ordinary side role"))
                return Boolean.FALSE;
            // Role changes reconfigure the whole back stack. Only its running top
            // activity can define this task's direction or replace the main owner.
            // A portrait page underneath a landscape video must not cancel that
            // video's token transform while mode1/mode6 is being exchanged.
            if (task != null && XposedHelpers.callMethod(task, "topRunningActivity") != activity) {
                return Boolean.FALSE;
            }
            if (home || (multiWindow && !sideTask)) {
                // A promoted token keeps its local transform in the side slot. Do not
                // let WM promote that transform to mFixedRotationLaunchingApp.
                Object previous = sMiStepFixedRotationApp;
                if (previous != null) {
                    if (!isSideFixedTask(previous)) {
                        releaseTaskRotationLocked(previous,
                                home ? "main activity left for home" : "main activity left fullscreen");
                    }
                    if (sMiStepFixedRotationApp == previous) sMiStepFixedRotationApp = null;
                }
                return Boolean.FALSE;
            }
            if (NativeLandscapePolicy.suppressesLocalRotation(
                    sNativeLandscapeState, sideTask, home)) {
                // The workspace is temporarily suspended while the native display owns
                // the full landscape app. Side tasks were returned to system ownership.
                return Boolean.FALSE;
            }
            Object previous = sMiStepFixedRotationApp;
            if (!sideTask && previous != null && previous != activity) {
                if (!isSideFixedTask(previous)) {
                    if (!releaseTaskRotationLocked(previous, "main activity changed"))
                        return Boolean.FALSE;
                }
                sMiStepFixedRotationApp = null;
            }
            RotationResolution resolution = resolveTaskRotationLocked(
                    display, activity, task, windowingMode, source);
            int overrideOrientation = resolution.overrideOrientation;
            int resolvedRotation = resolution.resolvedRotation;
            int rotation = resolution.taskRotation;
            if (resolution.lands() && (sHeldDisplayRotation & 1) == 0
                    && NativeLandscapePolicy.shouldUseNativeFullscreen(
                    sZoomed, sideTask, home)) {
                recordTaskWindowState(activity, overrideOrientation, resolvedRotation,
                        rotation, 1, source + " native-fullscreen");
                requestNativeLandscapeLocked(activity, source);
                return Boolean.FALSE;
            }
            recordTaskWindowState(activity, overrideOrientation, resolvedRotation,
                    rotation, sideTask ? 6 : 1, source);
            if (rotation == sHeldDisplayRotation) {
                Integer oldRotation = sTaskRotations.get(activity);
                boolean owned = ownsTaskRotationTransform(activity);
                boolean released = releaseTaskRotationLocked(activity, source + " -> portrait/locked");
                if (released && owned && oldRotation != null)
                    animateTaskRotationLocked(activity, oldRotation, rotation);
                return Boolean.FALSE;
            }
            boolean transformed = Boolean.TRUE.equals(XposedHelpers.callMethod(
                    activity, "hasFixedRotationTransform"));
            Integer existingRotation = sTaskRotations.get(activity);
            java.lang.ref.WeakReference<Object> lease = sTaskRotationTransforms.get(activity);
            if (transformed && existingRotation != null && lease != null
                    && lease.get() != XposedHelpers.getObjectField(
                    activity, "mFixedRotationTransformState")) {
                releaseTaskRotationLocked(activity, "native transform owner changed");
                return Boolean.FALSE;
            }
            if (transformed && existingRotation == null) {
                // Leave a native, in-flight rotation under its original owner's lifecycle.
                return Boolean.FALSE;
            }
            if (!transformed || existingRotation == null || existingRotation != rotation) {
                if (sTaskRotations.containsKey(activity)
                        && !releaseTaskRotationLocked(activity, "task direction changed"))
                    return Boolean.FALSE;
                if (!sideTask) sMiStepFixedRotationApp = activity;
                sTaskRotations.put(activity, rotation);
                try {
                    XposedHelpers.callMethod(display, "startFixedRotationTransform",
                            activity, rotation);
                    Object installed = XposedHelpers.getObjectField(
                            activity, "mFixedRotationTransformState");
                    if (installed == null) throw new IllegalStateException("native transform not installed");
                    sTaskRotationTransforms.put(activity, new java.lang.ref.WeakReference<>(installed));
                    animateTaskRotationLocked(activity,
                            existingRotation == null ? sHeldDisplayRotation : existingRotation, rotation);
                } catch (Throwable error) {
                    releaseTaskRotationLocked(activity, "failed transform cleanup");
                    throw error;
                }
                log("task rotation: task=" + XposedHelpers.callMethod(activity, "getRootTaskId")
                        + " request=" + overrideOrientation + " resolved=" + resolvedRotation
                        + " rotationLocked=" + resolution.rotationLocked
                        + " held=" + sHeldDisplayRotation
                        + " existing=" + existingRotation + " taskRotation=" + rotation
                        + " localToken=true source=" + source);
            } else {
                if (!sideTask) sMiStepFixedRotationApp = activity;
            }
            return Boolean.TRUE;
        } catch (Throwable error) {
            log("fixed rotation apply failed source=" + source + ": " + error);
            XposedBridge.log(error);
            return Boolean.FALSE;
        } finally {
            sUpdatingTaskRotation = false;
        }
    }

    private static final class RotationResolution {
        final int overrideOrientation, resolvedRotation, taskRotation;
        final boolean rotationLocked;

        RotationResolution(int overrideOrientation, int resolvedRotation, int taskRotation,
                boolean rotationLocked) {
            this.overrideOrientation = overrideOrientation;
            this.resolvedRotation = resolvedRotation;
            this.taskRotation = taskRotation;
            this.rotationLocked = rotationLocked;
        }

        boolean lands() {
            return taskRotation == 1 || taskRotation == 3;
        }
    }

    private RotationResolution resolveTaskRotationLocked(Object display, Object activity,
            Object task, int windowingMode, String source) throws Throwable {
        int overrideOrientation = activityOrientationRequest(activity);
        TaskWindowState state = sTaskWindowStates.get(task);
        if (state == null) {
            captureTaskWindowState(display, activity, source + " initial");
            state = sTaskWindowStates.get(task);
        }
        int rememberedRotation = state == null ? TaskWindowState.UNKNOWN_ROTATION
                : state.preferredRememberedRotation();
        boolean rotationLocked = isSystemRotationLocked(display);
        int lastRotation = sTaskRotations.containsKey(activity)
                ? sTaskRotations.get(activity)
                : rememberedRotation >= 0 ? rememberedRotation : sHeldDisplayRotation;
        int resolvedRotation = sHeldDisplayRotation;
        if (!rotationLocked
                || !FullscreenRotationPolicy.usesSensorOrUserRotation(overrideOrientation)
                || FullscreenRotationPolicy.requestsLandscape(overrideOrientation)) {
            Object displayRotation = XposedHelpers.getObjectField(display, "mDisplayRotation");
            // Invoke WM's original resolver, bypassing only our display-hold hook.
            // This retains OEM policy, current-user settings and sensor filtering.
            resolvedRotation = (Integer) XposedBridge.invokeOriginalMethod(
                    sTaskRotationResolver, displayRotation,
                    new Object[]{overrideOrientation, lastRotation});
        }
        int rotation = FullscreenRotationPolicy.taskRotation(
                overrideOrientation, resolvedRotation, rotationLocked,
                windowingMode, rememberedRotation, sHeldDisplayRotation);
        return new RotationResolution(
                overrideOrientation, resolvedRotation, rotation, rotationLocked);
    }

    private void requestNativeLandscapeLocked(Object activity, String source) {
        int next = NativeLandscapePolicy.onLandscapeRequested(sNativeLandscapeState);
        if (next == sNativeLandscapeState) return;
        sNativeLandscapeState = next;
        sendNativeLandscapeMode(true);
        log("native landscape requested: task="
                + XposedHelpers.callMethod(activity, "getRootTaskId") + " source=" + source);
    }

    private void evaluateNativeLandscapeLocked(Object display, String source) {
        if (sNativeLandscapeState != NativeLandscapePolicy.FULLSCREEN
                || display == null || display != sDisplayContent) return;
        try {
            Object top = XposedHelpers.callMethod(display, "topRunningActivity");
            if (top == null) return;
            boolean home = Boolean.TRUE.equals(XposedHelpers.callMethod(
                    top, "isActivityTypeHome"));
            Object displayRotation = XposedHelpers.getObjectField(display, "mDisplayRotation");
            int rotation = (Integer) XposedHelpers.callMethod(displayRotation, "getRotation");
            boolean landscape = rotation == 1 || rotation == 3;
            if (!NativeLandscapePolicy.needsResume(
                    sNativeLandscapeState, landscape, home)) return;
            sNativeLandscapeState = NativeLandscapePolicy.onResumeRequested(
                    sNativeLandscapeState);
            sendNativeLandscapeMode(false);
            log("restore workspace after native landscape: rotation=" + rotation
                    + " home=" + home + " source=" + source);
        } catch (Throwable error) {
            log("native landscape restore check failed: " + error);
        }
    }

    private void sendNativeLandscapeMode(boolean fullscreen) {
        try {
            Object rawContext = sSystemContext != null ? sSystemContext : sWmsContext;
            Context context = (Context) rawContext;
            if (context == null) throw new IllegalStateException("system context unavailable");
            final Intent intent = new Intent(MiStepHost.LANDSCAPE_MODE_ACTION)
                    .setPackage(SYSTEMUI).putExtra("fullscreen", fullscreen);
            final Handler bridge = sZoomBridgeHandler;
            final Runnable send = () -> {
                try {
                    context.sendBroadcast(intent,
                            android.Manifest.permission.WRITE_SECURE_SETTINGS);
                } catch (Throwable error) {
                    log("native landscape bridge send failed: " + error);
                }
            };
            // requestNativeLandscapeLocked runs under WindowManagerGlobalLock.
            // A synchronous broadcast can invert with ActivityManagerService and
            // deadlock system_server, so hand it to the existing private bridge thread.
            if (bridge != null) bridge.post(send);
            else new Thread(send, "mistep-landscape-bridge").start();
        } catch (Throwable error) {
            sNativeLandscapeState = NativeLandscapePolicy.INACTIVE;
            log("native landscape bridge failed: " + error);
        }
    }

    private boolean retainTaskRotationOnNativeFinishLocked(Object activity) {
        if (!sFullscreenRotationActive || sUpdatingTaskRotation || activity == null) return false;
        // This hook belongs to WindowToken, including IME/Toast tokens with no task.
        // WindowContainer returns null; only ActivityRecord returns itself.
        if (XposedHelpers.callMethod(activity, "asActivityRecord") == null) return false;
        // Native linkFixedRotationTransform shares one state with the previous page.
        // Even a finishing old page must not reset the current page's entire association.
        if (retainSharedTopRotationLocked(activity)) return true;
        if (!sTaskRotations.containsKey(activity)) return false;
        try {
            java.lang.ref.WeakReference<Object> lease = sTaskRotationTransforms.get(activity);
            Object state = XposedHelpers.getObjectField(activity, "mFixedRotationTransformState");
            if (lease == null || state == null || lease.get() != state
                    || XposedHelpers.getObjectField(activity, "mDisplayContent") != sDisplayContent
                    || Boolean.TRUE.equals(XposedHelpers.getObjectField(activity, "mRemovingFromDisplay"))
                    || XposedHelpers.callMethod(activity, "getParent") == null) return false;
            Object task = XposedHelpers.callMethod(activity, "getTask");
            if (Boolean.TRUE.equals(XposedHelpers.getObjectField(activity, "finishing")))
                return retainClosingTopRotationLocked(activity, task);
            if (isLiveTopPageLocked(activity, task))
                return Integer.valueOf(resolveTopRotationLocked(sDisplayContent,
                        XposedHelpers.callMethod(task, "topRunningActivity")))
                        .equals(sTaskRotations.get(activity));
            if (task == null || XposedHelpers.callMethod(task, "topRunningActivity") != activity
                    || Boolean.TRUE.equals(XposedHelpers.callMethod(activity, "isActivityTypeHome")))
                return false;
            if (isUpperLandscapeTask(task))
                return sZoomed && MiStepTopRotation.phone(sDisplayContent)
                        && Integer.valueOf(resolveTopRotationLocked(sDisplayContent, activity))
                                .equals(sTaskRotations.get(activity));
            int mode = (Integer) XposedHelpers.callMethod(task, "getWindowingMode");
            boolean side = isSideFixedTask(activity);
            if ((mode != 1 && !side) || NativeLandscapePolicy.suppressesLocalRotation(
                    sNativeLandscapeState, side, false)) return false;
            if (!side && (activity != sMiStepFixedRotationApp || !sZoomed
                    || XposedHelpers.callMethod(sDisplayContent, "topRunningActivity") != activity
                    && !MiStepDesktopLaunchBridge.rotationMain(sDisplayContent, activity)))
                return false;
            RotationResolution desired = resolveTaskRotationLocked(
                    sDisplayContent, activity, task, mode, "native-transform-finish");
            return desired.taskRotation != sHeldDisplayRotation
                    && Integer.valueOf(desired.taskRotation).equals(sTaskRotations.get(activity));
        } catch (Throwable error) {
            log("task rotation lifetime check unavailable: " + error);
            return false;
        }
    }

    private final java.util.Set<Object> closingTopRotations =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private final java.util.Set<Object> topRotationHandoffs =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    private boolean retainClosingTopRotationLocked(Object activity, Object task) {
        if (!sZoomed || !sFullscreenRotationActive || !sTopRotationBounds.containsKey(activity)
                || !isUpperLandscapeTask(task) || !MiStepTopRotation.phone(sDisplayContent)
                || !ownsTaskRotationTransform(activity)
                || XposedHelpers.getObjectField(activity, "mDisplayContent") != sDisplayContent
                || !Boolean.TRUE.equals(XposedHelpers.getObjectField(activity, "finishing"))
                || Boolean.TRUE.equals(XposedHelpers.getObjectField(activity, "mRemovingFromDisplay"))
                || XposedHelpers.callMethod(activity, "getParent") == null
                || !Boolean.TRUE.equals(XposedHelpers.callMethod(activity, "inTransition"))) return false;
        Object surface = XposedHelpers.callMethod(activity, "getSurfaceControl");
        if (surface == null || !Boolean.TRUE.equals(
                XposedHelpers.callMethod(surface, "isValid"))) return false;
        closingTopRotations.add(activity);
        return true;
    }

    private void reconcileTopRotationTransitionsLocked(Object display) {
        if (display != sDisplayContent) return;
        if (!sFullscreenRotationActive) {
            releaseAllTaskRotationsLocked("transition completed after workspace exit");
            return;
        }
        for (Object page : new java.util.ArrayList<>(closingTopRotations)) {
            Object task = XposedHelpers.callMethod(page, "getTask");
            if (retainClosingTopRotationLocked(page, task)) continue;
            if (XposedHelpers.callMethod(page, "getParent") == null
                    || Boolean.TRUE.equals(XposedHelpers.getObjectField(page, "finishing"))) {
                if (retainSharedTopRotationLocked(page)) continue;
                if (sTaskRotations.containsKey(page)
                        && !releaseTaskRotationLocked(page, "TOP page transition ended")) continue;
            }
            closingTopRotations.remove(page);
        }
        for (Object page : new java.util.ArrayList<>(topRotationHandoffs)) {
            if (MiStepRotationAnimation.inTransition(page)) continue;
            topRotationHandoffs.remove(page);
            applyMiStepFixedRotationLocked(display, page, "TOP native transition settled");
        }
    }

    private void onTopRotationTransitionEnd() {
        Object display = sDisplayContent;
        Handler handler = sZoomBridgeHandler;
        if (display == null || handler == null) return;
        if (sFullscreenRotationActive
                ? closingTopRotations.isEmpty() && topRotationHandoffs.isEmpty()
                : sTaskRotations.isEmpty() && !MiStepRotationAnimation.hasOwners()) return;
        int epoch = inactiveRotationCleanupEpoch;
        handler.post(() -> {
            try {
                Object service = XposedHelpers.getObjectField(display, "mWmService");
                synchronized (XposedHelpers.getObjectField(service, "mGlobalLock")) {
                    if (epoch != inactiveRotationCleanupEpoch) return;
                    reconcileTopRotationTransitionsLocked(display);
                }
            } catch (Throwable error) { log("TOP transition reconciliation unavailable: " + error); }
        });
    }

    private boolean isLiveTopPageLocked(Object activity, Object task) {
        if (!sZoomed || !sFullscreenRotationActive || activity == null
                || !isUpperLandscapeTask(task) || !MiStepTopRotation.phone(sDisplayContent))
            return false;
        Object top = XposedHelpers.callMethod(task, "topRunningActivity");
        return top != null
                && !Boolean.TRUE.equals(XposedHelpers.getObjectField(top, "finishing"))
                && !Boolean.TRUE.equals(XposedHelpers.getObjectField(top, "mRemovingFromDisplay"))
                && XposedHelpers.callMethod(top, "getParent") != null
                && XposedHelpers.getObjectField(activity, "mDisplayContent") == sDisplayContent
                && !Boolean.TRUE.equals(XposedHelpers.getObjectField(activity, "finishing"))
                && !Boolean.TRUE.equals(XposedHelpers.getObjectField(activity, "mRemovingFromDisplay"))
                && XposedHelpers.callMethod(activity, "getParent") != null
                && !Boolean.TRUE.equals(XposedHelpers.callMethod(activity, "isActivityTypeHome"));
    }

    private void restoreTopRotationVisibilityLocked(Object activity) {
        if (!ownsTaskRotationTransform(activity)
                || !Boolean.TRUE.equals(XposedHelpers.callMethod(activity, "isVisible"))) return;
        Object task = XposedHelpers.callMethod(activity, "getTask");
        if (!isLiveTopPageLocked(activity, task)
                || !sTopRotationBounds.get(activity).equals(XposedHelpers.callMethod(task, "getBounds"))
                || MiStepRotationAnimation.inTransition(activity)) return;
        Object leash = MiStepRotationAnimation.fixedRotationLeash(activity);
        if (leash == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) return;
        Object window = XposedHelpers.callMethod(activity, "findMainWindow", false);
        if (window == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(window, "isDrawn"))) return;
        Object animator = XposedHelpers.getObjectField(window, "mWinAnimator");
        if (animator == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(animator, "getShown"))) return;
        // A swipe-back preview can show the Activity without a Shell OPEN for its rotation parent.
        XposedHelpers.callMethod(XposedHelpers.callMethod(activity, "getSyncTransaction"), "show", leash);
    }

    private boolean adoptSharedTopRotationLocked(Object activity, Object task, Object state,
            int desired) {
        if (state == null || !sZoomed || !sFullscreenRotationActive
                || desired == sHeldDisplayRotation || !isUpperLandscapeTask(task)) return false;
        Rect bounds = (Rect) XposedHelpers.callMethod(task, "getBounds");
        for (Object peer : new java.util.ArrayList<>(sTopRotationBounds.keySet())) {
            if (!bounds.equals(sTopRotationBounds.get(peer))
                    || !Integer.valueOf(desired).equals(sTaskRotations.get(peer))
                    || XposedHelpers.callMethod(peer, "getTask") != task
                    || !ownsTaskRotationTransform(peer)
                    || XposedHelpers.getObjectField(peer, "mFixedRotationTransformState") != state)
                continue;
            sTaskRotations.put(activity, desired);
            sTaskRotationTransforms.put(activity, new java.lang.ref.WeakReference<>(state));
            sTopRotationBounds.put(activity, new Rect(bounds));
            return true;
        }
        return false;
    }

    private boolean retainSharedTopRotationLocked(Object activity) {
        if (!sZoomed || !sFullscreenRotationActive || activity == null) return false;
        try {
            if (XposedHelpers.getObjectField(activity, "mDisplayContent") != sDisplayContent
                    || !MiStepTopRotation.phone(sDisplayContent)) return false;
            Object task = XposedHelpers.callMethod(activity, "getTask");
            if (!isUpperLandscapeTask(task)) return false;
            Object top = XposedHelpers.callMethod(task, "topRunningActivity");
            if (top == null || top == activity
                    || Boolean.TRUE.equals(XposedHelpers.getObjectField(top, "finishing"))
                    || Boolean.TRUE.equals(XposedHelpers.getObjectField(top, "mRemovingFromDisplay"))
                    || XposedHelpers.callMethod(top, "getParent") == null) return false;
            Object state = XposedHelpers.getObjectField(activity, "mFixedRotationTransformState");
            return state != null
                    && XposedHelpers.getObjectField(top, "mFixedRotationTransformState") == state
                    && adoptSharedTopRotationLocked(top, task, state,
                            resolveTopRotationLocked(sDisplayContent, top));
        } catch (Throwable error) {
            log("TOP shared rotation lifetime unavailable: " + error);
            return false;
        }
    }

    private android.content.res.Configuration ownedTopRotationConfigurationLocked(
            Object activity, Object task) throws Throwable {
        android.content.res.Configuration applying =
                MiStepTopRotation.applyingConfiguration(activity, task);
        if (applying != null) return applying;
        if (!sZoomed || !sFullscreenRotationActive || !isUpperLandscapeTask(task)
                || !MiStepTopRotation.phone(sDisplayContent)) return null;
        Object state = XposedHelpers.getObjectField(activity, "mFixedRotationTransformState");
        if (state == null) return null;
        Rect bounds = (Rect) XposedHelpers.callMethod(task, "getBounds");
        if ((!ownsTaskRotationTransform(activity)
                || !bounds.equals(sTopRotationBounds.get(activity)))
                && !adoptSharedTopRotationLocked(activity, task, state,
                        resolveTopRotationLocked(sDisplayContent, activity))) return null;
        return (android.content.res.Configuration) XposedHelpers.getObjectField(
                state, "mRotatedOverrideConfiguration");
    }

    private boolean releaseTaskRotationLocked(Object activity, String reason) {
        if (!sTaskRotations.containsKey(activity)) return false;
        boolean wasUpdating = sUpdatingTaskRotation;
        sUpdatingTaskRotation = true;
        try {
            java.lang.ref.WeakReference<Object> lease = sTaskRotationTransforms.get(activity);
            Object state = XposedHelpers.getObjectField(activity, "mFixedRotationTransformState");
            java.util.ArrayList<Object> members = new java.util.ArrayList<>();
            members.add(activity);
            if (state != null && lease != null && lease.get() == state) {
                for (Object peer : new java.util.ArrayList<>(sTaskRotations.keySet())) {
                    if (peer != activity && ownsTaskRotationTransform(peer)
                            && XposedHelpers.getObjectField(peer, "mFixedRotationTransformState")
                                    == state) members.add(peer);
                }
            }
            try {
                for (Object member : members) {
                    if (!MiStepRotationAnimation.cancel(member)) {
                        log("local rotation animation still owned; defer transform release");
                        return false;
                    }
                }
            } catch (Throwable error) {
                log("local rotation animation cleanup unavailable: " + error);
                return false;
            }
            if (state != null && (lease == null || lease.get() == state)) {
                Object display = XposedHelpers.callMethod(activity, "getDisplayContent");
                for (Object member : members) {
                    if (sTopRotationBounds.containsKey(member))
                        sTopRotationConfigurationRelease.add(member);
                }
                try {
                    if (display != null && MiStepTopRotation.phone(display))
                        MiStepRotationAnimation.finishLocalRotation(activity);
                    else XposedHelpers.callMethod(activity, "finishFixedRotationTransform");
                } finally {
                    sTopRotationConfigurationRelease.removeAll(members);
                }
            }
            for (Object member : members) {
                closingTopRotations.remove(member);
                topRotationHandoffs.remove(member);
                sTaskRotations.remove(member);
                sTaskRotationTransforms.remove(member);
                sTopRotationBounds.remove(member);
                if (sMiStepFixedRotationApp == member) sMiStepFixedRotationApp = null;
            }
            log("task rotation released: " + reason);
            return true;
        } catch (Throwable error) {
            log("fixed rotation release failed: " + reason + ": " + error);
            return false;
        } finally {
            sUpdatingTaskRotation = wasUpdating;
        }
    }

    /** Keep orientation/windowing facts with the task, rather than the current top activity. */
    private void recordTaskWindowState(Object activity, int requestedOrientation,
            int resolvedRotation, int taskRotation, int fallbackWindowingMode, String source) {
        try {
            Object task = XposedHelpers.callMethod(activity, "getTask");
            if (task == null) return;
            int taskId = (Integer) XposedHelpers.callMethod(activity, "getRootTaskId");
            int windowingMode = fallbackWindowingMode;
            try {
                windowingMode = (Integer) XposedHelpers.callMethod(task, "getWindowingMode");
            } catch (Throwable ignored) { }
            int configurationOrientation = 0;
            try {
                Object config = XposedHelpers.callMethod(activity, "getConfiguration");
                configurationOrientation = XposedHelpers.getIntField(config, "orientation");
            } catch (Throwable ignored) { }
            TaskWindowState state = sTaskWindowStates.get(task);
            if (state == null) {
                state = new TaskWindowState(taskId);
                sTaskWindowStates.put(task, state);
            }
            state.update(-1, configurationOrientation, requestedOrientation,
                    resolvedRotation == -1 ? taskRotation : resolvedRotation,
                    windowingMode, windowingMode == 1, true, taskRotation);
            sendTopTaskDirection(task,taskId,requestedOrientation,resolvedRotation,taskRotation,windowingMode);
            log("task window state task=" + taskId + " mode=" + windowingMode
                    + " configOrientation=" + configurationOrientation
                    + " request=" + requestedOrientation + " resolved=" + resolvedRotation
                    + " localRotation=" + taskRotation + " source=" + source);
        } catch (Throwable error) {
            log("task window state unavailable: " + error);
        }
    }

    private final java.util.Map<Object,String> topTaskSignals=new java.util.WeakHashMap<>();
    private static long topWorkspaceGeneration;

    private void sendTopTaskDirection(Object task,int id,int request,int resolved,int rotation,int mode) {
        if(!sZoomed) {topTaskSignals.clear();return;}
        if(task==null || (mode!=1 && !isUpperLandscapeTask(task)))return;
        try {
            // TaskInfo uses a shared TaskInfoHelper; never nest its aggregation in orientation hooks.
            int user=XposedHelpers.getIntField(task,Boolean.TRUE.equals(
                    XposedHelpers.callMethod(task,"isLeafTask"))?"mUserId":"mCurrentUser");
            Object token=XposedHelpers.callMethod(
                    XposedHelpers.getObjectField(task,"mRemoteToken"),"toWindowContainerToken");
            boolean landscape=FullscreenRotationPolicy.requestsLandscape(request)
                    || FullscreenRotationPolicy.usesSensorOrUserRotation(request) && (rotation==1 || rotation==3);
            boolean focused=Boolean.TRUE.equals(XposedHelpers.callMethod(task,"isFocused"));
            String signature=topWorkspaceGeneration+":"+user+":"+mode+":"+landscape+":"+focused;
            if(signature.equals(topTaskSignals.get(task)))return;
            topTaskSignals.put(task,signature);
            Context context=(Context)(sSystemContext!=null?sSystemContext:sWmsContext);
            Handler bridge=sZoomBridgeHandler;
            if(context==null || bridge==null || !(token instanceof android.os.Parcelable))return;
            Intent signal=new Intent(MiStepHost.TOP_TASK_STATE_ACTION).setPackage(SYSTEMUI)
                    .putExtra("task",id).putExtra("user",user).putExtra("token",(android.os.Parcelable)token)
                    .putExtra("landscape",landscape);
            bridge.post(()->{
                try {context.sendBroadcast(signal,android.Manifest.permission.WRITE_SECURE_SETTINGS);}
                catch(Throwable error){log("upper direction bridge: "+error);}
            });
        } catch(Throwable error) {log("upper task direction unavailable: "+error);}
    }

    /** Only our translucent mode6 role with a wide root opts out of local portrait rotation. */
    private static boolean isUpperLandscapeTask(Object task) {
        try {
            if(!MiStepSideRoleChange.isSide(task))return false;
            return MiStepDesktopLaunchBridge.ownsTopViewport(task);
        } catch(Throwable unavailable) {return false;}
    }

    private void captureTaskWindowState(Object display, Object activity, String source) {
        if (activity == null) return;
        try {
            int request = activityOrientationRequest(activity);
            Object configuration = XposedHelpers.callMethod(activity, "getConfiguration");
            int orientation = XposedHelpers.getIntField(configuration, "orientation");
            Object displayRotation = XposedHelpers.getObjectField(display, "mDisplayRotation");
            int physicalRotation = (Integer) XposedHelpers.callMethod(displayRotation, "getRotation");
            int rotation = FullscreenRotationPolicy.observedTaskRotation(
                    orientation, request, physicalRotation);
            recordTaskWindowState(activity, request, rotation, rotation, 1, source);
        } catch (Throwable error) {
            log("pre-hold task state unavailable: " + error);
        }
    }

    private void releaseAllTaskRotationsLocked(String reason) {
        boolean wasUpdating = sUpdatingTaskRotation;
        sUpdatingTaskRotation = true;
        try {
            topRotationHandoffs.clear();
            try {
                // A return-to-portrait animation can outlive the fixed rotation state itself.
                MiStepRotationAnimation.cancelAll();
            } catch (Throwable error) {
                log("local rotation animations cleanup unavailable: " + error);
            }
            for (Object activity : new java.util.ArrayList<>(sTaskRotations.keySet())) {
                releaseTaskRotationLocked(activity, reason);
            }
        } finally {
            sUpdatingTaskRotation = wasUpdating;
        }
    }

    private int inactiveRotationCleanupEpoch;

    private void queueInactiveRotationCleanupLocked(Object display) {
        int epoch = ++inactiveRotationCleanupEpoch;
        queueInactiveRotationCleanupLocked(display, epoch, 3);
    }

    private void queueInactiveRotationCleanupLocked(Object display, int epoch, int remaining) {
        if (sFullscreenRotationActive || sTaskRotations.isEmpty() && !MiStepRotationAnimation.hasOwners()
                || display != sDisplayContent) return;
        if (remaining == 0) {
            log("inactive rotation cleanup remains blocked by native animation");
            return;
        }
        Handler bridge = sZoomBridgeHandler;
        if (bridge == null) {
            log("inactive rotation cleanup unavailable: no bridge handler");
            return;
        }
        bridge.postDelayed(() -> {
            try {
                Object service = XposedHelpers.getObjectField(display, "mWmService");
                synchronized (XposedHelpers.getObjectField(service, "mGlobalLock")) {
                    if (epoch != inactiveRotationCleanupEpoch || sFullscreenRotationActive
                            || display != sDisplayContent) return;
                    releaseAllTaskRotationsLocked("deferred inactive cleanup");
                    queueInactiveRotationCleanupLocked(display, epoch, remaining - 1);
                }
            } catch (Throwable error) {
                log("inactive rotation cleanup failed: " + error);
            }
        }, 400);
    }

    private void refreshMiStepTaskRotationLocked(Object display) {
        Object top = XposedHelpers.callMethod(display, "topRunningActivity");
        java.util.ArrayList<Object> activities = new java.util.ArrayList<>(sTaskRotations.keySet());
        // Reconcile old owners first. The confirmed current main must win over a departing main.
        for (Object activity : MiStepDesktopLaunchBridge.rotationActivities(display)) {
            activities.remove(activity);
            activities.add(activity);
            Object task = XposedHelpers.callMethod(activity, "getTask");
            if (isUpperLandscapeTask(task)) {
                XposedHelpers.callMethod(task, "forAllActivities",
                        (java.util.function.Consumer<Object>) page -> {
                            if (XposedHelpers.callMethod(page, "getTask") == task
                                    && !activities.contains(page)) activities.add(page);
                        }, true);
            }
        }
        for (Object activity : activities) {
            if (activity != top) {
                applyMiStepFixedRotationLocked(display, activity, "side-rotation-policy");
            }
        }
        applyMiStepFixedRotationLocked(display, top, "system-rotation-policy");
    }

    private boolean workspaceRotationRefreshPending;

    /** A proposal can change while the physical display remains held at zero. */
    private void queueWorkspaceRotationRefresh(Object rotation) {
        if (!sZoomed || !sFullscreenRotationActive) return;
        try {
            Object display = XposedHelpers.getObjectField(rotation, "mDisplayContent");
            if (display != sDisplayContent || sZoomBridgeHandler == null) return;
            synchronized (this) {
                if (workspaceRotationRefreshPending) return;
                workspaceRotationRefreshPending = true;
            }
            boolean posted = sZoomBridgeHandler.post(() -> {
                synchronized (HostEntry.this) { workspaceRotationRefreshPending = false; }
                try {
                    Object service = XposedHelpers.getObjectField(display, "mWmService");
                    synchronized (XposedHelpers.getObjectField(service, "mGlobalLock")) {
                        if (sZoomed && sFullscreenRotationActive && display == sDisplayContent
                                && !sUpdatingTaskRotation) refreshMiStepTaskRotationLocked(display);
                    }
                } catch (Throwable error) { log("workspace direction proposal refresh failed: " + error); }
            });
            if (!posted) synchronized (this) { workspaceRotationRefreshPending = false; }
        } catch (Throwable error) {
            synchronized (this) { workspaceRotationRefreshPending = false; }
            log("workspace direction proposal unavailable: " + error);
        }
    }

    /** TOP follows the system USER policy, independent of its app's landscape request. */
    private int resolveTopRotationLocked(Object display, Object activity) throws Throwable {
        Object resolver = XposedHelpers.getObjectField(display, "mDisplayRotation");
        int last = sTaskRotations.getOrDefault(activity, sHeldDisplayRotation);
        int resolved = (Integer) XposedBridge.invokeOriginalMethod(sTaskRotationResolver, resolver,
                new Object[]{2, last});
        return MiStepTopRotation.rotation(resolved);
    }

    private static final java.util.Map<Object, Rect> sTopRotationBounds = new java.util.WeakHashMap<>();
    private static final java.util.Set<Object> sTopRotationConfigurationRelease =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static final class TopRelaunchScope {
        android.content.res.Configuration previous;
    }
    private static final java.util.Map<Object, TopRelaunchScope>
            sTopRotationRelaunchScopes = new java.util.WeakHashMap<>();

    private boolean preserveTopWindowForRelaunch(Object activity, int changes) {
        TopRelaunchScope scope = sTopRotationRelaunchScopes.get(activity);
        return scope != null && scope.previous != null
                && keepTopActivityForRotationConfig(activity, changes, scope.previous);
    }

    private boolean keepTopActivityForRotationConfig(Object activity, int changes, Object previous) {
        if (!sZoomed || !sFullscreenRotationActive || activity == null
                || XposedHelpers.callMethod(activity, "getDisplayContent") != sDisplayContent)
            return false;
        if (!Integer.valueOf(sHeldDisplayRotation).equals(XposedHelpers.callMethod(
                XposedHelpers.getObjectField(sDisplayContent, "mDisplayRotation"), "getRotation")))
            return false;
        Object task = XposedHelpers.callMethod(activity, "getTask");
        if (!isLiveTopPageLocked(activity, task))
            return false;
        Object state = XposedHelpers.getObjectField(activity, "mFixedRotationTransformState");
        // Native apply dispatches configuration synchronously before it returns the state
        // for our long-lived lease. The helper's exact task/config call scope covers that gap.
        if (MiStepTopRotation.isApplying(activity, task))
            return MiStepTopRotation.shouldKeepLiveSurface(
                    activity, changes, previous, state, false);
        java.lang.ref.WeakReference<Object> lease = sTaskRotationTransforms.get(activity);
        Rect expected = sTopRotationBounds.get(activity);
        if (lease == null || lease.get() == null || expected == null
                || !expected.equals(XposedHelpers.callMethod(task, "getBounds"))) return false;
        return MiStepTopRotation.shouldKeepLiveSurface(activity, changes, previous,
                lease.get(), sTopRotationConfigurationRelease.contains(activity));
    }

    private boolean ownsTaskRotationTransform(Object activity) {
        java.lang.ref.WeakReference<Object> lease = sTaskRotationTransforms.get(activity);
        return lease != null && lease.get() != null && lease.get() == XposedHelpers.getObjectField(
                activity, "mFixedRotationTransformState");
    }

    private void animateTaskRotationLocked(Object activity, int oldRotation, int newRotation) {
        if (!sZoomed || oldRotation == newRotation) return;
        try {
            if (isUpperLandscapeTask(XposedHelpers.callMethod(activity, "getTask"))
                    && MiStepRotationAnimation.inTransition(activity)) {
                // Shell owns the visible motion; reconcile the final viewport without replaying it.
                topRotationHandoffs.add(activity);
                return;
            }
            if (MiStepTopRotation.phone(sDisplayContent)
                    && MiStepRotationAnimation.start(activity, oldRotation, newRotation))
                log("local rotation animation native-window=true old=" + oldRotation
                        + " new=" + newRotation);
        } catch (Throwable error) {
            // Animation availability must never break configuration, input or native cleanup.
            log("local rotation animation unavailable: " + error);
        }
    }

    private Boolean applyTopRotationLocked(Object display, Object activity, Object task, String source)
            throws Throwable {
        int desired = resolveTopRotationLocked(display,
                XposedHelpers.callMethod(task, "topRunningActivity"));
        Integer previous = sTaskRotations.get(activity);
        if (desired == sHeldDisplayRotation) {
            boolean owned = ownsTaskRotationTransform(activity);
            boolean released = releaseTaskRotationLocked(activity, "TOP returned to landscape viewport");
            if (released && owned && previous != null)
                animateTaskRotationLocked(activity, previous, desired);
            return Boolean.FALSE;
        }
        Object state = XposedHelpers.getObjectField(activity, "mFixedRotationTransformState");
        java.lang.ref.WeakReference<Object> lease = sTaskRotationTransforms.get(activity);
        if (state != null && (previous == null || lease == null || lease.get() != state)) {
            if (adoptSharedTopRotationLocked(activity, task, state, desired)) {
                MiStepTopRotation.ensureSurface(activity);
                log("TOP joined owned native page rotation source=" + source);
                return Boolean.TRUE;
            }
            if (previous != null) releaseTaskRotationLocked(activity, "TOP native owner replaced");
            return Boolean.FALSE;
        }
        Rect bounds = (Rect) XposedHelpers.callMethod(task, "getBounds");
        if (state != null && Integer.valueOf(desired).equals(previous)
                && bounds.equals(sTopRotationBounds.get(activity))) {
            MiStepTopRotation.ensureSurface(activity);
            return Boolean.TRUE;
        }
        if (sTaskRotations.containsKey(activity)
                && !releaseTaskRotationLocked(activity, "TOP direction changed"))
            return Boolean.FALSE;
        sTaskRotations.put(activity, desired);
        try {
            MiStepTopRotation.apply(display, activity, task, desired);
            Object installed = XposedHelpers.getObjectField(activity, "mFixedRotationTransformState");
            if (installed == null) throw new IllegalStateException("TOP native rotation not installed");
            sTaskRotationTransforms.put(activity, new java.lang.ref.WeakReference<>(installed));
            sTopRotationBounds.put(activity, new Rect(bounds));
            animateTaskRotationLocked(activity,
                    previous == null ? sHeldDisplayRotation : previous, desired);
        } catch (Throwable error) {
            // The helper may have installed state before its native leash operation failed.
            Object installed = XposedHelpers.getObjectField(activity, "mFixedRotationTransformState");
            if (installed != null) sTaskRotationTransforms.put(activity, new java.lang.ref.WeakReference<>(installed));
            releaseTaskRotationLocked(activity, "TOP rotation failed cleanup");
            throw error;
        }
        log("TOP local viewport rotation=" + desired + " source=" + source);
        return Boolean.TRUE;
    }

    private boolean isSideFixedTask(Object activity) {
        try {
            Object task = XposedHelpers.callMethod(activity, "getTask");
            return MiStepSideRoleChange.isSide(task);
        } catch (Throwable error) {
            log("fixed rotation side-state lookup failed: " + error);
            return false;
        }
    }

    private static boolean isMiStepSideTask(Object task) {
        return MiStepSideRoleChange.isSide(task);
    }

    private static final ThreadLocal<Boolean> sReadingWorkspaceFocus = new ThreadLocal<>();
    private static final ThreadLocal<Object> sWindowFocusScanDisplay = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> sWorkspaceLauncherTaskQuery = new ThreadLocal<>();

    private void installWorkspaceRunningTasks(ClassLoader cl) {
        try {
            Class<?> running = XposedHelpers.findClass("com.android.server.wm.RunningTasks", cl);
            Class<?> taskClass = XposedHelpers.findClass("com.android.server.wm.Task", cl);
            final java.util.concurrent.atomic.AtomicBoolean acceptHooked =
                    new java.util.concurrent.atomic.AtomicBoolean();
            for (java.lang.reflect.Method method : running.getDeclaredMethods()) {
                if (!method.getName().equals("getTasks")
                        || (method.getParameterCount() != 6 && method.getParameterCount() != 7))
                    continue;
                final int callingUidIndex = method.getParameterCount() == 7 ? 5 : 4;
                if (method.getParameterTypes()[callingUidIndex] != int.class) continue;
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        p.setObjectExtra("mistepPreviousTaskQuery", sWorkspaceLauncherTaskQuery.get());
                        p.setObjectExtra("mistepRunningTasksMax", p.args[0]);
                        boolean launcher = false;
                        try {
                            Context context = (Context) sSystemContext;
                            String[] packages = context == null ? null : context.getPackageManager()
                                    .getPackagesForUid((Integer) p.args[callingUidIndex]);
                            launcher = HomePackages.isHome(packages);
                        } catch (Throwable unavailable) { /* Preserve native queries on lookup failure. */ }
                        sWorkspaceLauncherTaskQuery.set(sZoomed && launcher);
                        if (launcher && !acceptHooked.get())
                            p.args[0] = Math.max(((Integer) p.args[0]), 256);
                    }
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        Object queryResult = null;
                        try { queryResult = XposedHelpers.callMethod(p, "getResult"); }
                        catch (Throwable unavailable) {
                            try { queryResult = XposedHelpers.getObjectField(p, "result"); }
                            catch (Throwable ignored) { }
                        }
                        if (Boolean.TRUE.equals(sWorkspaceLauncherTaskQuery.get())
                                && !acceptHooked.get() && queryResult instanceof java.util.List<?>) {
                            int max = Math.max(0, (Integer) p.getObjectExtra("mistepRunningTasksMax"));
                            java.util.ArrayList<Object> filtered = new java.util.ArrayList<>();
                            for (Object task : (java.util.List<?>) queryResult) {
                                try {
                                    if (XposedHelpers.callMethod(task, "getDisplayContent") != sDisplayContent) {
                                        filtered.add(task);
                                        continue;
                                    }
                                    Object lease = MiStepDesktopLaunchBridge.runningTaskLease(task);
                                    if (lease == null || !MiStepDesktopLaunchBridge.recentsLeaseAlive(lease)
                                            || MiStepImePolicy.isFocusedTopTask(task, sDisplayContent,
                                            MiStepDesktopLaunchBridge::ownsTopTask))
                                        filtered.add(task);
                                } catch (Throwable unavailable) {
                                    filtered.add(task);
                                }
                            }
                            if (filtered.size() > max) filtered.subList(max, filtered.size()).clear();
                            p.setResult(filtered);
                        }
                        Boolean previous = (Boolean) p.getObjectExtra("mistepPreviousTaskQuery");
                        if (previous == null) sWorkspaceLauncherTaskQuery.remove();
                        else sWorkspaceLauncherTaskQuery.set(previous);
                    }
                });
            }
            try {
                XposedHelpers.findAndHookMethod(running, "accept", taskClass, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        if (!sZoomed || !Boolean.TRUE.equals(sWorkspaceLauncherTaskQuery.get())) return;
                        try {
                            Object task = p.args[0];
                            if (XposedHelpers.callMethod(task, "getDisplayContent") != sDisplayContent) return;
                            Object lease = MiStepDesktopLaunchBridge.runningTaskLease(task);
                            if (lease != null && MiStepDesktopLaunchBridge.recentsLeaseAlive(lease)
                                    && !MiStepImePolicy.isFocusedTopTask(task, sDisplayContent,
                                            MiStepDesktopLaunchBridge::ownsTopTask))
                                p.setResult(null);
                        } catch (Throwable unavailable) { /* An uncertain task remains a native candidate. */ }
                    }
                });
                acceptHooked.set(true);
            } catch (Throwable unavailable) {
                log("RunningTasks.accept absent; using getTasks post-filter");
            }
            log("workspace Launcher running-task scan supports 6/7 args and exact lease filtering");
        } catch (Throwable unavailable) { log("workspace running-task hook unavailable: " + unavailable); }
        try {
            Class<?> vendor = XposedHelpers.findClass(
                    "com.android.server.wm.ActivityTaskManagerServiceImpl", cl);
            XposedBridge.hookMethod(vendor.getDeclaredMethod("getTasksUnlock", int.class, int.class),
                    new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (!sZoomed || !Integer.valueOf(0).equals(p.args[1])) return;
                    try {
                        Context context = (Context) sSystemContext;
                        String[] packages = context == null ? null : context.getPackageManager()
                                .getPackagesForUid(Binder.getCallingUid());
                        if (!HomePackages.isHome(packages)) return;
                        // OS3's shared task cache bypasses RunningTasks.accept and truncates first.
                        // Native traversal preserves caller permissions and our exact lease filter.
                        Object atms = XposedHelpers.getObjectField(p.thisObject, "mAtmService");
                        Object tasks = XposedHelpers.callMethod(atms, "getTasks",
                                p.args[0], false, false, 0);
                        if (tasks instanceof java.util.List) p.setResult(tasks);
                    } catch (Throwable unavailable) { /* Preserve the OEM query on uncertainty. */ }
                }
            });
            log("workspace Launcher cached-task query uses native filtered default-display traversal");
        } catch (Throwable unavailable) { log("workspace cached-task hook unavailable: " + unavailable); }
    }

    /**
     * Android 13 has no Task.isForceTranslucent/WCT role bit. Keep the exact
     * MiStep lease-backed mode6 roots above the fullscreen root in WM's own
     * visibility traversal, and restore the native flag when that lease ends.
     */
    private void installLegacySideAlwaysOnTop(ClassLoader cl) {
        if (Build.VERSION.SDK_INT != 33) return;
        try {
            Class<?> task = XposedHelpers.findClass("com.android.server.wm.Task", cl);
            if (ShellCompat.hasMethod(task, "isForceTranslucent", 0)) return;
            XC_MethodHook reconcile = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    reconcileLegacySideAlwaysOnTop(p.thisObject);
                }
            };
            XposedBridge.hookAllMethods(task, "setWindowingMode", reconcile);
            Class<?> fragment = XposedHelpers.findClass("com.android.server.wm.TaskFragment", cl);
            Class<?> activity = XposedHelpers.findClass("com.android.server.wm.ActivityRecord", cl);
            XposedHelpers.findAndHookMethod(fragment, "isTranslucent", activity, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        // 1) mode-6 副任务采用全屏逻辑边界时须对下层主区透光，避免遮挡主任务；
                        // 2) 收纳动画期间对持有精确 collectReveal 租约的全屏任务临时透光，使下层真实桌面提前 visible=true 并绘制。
                        if (task.isInstance(p.thisObject) && (MiStepSideRoleChange.isSide(p.thisObject)
                                || MiStepDesktopLaunchBridge.isLegacyCollectReveal(p.thisObject)))
                            p.setResult(Boolean.TRUE);
                    } catch (Throwable unavailable) { /* Retain native visibility on uncertainty. */ }
                }
            });
            log("MIUI 14 lease-backed side visibility/always-on-top policy installed");
        } catch (Throwable unavailable) {
            log("MIUI 14 side always-on-top policy unavailable: " + unavailable);
        }
    }

    private static void reconcileLegacySideAlwaysOnTop(Object task) {
        if (task == null || Boolean.TRUE.equals(sAdjustingLegacyAlwaysOnTop.get())) return;
        try {
            boolean side = MiStepSideRoleChange.isSide(task);
            if (!side && !MiStepLegacySideVisibility.isTracked(task)) return;
            sAdjustingLegacyAlwaysOnTop.set(true);
            MiStepLegacySideVisibility.reconcile(task, side);
        } catch (Throwable unavailable) {
            log("MIUI 14 side always-on-top reconcile skipped: " + unavailable);
        } finally {
            sAdjustingLegacyAlwaysOnTop.remove();
        }
    }

    private static void refreshLegacySideLeases(Object service) {
        for (Object task : MiStepLegacySideVisibility.trackedTasks())
            reconcileLegacySideAlwaysOnTop(task);
        for (Object task : MiStepDesktopLaunchBridge.currentLegacySideTasks(service.getClass().getClassLoader()))
            reconcileLegacySideAlwaysOnTop(task);
    }

    private static volatile java.lang.reflect.Method sEnsureActivitiesVisibleMethod;

    /** 在 mGlobalLock 内显式反射调用 V9.18 已核对的 DisplayContent.ensureActivitiesVisible(ActivityRecord, int, boolean, boolean)，
     *  避免 XposedHelpers.callMethod 遇到 null 实参抛出 NoSuchMethodError。 */
    private static void ensureLegacyDisplayActivitiesVisibleLocked() {
        Object display = sDisplayContent;
        if (display == null) return;
        try {
            java.lang.reflect.Method method = sEnsureActivitiesVisibleMethod;
            if (method == null) {
                ClassLoader cl = display.getClass().getClassLoader();
                Class<?> activityRecord = Class.forName("com.android.server.wm.ActivityRecord", false, cl);
                for (Class<?> c = display.getClass(); c != null && method == null; c = c.getSuperclass()) {
                    try {
                        method = c.getDeclaredMethod("ensureActivitiesVisible",
                                activityRecord, int.class, boolean.class, boolean.class);
                    } catch (NoSuchMethodException ignored) { }
                }
                if (method == null) {
                    log("legacy collect reveal ensureActivitiesVisible method missing");
                    return;
                }
                method.setAccessible(true);
                sEnsureActivitiesVisibleMethod = method;
            }
            method.invoke(display, null, 0, Boolean.FALSE, Boolean.TRUE);
            Object wm = XposedHelpers.getObjectField(display, "mWmService");
            if (wm != null) {
                Object placer = XposedHelpers.getObjectField(wm, "mWindowPlacerLocked");
                if (placer != null) XposedHelpers.callMethod(placer, "performSurfacePlacement");
            }
            log("legacy sync handoff collectReveal refreshed visibility");
        } catch (Throwable unavailable) {
            log("legacy sync handoff collectReveal failed: " + unavailable);
        }
    }

    private static int activityOrientationRequest(Object activity) {
        try { return (Integer) XposedHelpers.callMethod(activity, "getOverrideOrientation"); }
        catch (NoSuchMethodError missing) {
            if (Build.VERSION.SDK_INT != 33) throw missing;
            return (Integer) XposedHelpers.callMethod(activity, "getRequestedOrientation");
        }
    }

    private void installWorkspaceWindowFocus(ClassLoader cl) {
        try {
            Class<?> pointer = XposedHelpers.findClass("com.android.server.wm.PointerEventDispatcher", cl);
            XposedBridge.hookAllMethods(pointer, "onInputEvent", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args.length != 1 || !(p.args[0] instanceof android.view.MotionEvent)) return;
                    android.view.MotionEvent event = (android.view.MotionEvent) p.args[0];
                    ZoomTarget target = sZoomTarget;
                    if (!sZoomed || target == null || target.display != sDisplayContent
                            || event.getActionMasked() != android.view.MotionEvent.ACTION_DOWN
                            || event.getPointerCount() != 1
                            || !event.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN)) return;
                    try {
                        if (!Integer.valueOf(0).equals(XposedHelpers.callMethod(event, "getDisplayId"))) return;
                        synchronized (target.globalLock) {
                            if (!sZoomed || sZoomTarget != target) return;
                            Object task = MiStepDesktopLaunchBridge.topTaskAt(
                                    target.display, event.getRawX(), event.getRawY());
                            if (MiStepTopPointerFocus.select(task, target.display,
                                    MiStepDesktopLaunchBridge::ownsTopTask))
                                log("workspace TOP pointer selected native back/IME focus");
                        }
                    } catch (Throwable unavailable) { log("TOP pointer focus unavailable: " + unavailable); }
                }
            });
            log("workspace TOP focus follows physical pointer DOWN before native edge back");
        } catch (Throwable unavailable) { log("TOP pointer focus hook unavailable: " + unavailable); }
        try {
            Class<?> display=XposedHelpers.findClass("com.android.server.wm.DisplayContent",cl);
            Class<?> window=XposedHelpers.findClass("com.android.server.wm.WindowState",cl);
            XposedHelpers.findAndHookMethod(window, "handleTapOutsideFocusInsideSelf", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    ZoomTarget target = sZoomTarget;
                    if (!sZoomed || target == null || target.display != sDisplayContent
                            || !Thread.holdsLock(target.globalLock)) return;
                    try {
                        if (MiStepImePolicy.admitTopTouch(p.thisObject, target.display,
                                MiStepDesktopLaunchBridge::ownsTopTask))
                            log("workspace explicit TOP touch selected native Activity focus");
                    } catch (Throwable unavailable) { log("TOP touch focus unavailable: " + unavailable); }
                }
            });
            final java.util.concurrent.atomic.AtomicInteger scans=new java.util.concurrent.atomic.AtomicInteger(2);
            final java.util.concurrent.atomic.AtomicInteger candidates=new java.util.concurrent.atomic.AtomicInteger(8);
            XposedHelpers.findAndHookMethod(display,"findFocusedWindow",new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    p.setObjectExtra("mistep.previousFocusScan",sWindowFocusScanDisplay.get());
                    sWindowFocusScanDisplay.set(p.thisObject);
                    if(sZoomed && p.thisObject==sDisplayContent)try {
                        if(MiStepImePolicy.reconcilePassiveAppFocus(p.thisObject,task->{
                            Object lease=MiStepDesktopLaunchBridge.recentsLease(task);
                            return lease!=null && MiStepDesktopLaunchBridge.recentsLeaseAlive(lease);
                        }))log("workspace reconciled native Activity focus after side lease");
                    } catch(Throwable unavailable) {log("workspace Activity focus reconcile skipped: "+unavailable);}
                    if(sZoomed && p.thisObject==sDisplayContent && scans.getAndDecrement()>0)
                        log("workspace focus scan entered");
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Object previous=p.getObjectExtra("mistep.previousFocusScan");
                    if(previous==null)sWindowFocusScanDisplay.remove();
                    else sWindowFocusScanDisplay.set(previous);
                }
            });
            XC_MethodHook eligibility=new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if(!sZoomed || sDisplayContent==null
                            || sWindowFocusScanDisplay.get()!=sDisplayContent
                            || p.args.length>0 && Boolean.TRUE.equals(p.args[0])
                            || !Boolean.TRUE.equals(p.getResult()))return;
                    try {
                        Object observedTask=XposedHelpers.callMethod(p.thisObject,"getTask");
                        if (MiStepImePolicy.isInactiveTopWindow(p.thisObject, sDisplayContent,
                                MiStepDesktopLaunchBridge::ownsTopTask)) {
                            p.setResult(Boolean.FALSE);
                            return;
                        }
                        if(observedTask!=null && Integer.valueOf(6).equals(XposedHelpers.callMethod(observedTask,"getWindowingMode"))
                                && candidates.getAndDecrement()>0) {
                            Object lease=MiStepDesktopLaunchBridge.recentsLease(observedTask);
                            log("workspace focus candidate "+p.thisObject+" bounds="+XposedHelpers.callMethod(observedTask,"getBounds")
                                    +" side="+MiStepSideRoleChange.isSide(observedTask)
                                    +" lease="+(lease!=null)+" alive="+(lease!=null && MiStepDesktopLaunchBridge.recentsLeaseAlive(lease)));
                        }
                        if(MiStepImePolicy.isPassiveSideWindow(p.thisObject,sDisplayContent,task->{
                            Object lease=MiStepDesktopLaunchBridge.recentsLease(task);
                            return lease!=null && MiStepDesktopLaunchBridge.recentsLeaseAlive(lease);
                        }))p.setResult(Boolean.FALSE);
                    } catch(Throwable unavailable) {log("passive side window focus skipped: "+unavailable);}
                }
            };
            XposedHelpers.findAndHookMethod(window,"canReceiveKeys",eligibility);
            XposedHelpers.findAndHookMethod(window,"canReceiveKeys",boolean.class,eligibility);
            // ART may have inlined these small focus wrappers before module hooks ran.
            // Deopt only the observed native scan callers; all focus decisions stay native.
            for(Class<?> owner:new Class<?>[]{display,window})for(java.lang.reflect.Method method:owner.getDeclaredMethods()) {
                String name=method.getName();
                if(owner==display && (name.equals("updateFocusedWindowLocked")
                        || name.equals("findFocusedWindowIfNeeded") || name.equals("lambda$new$3"))
                        || owner==window && name.equals("canReceiveKeys") && method.getParameterCount()==0) {
                    try {log("workspace focus deopt "+name+"="+XposedHelpers.callStaticMethod(
                            XposedBridge.class,"deoptimizeMethod",method));}
                    catch(Throwable unavailable) {log("workspace focus deopt unavailable "+name+": "+unavailable);}
                }
            }
            log("native window focus scan skips exact passive side leases; TOP remains eligible");
        } catch(Throwable unavailable) {log("workspace window focus hook unavailable: "+unavailable);}
    }

    private void installWorkspaceTopFrontNotifications(ClassLoader cl) {
        try {
            Class<?> display = XposedHelpers.findClass("com.android.server.wm.DisplayContent", cl);
            XposedBridge.hookAllMethods(display, "updateFocusedWindowLocked", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    ZoomTarget target = sZoomTarget;
                    if (p.hasThrowable() || target == null || p.thisObject != target.display
                            || target.display != sDisplayContent || !Thread.holdsLock(target.globalLock)) return;
                    try {
                        if (topFocusNotification.reconcile(target.display, MiStepDesktopLaunchBridge::ownsTopTask,
                                () -> sZoomed && target == sZoomTarget && target.display == sDisplayContent))
                            log("workspace real TOP/main focus synchronized native front-task notification");
                    } catch (Throwable unavailable) { log("TOP front notification unavailable: " + unavailable); }
                }
            });
            Class<?> controller = XposedHelpers.findClass(
                    "com.android.server.wm.TaskChangeNotificationController", cl);
            XposedBridge.hookAllMethods(controller, "notifyTaskMovedToFront", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || p.args.length != 1) return;
                    try { topFocusNotification.observed(sDisplayContent, p.args[0]); }
                    catch (Throwable unavailable) { log("native front notification observation unavailable: " + unavailable); }
                }
            });
            log("workspace native task front follows confirmed TOP/main focus changes");
        } catch (Throwable unavailable) { log("TOP front notification hook unavailable: " + unavailable); }
    }

    private void installWorkspaceFocus(ClassLoader cl) {
        installWorkspaceWindowFocus(cl);
        installWorkspaceTopFrontNotifications(cl);
        try {
            Class<?> area = XposedHelpers.findClass("com.android.server.wm.TaskDisplayArea", cl);
            XC_MethodHook selection = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!sZoomed || p.hasThrowable() || p.getResult() == null
                            || Boolean.TRUE.equals(sReadingWorkspaceFocus.get())) return;
                    sReadingWorkspaceFocus.set(Boolean.TRUE);
                    try {
                        Object original = p.getResult();
                        if(MiStepImePolicy.isTopAppFocused(original,sDisplayContent))return;
                        Object lease = MiStepDesktopLaunchBridge.recentsLease(original);
                        boolean upperFallback="getNextFocusableRootTask".equals(p.method.getName()) && isUpperLandscapeTask(original);
                        if ((!upperFallback && (lease == null || !MiStepDesktopLaunchBridge.recentsLeaseAlive(lease)))
                                || XposedHelpers.callMethod(original, "getDisplayContent") != sDisplayContent) return;
                        Object ignored = p.args.length >= 2 && Boolean.TRUE.equals(p.args[1]) ? p.args[0] : null;
                        boolean excludeMode = p.args.length == 4 && Boolean.TRUE.equals(p.args[2]);
                        int mode = excludeMode ? (Integer) p.args[3] : 0;
                        Object target = WorkspaceFocus.next(p.thisObject, ignored, excludeMode, mode, task -> {
                            Object binding = MiStepDesktopLaunchBridge.recentsLease(task);
                            return !MiStepImePolicy.isTopAppFocused(task,sDisplayContent)
                                    && (isUpperLandscapeTask(task)
                                    || binding != null && MiStepDesktopLaunchBridge.recentsLeaseAlive(binding));
                        });
                        // No replacement means WM keeps its native fallback; never return a hidden task.
                        if (target != null) p.setResult(target);
                    } catch (Throwable unavailable) {
                        log("workspace focus selection unavailable: " + unavailable);
                    } finally { sReadingWorkspaceFocus.remove(); }
                }
            };
            XposedBridge.hookAllMethods(area, "getFocusedRootTask", selection);
            XposedBridge.hookAllMethods(area, "getNextFocusableRootTask", selection);
            log("workspace native focus selection skips exact side-task leases");
        } catch (Throwable unavailable) { log("workspace focus hook unavailable: " + unavailable); }
    }

    private void installNativeFreeformCoexistence(ClassLoader cl) {
        installNativeFreeformTouchExclusion(cl);
        installNativeFreeformPin(cl);
        try {
            Class<?> display = XposedHelpers.findClass("com.android.server.wm.DisplayContent", cl);
            XposedBridge.hookAllMethods(display, "assignChildLayers", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.thisObject != sDisplayContent || p.args.length != 1
                            || (!sZoomed && sNativeFreeformHostLayers.isEmpty())) return;
                    try { placeHostBelowNativeFreeforms(p.thisObject, p.args[0]); }
                    catch (Throwable error) { log("native freeform layering skipped: " + error); }
                }
            });
            log("native freeform inherits main zoom and layers above MiStepHost");
        } catch (Throwable error) { log("native freeform coexistence hook unavailable: " + error); }
    }

    private static Object sNativeFreeformLayerAnchor;
    private static Object sNativeFreeformPinManager;
    private static final java.util.Map<Object, NativeHostLayer> sNativeFreeformHostLayers =
            new java.util.IdentityHashMap<>();
    private static final ThreadLocal<Object> sNativeTouchExclusionDisplay = new ThreadLocal<>();
    private static Object sNativeTouchExclusionManager;

    private static void installNativeFreeformPin(ClassLoader cl) {
        try {
            Class<?> manager = XposedHelpers.findClass(
                    "com.android.server.wm.MiuiFreeFormManagerService", cl);
            try {
                sNativeFreeformPinManager = XposedHelpers.callStaticMethod(XposedHelpers.findClass(
                        "com.android.server.wm.MiuiFreeFormManagerServiceStub", cl), "getInstance");
            } catch (Throwable notCreatedYet) { /* The first pin decision supplies the live instance. */ }
            XposedHelpers.findAndHookMethod(manager, "shouldForegroundPin", int.class,
                    new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable()) return;
                    sNativeFreeformPinManager = p.thisObject;
                    if (Boolean.TRUE.equals(p.getResult()))
                        releaseNativeForegroundPinLayers(p.thisObject, (Integer) p.args[0]);
                }
            });
            log("native foreground pin releases host layers before Shell hides task");
        } catch (Throwable error) { log("native foreground pin hook unavailable: " + error); }
    }

    private static boolean isNativeForegroundPin(Object task) {
        Object manager = sNativeFreeformPinManager != null
                ? sNativeFreeformPinManager : sNativeTouchExclusionManager;
        return manager != null && Boolean.TRUE.equals(XposedHelpers.callMethod(manager,
                "getMiuiFreeformIsForegroundPin", XposedHelpers.getIntField(task, "mTaskId")));
    }

    private static void releaseNativeForegroundPinLayers(Object manager, int taskId) {
        sNativeFreeformPinManager = manager;
        ZoomTarget target = sZoomTarget;
        if (!sZoomed || target == null) return;
        synchronized (target.globalLock) {
            if (!sZoomed || target != sZoomTarget || sNativeFreeformHostLayers.isEmpty()) return;
            try {
                // The ROM has just stored mIsForegroundPin, but pin2/3 need not
                // assign child layers. Clear BOTH live and pending dependencies
                // synchronously, before the Binder reply permits Shell hideTask.
                Object transaction = Class.forName("android.view.SurfaceControl$Transaction")
                        .getDeclaredConstructor().newInstance();
                try {
                    placeHostBelowNativeFreeforms(target.display, transaction);
                    XposedHelpers.callMethod(transaction, "apply");
                } finally { XposedHelpers.callMethod(transaction, "close"); }
                log("native foreground pin layers reconciled task=" + taskId);
            } catch (Throwable error) { log("native foreground pin layer release failed: " + error); }
        }
    }

    private static void installNativeFreeformTouchExclusion(ClassLoader cl) {
        try {
            Class<?> manager = XposedHelpers.findClass(
                    "com.android.server.wm.MiuiFreeFormManagerService", cl);
            Class<?> display = XposedHelpers.findClass("com.android.server.wm.DisplayContent", cl);
            XposedHelpers.findAndHookMethod(manager, "updateMiuiFreeformTouchExcludeRegion", display,
                    new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    sNativeTouchExclusionManager = p.thisObject;
                    p.setObjectExtra("mistepPreviousExcludeDisplay", sNativeTouchExclusionDisplay.get());
                    sNativeTouchExclusionDisplay.set(p.args[0]);
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Object previous = p.getObjectExtra("mistepPreviousExcludeDisplay");
                    if (previous == null) sNativeTouchExclusionDisplay.remove();
                    else sNativeTouchExclusionDisplay.set(previous);
                }
            });
            Class<?> window = XposedHelpers.findClass("com.android.server.wm.WindowState", cl);
            XposedHelpers.findAndHookMethod(window, "getTouchableRegion", android.graphics.Region.class,
                    new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Object currentDisplay = sNativeTouchExclusionDisplay.get();
                    if (currentDisplay == null || p.hasThrowable()) return;
                    ZoomTarget target = sZoomTarget;
                    if (target == null || !Thread.holdsLock(target.globalLock)) return;
                    NativeHostLayer state = sNativeFreeformHostLayers.get(p.thisObject);
                    try {
                        boolean sameSurfaceAndAnchor = state != null
                                && state.nativeAnchor != null
                                && state.nativeAnchor == sNativeFreeformLayerAnchor
                                && state.surface == XposedHelpers.callMethod(p.thisObject, "getSurfaceControl");
                        if (NativeFreeformPolicy.omitFromTouchExclusion(sZoomed,
                                currentDisplay == target.display
                                && currentDisplay == XposedHelpers.callMethod(p.thisObject, "getDisplayContent"),
                                state != null, sameSurfaceAndAnchor)) {
                            // Only OEM's exclusion-union scratch Region changes. Its ordinary
                            // InputDispatcher region and all other windows retain native behavior.
                            ((android.graphics.Region) p.args[0]).setEmpty();
                        }
                    } catch (Throwable error) { log("native touch exclusion skipped: " + error); }
                }
            });
            log("native touch exclusion follows scoped MiStep relative layers");
        } catch (Throwable error) { log("native touch exclusion hook unavailable: " + error); }
    }

    private static final class NativeHostLayer {
        final Object surface;
        int normalLayer;
        Object normalRelativeTo;
        Object nativeAnchor;
        int nativeLayer;

        NativeHostLayer(Object surface) { this.surface = surface; }
    }

    /** Amend WM's own layer transaction; never reparent or transform an OEM task. */
    private static void placeHostBelowNativeFreeforms(Object display, Object transaction) {
        boolean touchExclusionChanged = false;
        java.util.List<Object> hosts = new java.util.ArrayList<>();
        Object[] lowestFreeform = {null};
        Consumer<Object> pickHost = window -> {
            WindowManager.LayoutParams attrs = (WindowManager.LayoutParams)
                    XposedHelpers.getObjectField(window, "mAttrs");
            String title = String.valueOf(attrs.getTitle());
            boolean hostOverlay = ("MiStepHost".equals(title)
                    || "MiStepTransition".equals(title) || "MiStepMirrorLayer".equals(title)
                    || "MiStepClipboard".equals(title))
                    && attrs.type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
            // This status bar has been magnified into the main region. Keep it
            // with main chrome, not above an OEM freeform crossing that region.
            boolean mainStatusBar = sZoomed && attrs.type == 2000 && "StatusBar".equals(title);
            if (SYSTEMUI.equals(attrs.packageName) && (hostOverlay || mainStatusBar)
                    && Boolean.TRUE.equals(XposedHelpers.callMethod(window, "isVisible"))) hosts.add(window);
        };
        XposedHelpers.callMethod(display, "forAllWindows", pickHost, false);
        Consumer<Object> pickFreeform = task -> {
            if (!sZoomed || lowestFreeform[0] != null || (!Integer.valueOf(5).equals(
                    XposedHelpers.callMethod(task, "getWindowingMode"))
                    && !NativeFreeformHandoff.keepNativeTransform(task, false))
                    || XposedHelpers.callMethod(task, "getRootTask") != task
                    || !Boolean.TRUE.equals(XposedHelpers.callMethod(task, "isVisible"))
                    || !Boolean.TRUE.equals(XposedHelpers.callMethod(task, "isVisibleRequested"))) return;
            // Foreground pin retains WM visibility while Shell hides its canonical
            // surface. Relative children would otherwise disappear with that task.
            if (isNativeForegroundPin(task)) return;
            Object surface = XposedHelpers.callMethod(task, "getSurfaceControl");
            if (surface != null && Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid")))
                lowestFreeform[0] = surface;
        };
        XposedHelpers.callMethod(display, "forAllTasks", pickFreeform, false);
        if (sNativeFreeformLayerAnchor != lowestFreeform[0]) {
            // A newly excluded leaf does not undo a spec already on its shared ancestor.
            // Re-split that ancestor in this same WM transaction before showing freeform.
            if (sZoomed) ShellCompat.call(display, "reapplyMagnificationSpec", transaction);
            sNativeFreeformLayerAnchor = lowestFreeform[0];
            log("native freeform anchor changed present=" + (lowestFreeform[0] != null)
                    + " hostWindows=" + hosts.size());
            ZoomTarget target = sZoomTarget;
            if (target != null && target.display == display) target.handler.post(() -> {
                synchronized (target.globalLock) {
                    if (target == sZoomTarget)
                        applyGestureSurfacesLocked(target, sZoomScale, sZoomOffset, sZoomOffsetX);
                }
            });
        }

        java.util.Iterator<java.util.Map.Entry<Object, NativeHostLayer>> entries =
                sNativeFreeformHostLayers.entrySet().iterator();
        while (entries.hasNext()) {
            java.util.Map.Entry<Object, NativeHostLayer> entry = entries.next();
            Object host = entry.getKey();
            NativeHostLayer state = entry.getValue();
            if (XposedHelpers.callMethod(host, "getSurfaceControl") != state.surface
                    || !Boolean.TRUE.equals(XposedHelpers.callMethod(state.surface, "isValid"))) {
                entries.remove();
                touchExclusionChanged = true;
                continue;
            }
            if (lowestFreeform[0] != null && hosts.contains(host)) continue;
            rememberNativeHostNormalLayer(host, state);
            restoreNativeHostLayer(host, state, transaction);
            Object pending = XposedHelpers.callMethod(display, "getPendingTransaction");
            if (pending != transaction) restoreNativeHostLayer(host, state, pending);
            entries.remove();
            touchExclusionChanged = true;
        }
        if (lowestFreeform[0] != null) {
            for (Object host : hosts) {
                Object surface = XposedHelpers.callMethod(host, "getSurfaceControl");
                if (surface == null || !Boolean.TRUE.equals(
                        XposedHelpers.callMethod(surface, "isValid"))) continue;
                NativeHostLayer state = sNativeFreeformHostLayers.get(host);
                if (state == null || state.surface != surface) {
                    state = new NativeHostLayer(surface);
                    sNativeFreeformHostLayers.put(host, state);
                }
                rememberNativeHostNormalLayer(host, state);
                WindowManager.LayoutParams attrs = (WindowManager.LayoutParams)
                        XposedHelpers.getObjectField(host, "mAttrs");
                int layer = attrs.type == 2000 ? -5
                        : "MiStepClipboard".contentEquals(attrs.getTitle()) ? -1
                        : "MiStepTransition".contentEquals(attrs.getTitle()) ? -2
                        : "MiStepMirrorLayer".contentEquals(attrs.getTitle()) ? -3 : -4;
                if (state.nativeAnchor != lowestFreeform[0]) touchExclusionChanged = true;
                XposedHelpers.callMethod(host, "assignRelativeLayer", transaction,
                        lowestFreeform[0], layer, true);
                state.nativeAnchor = lowestFreeform[0];
                state.nativeLayer = layer;
            }
        }
        if (touchExclusionChanged && sNativeTouchExclusionManager != null) {
            try {
                XposedHelpers.callMethod(sNativeTouchExclusionManager,
                        "updateMiuiFreeformTouchExcludeRegion", display);
            } catch (Throwable error) { log("native touch exclusion refresh skipped: " + error); }
        }
    }

    private static void rememberNativeHostNormalLayer(Object host, NativeHostLayer state) {
        int currentLayer = XposedHelpers.getIntField(host, "mLastLayer");
        Object currentRelative = XposedHelpers.getObjectField(host, "mLastRelativeToLayer");
        if (state.nativeAnchor == null || currentRelative != state.nativeAnchor
                || currentLayer != state.nativeLayer) {
            state.normalLayer = currentLayer;
            state.normalRelativeTo = currentRelative;
        }
    }

    private static void restoreNativeHostLayer(Object host, NativeHostLayer state, Object transaction) {
        // assignLayer may return early while WM builds transition layers. Use its
        // SurfaceAnimator setter for our own window, preserving any animation leash.
        // Never change the OEM task's parent, layer, visibility or transform.
        if (state.normalRelativeTo == null) {
            XposedHelpers.callMethod(host, "setLayer", transaction, state.normalLayer);
        } else {
            XposedHelpers.callMethod(host, "setRelativeLayer", transaction,
                    state.normalRelativeTo, state.normalLayer);
        }
        XposedHelpers.setIntField(host, "mLastLayer", state.normalLayer);
        XposedHelpers.setObjectField(host, "mLastRelativeToLayer", state.normalRelativeTo);
    }

    private void installSideSystemBarPolicy(ClassLoader cl) {
        try {
            Class<?> windowState = XposedHelpers.findClass(
                    "com.android.server.wm.WindowState", cl);
            XposedBridge.hookAllMethods(windowState, "getSystemUiVisibility",
                    new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!sFullscreenRotationActive || !(p.getResult() instanceof Integer)) return;
                    try {
                        Object task = XposedHelpers.callMethod(p.thisObject, "getTask");
                        if (!isMiStepSideTask(task)) return;
                        int original = (Integer) p.getResult();
                        int visible = SystemBarVisibilityPolicy.forSideTask(original);
                        if (visible != original) p.setResult(visible);
                    } catch (Throwable error) {
                        log("side task system-bar policy skipped: " + error);
                    }
                }
            });
            XposedHelpers.findAndHookMethod(windowState, "canAffectSystemUiFlags", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!sZoomed || !Boolean.TRUE.equals(p.getResult())) return;
                    try {
                        if (XposedHelpers.callMethod(p.thisObject, "getDisplayContent") != sDisplayContent) return;
                        Object task = XposedHelpers.callMethod(p.thisObject, "getTask");
                        // TOP has its own bar-free viewport. Its unscaled landscape frame
                        // must not consume the main task's status-bar appearance region.
                        // This native predicate is only used by post-layout bar aggregation;
                        // TOP Activity/Window focus and native edge-back/IME stay independent.
                        if (sFullscreenRotationActive && MiStepSideRoleChange.isSide(task)
                                && MiStepDesktopLaunchBridge.ownsTopViewport(task)) {
                            p.setResult(Boolean.FALSE);
                            return;
                        }
                        Object lease = MiStepDesktopLaunchBridge.recentsLease(task);
                        if (lease != null && MiStepDesktopLaunchBridge.recentsLeaseAlive(lease))
                            p.setResult(Boolean.FALSE);
                    } catch (Throwable stale) { /* Preserve the native decision for unrelated windows. */ }
                }
            });
            log("side task fullscreen system-ui flags and leased TOP appearance isolated from main bars");
        } catch (Throwable error) {
            log("side task system-bar policy unavailable: " + error);
        }
    }

    private void installDesktopIconLaunchBridge(ClassLoader cl) {
        try {
            Class<?> atms = XposedHelpers.findClass(
                    "com.android.server.wm.ActivityTaskManagerService", cl);
            int hooked = 0;
            for (java.lang.reflect.Method method : atms.getDeclaredMethods()) {
                String name = method.getName();
                final boolean fromRecents = name.equals("startActivityFromRecents");
                if (!(fromRecents || name.equals("startActivity") || name.equals("startActivityAsUser")
                        || name.equals("startActivityAsUserWithFeature"))) continue;
                method.setAccessible(true);
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        boolean handled = fromRecents
                                ? MiStepDesktopLaunchBridge.beforeRecents((Context) sSystemContext, p.thisObject, p.args)
                                : MiStepDesktopLaunchBridge.before((Context) sSystemContext, p.thisObject, p.args,
                                        desktopLaunchUser(method, p.args));
                        if (handled) {
                            p.setObjectExtra("mistepHostLaunch", true);
                            p.setResult(2); // ActivityManager.START_TASK_TO_FRONT
                        }
                    }
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (fromRecents || Boolean.TRUE.equals(p.getObjectExtra("mistepHostLaunch"))) return;
                        if (p.getThrowable() != null) return;
                        Object result = p.getResult();
                        if (result instanceof Integer && (Integer) result < 0) return;
                        forwardDesktopIconLaunch(p.args, desktopLaunchUser(method, p.args));
                    }
                });
                hooked++;
            }
            log("desktop icon launch bridge hooked ATMS methods=" + hooked);
        } catch (Throwable error) {
            log("desktop icon launch bridge unavailable: " + error);
        }
    }

    private static volatile String sLastDesktopLaunchPackage;
    private static volatile int sLastDesktopLaunchUser = -1;
    private static volatile long sLastDesktopLaunchAt;

    private static int desktopLaunchUser(java.lang.reflect.Method method, Object[] args) {
        int callerUser = (Integer) XposedHelpers.callStaticMethod(android.os.UserHandle.class,
                "getUserId", android.os.Binder.getCallingUid());
        return DesktopIconLaunchPolicy.launchUser(method.getName(), method.getParameterTypes(), args, callerUser);
    }

    private static void forwardDesktopIconLaunch(Object[] args, int launchUser) {
        if (args == null || launchUser < 0) return;
        String callerPackage = null;
        android.content.Intent launch = null;
        for (Object arg : args) {
            if (arg instanceof String && HomePackages.isHome((String) arg)) {
                callerPackage = (String) arg;
            } else if (arg instanceof android.content.Intent) {
                launch = (android.content.Intent) arg;
            }
        }
        String pkg = DesktopIconLaunchPolicy.packageForLauncherEntry(
                callerPackage,
                launch == null ? null : launch.getAction(),
                launch != null && launch.hasCategory(android.content.Intent.CATEGORY_LAUNCHER),
                launch == null || launch.getComponent() == null
                        ? null : launch.getComponent().getPackageName());
        if (pkg == null) return;
        long now = android.os.SystemClock.uptimeMillis();
        synchronized (HostEntry.class) {
            if (pkg.equals(sLastDesktopLaunchPackage) && launchUser == sLastDesktopLaunchUser
                    && now - sLastDesktopLaunchAt < 350L) return;
            sLastDesktopLaunchPackage = pkg;
            sLastDesktopLaunchUser = launchUser;
            sLastDesktopLaunchAt = now;
        }
        try {
            Context context = (Context) sSystemContext;
            if (context == null) return;
            android.content.Intent signal = new android.content.Intent(DESKTOP_ICON_LAUNCH_ACTION)
                    .setPackage(SYSTEMUI)
                    .putExtra("package", pkg).putExtra("userId", launchUser)
                    .putExtra("component", launch.getComponent());
            context.sendBroadcast(signal);
            log("desktop icon launch forwarded package=" + pkg + " user=" + launchUser);
        } catch (Throwable error) {
            log("desktop icon launch forward failed: " + error);
        }
    }

    private boolean isSystemRotationLocked(Object display) {
        try {
            Object displayRotation = XposedHelpers.getObjectField(display, "mDisplayRotation");
            try {
                // The target's native getter reads ACCELEROMETER_ROTATION for USER_CURRENT,
                // including the active HyperOS profile/display policy.
                return Boolean.TRUE.equals(XposedHelpers.callMethod(
                        displayRotation, "isRotationFrozen"));
            } catch (Throwable ignored) { }
            try {
                return Integer.valueOf(1).equals(XposedHelpers.callMethod(
                        displayRotation, "getUserRotationMode"));
            } catch (Throwable ignored) { }
        } catch (Throwable error) {
            log("fixed rotation mode lookup unavailable: " + error);
        }
        try {
            Context context = (Context) sSystemContext;
            if (context != null) {
                return Integer.valueOf(0).equals(XposedHelpers.callStaticMethod(
                        android.provider.Settings.System.class, "getIntForUser",
                        context.getContentResolver(),
                        android.provider.Settings.System.ACCELEROMETER_ROTATION, 0, -2));
            }
        } catch (Throwable error) {
            log("fixed rotation setting lookup unavailable: " + error);
        }
        // Do not turn an unavailable policy query into permission to use a sensor.
        return true;
    }

    private void beginFixedMainRotationLocked(Object display) {
        if (sFullscreenRotationActive || display == null) return;
        sTaskWindowStates.clear();
        // Capture the application's real direction before the workspace's portrait
        // configuration can overwrite it, including manual fullscreen video under lock.
        captureTaskWindowState(display, XposedHelpers.callMethod(display, "topRunningActivity"),
                "before-workspace-portrait");
        releaseAllTaskRotationsLocked("new Mi Step session");
        ++inactiveRotationCleanupEpoch;
        sHeldDisplayRotation = workspaceDisplayRotation(display);
        sFullscreenRotationActive = true;
        log("fixed rotation active; Mi Step display held at workspace rotation "
                + sHeldDisplayRotation);
        recomputeDisplayOrientationLocked(display, "enter Mi Step");
    }

    private void endFixedMainRotationLocked(Object display) {
        sTopSystemBars.clear();
        sMainImeProcessConfiguration.clear(HostEntry::log);
        sInteractiveImeViewport.clear(HostEntry::log);
        sMainSystemUiRotation.clear(HostEntry::log);
        publishMainUiConfiguration(null);
        if (!sFullscreenRotationActive) {
            sMainStatusBarClip.clear(HostEntry::log);
            releaseAllTaskRotationsLocked("inactive cleanup");
            queueInactiveRotationCleanupLocked(display);
            return;
        }
        sFullscreenRotationActive = false;
        releaseAllTaskRotationsLocked("host exit");
        queueInactiveRotationCleanupLocked(display);
        sMainStatusBarClip.clear(HostEntry::log);
        recomputeDisplayOrientationLocked(display, "exit Mi Step");
    }

    private int workspaceDisplayRotation(Object display) {
        try {
            Object info = XposedHelpers.callMethod(display, "getDisplayInfo");
            boolean tablet = WorkspaceDisplayPolicy.isTablet(
                    XposedHelpers.getIntField(info, "logicalWidth"),
                    XposedHelpers.getIntField(info, "logicalHeight"),
                    XposedHelpers.getIntField(info, "logicalDensityDpi"));
            Object rotation = XposedHelpers.getObjectField(display, "mDisplayRotation");
            return WorkspaceDisplayPolicy.rotation(tablet,
                    (Integer) XposedHelpers.callMethod(rotation, "getRotation"));
        } catch (Throwable unavailable) {
            log("workspace display classification unavailable; use portrait: " + unavailable);
            return FullscreenRotationPolicy.portraitDisplayRotation();
        }
    }

    private void recomputeDisplayOrientationLocked(Object display, String reason) {
        try {
            boolean changed = Boolean.TRUE.equals(XposedHelpers.callMethod(
                    display, "updateOrientation"));
            Object displayRotation = XposedHelpers.getObjectField(display, "mDisplayRotation");
            // updateOrientation alone can early-return when the top app has not changed.
            // Re-run WM's regular rotation pipeline, including when entering from landscape.
            changed |= Boolean.TRUE.equals(XposedHelpers.callMethod(
                    displayRotation, "updateRotationUnchecked", true));
            if (changed) {
                XposedHelpers.callMethod(display, "sendNewConfiguration");
            }
        } catch (Throwable error) {
            log("fixed rotation: orientation refresh unavailable on " + reason + ": " + error);
        }
    }

    private void applyDisplayZoomLocked(ZoomTarget target, float scale,
            float offsetY, float offsetX) throws Throwable {
        applyDisplayZoomLocked(target, scale, offsetY, offsetX, null);
    }

    private void applyDisplayZoomLocked(ZoomTarget target, float scale,
            float offsetY, float offsetX, ZoomCommit commit) throws Throwable {
        applyDisplayZoomLocked(target, scale, offsetY, offsetX, commit, false);
    }

    private void applyDisplayZoomLocked(ZoomTarget target, float scale,
            float offsetY, float offsetX, ZoomCommit commit, boolean nativeVisibility) throws Throwable {
        if ((!nativeVisibility && Looper.myLooper() != target.handler.getLooper()) || !Thread.holdsLock(target.globalLock)) {
            throw new IllegalStateException("zoom requires the WMS handler and its global lock");
        }
        if (sZoomTarget != target || sDisplayContent != target.display) return;
        // Delayed client writes and animation frames cannot resize native keyguard/AOD.
        // Native clear or a separately authenticated, drawn Host handoff releases it.
        if (sKeyguardZoom.blocked()) { scale = 1f; offsetY = 0f; offsetX = 0f; }
        Object dc = target.display;
        Class<?> specCls = XposedHelpers.findClass("android.view.MagnificationSpec",
                dc.getClass().getClassLoader());
        // The target's no-arg constructor is the already verified path; obtain() is absent.
        java.lang.reflect.Constructor<?> ctor = specCls.getDeclaredConstructor();
        ctor.setAccessible(true);
        Object spec = ctor.newInstance();
        XposedHelpers.setFloatField(spec, "scale", scale);
        XposedHelpers.setFloatField(spec, "offsetX", offsetX);
        XposedHelpers.setFloatField(spec, "offsetY", offsetY);
        boolean previous = sZoomed;
        boolean rotationWasActive = sFullscreenRotationActive;
        int previousLandscapeState = sNativeLandscapeState;
        sNativeLandscapeState = NativeLandscapePolicy.onZoom(
                sNativeLandscapeState, scale);
        // Rotation refresh can synchronously call back into activity orientation.
        // Publish the incoming workspace state before it runs, so entering from a
        // fullscreen landscape app cannot request native-fullscreen suspension.
        sZoomed = scale != 1f;
        if(sZoomed && !previous) {
            topWorkspaceGeneration++;
            // 模块进程可能被系统杀过重建：进入工作区时幂等补注一次端点。
            retryBridgeRegistrations(sWmsContext);
        }
        try {
            if (sZoomed) beginFixedMainRotationLocked(dc);
            else endFixedMainRotationLocked(dc);
            if (commit != null) {
                Object pending = XposedHelpers.callMethod(dc, "getPendingTransaction");
                commit.transactionId = MiStepTransactionCommit.transactionId(pending);
                if (commit.transactionId == 0L) throw new IllegalStateException("missing WMS transaction id");
                Runnable callback = () -> {
                    boolean exact;
                    try {
                        synchronized (target.globalLock) {
                            Object actual = XposedHelpers.getObjectField(dc, "mMagnificationSpec");
                            commit.actualScale = actual == null ? 1f : XposedHelpers.getFloatField(actual, "scale");
                            commit.actualX = actual == null ? 0f : XposedHelpers.getFloatField(actual, "offsetX");
                            commit.actualY = actual == null ? 0f : XposedHelpers.getFloatField(actual, "offsetY");
                            exact = commit.applied && target == sZoomTarget
                                    && sLiveZoomCommit == commit
                                    && commit.zoom.sameTuple(commit.actualScale, commit.actualX, commit.actualY)
                                    && commit.zoom.sameTuple(sZoomScale, sZoomOffsetX, sZoomOffset);
                        }
                        commit.finish(exact, exact ? null : "zoom changed before commit acknowledgement");
                    } catch (Throwable failure) {
                        commit.finish(false, "WMS applied-spec read failed");
                    }
                };
                java.util.concurrent.Executor executor = runnable -> target.handler.post(runnable);
                MiStepTransactionCommit.add(pending, executor, callback);
            }
            sApplyingOwnMagnificationSpec.set(Boolean.TRUE);
            try {
                XposedHelpers.callMethod(dc, "applyMagnificationSpec", spec);
            } finally {
                sApplyingOwnMagnificationSpec.remove();
            }
        } catch (Throwable error) {
            sZoomed = previous;
            sNativeLandscapeState = previousLandscapeState;
            if (!rotationWasActive) endFixedMainRotationLocked(dc);
            throw error;
        }
        sZoomScale = scale;
        sZoomOffset = offsetY;
        sZoomOffsetX = offsetX;
        if (previous != sZoomed) MiStepWallpaperScale.refresh(dc);
        if (commit != null) commit.applied = true;
        // An already visible OEM freeform need not trigger assignChildLayers
        // when only magnification changes. Reconcile at the zoom boundary too,
        // in the same WM transaction, so host input/chrome cannot cover it.
        if (previous != sZoomed || scale == 1f) {
            placeHostBelowNativeFreeforms(dc,
                    XposedHelpers.callMethod(dc, "getPendingTransaction"));
        }
        if (scale == 1f) {
            restoreExitedMagnificationLocked(target);
        }
        MiStepRecentsInput.geometryChanged(XposedHelpers.callMethod(dc, "getPendingTransaction"),
                scale, offsetY, offsetX);
        Rect rawDisplayBounds = (Rect) XposedHelpers.callMethod(dc, "getBounds");
        int rawDisplayRotation = (Integer) XposedHelpers.callMethod(dc, "getRotation");
        NativeRawInputBridge.update(scale, offsetY, offsetX,
                rawDisplayBounds.width(), rawDisplayBounds.height(), rawDisplayRotation);
        applyGestureSurfacesLocked(target, scale, offsetY, offsetX);

        // 清掉历史版本遗留的固定 1080x2460 显示裁剪（R2 时代的调试代码）：在 17PM 上会把
        // 窗口层裁成 1080x2460，右侧 120px、底部 148px 变成黑边。每次应用 spec 都显式清空，
        // 能自愈旧版本残留；不再主动设置任何 crop。
        Object crop = null;
        try {
            Object layer = XposedHelpers.callMethod(dc, "getWindowingLayer");
            if (layer != null && Boolean.TRUE.equals(XposedHelpers.callMethod(layer, "isValid"))) {
                crop = Class.forName("android.view.SurfaceControl$Transaction")
                        .getDeclaredConstructor().newInstance();
                XposedHelpers.callMethod(crop, "setWindowCrop", layer, (Object) null);
                XposedHelpers.callMethod(crop, "apply");
            }
        } catch (Throwable failure) {
            log("display crop clear unavailable: " + failure);
        } finally {
            if (crop != null) {
                try { XposedHelpers.callMethod(crop, "close"); } catch (Throwable ignored) {}
            }
        }
        // supplies the same matrix and inverse input mapping as the main app windows.
        if (!sZoomFrameApply) {
            log("WM zoom applied scale=" + scale + " offsetY=" + offsetY
                    + " offsetX=" + offsetX
                    + " thread=" + Thread.currentThread().getName() + " globalLock=true");
        }
    }

    /**
     * 整屏缩放动画：从当前生效 spec 插值到目标 spec，每帧仍在 WMS.mH 上、
     * 持真实 mGlobalLock 应用（与静态缩放同一路径）。R2 的 ZoomAnimController
     * 也用 ValueAnimator + PathInterpolator(0.34,0.69,0.1,1.0) 在 WMS 动画线程上
     * 逐帧写 applyZoomedMatrixSmt；这里沿用同一曲线与时长语义。
     *
     * POC 边界：本批只验证“逐帧整屏缩放”在目标机是否平滑、无崩溃；尚未接入
     * 主副交换动画，也不与宿主桥接动画同步。
     */
    private void startZoomAnimation(ZoomTarget target, ZoomAnimCommand.Plan plan, String key) {
        if (target == null || plan == null || key == null) return;
        if (sZoomTarget != target) return;
        if (Looper.myLooper() != target.handler.getLooper()) {
            log("zoom animation rejected off the WM handler");
            return;
        }
        if (key.equals(sZoomAnimKey)) return; // 同一命令内容只播放一次
        cancelZoomAnimation(target);
        sZoomAnimKey = key;
        final float fromScale = sZoomScale;
        final float fromY = sZoomOffset;
        final float fromX = sZoomOffsetX;
        if (Math.abs(fromScale - plan.scale) < 0.0005f
                && Math.abs(fromY - plan.offsetY) < 0.5f
                && Math.abs(fromX - plan.offsetX) < 0.5f) {
            log("zoom animation skipped; already at target " + plan.describe());
            return;
        }
        // 动画会改变真实 state；让调度器丢弃旧的 lastAttempt，避免之后“恢复原值”被当成重复请求吞掉。
        target.dispatch.invalidateLastAttempt();
        if (zoomAnimInterpolator == null) {
            zoomAnimInterpolator = new PathInterpolator(0.34f, 0.69f, 0.1f, 1.0f);
        }
        final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(plan.durationMs);
        animator.setInterpolator(zoomAnimInterpolator);
        animator.addUpdateListener(animation -> {
            if (sZoomAnimator != animator || sZoomTarget != target) return;
            float fraction = (Float) animation.getAnimatedValue();
            float[] state = ZoomAnimCommand.stateAt(fromScale, fromY, fromX, plan, fraction);
            sZoomFrameApply = true;
            try {
                synchronized (target.globalLock) {
                    if (sZoomTarget != target) return;
                    applyDisplayZoomLocked(target, state[0], state[1], state[2]);
                }
            } catch (Throwable error) {
                log("zoom animation frame stopped: " + error);
                cancelZoomAnimation(target);
            } finally {
                sZoomFrameApply = false;
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (sZoomAnimator != animator) return; // 已被更新的普通请求取消
                sZoomAnimator = null;
                sZoomFrameApply = false;
                try {
                    synchronized (target.globalLock) {
                        if (sZoomTarget == target) {
                            applyDisplayZoomLocked(target, plan.scale, plan.offsetY, plan.offsetX);
                        }
                    }
                } catch (Throwable error) {
                    log("zoom animation final apply failed: " + error);
                }
                log("zoom animation finished " + plan.describe());
            }
        });
        sZoomAnimator = animator;
        if (plan.startUptimeMs > 0L) animator.setStartDelay(Math.max(0L,
                Math.min(1000L, plan.startUptimeMs - android.os.SystemClock.uptimeMillis())));
        animator.start();
        if (plan.startUptimeMs > 0L && android.os.SystemClock.uptimeMillis() > plan.startUptimeMs)
            animator.setCurrentPlayTime(Math.min(plan.durationMs,
                    android.os.SystemClock.uptimeMillis() - plan.startUptimeMs));
        log("zoom animation started from scale=" + fromScale + " y=" + fromY + " x=" + fromX
                + " -> " + plan.describe());
    }

    /** 只能在 WM handler 上取消；其它线程转发过去，不做 inline 调用。 */
    void cancelZoomAnimation(ZoomTarget target) {
        ValueAnimator animator = sZoomAnimator;
        if (animator == null) return;
        if (target != null && Looper.myLooper() != target.handler.getLooper()) {
            target.handler.post(() -> cancelZoomAnimation(target));
            return;
        }
        sZoomAnimator = null;
        sZoomFrameApply = false;
        try { animator.cancel(); } catch (Throwable ignored) {}
        log("zoom animation cancelled");
    }

    private static void applyGestureSurfacesLocked(ZoomTarget target, float scale,
            float offsetY, float offsetX) {
        if (Looper.myLooper() != target.handler.getLooper() || !Thread.holdsLock(target.globalLock)) return;
        Object tx = null;
        try {
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            int count = 0;
            synchronized (sGestureSurfaces) {
                java.util.Iterator<Object> it = sGestureSurfaces.keySet().iterator();
                while (it.hasNext()) {
                    Object surface = it.next();
                    if (surface == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"))) {
                        it.remove();
                        continue;
                    }
                    // Its InputWindowHandle uses replaceTouchableRegionWithCrop(null).
                    // Navigation and native freeform spies use the task's logical display space.
                    Rect bounds = (Rect) XposedHelpers.callMethod(target.display, "getBounds");
                    float monitorScale = NativeFreeformPolicy.gestureScale(
                            sNativeFreeformLayerAnchor != null, sGestureSurfaces.get(surface), scale);
                    float x = monitorScale == 1f ? 0f : offsetX;
                    float y = monitorScale == 1f ? 0f : offsetY;
                    Rect crop = monitorScale == 1f ? null : new Rect(0, 0, bounds.width(), bounds.height());
                    XposedHelpers.callMethod(tx, "setCrop", surface, crop);
                    XposedHelpers.callMethod(tx, "setMatrix", surface, monitorScale, 0f, 0f, monitorScale);
                    XposedHelpers.callMethod(tx, "setPosition", surface, x, y);
                    count++;
                }
            }
            if (count > 0) {
                XposedHelpers.callMethod(tx, "apply");
                if (!sZoomFrameApply) {
                    log("gesture geometry scale=" + scale + " offset=" + offsetX + "," + offsetY
                            + " monitors=" + count);
                }
            }
        } catch (Throwable error) { log("navigation input transform stopped: " + error); }
        finally { if (tx != null) try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {} }
    }

    private void hookApplication(ClassLoader cl) {
        try {
            Class<?> c = XposedHelpers.findClass("com.android.systemui.SystemUIService", cl);
            XposedBridge.hookAllMethods(c, "onCreate", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object self = param.thisObject;
                    if (self instanceof Context) {
                        sContext = (Context) self;
                        RuntimeDiagnosticEvents.initialize(sContext, false);
                        MiStepClipboard.start(sContext);
                        MiStepSystemActions.start(sContext, cl);
                        MiStepWarmup.start(sContext, cl);
                        log("captured Context -> " + sContext);
                        scheduleStart();
                    }
                }
            });
            log("hooked SystemUIService#onCreate");
        } catch (Throwable t) {
            log("could not hook SystemUIService: " + t);
        }
    }

    private void hookBackGestureDiagnostics(ClassLoader cl) {
        try {
            Class<?> receiver = XposedHelpers.findClass(
                    "com.android.systemui.navigationbar.gestural.DisplayBackGestureHandlerImpl$inputEventReceiver$1", cl);
            XposedBridge.hookAllMethods(receiver, "onInputEvent", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args.length == 1 && p.args[0] instanceof android.view.MotionEvent)
                        logBackEvent("DisplayBackGestureHandler", (android.view.MotionEvent) p.args[0]);
                }
            });
            log("DisplayBackGestureHandler input diagnostics installed");
        } catch (Throwable error) {
            log("DisplayBackGestureHandler input diagnostics unavailable: " + error);
        }
        try {
            Class<?> panel = XposedHelpers.findClass(
                    "com.android.systemui.navigationbar.gestural.BackPanelController", cl);
            XposedBridge.hookAllMethods(panel, "onMotionEvent", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args.length == 1 && p.args[0] instanceof android.view.MotionEvent)
                        logBackEvent("BackPanelController", (android.view.MotionEvent) p.args[0]);
                }
            });
            log("BackPanelController input diagnostics installed");
        } catch (Throwable error) {
            log("BackPanelController input diagnostics unavailable: " + error);
        }
    }

    /**
     * MIUI computes the app open/close animation rectangle before SurfaceControl playback.
     * Keep that temporary visual rectangle inside Mi Step's main pane; task bounds and the
     * normal full-screen launcher animation are left untouched.
     */
    private void hookTransitionBounds(ClassLoader cl) {
        // Native windows now share the main parent coordinate system.
        // Physical/main conversion and pre-return position suppression are unnecessary.
        try {
            Class<?> util = XposedHelpers.findClass(
                    "com.android.wm.shell.common.transition.MiuiTransitionHandlerUtil", cl);
            XposedBridge.hookAllMethods(util, "getAnimBounds", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    Object result = param.getResult();
                    Rect main = MiStepHost.activeMainBounds();
                    if (!(result instanceof Rect) || main == null || param.args == null
                            || param.args.length < 2
                            || !MiStepHost.shouldClampAnimationBounds(
                                    param.args[0], param.args[1])) return;
                    Rect original = (Rect) result;
                    Rect clipped = TransitionBounds.clamp(original, main);
                    if (clipped == original || clipped.equals(original)) return;
                    param.setResult(clipped);
                    log("transition animation clipped " + original + " -> " + clipped
                            + " main=" + main);
                }
            });
            log("MIUI transition animation bounds clamped to active main pane");
        } catch (Throwable error) {
            log("transition animation clamp unavailable: " + error);
        }

    }


    private static void logBackEvent(String source, android.view.MotionEvent event) {
        int action = event.getActionMasked();
        if (action != android.view.MotionEvent.ACTION_DOWN
                && action != android.view.MotionEvent.ACTION_UP
                && action != android.view.MotionEvent.ACTION_CANCEL) return;
        int display = -1;
        try { display = (Integer) XposedHelpers.callMethod(event, "getDisplayId"); }
        catch (Throwable ignored) {}
        log("back event source=" + source + " action=" + action + " display=" + display
                + " local=" + event.getX() + "," + event.getY()
                + " raw=" + event.getRawX() + "," + event.getRawY()
                + " hostZoom=" + sHostZoomed);
    }

    private void hookRecentsWallpaper(ClassLoader cl) {
        try {
            Class<?> util = ShellCompat.transitionUtil(cl);
            XposedBridge.hookAllMethods(util, "newTarget", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || p.getResult() == null) return;
                    int offset = MiStepRecentsWallpaper.argumentOffset(p.args);
                    if (offset < 0) return;
                    try {
                        if (MiStepRecentsWallpaper.stage(p.args[2 + offset], p.args[0],
                                XposedHelpers.getObjectField(p.getResult(), "leash"), p.args[3 + offset],
                                MiStepHost.activeMainTransform(), MiStepHost.activeMainBounds(),
                                (java.util.Map) p.args[4 + offset]))
                            log("Recents wallpaper capture fill staged behind workspace wallpaper");
                    } catch (Throwable error) {
                        log("Recents wallpaper capture unchanged: " + error);
                    }
                }
            });
        } catch (Throwable error) { log("Recents wallpaper hook unavailable: " + error); }
    }

    private void hookShellProviders(ClassLoader cl) {
        int sdk = android.os.Build.VERSION.SDK_INT;
        if (sdk == 33) hookShellConstructors(cl, "com.android.wm.shell.");
        else if (sdk == 34) hookShellConstructors(cl, "com.android.wm.shell.taskview.");
        Class<?> module;
        try {
            module = XposedHelpers.findClass("com.android.wm.shell.dagger.WMShellBaseModule", cl);
        } catch (Throwable t) {
            log("WMShellBaseModule not found");
            return;
        }
        int hooked = 0;
        for (final Method m : module.getDeclaredMethods()) {
            if (!m.getReturnType().getName().contains("TaskView")
                    && !m.getName().startsWith("provideTaskView")
                    && !m.getName().equals("provideRootTaskDisplayAreaOrganizer")) {
                continue;
            }
            try {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Object r = param.getResult();
                        String n = m.getName();
                        if ("provideRootTaskDisplayAreaOrganizer".equals(n)) {
                            ShellCompat.rootTaskDisplayArea = r;
                        } else if ("provideTaskViewTransitions".equals(n)) {
                            sTaskViewTransitions = r;
                        } else if ("provideTaskViewFactoryController".equals(n)) {
                            Object[] args = param.args;
                            if (args != null && args.length > 1 && args[1] instanceof Executor) {
                                sShellExecutor = (Executor) args[1];
                                log("captured ShellExecutor -> " + sShellExecutor);
                            }
                            if (!param.hasThrowable() && r != null && args != null && args.length > 2
                                    && m.getParameterTypes()[0].getName().equals("com.android.wm.shell.ShellTaskOrganizer")
                                    && m.getParameterTypes()[2].getName().equals("com.android.wm.shell.common.SyncTransactionQueue")
                                    && !MiStepSyncPreparation.bindProvider(args[0], args[2]))
                                log("native TaskView sync queue binding rejected");
                        } else if ("provideTaskViewFactory".equals(n) && r instanceof Optional) {
                            sTaskViewFactory = ((Optional<?>) r).orElse(null);
                            log("captured TaskViewFactory -> " + sTaskViewFactory);
                        }
                    }
                });
                hooked++;
            } catch (Throwable t) {
                log("hook failed for " + m.getName() + ": " + t);
            }
        }
        log("provider hooks installed: " + hooked);
    }

    private void hookShellConstructors(ClassLoader cl, String taskViewPackage) {
        // 旧版 Shell 使用不同包名。构造回调只借用原有 organizer 和工厂。
        String transitionsClass = taskViewPackage + "TaskViewTransitions";
        hookShellConstructor(cl, taskViewPackage + "TaskViewFactoryController", param -> {
            Object organizer = null, queue = null, transitions = null;
            Executor executor = null;
            Class<?>[] types = ((java.lang.reflect.Constructor<?>) param.method).getParameterTypes();
            for (int i = 0; i < types.length; i++) {
                String name = types[i].getName();
                if ("com.android.wm.shell.ShellTaskOrganizer".equals(name)) organizer = param.args[i];
                else if ("com.android.wm.shell.common.SyncTransactionQueue".equals(name)) queue = param.args[i];
                else if (transitionsClass.equals(name)) transitions = param.args[i];
                else if (Executor.class.isAssignableFrom(types[i])) executor = (Executor) param.args[i];
            }
            if (organizer == null || queue == null || executor == null || transitions == null) return;
            synchronized (HostEntry.class) {
                if (sTaskViewFactory != null) return;
                Object factory = null;
                try { factory = XposedHelpers.getObjectField(param.thisObject, "mImpl"); }
                catch (NoSuchFieldError absent) { }
                if (factory == null && ShellCompat.hasMethod(param.thisObject.getClass(), "asTaskViewFactory", 0))
                    factory = XposedHelpers.callMethod(param.thisObject, "asTaskViewFactory");
                if (factory instanceof Optional<?> optional) factory = optional.orElse(null);
                if (factory == null || !MiStepSyncPreparation.bindProvider(organizer, queue)) return;
                if (sShellExecutor == null) sShellExecutor = executor;
                if (sTaskViewTransitions == null) sTaskViewTransitions = transitions;
                sTaskViewFactory = factory;
                log("captured native TaskViewFactory from constructor");
            }
        });
        hookShellConstructor(cl, transitionsClass, param -> {
            synchronized (HostEntry.class) {
                if (sTaskViewTransitions == null) sTaskViewTransitions = param.thisObject;
            }
        });
        hookShellConstructor(cl, "com.android.wm.shell.RootTaskDisplayAreaOrganizer", param -> {
            synchronized (HostEntry.class) {
                if (ShellCompat.rootTaskDisplayArea == null) ShellCompat.rootTaskDisplayArea = param.thisObject;
            }
        });
    }

    private void hookShellConstructor(ClassLoader cl, String name,
            java.util.function.Consumer<XC_MethodHook.MethodHookParam> capture) {
        try {
            Class<?> type = XposedHelpers.findClassIfExists(name, cl);
            if (type == null) return;
            XposedBridge.hookAllConstructors(type, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable()) return;
                    try { capture.accept(param); }
                    catch (RuntimeException | LinkageError error) {
                        log("Shell constructor capture failed for " + name + ": " + error);
                    }
                }
            });
        } catch (RuntimeException | LinkageError error) {
            log("Shell constructor hook unavailable for " + name + ": " + error);
        }
    }

    private void scheduleStart() {
        if (sStarted) {
            return;
        }
        sStarted = true;
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                // 紧急停止阀：只要这个文件存在就什么都不做。
                if (new java.io.File("/data/system/mistep-halt").exists()) {
                    log("halt marker present -> skipping test");
                    return;
                }
                // 一次性自锁：本次安装只允许尝试启动一次。
                // 死在启动这Mi Step会让 SystemUI 崩溃重启，而重启后模块会再次运行；
                // 没有这道锁就会形成崩溃循环（LSPosed 安全模式是外部兜底，不该依赖）。
                // 锁文件放在 SystemUI 自己的数据目录，跨进程重启依然有效。
                log("capabilities: factory=" + sTaskViewFactory
                        + " executor=" + sShellExecutor + " transitions=" + sTaskViewTransitions);
                if (sTaskViewFactory == null || sShellExecutor == null || sTaskViewTransitions == null) {
                    log("missing capability, abort");
                    return;
                }
                String blocker = ShellCompat.transitionWorkspaceBlocker(sContext.getClassLoader());
                if (blocker != null) {
                    log("workspace unavailable: " + blocker);
                    return;
                }
                // v1.2.1：不再用一次性自锁挡触发器（重启后"呼不出/退不出"的根源）。
                // 触发器本身是热区+广播，安全；真正危险的是早期自动启动应用，已删除。
                installTriggers();
            }
        }, LAUNCH_DELAY_MS);
    }

    private static void installRetainedWorkspaceWakeHooks(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.android.systemui.keyguard.KeyguardLifecyclesDispatcher$KeyguardLifecycleHandler",
                    cl, "handleMessage", android.os.Message.class, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            int event = ((android.os.Message) param.args[0]).what;
                            // Native SCREEN_TURNING_ON and STARTED_WAKING_UP precede
                            // SCREEN_ON broadcasts and the first visible desktop frame.
                            if (event == 0 || event == 4) MiStepHost.onNativeWake();
                        }
                    });
            log("retained workspace native wake hook armed");
        } catch (Throwable unavailable) {
            log("retained workspace native wake hook unavailable: " + unavailable);
        }
        try {
            XposedHelpers.findAndHookMethod(
                    "com.android.systemui.statusbar.phone.StatusBarKeyguardViewManager",
                    cl, "hide", long.class, long.class, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            MiStepHost.onNativeWake();
                        }
                    });
            log("retained workspace native unlock hook armed");
        } catch (Throwable unavailable) {
            log("retained workspace native unlock hook unavailable: " + unavailable);
        }
    }

    /** v0.7.0：角部热区 + 广播触发；首次触发再启动宿主，之后切换显示。 */
    private void installTriggers() {
        final Runnable toggle = new Runnable() {
            @Override
            public void run() {
                if (!MiStepEntryGuard.canOpen(sContext)) return;
                try {
                    MiStepHost.toggleOrStart(sContext, sShellExecutor, sTaskViewFactory, sTaskViewTransitions);
                } catch (Throwable t) {
                    log("toggle FAILED: " + t);
                    XposedBridge.log(t);
                }
            }
        };
        HotZoneGesture.install(sContext, toggle);
        try {
            android.content.BroadcastReceiver receiver = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(android.content.Context context, android.content.Intent intent) {
                    String action = intent.getAction();
                    if ("com.jiusis.mistep.DEBUG".equals(action)) {
                        handleDebugBroadcast(intent);
                        return;
                    }
                    if (MiStepHost.LANDSCAPE_MODE_ACTION.equals(action)) {
                        MiStepHost.onLandscapeMode(intent.getBooleanExtra("fullscreen", false));
                        return;
                    }
                    if(MiStepHost.TOP_TASK_STATE_ACTION.equals(action)) {
                        MiStepHost.onTopTaskState(intent);return;
                    }
                    log("broadcast " + action + " -> toggle");
                    toggle.run();
                }
            };
            android.content.IntentFilter filter = new android.content.IntentFilter();
            filter.addAction("com.jiusis.mistep.TOGGLE");
            filter.addAction("com.jiusis.mistep.DEBUG");
            filter.addAction(MiStepHost.LANDSCAPE_MODE_ACTION);
            filter.addAction(MiStepHost.TOP_TASK_STATE_ACTION);
            sContext.registerReceiver(receiver, filter, android.Manifest.permission.WRITE_SECURE_SETTINGS,
                    null, android.content.Context.RECEIVER_EXPORTED);
            log("broadcast trigger armed: TOGGLE / DEBUG");
        } catch (Throwable t) {
            log("broadcast trigger failed: " + t);
        }
        try {
            // 供桌面图标与状态栏磁贴使用的独立通道，仅放行同签名 MiStep 应用（CONTROL_WORKSPACE）。
            final Handler mainHandler = new Handler(Looper.getMainLooper());
            android.content.BroadcastReceiver appToggleReceiver = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(android.content.Context context, android.content.Intent intent) {
                    setResultCode(android.app.Activity.RESULT_OK);
                    boolean fromTile = intent != null
                            && intent.getBooleanExtra(EntryPortalPolicy.EXTRA_FROM_TILE, false);
                    boolean fromLauncher = intent != null
                            && intent.getBooleanExtra(EntryPortalPolicy.EXTRA_FROM_LAUNCHER, false);
                    log("app portal toggle received fromTile=" + fromTile + " fromLauncher=" + fromLauncher);
                    if (fromTile) {
                        collapseStatusBarPanelsForPortal(sContext);
                    }
                    long delayMs = EntryPortalPolicy.toggleDelayMs(fromTile, fromLauncher);
                    if (delayMs > 0L) {
                        mainHandler.postDelayed(toggle, delayMs);
                    } else {
                        mainHandler.post(toggle);
                    }
                }
            };
            android.content.IntentFilter appToggleFilter =
                    new android.content.IntentFilter(EntryPortalPolicy.ACTION_APP_TOGGLE);
            sContext.registerReceiver(appToggleReceiver, appToggleFilter,
                    EntryPortalPolicy.CONTROL_PERMISSION, null, android.content.Context.RECEIVER_EXPORTED);
            log("app portal toggle trigger armed: " + EntryPortalPolicy.ACTION_APP_TOGGLE);
        } catch (Throwable t) {
            log("app portal toggle trigger failed: " + t);
        }
        try {
            android.content.BroadcastReceiver screenReceiver = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(android.content.Context context, android.content.Intent intent) {
                    if (android.content.Intent.ACTION_CLOSE_SYSTEM_DIALOGS.equals(intent.getAction())) {
                        String reason = intent.getStringExtra("reason");
                        log("native system dialogs close reason=" + reason);
                        // HyperOS 2/3/4 导航事件（含 homekey/fs_gesture/gestureNav/recentapps）统一交宿主处理：
                        // 不再触发工作区自动退出，同时保留横屏挂起后 homekey 恢复与空桌面手势进多任务。
                        if (MiStepNavigationPolicy.shouldSuspend(reason)
                                || MiStepNavigationPolicy.isNavigationEvent(reason))
                            MiStepHost.onSystemNavigation(reason);
                        return;
                    }
                    if (android.content.Intent.ACTION_USER_PRESENT.equals(intent.getAction())) {
                        log("user present -> clear keyguard privacy");
                        MiStepHost.onUserPresent();
                        return;
                    }
                    boolean on = android.content.Intent.ACTION_SCREEN_ON.equals(intent.getAction());
                    if (!on || !MiStepEntryGuard.canOpen(sContext)) MiStepInputTrace.stop();
                    log("screen " + (on ? "ON" : "OFF"));
                    MiStepHost.onScreenState(on);
                }
            };
            android.content.IntentFilter screenFilter = new android.content.IntentFilter();
            screenFilter.addAction(android.content.Intent.ACTION_SCREEN_ON);
            screenFilter.addAction(android.content.Intent.ACTION_SCREEN_OFF);
            screenFilter.addAction(android.content.Intent.ACTION_USER_PRESENT);
            screenFilter.addAction(android.content.Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
            sContext.registerReceiver(screenReceiver, screenFilter,
                    android.content.Context.RECEIVER_EXPORTED);
            log("screen trigger armed");
        } catch (Throwable t) {
            log("screen trigger failed: " + t);
        }
    }

    /** 状态栏磁贴点击后先收起控制中心/通知栏，再切换工作区。 */
    private static void collapseStatusBarPanelsForPortal(android.content.Context context) {
        if (context == null) return;
        try {
            Object sbm = context.getSystemService("statusbar");
            if (sbm == null) return;
            java.lang.reflect.Method collapse = sbm.getClass().getMethod("collapsePanels");
            collapse.invoke(sbm);
        } catch (Throwable error) {
            log("portal collapse status bar failed: " + error);
        }
    }

    /**
     * 无人值守调试广播（v0.8.0）：
     *   am broadcast -a com.jiusis.mistep.DEBUG --ei slot 1 --es pkg com.android.settings
     *   am broadcast -a com.jiusis.mistep.DEBUG --ei slot 1 --ez swap true
     * 先确保宿主已启动，再转给 MiStepHost。
     */
    private void handleDebugBroadcast(android.content.Intent intent) {
        if(intent.hasExtra("diagnosticRequest")) {
            String token=intent.getStringExtra("diagnosticRequest");
            if(token==null||!token.matches("[a-f0-9]{32}"))return;
            boolean start=intent.getBooleanExtra("diagnosticStart",false);
            RuntimeDiagnosticEvents.request(token,start,intent.getStringExtra("diagnosticBootId"));
            if(sContext!=null)sContext.sendBroadcast(new Intent(MiStepInputTrace.ACTION).setPackage("android")
                    .putExtra("diagnosticRequest",token).putExtra("diagnosticStart",start)
                    .putExtra("diagnosticBootId",intent.getStringExtra("diagnosticBootId")));
            return;
        }
        if (intent.getBooleanExtra("stopInputTrace", false)) {
            MiStepInputTrace.stop();
            if (sContext != null) sContext.sendBroadcast(new Intent(MiStepInputTrace.ACTION)
                    .setPackage("android").putExtra("stopInputTrace", true));
            return;
        }
        if (!MiStepEntryGuard.canOpen(sContext)) return;
        if (intent.hasExtra("legacyBottomSign")) {
            HotZoneGesture.completeBottomReplay(intent.getIntExtra("legacyBottomSign", 0),
                    intent.getLongExtra("legacyBottomDown", -1),
                    intent.getLongExtra("legacyBottomTime", -1));
            return;
        }
        if (intent.getBooleanExtra("traceInput", false)) {
            MiStepInputTrace.arm(sContext, false, sContext.getClassLoader());
            sContext.sendBroadcast(new Intent(MiStepInputTrace.ACTION).setPackage("android"));
            return;
        }
        if (intent.getBooleanExtra("traceNextSwap", false)) {
            MiStepHost.debugTraceNextSwap();
            return;
        }
        int slot = intent.getIntExtra("slot", -1);
        String pkg = intent.getStringExtra("pkg");
        boolean swap = intent.getBooleanExtra("swap", false);
        if (intent.getBooleanExtra("dumpViews", false)) {
            log("broadcast DEBUG dumpViews");
            MiStepHost.debugDumpViews();
            return;
        }
        if (intent.getBooleanExtra("roots", false)) {
            log("broadcast DEBUG roots");
            MiStepHost.debugRoots();
            return;
        }
        if (intent.getBooleanExtra("leashAnim", false)) {
            final int animSlot = intent.getIntExtra("slot", -1);
            final int duration = intent.getIntExtra("durationMs", 400);
            final String animPkg = intent.getStringExtra("pkg");
            log("broadcast DEBUG leashAnim slot=" + animSlot + " duration=" + duration
                    + " pkg=" + animPkg);
            if (sTaskViewFactory == null || sShellExecutor == null || sTaskViewTransitions == null) {
                log("broadcast DEBUG leashAnim: capabilities not ready, ignored");
                return;
            }
            MiStepHost.toggleOrStartIfNeeded(sContext, sShellExecutor, sTaskViewFactory,
                    sTaskViewTransitions);
            new Handler(Looper.getMainLooper()).postDelayed(
                    () -> MiStepHost.debugLeashAnim(animSlot, duration, animPkg), 1500L);
            return;
        }
        if (intent.hasExtra("mirrorTask") || intent.getBooleanExtra("mirror", false)) {
            final int task = intent.getIntExtra("mirrorTask", -1);
            final int x = intent.getIntExtra("mirrorX", 0);
            final int y = intent.getIntExtra("mirrorY", 622);
            final int w = intent.getIntExtra("mirrorW", 400);
            final int h = intent.getIntExtra("mirrorH", 912);
            final int hold = intent.getIntExtra("mirrorHoldMs", 6000);
            final boolean hideSource = intent.getBooleanExtra("mirrorHideSource", false);
            final int hideModeExtra = intent.getIntExtra("mirrorHideMode", -1);
            final int hideMode = hideModeExtra >= 0 ? hideModeExtra : (hideSource ? 1 : 0);
            log("broadcast DEBUG mirror task=" + task + " rect=" + x + "," + y + "," + w + "x" + h
                    + " hold=" + hold + " hideMode=" + hideMode);
            if (sTaskViewFactory == null || sShellExecutor == null || sTaskViewTransitions == null) {
                log("broadcast DEBUG mirror: capabilities not ready, ignored");
                return;
            }
            MiStepHost.toggleOrStartIfNeeded(sContext, sShellExecutor, sTaskViewFactory,
                    sTaskViewTransitions);
            new Handler(Looper.getMainLooper()).postDelayed(
                    () -> MiStepHost.debugMirror(task, x, y, w, h, hold, hideMode), 1500L);
            return;
        }
        log("broadcast DEBUG slot=" + slot + " pkg=" + pkg + " swap=" + swap);
        if (slot < 0) {
            return;
        }
        if (sTaskViewFactory == null || sShellExecutor == null || sTaskViewTransitions == null) {
            log("broadcast DEBUG: capabilities not ready, ignored");
            return;
        }
        MiStepHost.toggleOrStartIfNeeded(sContext, sShellExecutor, sTaskViewFactory, sTaskViewTransitions);
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                if (swap) {
                    MiStepHost.debugSwap(slot);
                } else if (pkg != null) {
                    MiStepHost.debugLaunch(slot, pkg);
                }
            }
        }, 1500L);
    }

    /** 通过工厂创建一个 TaskView；回调在 Dagger/Shell 线程上，转交主线程做视图操作。 */
    private void createTaskView() throws Exception {
        Consumer<Object> onCreated = new Consumer<Object>() {
            @Override
            public void accept(Object view) {
                log("TaskView created -> " + view);
                sTaskView = view;
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        attachAndLaunch();
                    }
                });
            }
        };
        XposedHelpers.callMethod(sTaskViewFactory, "create", sContext, sShellExecutor, onCreated);
        log("factory.create invoked");
    }

    /** 把 TaskView 放进我们自己的窗口，然后启动目标应用。 */
    private void attachAndLaunch() {
        try {
            if (sContext == null || sTaskView == null) {
                log("attachAndLaunch: missing context/taskview");
                return;
            }
            final View taskView = (View) sTaskView;

            // 监听 TaskView 生命周期：这些回调决定后续「格子绑定/交换」的状态机
            Object listener = makeListener(sShellExecutor, "com.android.wm.shell.taskview.TaskView$Listener");
            if (listener != null) {
                XposedHelpers.callMethod(taskView, "setListener", sShellExecutor, listener);
                log("setListener OK");
            }

            LinearLayout root = new LinearLayout(sContext);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(0xE6000000);
            root.setPadding(16, 16, 16, 16);

            TextView label = new TextView(sContext);
            label.setText("Mi Step宿主 v0.3 — 真实应用承载测试");
            label.setTextColor(Color.WHITE);
            label.setTextSize(15f);
            root.addView(label, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));

            if (taskView.getParent() instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) taskView.getParent()).removeView(taskView);
            }
            root.addView(taskView, new LinearLayout.LayoutParams(BOX_W, BOX_H));

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = BOX_X;
            lp.y = BOX_Y;
            lp.setTitle("MiStepHostBox");

            WindowManager wm = (WindowManager) sContext.getSystemService(Context.WINDOW_SERVICE);
            wm.addView(root, lp);
            sWindowRoot = root;
            log("window with TaskView added: " + root + " box=" + BOX_W + "x" + BOX_H + "@" + BOX_X + "," + BOX_Y);

            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override
                public void run() {
                    launchTargetApp(taskView);
                }
            }, AFTER_ADD_MS);
        } catch (Throwable t) {
            log("attachAndLaunch FAILED: " + t);
            XposedBridge.log(t);
        }
    }

    /** 用公开的 TaskView#startActivity 启动目标应用；ActivityOptions 的隐藏 setter 走反射。 */
    /** 一次性自锁文件：写在 SystemUI 自己的数据目录，重启进程后仍存在。 */
    private java.io.File latchFile() {
        return new java.io.File(sContext.getFilesDir(), "mistep-launched");
    }

    private void armLatch() {
        try {
            java.io.File f = latchFile();
            if (!f.exists() && f.createNewFile()) {
                log("latch armed at " + f);
            }
        } catch (Throwable t) {
            log("could not arm latch: " + t);
        }
    }

    /** 为目标 Intent 造 PendingIntent 并调用 TaskView#startActivity。 */
    private void launchTargetApp(View taskView) {
        try {
            Intent launch = sContext.getPackageManager().getLaunchIntentForPackage(TARGET_PKG);
            if (launch == null) {
                log("no launch intent for " + TARGET_PKG);
                return;
            }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

            Rect bounds = new Rect(0, 0, BOX_W, BOX_H);
            ActivityOptions options = ActivityOptions.makeBasic();
            callHidden(options, "setLaunchBounds", bounds);
            callHidden(options, "setLaunchCookie", new Binder());
            callHidden(options, "setLaunchWindowingMode", 6);          // WINDOWING_MODE_MULTI_WINDOW
            callHidden(options, "setRemoveWithTaskOrganizer", Boolean.TRUE);

            // pendingIntent 必须非空：TaskViewTransitions.startActivity 第一行就
            // pendingIntent.getIntent()，且真正的启动走
            // WindowContainerTransaction.sendPendingIntent(pendingIntent, intent, options)。
            // 传 null 会让 SystemUI 在 wmshell.main 上 NPE 崩溃（已实测）。
            PendingIntent pi = PendingIntent.getActivity(sContext, 0, launch,
                    PendingIntent.FLAG_IMMUTABLE);

            // 同理不能用 XposedHelpers.callMethod：它靠实参类型匹配，遇到 null 实参会抛
            // "Attempt to get length of null array"。改用显式 Method.invoke。
            Method start = null;
            for (Class<?> c = taskView.getClass(); c != null && start == null; c = c.getSuperclass()) {
                try {
                    start = c.getDeclaredMethod("startActivity",
                            PendingIntent.class, Intent.class, ActivityOptions.class, Rect.class);
                } catch (NoSuchMethodException ignored) {
                    // 继续往父类找
                }
            }
            if (start == null) {
                log("startActivity(PendingIntent, Intent, ActivityOptions, Rect) not found");
                return;
            }
            // 先上锁再调用：万一这次调用崩掉 SystemUI，重启后的新实例会因锁存在而不再重试
            armLatch();
            start.setAccessible(true);
            start.invoke(taskView, pi, launch, options, bounds);
            log("startActivity invoked for " + TARGET_PKG + " pi=" + pi + " bounds=" + bounds);
        } catch (Throwable t) {
            log("launchTargetApp FAILED: " + t);
            XposedBridge.log(t);
        }
    }

    /** 隐藏 API 的调用一律走反射，失败要能看见具体是哪一个。 */
    private static void callHidden(Object target, String name, Object... args) {
        try {
            Object r = XposedHelpers.callMethod(target, name, args);
            log("   hidden OK " + name + " -> " + r);
        } catch (Throwable t) {
            log("   hidden FAILED " + name + ": " + t);
        }
    }

    /** 用动态代理实现隐藏接口 TaskView.Listener，记录每个回调。 */
    private Object makeListener(Executor executor, String ifaceName) {
        try {
            Class<?> iface = XposedHelpers.findClass(ifaceName, sContext.getClassLoader());
            return Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            StringBuilder sb = new StringBuilder("listener#").append(method.getName()).append('(');
                            if (args != null) {
                                for (int i = 0; i < args.length; i++) {
                                    sb.append(i > 0 ? ", " : "").append(args[i]);
                                }
                            }
                            log(sb.append(')').toString());
                            Class<?> rt = method.getReturnType();
                            if (rt == boolean.class) {
                                return Boolean.FALSE;
                            }
                            if (rt == int.class) {
                                return 0;
                            }
                            if (rt == long.class) {
                                return 0L;
                            }
                            return null;
                        }
                    });
        } catch (Throwable t) {
            log("makeListener failed: " + t);
            return null;
        }
    }

    private static void log(String msg) {
        try { RuntimeDiagnosticEvents.fromHostLog(msg); } catch (Throwable ignored) {}
        Log.i(TAG, msg);
        try {
            XposedBridge.log(TAG + ": " + msg);
        } catch (Throwable ignored) {
            // 至少保留 logcat
        }
    }

    // 保留：字段探查工具，后续看状态用
    @SuppressWarnings("unused")
    private static Object readField(Object target, String name) {
        try {
            Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(target);
        } catch (Throwable t) {
            return "unreadable: " + t;
        }
    }

    @SuppressWarnings("unused")
    private static String sig(Method m) {
        return Modifier.toString(m.getModifiers()) + ' ' + m.getReturnType().getSimpleName() + ' ' + m.getName();
    }

    @SuppressWarnings("unused")
    private static final Map<String, String> NOTES = new LinkedHashMap<>();

    /**
     * beta55 任务1（system_server 侧，最佳努力）：HyperOS 1-4 的 getMiuiTransitionWindowCornerRadius
     * 与 MIUI14/Android13 的 WindowAnimationSpec/DisplayContent/Transaction 受控直角转场。
     * 所有挂点独立 try/catch 可选降级；圆角改写仅在 ThreadLocal 深度 > 0 时发生。
     */
}




