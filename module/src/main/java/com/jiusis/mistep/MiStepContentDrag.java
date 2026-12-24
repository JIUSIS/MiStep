package com.jiusis.mistep;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.Context;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;
import android.view.DragAndDropPermissions;
import android.view.DragEvent;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import java.util.function.BooleanSupplier;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.List;
import java.util.function.Supplier;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

final class MiStepContentDrag {
    interface HitTest {
        MiStepDragTarget find(float x, float y, String sourcePackage);
    }

    /** 本模块内部起拖标记：拖拽控制器据此放行，不用裸 new Object()。 */
    static final Object LOCAL = new Object();
    private static final long HOVER_MS = 650L;
    private static final long TICK_MS = 90L;
    private static final long SHARE_TIMEOUT_MS = 5_000L;
    private static final String OWNER_KEY = "mistep.content_drag";
    private static boolean observesWindowExit;
    private final View host;
    private final BooleanSupplier active;
    private final HitTest hitTest;
    private final Function<MiStepDragTarget, Rect> promote;
    private final BiPredicate<MiStepDragTarget, String> shareTargetCurrent;
    private final Supplier<Rect> railBounds;
    private final IntSupplier user;
    private final Function<ClipDescription, MiStepPortalSource.NativeLift> sourceLift;
    private final BooleanSupplier separateRail;
    private final java.util.function.Consumer<String> hint;
    private final MiStepDragShareRail rail;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable dwell = this::promoteIfCurrent;
    private final Runnable retire = this::retireAfterDrop;
    private long started;
    private float x, y;
    private MiStepPortalSource.NativeLift lift;
    private boolean pointerMoved, pointerEnded;
    private int pointerId = -1;
    private long lastTick;
    private String hintText, idleHint;
    private MiStepDragTarget target;
    private MiStepDragTarget promoted;
    private GradientDrawable outline;
    private Share share;

    MiStepContentDrag(FrameLayout host, BooleanSupplier active, HitTest hitTest,
            Function<MiStepDragTarget, Rect> promote,
            BiPredicate<MiStepDragTarget, String> shareTargetCurrent, Supplier<Rect> railBounds,
            IntSupplier user, Function<ClipDescription, MiStepPortalSource.NativeLift> sourceLift,
            BooleanSupplier separateRail, java.util.function.Consumer<String> dragHint) {
        this.host = host;
        this.active = active;
        this.hitTest = hitTest;
        this.promote = promote;
        this.shareTargetCurrent = shareTargetCurrent;
        this.railBounds = railBounds;
        this.user = user;
        this.sourceLift = sourceLift;
        this.separateRail = separateRail;
        this.hint = dragHint;
        rail = new MiStepDragShareRail(host);
        XposedHelpers.setAdditionalInstanceField(host, OWNER_KEY, this);
    }

    static boolean installExitObserver(ClassLoader loader) {
        try {
            XposedHelpers.findAndHookMethod("android.view.ViewRootImpl", loader, "handleDragEvent",
                    DragEvent.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam call) {
                    try {
                        DragEvent event = (DragEvent) call.args[0];
                        if (event.getAction() != DragEvent.ACTION_DRAG_EXITED) return;
                        Object root = XposedHelpers.getObjectField(call.thisObject, "mView");
                        if (root == null) return;
                        Object value = XposedHelpers.getAdditionalInstanceField(root, OWNER_KEY);
                        if (value instanceof MiStepContentDrag drag) drag.windowExited();
                    } catch (RuntimeException | LinkageError unavailable) {
                        observesWindowExit = false;
                    }
                }
            });
            observesWindowExit = true;
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    static boolean supported(ClipDescription description) {
        if (description == null || description.getMimeTypeCount() == 0) return false;
        if (description.getExtras() != null
                && description.getExtras().getBoolean(ClipDescription.EXTRA_IS_SENSITIVE)) return false;
        for (int i = 0; i < description.getMimeTypeCount(); i++) {
            String mime = description.getMimeType(i);
            if (mime == null || mime.startsWith("application/vnd.android.activity")
                    || mime.startsWith("application/vnd.android.shortcut")
                    || mime.startsWith("application/vnd.android.task")
                    || "text/vnd.android.intent".equals(mime)) return false;
        }
        return true;
    }

