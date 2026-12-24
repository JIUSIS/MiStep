package com.jiusis.mistep;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Parcel;
import android.os.PersistableBundle;
import android.os.RemoteException;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import de.robv.android.xposed.XposedHelpers;

/** Shares the workspace's pointer monitor, native drop route, and word-selection UI. */
final class MiStepPortalSource {
    /** 主区任务身份与几何；scale 为应用未缩放坐标到主区屏幕坐标的缩放比。 */
    record Main(String pkg, int task, int user, long scene, int rotation, Rect bounds, int statusBar,
            float scale) {}
    record NativeLift(MiStepPortalInput.Pointer pointer, String source) {}
    private static final String LIFT_ID = "com.jiusis.mistep.lift";
    private static final long WORD_HOLD = 600L;
    private static final int TEXT = 2;
    private static final int REGION = 1;
    private static final int IMAGE = 3;
    private final Context context;
    private final Handler main;
    private final Supplier<Main> source;
    private final WindowManager wm;
    private final int slop;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(3));
    private final int moduleUid;
    private volatile Gesture gesture;
    private long generation;
    private volatile long registeredAt = -5_000L;
    private final AtomicBoolean registering = new AtomicBoolean();
    private View liftWindow;
    private Uri liftImage;
    private Bitmap liftPreview;
    private View liftPreviewView;
    private WindowManager liftManager;
    private String liftId;
    private NativeLift nativeLift;
    private Dialog panel;
    private MiStepDragOcr recognition;
    private final Runnable removeLift = this::clearLiftWindow;
    /** 弹窗隐形后个别 ROM 不再派发 DRAG_ENDED，兜底按时关闭。 */
    private final Runnable panelDragTimeout = () -> {
        Dialog open = panel;
        if (open != null) try {
            open.dismiss();
        } catch (RuntimeException ignored) { }
    };

    private static final class Gesture {
        final Main owner;
        final MiStepPortalInput.Pointer pointer;
        final long generation;
        final float x, y;
        final String identity;
        volatile boolean two, released;
        boolean held, preparing, imagePrepared;
        int secondId;
        float secondX, secondY;
        MotionEvent move;
        String text;
        byte[] image;
        Uri stagedImage;
        Bitmap stagedPreview;
        Rect region;
        int rank;
        long readyAt;

        Gesture(Main owner, MotionEvent e, long generation) {
            this.owner = owner;
            this.generation = generation;
            pointer = MiStepPortalInput.Pointer.from(e);
            identity = MiStepPortalInput.identity(owner.pkg(), owner.task(), pointer);
            x = e.getRawX();
            y = e.getRawY();
            readyAt = pointer.down() + ViewConfiguration.getLongPressTimeout() + 150L;
        }

        /** 只要手势未释放、仍在有效时限内即放行；不再用前置广播校验输入通道。 */
        boolean admits() { return !released && pointer.fresh(); }
    }

    private final Binder endpoint = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code != MiStepPortalRelay.READ_STATE && code != MiStepPortalRelay.STAGE_CONTENT
                    && code != MiStepPortalRelay.STAGE_APP_WORDS)
                return super.onTransact(code, data, reply, flags);
            data.enforceInterface(MiStepPortalRelay.DESCRIPTOR);
            if (reply == null || Binder.getCallingUid() != moduleUid)
                throw new SecurityException("Invalid portal relay caller");
            Bundle response = relay(code, data.readTypedObject(Bundle.CREATOR));
            reply.writeNoException();
            reply.writeTypedObject(response, 0);
            return true;
        }
    };

    MiStepPortalSource(Context context, Handler main, Supplier<Main> source) {
        this.context = context;
        this.main = main;
        this.source = source;
        wm = context.getSystemService(WindowManager.class);
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        int uid;
        try {
            uid = context.getPackageManager().getApplicationInfo("com.jiusis.mistep", 0).uid;
        } catch (PackageManager.NameNotFoundException unavailable) {
            uid = -1;
        }
        moduleUid = uid;
    }

    void register() {
        if (moduleUid < 0 || SystemClock.uptimeMillis() - registeredAt < 5_000L
                || !registering.compareAndSet(false, true)) return;
        if (!background(() -> {
            try {
                Bundle request = new Bundle();
                request.putBinder("endpoint", endpoint);
                if (MiStepPortalRelay.isAccepted(MiStepPortalRelay.call(
                        context, MiStepPortalRelay.REGISTER, request))) {
                    if (registeredAt < 0) Log.i("MiStepDrag", "Content source relay registered");
                    registeredAt = SystemClock.uptimeMillis();
                } else {
                    Log.w("MiStepDrag", "Content source relay registration failed");
                }
            } finally {
                registering.set(false);
            }
        })) registering.set(false);
    }

    void observe(MotionEvent event) {
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return;
        int action = event.getActionMasked();
        if (panel != null || liftWindow != null && gesture == null) return;
        if (action == MotionEvent.ACTION_DOWN) {
            cancelGesture();
            Main owner = source.get();
            if (owner == null || !owner.bounds().contains((int) event.getRawX(), (int) event.getRawY())
                    || event.getRawY() < owner.statusBar()) return;
            Gesture current = new Gesture(owner, event, ++generation);
            gesture = current;

            register();
            main.postDelayed(() -> {
                if (gesture == current && !current.preparing) cancelGesture();
            }, MiStepPortalInput.MAX_TOUCH_AGE);
            return;
        }
        Gesture g = gesture;
        if (g == null || g.released) return;
        if (action == MotionEvent.ACTION_CANCEL) {
            cancelGesture();
            return;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
            if (g.two && g.held && g.preparing) g.released = true;
            else cancelGesture();
            return;
        }
        if (!g.pointer.equals(MiStepPortalInput.Pointer.from(event))) {
            cancelGesture();
            return;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            // 新按下的手指可能就是索引 0，另一指才是先按下的那一指；按 actionIndex 取索引。
            int index = event.getActionIndex();
            int other = index == 0 ? 1 : 0;
            float x = event.getRawX(index), y = event.getRawY(index);
            // 先按下的手指在第二指落下前可能已有轻微漂移，按 2*slop 放宽；大幅滑动仍由后续 MOVE 拦截。
            if (g.two || g.move != null || event.getPointerCount() != 2
                    || distance(event.getRawX(other), event.getRawY(other), g.x, g.y) > 2 * slop
                    || !g.owner.bounds().contains((int) x, (int) y) || y < g.owner.statusBar()) {
                cancelGesture();
                return;
            }
            g.secondId = event.getPointerId(index);
            g.secondX = x;
            g.secondY = y;
            g.two = true;
            Log.i("MiStepDrag", "two fingers held");
            main.postDelayed(() -> {
                if (gesture != g || g.released) return;
                g.held = true;
                advance(g);
            }, WORD_HOLD);
            return;
        }
        if (action != MotionEvent.ACTION_MOVE) return;
        double movement = distance(event.getRawX(), event.getRawY(), g.x, g.y);
        if (g.two) {
            int index = event.findPointerIndex(g.secondId);
            if (event.getPointerCount() != 2 || index < 0
                    || !MiStepPortalGeometry.stillHeld(
                            event.getRawX() - g.x, event.getRawY() - g.y,
                            event.getRawX(index) - g.secondX, event.getRawY(index) - g.secondY,
                            2 * slop))
                cancelGesture();
            return;
        }
        if (movement <= slop) {
            if (g.move != null) {
                g.move.recycle();
                g.move = null;
            }
            return;
        }
        if (event.getEventTime() - g.pointer.down() < ViewConfiguration.getLongPressTimeout()) {
            cancelGesture();
            return;
        }
        if (g.move != null) g.move.recycle();
        g.move = MotionEvent.obtainNoHistory(event);
        advance(g);
    }

    private Bundle relay(int operation, Bundle request) {
        Gesture g = gesture;
        if (g == null || request == null || !g.admits() || !g.owner.pkg().equals(request.getString("source"))) {
            // READ_STATE 会被每个候选反复查询，只在真正投递时记录拒绝原因，避免刷屏。
            if (operation != MiStepPortalRelay.READ_STATE)
                Log.i("MiStepDrag", "offer dropped " + (g == null ? "no_gesture"
                        : !g.admits() ? "not_admitted" : "inSource=false"));
            return null;
        }
        synchronized (g) {
            if (gesture != g || !g.admits()) return null;
            if (operation == MiStepPortalRelay.READ_STATE) {
                Bundle reply = new Bundle();
                reply.putString("source", g.owner.pkg());
                reply.putLong("gesture", g.generation);
                reply.putBoolean("two", g.two);
                reply.putBoolean("image_ready", g.image != null);
                return reply;
            }
            boolean app = operation == MiStepPortalRelay.STAGE_APP_WORDS;
            if (app ? !g.two || g.pointer.down() != request.getLong("down")
                    : g.generation != request.getLong("gesture") || g.two != request.getBoolean("two")) return null;
            String text = request.getString("text");
            byte[] image = app ? null : request.getByteArray("image");
            Rect rect = request.getParcelable("rect", Rect.class);
            float[] touch = request.getFloatArray("touch");
            // 提取回调给的是应用未缩放坐标：先按屏幕坐标直通，未命中再按主区缩放映射后校验。
            int[] located = MiStepPortalGeometry.locate(
                    rect == null ? null : new int[]{rect.left, rect.top, rect.right, rect.bottom},
                    touch, bounds(g.owner.bounds()), g.owner.scale(), g.owner.statusBar(),
                    g.x, g.y, 2 * slop);
            Rect display = located == null ? null
                    : new Rect(located[0], located[1], located[2], located[3]);
            boolean region = !app && request.getBoolean("region_only") && display != null
                    && display.contains((int) g.x, (int) g.y);
            int bottom = display != null ? display.bottom : rect == null ? 0 : rect.bottom;
            if (text != null && !text.isBlank() && text.length() <= MiStepAppContentSource.MAX_TEXT
                    && (rect == null || !g.two || bottom > g.owner.statusBar())) {
                if (g.text == null || !app) g.text = text;
                int rank = g.two ? IMAGE + 1 : TEXT;
                if (rank > g.rank) {
                    g.rank = rank;
                    if (!g.two) g.readyAt = Math.max(g.readyAt, SystemClock.uptimeMillis() + 150L);
                }
            } else if (image != null && image.length > 2 && image.length <= MiStepDragImageProvider.MAX_BYTES) {
                if (g.rank < IMAGE) {
                    g.rank = IMAGE;
                    g.image = image;
                }
            } else if (region) {
                if (g.rank < REGION) {
                    g.rank = REGION;
                    g.region = display;
                    g.readyAt = Math.max(g.readyAt, SystemClock.uptimeMillis() + 350L);
                }
            } else {
                if (operation != MiStepPortalRelay.READ_STATE)
                    Log.i("MiStepDrag", "offer rejected kind="
                            + (text != null ? "text" : image != null ? "image" : "region")
                            + " geometry=" + (display != null) + " inRegion=" + region);
                return null;
            }
        }
        main.post(() -> advance(g));
        return MiStepPortalRelay.accepted();
    }

    private void advance(Gesture g) {
        if (gesture != g || !g.admits() || panel != null || liftWindow != null) return;
        byte[] image;
        Rect region;
        String text;
        int rank;
        long readyAt;
        synchronized (g) {
            image = g.image;
            region = g.region;
            text = g.text;
            rank = g.rank;
            readyAt = g.readyAt;
        }
        if (g.two && g.held && text != null) {
            if (currentOwner(g)) openWords(g, text);
            return;
        }
        if (g.preparing) return;
        if (g.two) {
            if (!g.held || !currentOwner(g)) return;
            if (g.stagedImage != null && g.stagedPreview != null) {
                Uri uri = g.stagedImage;
                Bitmap preview = g.stagedPreview;
                g.stagedImage = null;
                g.stagedPreview = null;
                openImage(g, uri, preview);
            } else if ((image != null && !g.imagePrepared) || region != null) {
                prepareImage(g, g.imagePrepared ? null : image, region, true);
            } else recognizeRegion(g);
            return;
        }
        if (rank == IMAGE && !g.imagePrepared) {
            prepareImage(g, image, null, false);
            return;
        }
        if (g.move == null || rank == 0) return;
        long wait = readyAt - SystemClock.uptimeMillis();
        if (wait > 0) {
            if (!main.hasCallbacks(liftIfReady)) main.postDelayed(liftIfReady, wait);
            return;
        }
        if (!currentOwner(g)) {
            cancelGesture();
            return;
        }
        if (g.stagedImage != null) {
            Uri uri = g.stagedImage;
            Bitmap preview = g.stagedPreview;
            g.stagedImage = null;
            g.stagedPreview = null;
            startLift(g, imageClip(uri), preview);
        } else if (text != null) {
            startLift(g, ClipData.newPlainText("Mi Step", text), null);
        } else if (region != null && !g.imagePrepared) {
            prepareImage(g, null, region, true);
        } else {
            cancelGesture();
        }
    }

    private final Runnable liftIfReady = () -> {
        Gesture g = gesture;
        if (g != null) advance(g);
    };

    private void prepareImage(Gesture g, byte[] bytes, Rect region, boolean preview) {
        g.preparing = true;
        if (!background(() -> {
            if (gesture != g) return;
            Bitmap picture = null;
            Uri uri = null;
            try {
                if (bytes == null) picture = MiStepDragOcr.capture(context, region);
                byte[] jpeg = bytes == null ? MiStepAppContentSource.encode(picture) : bytes;
                if (jpeg != null && gesture == g) {
                    Bundle request = new Bundle();
                    request.putByteArray("image", jpeg);
                    Bundle stored = MiStepPortalRelay.call(context, MiStepPortalRelay.STORE, request);
                    uri = stored == null ? null : stored.getParcelable("uri", Uri.class);
                    if (picture == null && uri != null) {
                        BitmapFactory.Options options = new BitmapFactory.Options();
                        options.inSampleSize = preview ? 1 : 4;
                        picture = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, options);
                    }
                }
            } catch (RuntimeException | LinkageError unavailable) {
                // The text candidate can still be used when the image cannot be published.
            }
            Bitmap snapshot = picture;
            Uri ready = uri;
            main.post(() -> {
                if (!currentOwner(g) || !g.two && !g.admits()) {
                    if (snapshot != null) snapshot.recycle();
                    discard(ready);
                    if (gesture == g) cancelGesture();
                    return;
                }
                if (!preview) {
                    g.preparing = false;
                    g.imagePrepared = true;
                    g.stagedImage = ready;
                    g.stagedPreview = snapshot;
                    if (g.two && g.held && g.released) {
                        if (ready != null && snapshot != null) {
                            g.stagedImage = null;
                            g.stagedPreview = null;
                            openImage(g, ready, snapshot);
                        } else {
                            recognizeRegion(g);
                        }
                    } else {
                        advance(g);
                    }
                } else if (ready != null && snapshot != null) {
                    openImage(g, ready, snapshot);
                } else {
                    if (snapshot != null) snapshot.recycle();
                    discard(ready);
                    String fallback;
                    synchronized (g) { fallback = g.text; }
                    if (fallback != null) startLift(g, ClipData.newPlainText("Mi Step", fallback), null);
                    else if (g.two) recognizeRegion(g);
                    else cancelGesture();
                }
            });
        })) cancelGesture();
    }

    private void recognizeRegion(Gesture g) {
        g.preparing = true;
        Log.i("MiStepDrag", "region recognize start");
        Rect region = new Rect(g.owner.bounds());
        region.top = Math.max(region.top, g.owner.statusBar());
        if (!background(() -> {
            Bitmap image = null;
            if (gesture == g) try {
                image = MiStepDragOcr.capture(context, region);
            } catch (RuntimeException | LinkageError unavailable) {
                // The region capture API is optional on derivatives.
            }
            Bitmap captured = image;
            main.post(() -> {
                if (gesture != g || !currentOwner(g) || captured == null) {
                    if (captured != null) captured.recycle();
                    if (captured == null) Log.w("MiStepDrag", "region capture unavailable");
                    if (currentOwner(g)) unavailableText(g);
                    return;
                }
                recognize(g, captured);
            });
        })) cancelGesture();
    }

    private void recognize(Gesture g, Bitmap image) {
        recognition = new MiStepDragOcr(context, image, text -> {
            recognition = null;
            if (!currentOwner(g)) return;
            if (text != null && !text.isBlank()) openWords(g, text);
            else unavailableText(g, MiStepDragOcr.failureMessage(text));
        });
        recognition.start(worker);
    }

    private void unavailableText(Gesture g) {
        unavailableText(g, "未识别到可选文字");
    }

    private void unavailableText(Gesture g, String reason) {
        if (gesture == g) cancelGesture();
        android.widget.Toast.makeText(context, reason, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void startLift(Gesture g, ClipData clip, Bitmap picture) {
        liftPreview = picture;
        liftImage = clip.getItemAt(0).getUri();
        liftId = java.util.UUID.randomUUID().toString();
        nativeLift = new NativeLift(g.pointer, g.owner.pkg());
        PersistableBundle extras = new PersistableBundle();
        extras.putString(LIFT_ID, liftId);
        clip.getDescription().setExtras(extras);
        // HyperOS 4 的 2038 层受权限限制，提拖窗优先用 2017 窗口上下文。
        Lift lift = buildLift(layer(), clip, picture);
        WindowManager.LayoutParams lp = liftParams(picture, g);
        if (!attachLift(lift, lp, g, clip, picture)) {
            clearLiftWindow();
            cancelGesture();
            return;
        }
        Log.i("MiStepDrag", "lift window shown");
        startWhenReady(g, (FrameLayout) liftWindow, liftPreviewView, clip, 8);
    }

    private Context layer() { return MiStepWindowLayers.context(context); }

    private record Lift(FrameLayout window, View preview) {}

    /** 按给定上下文创建提拖窗内容；2038 回退时整体重建，绝不跨上下文复用 View。 */
    private Lift buildLift(Context host, ClipData clip, Bitmap picture) {
        FrameLayout window = new FrameLayout(host);
        View preview;
        if (picture != null) {
            ImageView image = new ImageView(host);
            image.setImageBitmap(picture);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            preview = image;
        } else {
            TextView text = new TextView(host);
            text.setText(clip.getItemAt(0).getUri() != null ? "\u56fe\u7247" : clip.getItemAt(0).getText());
            text.setTextColor(Color.WHITE);
            text.setGravity(Gravity.CENTER_VERTICAL);
            text.setMaxLines(3);
            text.setEllipsize(TextUtils.TruncateAt.END);
            text.setPadding(dp(10), 0, dp(10), 0);
            preview = text;
        }
        GradientDrawable badge = new GradientDrawable();
        badge.setColor(0xff24282f);
        badge.setCornerRadius(dp(8));
        preview.setBackground(badge);
        window.setAlpha(0f);
        window.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        window.setOnDragListener((view, event) -> {
            if (event.getAction() == DragEvent.ACTION_DRAG_ENDED && liftWindow == view) {
                if (event.getResult()) liftImage = null;
                main.post(() -> { if (liftWindow == view) clearLiftWindow(); });
            }
            return event.getAction() != DragEvent.ACTION_DROP;
        });
        return new Lift(window, preview);
    }

    private WindowManager.LayoutParams liftParams(Bitmap picture, Gesture g) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(dp(112),
                dp(picture != null ? 84 : 60), MiStepWindowLayers.SYSTEM_UI_DIALOG,
                MiStepWindowLayers.passthroughFlags(), PixelFormat.TRANSLUCENT);
        lp.setTitle(MiStepPortalInput.TITLE);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.setFitInsetsTypes(0);
        lp.setFitInsetsSides(0);
        HostWindowPolicy.configure(lp);
        XposedHelpers.setObjectField(lp, "accessibilityTitle", g.identity);
        return lp;
    }

    /** 2017 用 WindowContext 的 WindowManager；失败时换宿主上下文重建窗口与内容再挂 2038。 */
    private boolean attachLift(Lift lift, WindowManager.LayoutParams lp, Gesture g,
            ClipData clip, Bitmap picture) {
        WindowManager layered = MiStepWindowLayers.windowManager(lift.window().getContext());
        if (layered != null) try {
            layered.addView(lift.window(), lp);
            liftWindow = lift.window();
            liftPreviewView = lift.preview();
            liftManager = layered;
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w("MiStepDrag", "lift window 2017 rejected " + unavailable.getClass().getSimpleName());
        }
        Lift fallback = buildLift(context, clip, picture);
        lp.type = MiStepWindowLayers.APPLICATION_OVERLAY;
        try {
            wm.addView(fallback.window(), lp);
            liftWindow = fallback.window();
            liftPreviewView = fallback.preview();
            liftManager = wm;
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w("MiStepDrag", "lift window add failed " + unavailable.getClass().getSimpleName());
            return false;
        }
    }

    private void startWhenReady(Gesture g, FrameLayout window, View preview, ClipData clip, int frames) {
        preview.postOnAnimation(() -> {
            if (liftWindow != window) return;
            boolean started = false;
            try {
                if (gesture == g && g.admits() && g.move != null) {
                    if (!MiStepPortalInput.surfaceReady(preview) && frames > 1) {
                        startWhenReady(g, window, preview, clip, frames - 1);
                        return;
                    }
                    if (currentOwner(g) && MiStepPortalInput.surfaceReady(preview))
                        started = MiStepPortalInput.start(preview, clip, g.move, null);
                }
            } catch (RuntimeException | LinkageError unavailable) {
                // A cancelled physical stream cannot start a drag.
            }
            cancelGesture();
            if (started) {
                Log.i("MiStepDrag", clip.getItemAt(0).getUri() != null
                        ? "Image lift started" : "Text lift started");
                main.postDelayed(removeLift, 60_000L);
            } else {
                Log.d("MiStepDrag", "Content lift could not take the live touch");
                clearLiftWindow();
            }
        });
    }

    private void openWords(Gesture g, String text) {
        cancelGesture();
        Dialog opened = dialog();
        MiStepWordPicker picker = MiStepWordPicker.forWindow(opened.getContext(), text,
                () -> sameScene(g), () -> hideWhileDragging(opened),
                delivered -> finishPanelDrag(opened, delivered), opened::dismiss);
        opened.setContentView(picker);
        MiStepWordPicker.fitWindow(opened.getWindow(), picker);
        if (show(opened)) {
            Log.i("MiStepDrag", "word panel shown");
        } else {
            opened.dismiss();
        }
    }

    private void openImage(Gesture g, Uri uri, Bitmap bitmap) {
        cancelGesture();
        Dialog opened = dialog();
        Context themed = opened.getContext();
        LinearLayout body = new LinearLayout(themed);
        body.setOrientation(LinearLayout.VERTICAL);
        ImageView preview = new ImageView(themed);
        preview.setImageBitmap(bitmap);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setContentDescription("\u56fe\u7247");
        body.addView(preview, new LinearLayout.LayoutParams(dp(300), dp(250)));
        android.widget.Button words = new android.widget.Button(themed);
        words.setText("\u8bc6\u5b57");
        body.addView(words, new LinearLayout.LayoutParams(-1, -2));
        words.setOnClickListener(view -> {
            if (!sameScene(g)) return;
            Bitmap input = bitmap.copy(Bitmap.Config.ARGB_8888, false);
            if (input == null) return;
            opened.dismiss();
            gesture = g;
            g.released = true;
            recognize(g, input);
        });
        boolean[] delivered = {false};
        preview.setOnLongClickListener(view -> {
            if (!sameScene(g)) return false;
            boolean started = view.startDragAndDrop(imageClip(uri),
                    new View.DragShadowBuilder(view), MiStepContentDrag.LOCAL,
                    View.DRAG_FLAG_GLOBAL | View.DRAG_FLAG_GLOBAL_URI_READ);
            if (started) hideWhileDragging(opened);
            return started;
        });
        preview.setOnDragListener((view, event) -> {
            if (event.getAction() == DragEvent.ACTION_DRAG_ENDED) {
                delivered[0] = event.getResult();
                finishPanelDrag(opened, delivered[0]);
            }
            return event.getAction() != DragEvent.ACTION_DROP;
        });
        opened.setOnDismissListener(dialog -> {
            if (panel == opened) panel = null;
            preview.setImageDrawable(null);
            bitmap.recycle();
            if (!delivered[0]) discard(uri);
        });
        opened.setContentView(body);
        if (show(opened)) Log.i("MiStepDrag", "image panel shown");
        else {
            preview.setImageDrawable(null);
            bitmap.recycle();
            discard(uri);
        }
    }

    /** 起拖瞬间让弹窗透明且不接收触摸，落点才能穿到下层。 */
    private void hideWhileDragging(Dialog dialog) {
        if (dialog == null || dialog.getWindow() == null) return;
        MiStepDragPopup.hide(dialog.getWindow());
        main.removeCallbacks(panelDragTimeout);
        main.postDelayed(panelDragTimeout, 10_000L);
    }

    /** 投递成功即关闭；取消则恢复原样供重拖。 */
    private void finishPanelDrag(Dialog dialog, boolean delivered) {
        main.removeCallbacks(panelDragTimeout);
        if (dialog == null) return;
        if (delivered) {
            try { dialog.dismiss(); } catch (RuntimeException ignored) { }
        } else {
            MiStepDragPopup.restore(dialog.getWindow());
        }
    }

    private Dialog dialog() {
        Dialog dialog = new Dialog(MiStepWindowLayers.context(context),
                android.R.style.Theme_Material_Dialog_NoActionBar);
        Window window = dialog.getWindow();
        window.setType(MiStepWindowLayers.SYSTEM_UI_DIALOG);
        WindowManager.LayoutParams attrs = window.getAttributes();
        attrs.setTitle("MiStepContentPanel");
        attrs.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        HostWindowPolicy.configure(attrs);
        window.setAttributes(attrs);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnDismissListener(d -> { if (panel == dialog) panel = null; });
        return dialog;
    }

    private boolean show(Dialog dialog) {
        main.removeCallbacks(panelDragTimeout);
        try {
            panel = dialog;
            dialog.show();
            return true;
        } catch (RuntimeException unavailable) {
            Log.w("MiStepDrag", "panel 2017 show rejected " + unavailable.getClass().getSimpleName());
        }
        try {
            dialog.getWindow().setType(MiStepWindowLayers.APPLICATION_OVERLAY);
            dialog.show();
            panel = dialog;
            return true;
        } catch (RuntimeException unavailable) {
            panel = null;
            Log.w("MiStepDrag", "panel show failed " + unavailable.getClass().getSimpleName());
            return false;
        }
    }

    private boolean background(Runnable task) {
        try {
            worker.execute(task);
            return true;
        } catch (RejectedExecutionException busy) {
            return false;
        }
    }

    private boolean currentOwner(Gesture g) { return gesture == g && sameScene(g); }

    private boolean sameScene(Gesture g) { return g.owner.equals(source.get()); }

    private void cancelGesture() {
        Gesture previous = gesture;
        gesture = null;
        main.removeCallbacks(liftIfReady);
        if (previous != null) {
            if (previous.move != null) previous.move.recycle();
            if (previous.stagedPreview != null) previous.stagedPreview.recycle();
            discard(previous.stagedImage);
            previous.move = null;
            previous.stagedPreview = null;
            previous.stagedImage = null;
        }
        if (recognition != null) {
            recognition.close();
            recognition = null;
        }
    }

    void otherDragStarted() {
        if (liftWindow == null && panel == null) cancelGesture();
    }

    NativeLift nativeLift(ClipDescription description) {
        PersistableBundle extras = description == null ? null : description.getExtras();
        return liftId != null && extras != null && liftId.equals(extras.getString(LIFT_ID))
                ? nativeLift : null;
    }

    void close() {
        cancelGesture();
        clearLiftWindow();
        if (panel != null) {
            Dialog old = panel;
            panel = null;
            old.dismiss();
        }
    }

    private void clearLiftWindow() {
        main.removeCallbacks(removeLift);
        View window = liftWindow;
        WindowManager manager = liftManager == null ? wm : liftManager;
        liftWindow = null;
        liftPreviewView = null;
        liftManager = null;
        liftId = null;
        nativeLift = null;
        if (window != null) try {
            manager.removeView(window);
        } catch (IllegalArgumentException unavailable) {
            // Window attachment can fail before a source surface exists.
        }
        if (liftPreview != null) {
            liftPreview.recycle();
            liftPreview = null;
        }
        discard(liftImage);
        liftImage = null;
    }

    private void discard(Uri uri) {
        if (uri == null) return;
        background(() -> {
            Bundle request = new Bundle();
            request.putParcelable("uri", uri);
            MiStepPortalRelay.call(context, MiStepPortalRelay.DISCARD, request);
        });
    }

    private int dp(int value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }

    private static int[] bounds(Rect value) {
        return new int[]{value.left, value.top, value.right, value.bottom};
    }

    private static double distance(float x, float y, float otherX, float otherY) {
        return Math.hypot(x - otherX, y - otherY);
    }

    private static ClipData imageClip(Uri uri) {
        return new ClipData("Mi Step", new String[]{"image/jpeg"}, new ClipData.Item(uri));
    }
}