    boolean dispatch(DragEvent event) {
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED:
                close();
                if (!active.getAsBoolean()) return refuseDrag("active=false");
                if (event.getLocalState() != null && event.getLocalState() != LOCAL)
                    return refuseDrag("local_state");
                if (!supported(event.getClipDescription())) return refuseDrag("unsupported_mime");
                started = SystemClock.uptimeMillis();
                pointerId = -1;
                pointerEnded = false;
                host.performHapticFeedback(android.view.HapticFeedbackConstants.DRAG_START);
                share = new Share();
                lift = sourceLift.apply(event.getClipDescription());
                idleHint = MiStepShareActions.railTitle(MiStepShareActionSettings.kind(event.getClipDescription()));
                updateHint(idleHint);
                rail.open(event.getClipDescription(), railBounds.get(), sourcePackage(),
                        MiStepShareActionSettings.actions(host.getContext(), event.getClipDescription()),
                        separateRail.getAsBoolean(), this::shareFromRail);
                Log.i("MiStepDrag", "drag started");
                return true;
            case DragEvent.ACTION_DRAG_LOCATION:
                if (started == 0L) return false;
                if (!active.getAsBoolean()) {
                    close();
                    return false;
                }
                if (!pointerMoved && !pointerEnded) aim(event.getX(), event.getY());
                return true;
            case DragEvent.ACTION_DRAG_EXITED:
                windowExited();
                return started != 0L;
            case DragEvent.ACTION_DROP: {
                boolean accepted = acceptDrop(event);
                Log.i("MiStepDrag", accepted ? "drop accepted" : "drop rejected");
                return accepted;
            }
            case DragEvent.ACTION_DRAG_ENDED:
                if (started != 0L) {
                    host.removeCallbacks(dwell);
                    handler.removeCallbacks(retire);
                    handler.postDelayed(retire, 64L);
                }
                return false;
            default:
                return started != 0L;
        }
    }

    /** 只在开始/落点这类一次性门槛记录原因，MOVE 与 DRAG_LOCATION 一律不打日志。 */
    private static boolean refuseDrag(String reason) {
        Log.i("MiStepDrag", "drag rejected " + reason);
        return false;
    }

    boolean dispatchTransition(DragEvent event, View blocker) {
        if (started == 0L || promoted == null) return false;
        if (event.getAction() == DragEvent.ACTION_DROP) {
            int[] origin = new int[2];
            blocker.getLocationOnScreen(origin);
            return acceptDrop(event, event.getX() + origin[0], event.getY() + origin[1]);
        }
        return true;
    }

    /** 全来源追踪：大爆炸、内容面板、框选、外部应用起拖都靠真实触摸驱动高亮与悬停。 */
    void observePointer(MotionEvent event) {
        if (started == 0L || pointerEnded || !event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            pointerId = -1;
            return;
        }
        if (pointerId < 0) {
            // 首次 MOVE 锁住按下时的那根手指；同一次手势后续只认它。
            if (action != MotionEvent.ACTION_MOVE || event.getPointerCount() < 1) return;
            if (lift != null && !lift.pointer().equals(MiStepPortalInput.Pointer.from(event))) return;
            pointerId = event.getPointerId(0);
            pointerMoved = true;
            aim(event.getRawX(), event.getRawY());
            return;
        }
        int index = event.findPointerIndex(pointerId);
        if (index < 0) {
            // 只认锁定的手指：其他手指抬起不影响这次拖拽。
            if (action == MotionEvent.ACTION_UP) {
                pointerEnded = true;
                host.removeCallbacks(dwell);
            }
            return;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            pointerMoved = true;
            aim(event.getRawX(index), event.getRawY(index));
        } else if (action == MotionEvent.ACTION_CANCEL) {
            // 输入移交可能取消监视流，但原生拖拽事件仍在继续。
            pointerMoved = false;
            leave();
        } else if (action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_POINTER_UP
                        && event.getPointerId(event.getActionIndex()) == pointerId) {
            pointerEnded = true;
            host.removeCallbacks(dwell);
        }
    }

    private String sourcePackage() {
        return lift == null ? null : lift.source();
    }

    private void aim(float nextX, float nextY) {
        x = nextX;
        y = nextY;
        boolean shareHit = rail.locate(x, y);
        if (promoted == null) move(shareHit ? null : hitTest.find(x, y, sourcePackage()));
        publishHint();
    }

    /** 顶栏标题实时提示当前落点；变化时轻震一下。 */
    private void publishHint() {
        CharSequence share = rail.hint();
        String text = share != null ? share.toString()
                : target == null ? null
                : target.settling() ? "切换窗口" : "分享到应用";
        if (updateHint(text == null ? idleHint : text) && text != null) tick();
    }

    private boolean updateHint(String text) {
        if (java.util.Objects.equals(text, hintText)) return false;
        hintText = text;
        rail.setCaption(text);
        if (hint != null) hint.accept(text);
        return true;
    }

    private void tick() {
        long now = SystemClock.uptimeMillis();
        if (now - lastTick < TICK_MS) return;
        lastTick = now;
        host.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
    }

    private void windowExited() {
        if (!pointerMoved) leave();
    }

    void leave() {
        // ViewRootImpl can consume EXIT without forwarding it through the View tree.
        move(null);
        rail.locate(-1, -1);
    }

    void close() {
        rail.closeNow();
        handler.removeCallbacks(retire);
        stopTracking();
        if (share != null) share.close();
    }

    private void retireAfterDrop() {
        stopTracking();
        if (share != null && share.intent == null) share.close();
    }

    /** 快捷栏槽位交给分享栏原地翻转。 */
    void attachQuickRail(View view) { rail.attachQuickRail(view); }

    private void stopTracking() {
        leave();
        rail.close();
        idleHint = null;
        updateHint(null);
        if (promoted != null) publish(null);
        started = 0L;
        lift = null;
        pointerMoved = false;
        pointerEnded = false;
        if (share == null || share.intent == null) promoted = null;
    }

    void promotionReady(int taskId, long scene, long binding, int rotation, Rect bounds) {
        MiStepDragTarget selected = promoted;
        if (selected == null || selected.main() || !active.getAsBoolean()
                || selected.taskId() != taskId || selected.scene() != scene
                || selected.binding() != binding || selected.rotation() != rotation
                || bounds.isEmpty()) return;
        promoted = selected.inMain(bounds);
        publish(promoted);
        if (share != null) share.deliver();
    }

    private void move(MiStepDragTarget next) {
        if (java.util.Objects.equals(target, next)) return;
        host.removeCallbacks(dwell);
        target = next;
        publish(next);
        if (outline != null) host.getOverlay().remove(outline);
        outline = null;
        if (next == null) return;
        outline = new GradientDrawable();
        outline.setColor(0x142f86ff);
        outline.setStroke(Math.max(1, Math.round(2 * host.getResources().getDisplayMetrics().density)),
                Color.rgb(47, 134, 255));
        outline.setBounds(next.visible());
        host.getOverlay().add(outline);
        // 已完整可见的目标（平板横屏 TOP 竖窗）不需要悬停交换，但不能提前占用 promoted，
        // 否则指针移出后会一直停在旧目标上；松手时由 acceptDrop 按当前位置现查。
        if (!DragHoverPolicy.waitsForPromotion(next)) return;
        if (observesWindowExit || pointerMoved) host.postDelayed(dwell, HOVER_MS);
    }

    private void promoteIfCurrent() {
        MiStepDragTarget snapshot = target;
        if (snapshot == null || promoted != null || pointerEnded || !active.getAsBoolean()
                || !snapshot.equals(hitTest.find(x, y, sourcePackage()))) {
            leave();
            return;
        }
        promoted = snapshot;
        host.removeCallbacks(dwell);
        target = null;
        if (outline != null) host.getOverlay().remove(outline);
        outline = null;
        Rect predictedMain = promote.apply(snapshot);
        if (predictedMain == null) {
            if (promoted == snapshot) promoted = null;
            publish(null);
        } else if (promoted == snapshot) {
            promoted = snapshot.promotingTo(predictedMain);
            publish(promoted);
            host.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    private void publish(MiStepDragTarget next) {
        IBinder owner = host.getWindowToken();
        if (owner != null && started != 0L)
            MiStepContentDrop.publish(host.getContext(), owner, started, next, share);
    }

    private boolean acceptDrop(DragEvent event) {
        if (started != 0L && share != null && share.intent == null && active.getAsBoolean()
                && rail.locate(event.getX(), event.getY()))
            return shareFromRail(event, event.getX(), event.getY());
        return acceptDrop(event, event.getX(), event.getY());
    }

    private boolean shareFromRail(DragEvent event, float x, float y) {
        ClipData data = event.getClipData();
        Intent intent = MiStepDragShare.intent(data);
        boolean multiple = data != null && data.getItemCount() > 1;
        MiStepDragShareRail.RailTarget target = rail.target(multiple, x, y);
        if (target == null) return false;
        if (target.builtin()) return runBuiltin(event, target.action(), data, intent);
        if (intent == null) return false;
        // 联系人直达：把快捷方式 id 带进最终 Intent。
        if (target.shortcutId() != null)
            intent.putExtra(Intent.EXTRA_SHORTCUT_ID, target.shortcutId());
        // 微信发图、含 content:// URI、联系人直达统一走代理页。
        boolean proxy = "com.tencent.mm".equals(target.component().getPackageName())
                || !MiStepDropPermissionContract.uris(data).isEmpty()
                || target.shortcutId() != null;
        if (proxy && launchViaProxy(event, intent, target.component())) return true;
        DragAndDropPermissions grant = null;
        try {
            grant = intent.getClipData() == null ? null : MiStepDragShare.take(event);
            boolean launched = MiStepDragShare.launchAsUser(host.getContext(), intent,
                    target.component(), user.getAsInt());
            if (launched) MiStepShareActionSettings.usedTarget(host.getContext(),
                    target.component().getPackageName());
            return launched;
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w("MiStepDrag", "Share rail DROP unavailable", unavailable);
            return false;
        } finally {
            MiStepDragShare.release(grant);
        }
    }

    /** 通过透明代理页交付：委派读权限 → 模块进程转存隐藏目录 → 启动目标应用。 */
    private boolean launchViaProxy(DragEvent event, Intent intent, ComponentName component) {
        ClipData data = event.getClipData();
        boolean external = hasExternal(data);
        android.os.IBinder grant = MiStepDropPermissionContract.delegate(event, data);
        // 有外部 URI 却拿不到委派权限时不许空权限强拉代理页，交给上层直发回退。
        if (external && grant == null) return false;
        return launchViaProxyWithGrant(grant, data, intent, component);
    }

    private boolean launchViaProxyWithGrant(android.os.IBinder grant, ClipData data,
            Intent intent, ComponentName component) {
        Context context = host.getContext();
        try {
            Intent payload = new Intent(intent).setComponent(component)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Bundle request = new Bundle();
            request.putParcelable("intent", payload);
            if (grant != null) request.putBinder("grant", grant);
            request.putParcelable("receipt", MiStepPortalRelay.ipcReceiver(new android.os.ResultReceiver(
                    new android.os.Handler(android.os.Looper.getMainLooper())) {
                @Override protected void onReceiveResult(int code, Bundle result) {
                    if (code == 0 || data == null) return;
                    // 模块进程不能写 SystemUI 的偏好，失败回执在这里落暂存架。
                    MiStepContentShelf.addAsync(context, data, saved ->
                            Toast.makeText(context, saved ? "目标暂时无法接收，内容已暂存"
                                    : "目标无法接收，也未能暂存内容", Toast.LENGTH_SHORT).show());
                }
            }));
            Bundle reply = MiStepPortalRelay.call(context, "prepare_share", request);
            String token = reply == null ? null : reply.getString("token");
            if (token == null) {
                MiStepDropPermissionContract.release(grant);
                return false;
            }
            Intent launch = MiStepShareProxyActivity.launch(context, token);
            int userId = user.getAsInt();
            if (userId > 0) {
                Object handle = XposedHelpers.callStaticMethod(
                        android.os.UserHandle.class, "of", userId);
                XposedHelpers.callMethod(context, "startActivityAsUser", launch, handle);
            } else {
                context.startActivity(launch);
            }
            MiStepShareActionSettings.usedTarget(context, component.getPackageName());
            Log.i("MiStepDrag", "share proxy launched for " + component.getPackageName());
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w("MiStepDrag", "share proxy unavailable: " + unavailable.getClass().getSimpleName());
            MiStepDropPermissionContract.release(grant);
            return false;
        }
    }

    /** 拖图片落到「识别文字」：本次 DROP 内读字节 → 拷贝解码 → 本地 OCR → 选词窗。 */
    private boolean recognize(DragEvent event, ClipData data) {
        Uri uri = data == null || data.getItemCount() == 0 ? null : data.getItemAt(0).getUri();
        if (uri == null) return false;
        byte[] bytes;
        DragAndDropPermissions grant = null;
        try {
            grant = MiStepDragShare.take(event);
            try (java.io.InputStream input =
                         host.getContext().getContentResolver().openInputStream(uri)) {
                if (input == null) return false;
                java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) > 0) {
                    if (output.size() + read > MiStepDragImageProvider.MAX_BYTES) return false;
                    output.write(buffer, 0, read);
                }
                bytes = output.toByteArray();
            }
        } catch (java.io.IOException | RuntimeException unavailable) {
            return false;
        } finally {
            MiStepDragShare.release(grant);
        }
        Context context = host.getContext();
        final byte[] image = bytes;
        // 解码与 OCR 都放后台，DROP 这一拍只负责把受限字节读进内存。
        new Thread(() -> {
            android.graphics.Bitmap bitmap;
            try {
                bitmap = android.graphics.BitmapFactory.decodeByteArray(image, 0, image.length);
            } catch (RuntimeException | LinkageError unavailable) {
                bitmap = null;
            }
            if (bitmap == null) {
                handler.post(() -> Toast.makeText(context, "无法识别这张图片",
                        Toast.LENGTH_SHORT).show());
                return;
            }
            new MiStepDragOcr(context, bitmap, text -> handler.post(() -> showWords(text)))
                    .start(task -> new Thread(task, "MiStepRecognize").start());
        }, "MiStepRecognizeDecode").start();
        return true;
    }

    /** 识别结果弹大爆炸选词窗：2017 优先，失败按宿主上下文重建回退 2038。 */
    private void showWords(String text) {
        Context context = host.getContext();
        if (text == null || text.isBlank()) {
            Toast.makeText(context, MiStepDragOcr.failureMessage(text), Toast.LENGTH_SHORT).show();
            return;
        }
        android.app.Dialog dialog = wordsDialog(MiStepWindowLayers.context(context),
                MiStepWindowLayers.SYSTEM_UI_DIALOG, text);
        if (showWordsDialog(dialog)) return;
        try { dialog.dismiss(); } catch (RuntimeException ignored) { }
        android.app.Dialog fallback = wordsDialog(context,
                MiStepWindowLayers.APPLICATION_OVERLAY, text);
        if (!showWordsDialog(fallback)) {
            try { fallback.dismiss(); } catch (RuntimeException ignored) { }
            Toast.makeText(context, "无法打开选词窗", Toast.LENGTH_SHORT).show();
        }
    }

    private boolean showWordsDialog(android.app.Dialog dialog) {
        try {
            dialog.show();
            return true;
        } catch (RuntimeException unavailable) {
            Log.w("MiStepDrag", "words dialog rejected: " + unavailable.getClass().getSimpleName());
            return false;
        }
    }

    private android.app.Dialog wordsDialog(Context uiHost, int type, String text) {
        android.app.Dialog dialog = new android.app.Dialog(uiHost,
                android.R.style.Theme_Material_Dialog_NoActionBar);
        android.view.Window window = dialog.getWindow();
        window.setType(type);
        android.view.WindowManager.LayoutParams attrs = window.getAttributes();
        attrs.flags |= android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        HostWindowPolicy.configure(attrs);
        window.setAttributes(attrs);
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        dialog.setCanceledOnTouchOutside(true);
        Runnable timeout = () -> {
            try { dialog.dismiss(); } catch (RuntimeException ignored) { }
        };
        MiStepWordPicker picker = MiStepWordPicker.forWindow(uiHost, text,
                () -> active.getAsBoolean(),
                () -> {
                    // 起拖瞬间隐形放透，避免挡住落点；10 秒兜底防止个别 ROM 不派发 ENDED。
                    MiStepDragPopup.hide(dialog.getWindow());
                    handler.removeCallbacks(timeout);
                    handler.postDelayed(timeout, 10_000L);
                },
                delivered -> {
                    handler.removeCallbacks(timeout);
                    if (delivered) {
                        try { dialog.dismiss(); } catch (RuntimeException ignored) { }
                    } else {
                        MiStepDragPopup.restore(dialog.getWindow());
                    }
                },
                dialog::dismiss);
        dialog.setContentView(picker);
        MiStepWordPicker.fitWindow(window, picker);
        dialog.setOnDismissListener(ignored -> handler.removeCallbacks(timeout));
        return dialog;
    }

    /** 是否含模块/MediaStore 之外的外部 content:// URI（这类必须拿到委派读权限）。 */
    private static boolean hasExternal(ClipData data) {
        for (Uri uri : MiStepDropPermissionContract.uris(data)) {
            String authority = uri.getAuthority();
            if (authority == null) continue;
            if (MiStepDragImageProvider.ROOT.getAuthority().equals(authority)) continue;
            if ("media".equals(authority)) continue;
            return true;
        }
        return false;
    }

    /** 内置动作：暂存只在本机；搜索/翻译/地图/编辑图片走本机应用或默认浏览器。 */
    private boolean runBuiltin(DragEvent event, MiStepShareActions.Id action, ClipData data, Intent share) {
        Context context = host.getContext();
        if (action == MiStepShareActions.Id.RECOGNIZE) return recognize(event, data);
        if (action == MiStepShareActions.Id.SHELF) return shelveDrop(event, data);
        String text = share == null ? null : share.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null && data != null && data.getItemCount() > 0 && data.getItemAt(0).getText() != null)
            text = data.getItemAt(0).getText().toString();
        List<Uri> uris = MiStepDragShare.streams(data);
        Intent intent = MiStepShareActions.intent(context, action, text, uris);
        Intent fallback = MiStepShareActions.browserFallback(action, text);
        DragAndDropPermissions grant = null;
        try {
            if (!uris.isEmpty()) grant = MiStepDragShare.take(event);
            if (intent == null) return false;
            int user = this.user.getAsInt();
            for (var route : MiStepDragShare.shareActivitiesAsUser(
                    context.getPackageManager(), intent, user)) {
                ComponentName component = MiStepDragShare.component(route);
                if (component != null) return MiStepDragShare.launchAsUser(context, intent, component, user);
            }
            if (fallback != null) {
                context.startActivity(fallback);
                return true;
            }
            Toast.makeText(context, "没有可用的应用", Toast.LENGTH_SHORT).show();
            return false;
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w("MiStepDrag", "builtin share unavailable " + unavailable.getClass().getSimpleName());
            return false;
        } finally {
            MiStepDragShare.release(grant);
        }
    }

    private boolean acceptDrop(DragEvent event, float dropX, float dropY) {
        if (started == 0L || share == null || share.intent != null || !active.getAsBoolean())
            return false;
        MiStepDragTarget selected = DragHoverPolicy.dropTarget(promoted,
                promoted == null ? hitTest.find(dropX, dropY, sourcePackage()) : null);
        // 悬停切换动画未结束时松手：保住该窗口，等它就绪后继续交付。
        if (selected == null && promoted != null && promoted.settling()) selected = promoted;
        if (selected == null || !selected.contains(dropX, dropY)) {
            // 起拖内容落到空白处：收入暂存架，避免拖拽失败后内容丢失。
            if (lift != null && event.getClipData() != null) {
                return shelveDrop(event, event.getClipData());
            }
            return false;
        }
        if (promoted == null && target != null && !target.equals(selected)) return false;
        ClipData data = event.getClipData();
        Intent intent = MiStepDragShare.intent(data);
        if (intent == null) return false;
        try {
            DragAndDropPermissions grant = intent.getClipData() == null ? null : MiStepDragShare.take(event);
            // 在 DROP 当场同步委派读权限给模块进程，供副窗口走透明代理页转存投递图片/文件。
            IBinder delegated = MiStepDropPermissionContract.uris(data).isEmpty()
                    ? null : MiStepDropPermissionContract.delegate(event, data);
            share.accept(selected, intent, data, grant, delegated);
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w("MiStepDrag", "Unable to accept share DROP", unavailable);
            return false;
        }
    }

    private final class Share extends ResultReceiver {
        private final Runnable expire = this::close;
        private MiStepDragTarget selected;
        private Intent intent;
        private ClipData clip;
        private DragAndDropPermissions grant;
        private IBinder delegated;
        private String receivePackage;
        private int taskId = -1;
        private int taskUser;

        Share() { super(handler); }

        @Override protected void onReceiveResult(int code, Bundle data) {
            if (share != this || code != 0 || data == null || receivePackage != null) return;
            receivePackage = data.getString("package");
            taskId = data.getInt("task", -1);
            taskUser = data.getInt("user", 0);
            deliver();
        }

        /** 悬停切换动画未结束时轮询就绪，就绪后立刻交付，避免丢落点。 */
        private final Runnable poll = new Runnable() {
            @Override public void run() {
                if (share != Share.this || intent == null) return;
                deliver();
                if (share == Share.this && intent != null) handler.postDelayed(this, 120L);
            }
        };

        void accept(MiStepDragTarget target, Intent payload, ClipData data,
                DragAndDropPermissions permission, IBinder delegatedGrant) {
            selected = target;
            intent = payload;
            clip = data;
            grant = permission;
            delegated = delegatedGrant;
            handler.postDelayed(expire, SHARE_TIMEOUT_MS);
            handler.removeCallbacks(poll);
            handler.postDelayed(poll, 120L);
            deliver();
        }

        void deliver() {
            if (share != this || selected == null || intent == null || receivePackage == null) return;
            if (!active.getAsBoolean() || taskId != selected.taskId()) {
                close();
                return;
            }
            MiStepDragTarget ready = selected;
            if (selected.settling()) {
                if (promoted == null || !promoted.main() || promoted.taskId() != taskId) return;
                ready = promoted;
            }
            if (!shareTargetCurrent.test(ready, receivePackage)) {
                close();
                return;
            }
            try {
                IBinder lease = delegated;
                delegated = null;
                if (launchShare(intent, clip, lease, receivePackage, taskUser))
                    Log.i("MiStepDrag", "Share activity opened for task " + taskId);
            } finally {
                close();
            }
        }

        void close() {
            handler.removeCallbacks(expire);
            handler.removeCallbacks(poll);
            MiStepDragShare.release(grant);
            grant = null;
            MiStepDropPermissionContract.release(delegated);
            delegated = null;
            intent = null;
            clip = null;
            if (share == this) {
                share = null;
                promoted = null;
            }
        }
    }

    private boolean shelveDrop(DragEvent event, ClipData data) {
        Context context = host.getContext();
        DragAndDropPermissions grant = null;
        try {
            if (!MiStepDragShare.streams(data).isEmpty()) grant = MiStepDragShare.take(event);
            DragAndDropPermissions held = grant;
            return MiStepContentShelf.addAsync(context, data, saved -> {
                MiStepDragShare.release(held);
                Toast.makeText(context, saved ? "已暂存到内容面板" : "未能暂存，请重试",
                        Toast.LENGTH_SHORT).show();
            });
        } catch (RuntimeException | LinkageError unavailable) {
            MiStepDragShare.release(grant);
            Toast.makeText(context, "未能暂存，请重试", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private boolean launchShare(Intent intent, ClipData data, IBinder delegated,
            String pkg, int targetUser) {
        var context = host.getContext();
        Intent launch = new Intent(intent).setPackage(pkg);
        boolean released = false;
        try {
            ComponentName destination = null;
            for (var resolved : MiStepDragShare.shareActivitiesAsUser(
                    context.getPackageManager(), launch, targetUser)) {
                ComponentName candidate = MiStepDragShare.component(resolved);
                if (candidate != null && pkg.equals(candidate.getPackageName())) {
                    destination = candidate;
                    break;
                }
            }
            if (destination != null) {
                boolean hasUris = !MiStepDropPermissionContract.uris(data).isEmpty();
                boolean proxy = "com.tencent.mm".equals(pkg) || hasUris;
                if (proxy && (!hasExternal(data) || delegated != null)) {
                    released = true;
                    if (launchViaProxyWithGrant(delegated, data, intent, destination)) return true;
                }
                return MiStepDragShare.launchAsUser(context, launch, destination, targetUser);
            }
        } catch (RuntimeException unavailable) {
            Log.w("MiStepDrag", "Share launch failed: " + unavailable.getClass().getSimpleName());
        } finally {
            if (!released) MiStepDropPermissionContract.release(delegated);
        }
        android.widget.Toast.makeText(context, "此应用没有匹配的分享入口",
                android.widget.Toast.LENGTH_SHORT).show();
        return false;
    }
}
