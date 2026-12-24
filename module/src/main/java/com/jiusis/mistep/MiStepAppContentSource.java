package com.jiusis.mistep;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Selection;
import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/** Optional source-process scope for explicit lifts from a real, focused app view. */
final class MiStepAppContentSource {
    private static final String TAG = "MiStepDrag";
    static final String ACTIVE_USER_SETTING = "mistep_drag_user";
    static final int MAX_TEXT = MiStepContentSourcePolicy.MAX_TEXT;
    private static final long GESTURE_TIMEOUT_MS = 60_000L;
    private static final long SECOND_FINGER_WINDOW_MS = 300L;
    private static final long WORD_HOLD_MS = 900L;
    private static boolean installed;
    private final MiStepImageExtractionLease lease = new MiStepImageExtractionLease();
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1));
    private Gesture current;

    private static final class Gesture {
        final View root;
        final long down;
        final int pointer;
        final int x, y, screenX, screenY, slop;
        int second = -1;
        float secondX, secondY;
        volatile boolean cancelled;
        boolean moved, publishing;
        ClipData clip;
        byte[] imageBytes;
        String fallbackText;
        View source;
        Drawable image;
        Runnable prepare, expire, imageTimeout;
        /** 图片正在编码/发布：期间消费 MOVE，防止原应用抢走手势。 */
        volatile boolean imagePending;

        Gesture(View root, MotionEvent event) {
            this.root = root;
            down = event.getDownTime();
            pointer = event.getPointerId(0);
            x = (int) event.getX();
            y = (int) event.getY();
            int[] rootLocation = new int[2];
            root.getLocationOnScreen(rootLocation);
            screenX = x + rootLocation[0];
            screenY = y + rootLocation[1];
            slop = ViewConfiguration.get(root.getContext()).getScaledTouchSlop();
        }
    }

    static boolean supports(String pkg, int uid) {
        int appId = uid % 100_000;
        return appId >= 10_000 && appId <= 19_999 && pkg != null
                && !pkg.equals("com.jiusis.mistep") && !pkg.equals("com.android.fileexplorer")
                && !pkg.equals("com.mi.android.globalFileexplorer");
    }

    static synchronized void install() {
        if (installed) return;
        MiStepAppContentSource source = new MiStepAppContentSource();
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "dispatchTouchEvent", MotionEvent.class,
                    new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam call) {
                            try {
                                if (source.onTouch((Activity) call.thisObject, (MotionEvent) call.args[0]))
                                    call.setResult(true);
                            } catch (RuntimeException unavailable) {
                                source.clear();
                            }
                        }
                    });
            installed = true;
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w(TAG, "App content source unavailable", unavailable);
        }
    }

    private boolean onTouch(Activity activity, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            clear();
            if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) || !canLift(activity)
                    || !sourceEnabled(activity)) return false;
            View root = activity.getWindow().peekDecorView();
            Gesture gesture = new Gesture(root, event);
            current = gesture;
            gesture.prepare = () -> prepare(activity, gesture);
            gesture.expire = () -> { if (current == gesture) clear(); };
            // 提前 140ms 预提取，给微信图片 PixelCopy + 编码 + MediaStore 发布留足余量，抢在 400ms 长按菜单前就绪。
            long prepareDelay = Math.max(1L, ViewConfiguration.getLongPressTimeout() - 140L);
            root.postDelayed(gesture.prepare, prepareDelay);
            root.postDelayed(gesture.expire, GESTURE_TIMEOUT_MS);
            return false;
        }
        Gesture gesture = current;
        if (gesture == null) return false;
        if (event.getDownTime() != gesture.down || event.getPointerId(0) != gesture.pointer
                || !canContinue(activity, gesture)) {
            if (gesture.clip != null || gesture.imagePending) {
                Log.i(TAG, "lift cancelled reason=state pkg=" + activity.getPackageName());
            }
            clear();
            return false;
        }
        if (gesture.second >= 0) {
            if (action != MotionEvent.ACTION_MOVE || event.getPointerCount() != 2
                    || event.getPointerId(1) != gesture.second
                    || Math.hypot(event.getX(0) - gesture.x, event.getY(0) - gesture.y) > gesture.slop
                    || Math.hypot(event.getX(1) - gesture.secondX, event.getY(1) - gesture.secondY)
                            > gesture.slop) clear();
            return false;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN && event.getPointerCount() == 2
                && event.getEventTime() - gesture.down <= SECOND_FINGER_WINDOW_MS && !gesture.moved
                && Math.hypot(event.getX(0) - gesture.x, event.getY(0) - gesture.y) <= gesture.slop) {
            gesture.second = event.getPointerId(1);
            gesture.secondX = event.getX(1);
            gesture.secondY = event.getY(1);
            gesture.root.removeCallbacks(gesture.prepare);
            gesture.prepare = () -> showWords(activity, gesture);
            gesture.root.postDelayed(gesture.prepare, WORD_HOLD_MS);
            return false;
        }
        if (action != MotionEvent.ACTION_MOVE || event.getPointerCount() != 1) {
            if (gesture.clip != null || gesture.imagePending) {
                Log.i(TAG, "lift cancelled reason=action_" + action + " pkg=" + activity.getPackageName());
            }
            clear();
            return false;
        }
        if (Math.hypot(event.getX() - gesture.x, event.getY() - gesture.y) <= gesture.slop) return false;
        // 已预提取出可拖内容、内存图字节或正在编码/发布：允许直接起拖/等待，不再按 400ms 门槛误杀。
        if (gesture.clip == null && gesture.imageBytes == null && !gesture.imagePending
                && event.getEventTime() - gesture.down < ViewConfiguration.getLongPressTimeout()) {
            clear();
            return false;
        }
        gesture.moved = true;
        if (gesture.clip != null) return begin(activity, gesture);
        // 真正拖动时才把内存图片发布成临时 URI（用户只长按不拖时 0 字节落盘，绝不在相册留垃圾）。
        if (gesture.imageBytes != null && !gesture.publishing) {
            startPublishOnMove(activity, gesture);
            return true;
        }
        // 图片仍在编码/发布：先吃掉移动事件，等回调回来再起拖。
        if (gesture.imagePending || gesture.publishing) return true;
        return begin(activity, gesture);
    }

    private void showWords(Activity activity, Gesture gesture) {
        if (current != gesture || !canLift(activity) || !sourceEnabled(activity)) return;
        View source = findSource(activity.getPackageName(), gesture);
        String text = source == null ? null : readableText(source, gesture);
        if (text != null) {
            Bundle request = new Bundle();
            request.putLong("down", gesture.down);
            request.putString("text", text);
            if (MiStepPortalRelay.isAccepted(MiStepPortalRelay.call(activity, MiStepPortalRelay.APP_WORDS, request))) {
                clear();
                return;
            }
        }
        clear();
        if (text != null) MiStepWordPicker.show(activity, text,
                () -> !activity.isFinishing() && !activity.isDestroyed() && sourceEnabled(activity));
    }

    private void prepare(Activity activity, Gesture gesture) {
        if (current != gesture || !canContinue(activity, gesture) || !sourceEnabled(activity)) {
            Log.i(TAG, "prepare skipped reason=state");
            return;
        }
        if (!lease.acquire(android.os.SystemClock.uptimeMillis())) {
            Log.i(TAG, "prepare skipped reason=busy");
            return;
        }
        String pkg = activity.getPackageName();
        View source = findSource(pkg, gesture);
        if (source == null) {
            lease.release();
            Log.i(TAG, "prepare skipped reason=no_source pkg=" + pkg);
            return;
        }
        boolean textSource = isWechatTextSource(pkg, source);
        if (MiStepContentSourcePolicy.isActionControl(source)
                && !MiStepContentSourcePolicy.isWechatTextContent(pkg, textSource,
                        textSource ? readableText(source, gesture) : null)) {
            lease.release();
            Log.i(TAG, "prepare skipped reason=action_control pkg=" + pkg);
            return;
        }
        gesture.source = source;
        String text = readableText(source, gesture);
        Drawable drawable = imageDrawable(pkg, source);
        boolean declared = drawable == null && declaredImage(pkg, source);
        boolean neatTextSource = "com.tencent.mm".equals(pkg) && isWechatNeatTextView(source);
        MiStepViewSemanticContent.Result semantic = drawable == null && !declared
                && !neatTextSource
                ? MiStepViewSemanticContent.find(source, gesture.screenX, gesture.screenY,
                        Math.max(1, MiStepDragImageProvider.MAX_EDGE / 8))
                : null;
        if (text == null && semantic != null) text = semantic.text();
        boolean semanticTextSource = text != null && !(source instanceof TextView)
                && "com.tencent.mm".equals(pkg);
        boolean image = !semanticTextSource
                && (drawable != null || declared || (semantic != null && semantic.hasImage()));
        if (text == null && !image) {
            lease.release();
            Log.i(TAG, "prepare skipped reason=no_content pkg=" + pkg);
            return;
        }
        if (!image) {
            lease.release();
            gesture.clip = ClipData.newPlainText("Mi Step", text);
            if (gesture.moved) begin(activity, gesture);
            return;
        }
        // 禁止把视频气泡/播放器缩略图当静态图片截成 JPG 拖出。
        if (isVideoControl(source)) {
            lease.release();
            Log.i(TAG, "prepare skipped reason=video_cover pkg=" + pkg);
            if (text != null) {
                gesture.clip = ClipData.newPlainText("Mi Step", text);
                if (gesture.moved) begin(activity, gesture);
            }
            return;
        }
        // 图片：预提取阶段只在内存完成编码，不提前写盘；等真正拖动时再发布临时 URI。
        gesture.imagePending = true;
        gesture.image = drawable;
        gesture.fallbackText = text;
        final String label = text;
        gesture.imageTimeout = () -> {
            if (current == gesture && (gesture.imagePending || gesture.publishing)) {
                Log.i(TAG, "image lift timed out pkg=" + pkg);
                clear();
            }
        };
        gesture.root.postDelayed(gesture.imageTimeout, 1_500L);
        if (drawable == null) {
            Bitmap direct = viewDirectBitmap(pkg, source);
            if (direct != null) {
                encodeAndPublish(activity, gesture, direct, label, false);
                return;
            }
            Rect region = semantic == null ? null : semantic.image();
            startSemanticCapture(activity, gesture, text, region);
            return;
        }
        Bitmap unwrapped = unwrapBitmap(drawable);
        if (unwrapped != null) {
            encodeAndPublish(activity, gesture, unwrapped, label, false);
            return;
        }
        Bitmap bitmap = imageBitmap(source, drawable);
        if (bitmap == null) {
            // Drawable 确实画不出来时才退回 PixelCopy 抓当前视图。
            Log.i(TAG, "image drawable empty, fallback pixel copy pkg=" + pkg);
            startSemanticCapture(activity, gesture, text, null);
            return;
        }
        encodeAndPublish(activity, gesture, bitmap, label, true);
    }

    /** 预提取阶段只在内存编码，不写任何外部文件。 */
    private void encodeAndPublish(Activity activity, Gesture gesture, Bitmap bitmap, String text,
            boolean recycle) {
        try {
            worker.execute(() -> {
                byte[] bytes = null;
                try {
                    if (!gesture.cancelled) bytes = encode(bitmap);
                } catch (RuntimeException unavailable) {
                    Log.i(TAG, "encode failed");
                } finally {
                    if (recycle) bitmap.recycle();
                    lease.release();
                }
                deliver(activity, gesture, bytes, text);
            });
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            if (recycle) bitmap.recycle();
            lease.release();
            clear();
        }
    }

    /**
     * 语义图片节点：主线程按局部矩形发起异步 PixelCopy（不阻塞、不在后台碰 View），
     * 回调成功后再交给 worker 校验与编码。
     */
    private void startSemanticCapture(Activity activity, Gesture gesture, String text,
            android.graphics.Rect local) {
        View source = gesture.source;
        if (source == null || source.getWidth() <= 0 || source.getHeight() <= 0) {
            finishWithoutImage(activity, gesture, text);
            return;
        }
        int[] origin = new int[2];
        source.getLocationInWindow(origin);
        android.graphics.Rect area = local != null && !local.isEmpty()
                ? new android.graphics.Rect(local)
                : new android.graphics.Rect(0, 0, source.getWidth(), source.getHeight());
        area.offset(origin[0], origin[1]);
        float scale = Math.min(1f, (float) MiStepDragImageProvider.MAX_EDGE
                / Math.max(area.width(), area.height()));
        int width = Math.max(1, Math.round(area.width() * scale));
        int height = Math.max(1, Math.round(area.height() * scale));
        Bitmap bitmap;
        try {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        } catch (IllegalArgumentException | OutOfMemoryError exhausted) {
            finishWithoutImage(activity, gesture, text);
            return;
        }
        try {
            PixelCopy.request(activity.getWindow(), area, bitmap, copyResult -> {
                if (copyResult != PixelCopy.SUCCESS) {
                    bitmap.recycle();
                    finishWithoutImage(activity, gesture, text);
                    return;
                }
                encodeSemantic(activity, gesture, bitmap, text, local == null || local.isEmpty());
            }, new android.os.Handler(android.os.Looper.getMainLooper()));
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w(TAG, "semantic pixel copy unavailable");
            bitmap.recycle();
            finishWithoutImage(activity, gesture, text);
        }
    }

    private void encodeSemantic(Activity activity, Gesture gesture, Bitmap bitmap, String text,
            boolean rejectBlankFrame) {
        try {
            worker.execute(() -> {
                byte[] bytes = null;
                try {
                    if (!gesture.cancelled && !transparent(bitmap)
                            && (!rejectBlankFrame || !MiStepContentSourcePolicy.isBlankCapture(bitmap)))
                        bytes = encode(bitmap);
                } finally {
                    bitmap.recycle();
                    lease.release();
                }
                deliver(activity, gesture, bytes, text);
            });
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            bitmap.recycle();
            lease.release();
            clear();
        }
    }

    /** 收尾：先只保存在内存；只有用户已经开始拖动时才落盘发布，未拖动绝不写盘。 */
    private void deliver(Activity activity, Gesture gesture, byte[] bytes, String text) {
        if (gesture.cancelled) return;
        gesture.root.post(() -> {
            if (current != gesture || gesture.second >= 0) return;
            gesture.imagePending = false;
            gesture.imageBytes = bytes;
            gesture.fallbackText = text;
            if (bytes == null) {
                if (text != null) {
                    gesture.clip = ClipData.newPlainText("Mi Step", text);
                    if (gesture.moved) begin(activity, gesture);
                } else {
                    clear();
                }
                return;
            }
            if (gesture.moved && !gesture.publishing) {
                startPublishOnMove(activity, gesture);
            }
        });
    }

    /** 真正开始拖动时才把内存字节发布成 URI 并立刻起拖；起拖失败立即删除临时条目。 */
    private void startPublishOnMove(Activity activity, Gesture gesture) {
        byte[] bytes = gesture.imageBytes;
        if (bytes == null || gesture.publishing || gesture.cancelled) return;
        gesture.publishing = true;
        gesture.imagePending = true;
        String text = gesture.fallbackText;
        Context context = activity.getApplicationContext();
        try {
            worker.execute(() -> {
                Uri uri = gesture.cancelled ? null : publishImage(context, bytes);
                gesture.root.post(() -> {
                    if (current != gesture || gesture.second >= 0) {
                        if (uri != null && "media".equals(uri.getAuthority())) {
                            MiStepDragMedia.delete(context.getContentResolver(), uri);
                        }
                        return;
                    }
                    gesture.publishing = false;
                    gesture.imagePending = false;
                    if (uri != null) {
                        gesture.clip = new ClipData("Mi Step", new String[]{"image/jpeg"},
                                new ClipData.Item(uri));
                    } else if (text != null) {
                        gesture.clip = ClipData.newPlainText("Mi Step", text);
                    } else {
                        Log.i(TAG, "publish failed and no text fallback");
                        clear();
                        return;
                    }
                    if (!begin(activity, gesture) && uri != null
                            && "media".equals(uri.getAuthority())) {
                        MiStepDragMedia.delete(context.getContentResolver(), uri);
                    }
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            gesture.publishing = false;
            gesture.imagePending = false;
            clear();
        }
    }

    private void finishWithoutImage(Activity activity, Gesture gesture, String text) {
        lease.release();
        gesture.imagePending = false;
        if (text == null) {
            // 没有可拖内容：立刻放行手势，别在 1.5s 内吞掉用户触摸。
            clear();
            return;
        }
        gesture.clip = ClipData.newPlainText("Mi Step", text);
        if (gesture.moved) begin(activity, gesture);
    }

    private static boolean transparent(Bitmap bitmap) {
        int stepX = Math.max(1, bitmap.getWidth() / 8);
        int stepY = Math.max(1, bitmap.getHeight() / 8);
        for (int y = 0; y < bitmap.getHeight(); y += stepY)
            for (int x = 0; x < bitmap.getWidth(); x += stepX)
                if (android.graphics.Color.alpha(bitmap.getPixel(x, y)) > 8) return false;
        return true;
    }

    private static boolean sourceEnabled(Context context) {
        try {
            return Settings.Global.getInt(context.getContentResolver(), ACTIVE_USER_SETTING, -1) >= 0
                    && MiStepDragImageProvider.workspaceVisible(context);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static Uri publishImage(Context context, byte[] bytes) {
        try {
            Bundle request = new Bundle();
            request.putByteArray("image", bytes);
            Bundle result = context.getContentResolver().call(MiStepDragImageProvider.ROOT,
                    "store_image", null, request);
            Uri uri = result == null ? null : result.getParcelable("uri", Uri.class);
            if (uri != null) return uri;
        } catch (RuntimeException providerUnavailable) {
            Log.i(TAG, "store_image unavailable, fallback MediaStore: "
                    + providerUnavailable.getClass().getSimpleName());
        }
        if (!sourceEnabled(context)) return null;
        Uri uri = MiStepDragMedia.publish(context, bytes);
        if (uri == null) Log.i(TAG, "MediaStore image fallback returned null");
        if (uri != null) CompletableFuture.delayedExecutor(MiStepDragMedia.TTL_MS, TimeUnit.MILLISECONDS)
                .execute(() -> MiStepDragMedia.delete(context.getContentResolver(), uri));
        return uri;
    }

    /** 尝试从微信 WxImageView / SubsamplingScaleImageView 直接取原解码 Bitmap，避免退化为屏幕截图。 */
    private static Bitmap viewDirectBitmap(String pkg, View view) {
        if (!"com.tencent.mm".equals(pkg) || view == null) return null;
        for (String field : new String[]{"bitmap", "mBitmap"}) {
            try {
                Object value = XposedHelpers.getObjectField(view, field);
                if (value instanceof Bitmap bmp && !bmp.isRecycled()
                        && bmp.getWidth() > 0 && bmp.getHeight() > 0) return bmp;
            } catch (RuntimeException | Error ignored) { }
        }
        return null;
    }

    /** 递归解包 BitmapDrawable / DrawableWrapper / LayerDrawable / QQ TIM URLDrawable 的原始 Bitmap。 */
    private static Bitmap unwrapBitmap(Drawable drawable) {
        return unwrapBitmap(drawable, 0);
    }

    private static Bitmap unwrapBitmap(Drawable drawable, int depth) {
        if (drawable == null || depth > 4) return null;
        if (drawable instanceof BitmapDrawable bitmap) {
            Bitmap image = bitmap.getBitmap();
            return image == null || image.isRecycled() ? null : image;
        }
        if (drawable instanceof android.graphics.drawable.DrawableWrapper wrapper) {
            Bitmap inner = unwrapBitmap(wrapper.getDrawable(), depth + 1);
            if (inner != null) return inner;
        }
        if (drawable instanceof android.graphics.drawable.LayerDrawable layers) {
            for (int i = layers.getNumberOfLayers() - 1; i >= 0; i--) {
                Bitmap inner = unwrapBitmap(layers.getDrawable(i), depth + 1);
                if (inner != null) return inner;
            }
        }
        // QQ/TIM URLDrawable、RegionDrawable、Glide 包装 Drawable：尝试反射取内部 Drawable 或 Bitmap。
        for (String method : new String[]{"getCurrDrawable", "getDrawable", "getCurrent"}) {
            try {
                Object next = XposedHelpers.callMethod(drawable, method);
                if (next instanceof Drawable child && child != drawable) {
                    Bitmap inner = unwrapBitmap(child, depth + 1);
                    if (inner != null) return inner;
                }
            } catch (RuntimeException | Error ignored) { }
        }
        for (String method : new String[]{"getBitmap", "getFirstFrame"}) {
            try {
                Object value = XposedHelpers.callMethod(drawable, method);
                if (value instanceof Bitmap bmp && !bmp.isRecycled()
                        && bmp.getWidth() > 0 && bmp.getHeight() > 0) return bmp;
            } catch (RuntimeException | Error ignored) { }
        }
        for (String field : new String[]{"mBitmap", "bitmap"}) {
            try {
                Object value = XposedHelpers.getObjectField(drawable, field);
                if (value instanceof Bitmap bmp && !bmp.isRecycled()
                        && bmp.getWidth() > 0 && bmp.getHeight() > 0) return bmp;
            } catch (RuntimeException | Error ignored) { }
        }
        return null;
    }

    private static Bitmap imageBitmap(View view, Drawable drawable) {
        if (drawable == null) return null;
        int width = Math.max(1, drawable.getIntrinsicWidth() > 0 ? drawable.getIntrinsicWidth()
                : view.getWidth() > 0 ? view.getWidth() : 1);
        int height = Math.max(1, drawable.getIntrinsicHeight() > 0 ? drawable.getIntrinsicHeight()
                : view.getHeight() > 0 ? view.getHeight() : 1);
        float scale = Math.min(1f, (float) MiStepDragImageProvider.MAX_EDGE / Math.max(width, height));
        Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round(width * scale)),
                Math.max(1, Math.round(height * scale)), Bitmap.Config.ARGB_8888);
        Rect oldBounds = drawable.copyBounds();
        try {
            // 不再一刀切拒收 Animatable（TIM URLDrawable 常实现 Animatable），直接绘制并判空。
            drawable.setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
            drawable.draw(new Canvas(bitmap));
            if (transparent(bitmap)) {
                bitmap.recycle();
                return null;
            }
            return bitmap;
        } catch (RuntimeException unavailable) {
            bitmap.recycle();
            return null;
        } finally {
            // 原 App 还在用这个 Drawable，必须还原 bounds。
            drawable.setBounds(oldBounds);
        }
    }

    static byte[] encode(Bitmap original) {
        if (original == null || original.isRecycled() || original.getWidth() <= 0
                || original.getHeight() <= 0) return null;
        float scale = Math.min(1f, (float) MiStepDragImageProvider.MAX_EDGE
                / Math.max(original.getWidth(), original.getHeight()));
        Bitmap scaled = null, image = null;
        try {
            scaled = Bitmap.createScaledBitmap(original, Math.max(1, Math.round(original.getWidth() * scale)),
                    Math.max(1, Math.round(original.getHeight() * scale)), true);
            image = scaled.getConfig() == Bitmap.Config.HARDWARE
                    ? scaled.copy(Bitmap.Config.ARGB_8888, false) : scaled;
            if (image == null) return null;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            for (int quality : new int[]{90, 76, 58}) {
                bytes.reset();
                if (image.compress(Bitmap.CompressFormat.JPEG, quality, bytes)
                        && bytes.size() <= MiStepDragImageProvider.MAX_BYTES) return bytes.toByteArray();
            }
            return null;
        } finally {
            if (image != null && image != scaled) image.recycle();
            if (scaled != null && scaled != original) scaled.recycle();
        }
    }

    private boolean begin(Activity activity, Gesture gesture) {
        if (gesture.clip == null) return false;
        if (!canBegin(activity, gesture)) {
            Log.i(TAG, "begin skipped pkg=" + activity.getPackageName());
            return false;
        }
        boolean image = gesture.clip.getItemAt(0).getUri() != null;
        if (!image && (gesture.source instanceof TextView
                || isWechatTextSource(activity.getPackageName(), gesture.source))) {
            String offered = gesture.clip.getItemAt(0).getText() == null
                    ? null : gesture.clip.getItemAt(0).getText().toString();
            String currentText = readableText(gesture.source, gesture);
            if (!MiStepContentSourcePolicy.textStillAvailable(offered, currentText)) {
                Log.i(TAG, "begin skipped reason=text_changed pkg=" + activity.getPackageName());
                return false;
            }
        }
        clear();
        int flags = View.DRAG_FLAG_GLOBAL;
        if (image) flags |= View.DRAG_FLAG_GLOBAL_URI_READ;
        try {
            boolean started = gesture.source.startDragAndDrop(gesture.clip,
                    new View.DragShadowBuilder(gesture.source), null, flags);
            if (!started) Log.i(TAG, "startDrag returned false image=" + image
                    + " pkg=" + activity.getPackageName());
            return started;
        } catch (RuntimeException unavailable) {
            Log.i(TAG, "startDrag failed " + unavailable.getClass().getSimpleName());
            return false;
        }
    }

    private boolean canBegin(Activity activity, Gesture gesture) {
        if (current != gesture || !canContinue(activity, gesture)
                || gesture.second >= 0 || !sourceEnabled(activity)
                || SystemClock.uptimeMillis() - gesture.down >= GESTURE_TIMEOUT_MS
                || !alive(gesture.source)) return false;
        return true;
    }

    private void clear() {
        Gesture gesture = current;
        current = null;
        if (gesture != null) {
            gesture.cancelled = true;
            gesture.root.removeCallbacks(gesture.prepare);
            gesture.root.removeCallbacks(gesture.expire);
            if (gesture.imageTimeout != null) gesture.root.removeCallbacks(gesture.imageTimeout);
            gesture.imagePending = false;
        }
    }

    private static boolean canLift(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed() || activity.getWindow() == null)
            return false;
        View decor = activity.getWindow().peekDecorView();
        return decor != null && decor.hasWindowFocus() && decor.isShown() && decor.getDisplay() != null
                && decor.getDisplay().getDisplayId() == 0;
    }

    /** 同一触摸流内续行校验：允许同应用 PopupWindow（如微信长按气泡）短暂借走焦点，不误杀已就绪拖拽。 */
    private static boolean canContinue(Activity activity, Gesture gesture) {
        if (activity.isFinishing() || activity.isDestroyed() || activity.getWindow() == null)
            return false;
        View decor = activity.getWindow().peekDecorView();
        return decor != null && decor == gesture.root && decor.isShown()
                && decor.getDisplay() != null && decor.getDisplay().getDisplayId() == 0;
    }

    private static View findSource(String pkg, Gesture gesture) {
        ArrayDeque<View> pending = new ArrayDeque<>();
        boolean rootHit = hits(gesture.root, gesture);
        if (rootHit) pending.push(gesture.root);
        int minImage = Math.round(56 * gesture.root.getResources().getDisplayMetrics().density);
        int rootW = gesture.root.getWidth();
        int rootH = gesture.root.getHeight();
        View textCandidate = null;
        View imageCandidate = null;
        View semantic = null;
        View deepestLeaf = null;
        int visited = 0;
        int excludedControls = 0;
        boolean wechat = "com.tencent.mm".equals(pkg);
        for (; visited < 512 && !pending.isEmpty(); visited++) {
            View view = pending.pop();
            boolean neatText = wechat && isWechatNeatTextView(view);
            boolean textSource = view instanceof TextView || neatText;
            String viewText = textSource ? readableText(view, gesture) : null;
            String semanticText = null;
            boolean wechatBackdrop = wechat && isWechatBackdrop(view, rootW, rootH);
            if (wechat && !wechatBackdrop && !neatText && !(view instanceof TextView)
                    && !(view instanceof ViewGroup) && view.getAccessibilityNodeProvider() != null) {
                semanticText = readableText(view, gesture);
            }
            if (MiStepContentSourcePolicy.isActionControl(view)
                    && !MiStepContentSourcePolicy.isWechatTextContent(pkg, textSource, viewText)
                    && semanticText == null) {
                excludedControls++;
                continue;
            }
            if (!(view instanceof ViewGroup)) deepestLeaf = view;
            if (semanticText != null) {
                if (!wechat || !isWechatChatMetadataView(view, gesture, semanticText)) return view;
                continue;
            }
            if (wechat && textSource && viewText != null
                    && isWechatChatMetadataView(view, gesture, viewText)) continue;
            if (neatText && viewText != null) return view;
            if (view instanceof TextView text) {
                String value = viewText;
                if (value != null) {
                    // 选区或常规消息文本（多行或超过 10 字）在最上层直接命中，不被底层背景 ImageView 截走。
                    if (text.hasSelection() || text.getLineCount() > 1 || value.length() > 10)
                        return view;
                    if (textCandidate == null) textCandidate = view;
                }
            }
            if (!(view instanceof ViewGroup) && view.getWidth() >= minImage && view.getHeight() >= minImage
                    && !wechatBackdrop
                    && (imageDrawable(pkg, view) != null || declaredImage(pkg, view))) {
                // 同一触点上若还有真实文字，先完成文字遍历，再决定是否使用图片候选。
                if (wechat) {
                    if (imageCandidate == null) imageCandidate = view;
                    continue;
                }
                // 已有上层短文字时：排除全屏壁纸与气泡底图，仅当底图面积 >= 文字 4 倍（如图片上的时长/角标）才优先取图。
                if (textCandidate != null) {
                    long textArea = (long) textCandidate.getWidth() * textCandidate.getHeight();
                    long imageArea = (long) view.getWidth() * view.getHeight();
                    boolean backdrop = rootW > 0 && rootH > 0
                            && view.getWidth() >= rootW * 9 / 10 && view.getHeight() >= rootH * 7 / 10;
                    if (backdrop || imageArea < textArea * 4L) continue;
                }
                return view;
            }
            if (!wechatBackdrop && semantic == null && view.getAccessibilityNodeProvider() != null)
                semantic = view;
            if (view instanceof ViewGroup group) {
                // 先过滤命中的子视图再入栈，避免微信聊天列表大量未命中兄弟节点耗尽遍历配额。
                int count = group.getChildCount();
                for (int i = 0; i < count; i++) {
                    View child = group.getChildAt(i);
                    if (hits(child, gesture)) pending.push(child);
                }
            }
        }
        if (textCandidate != null) return textCandidate;
        if (semantic != null) return semantic;
        if (imageCandidate != null) return imageCandidate;
        Log.i(TAG, "no_source leaf="
                + (deepestLeaf == null ? "none" : deepestLeaf.getClass().getSimpleName())
                + " rootHit=" + rootHit + " visited=" + visited + " actionControls=" + excludedControls
                + " textCandidate=" + (textCandidate == null ? "none"
                        : textCandidate.getClass().getSimpleName())
                + " imageCandidate=" + (imageCandidate == null ? "none"
                        : imageCandidate.getClass().getSimpleName())
                + " pkg=" + pkg);
        return null;
    }

    private static boolean isWechatTextSource(String pkg, View view) {
        return "com.tencent.mm".equals(pkg) && view != null
                && (view instanceof TextView || isWechatNeatTextView(view));
    }

    private static boolean isWechatNeatTextView(View view) {
        for (Class<?> type = view == null ? null : view.getClass();
                type != null && type != Object.class; type = type.getSuperclass()) {
            if (MiStepContentSourcePolicy.isWechatNeatTextClassName(type.getName())) return true;
        }
        return false;
    }

    private static boolean isWechatBackdrop(View view, int rootW, int rootH) {
        boolean imageView = view instanceof ImageView
                || declaredImage("com.tencent.mm", view);
        return MiStepContentSourcePolicy.isWechatBackdrop(view.getClass().getName(), imageView,
                view.getWidth(), view.getHeight(), rootW, rootH);
    }

    private static boolean isWechatChatMetadataView(View view, Gesture gesture, CharSequence text) {
        if (!isWechatChatListView(view)) return false;
        Rect bounds = new Rect();
        if (!view.getGlobalVisibleRect(bounds) || bounds.isEmpty()) return false;
        int rootW = gesture.root.getWidth();
        boolean centered = rootW > 0
                && Math.abs(bounds.centerX() - rootW / 2f) <= rootW * 0.14f;
        int[] rootLocation = new int[2];
        gesture.root.getLocationOnScreen(rootLocation);
        float leftMargin = bounds.left - rootLocation[0];
        float rightMargin = rootLocation[0] + rootW - bounds.right;
        boolean symmetricCentered = rootW > 0
                && Math.abs(leftMargin - rightMargin) <= rootW * 0.08f;
        boolean narrow = rootW > 0 && bounds.width() <= rootW * 0.35f;
        boolean plainText = view instanceof TextView;
        boolean singleLine = plainText
                ? ((TextView) view).getLineCount() == 1
                : bounds.height() <= 48 * gesture.root.getResources().getDisplayMetrics().density;
        boolean videoControl = plainText && MiStepContentSourcePolicy.isWechatVideoDuration(text)
                && isVideoControl(view);
        boolean senderStructure = plainText && isWechatSenderLabel(view, gesture, bounds);
        return MiStepContentSourcePolicy.isWechatChatMetadata(text, true, plainText, singleLine,
                centered, narrow, videoControl, senderStructure, symmetricCentered);
    }

    private static boolean isWechatChatListView(View view) {
        View current = view;
        for (int depth = 0; current != null && depth < 12; depth++) {
            String name = current.getClass().getName();
            if ("com.tencent.mm.pluginsdk.ui.tools.ScrollControlRecyclerView".equals(name)
                    || "com.tencent.mm.ui.chatting.view.MMChattingListView".equals(name)) return true;
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    private static boolean isWechatSenderLabel(View view, Gesture gesture, Rect bounds) {
        if (!(view instanceof TextView text) || text.getLineCount() != 1) return false;
        ViewParent parent = view.getParent();
        if (!(parent instanceof ViewGroup group) || !isWechatChatListView(view)) return false;
        int index = group.indexOfChild(view);
        if (index < 0) return false;
        for (int i = 0; i < index; i++) {
            View previous = group.getChildAt(i);
            if (previous != null && previous.isShown()
                    && previous.getWidth() > 0 && previous.getHeight() > 0) return false;
        }
        float maxGap = 24 * gesture.root.getResources().getDisplayMetrics().density;
        for (int i = index + 1; i < group.getChildCount(); i++) {
            View sibling = group.getChildAt(i);
            if (!alive(sibling)) continue;
            Rect siblingBounds = new Rect();
            if (!sibling.getGlobalVisibleRect(siblingBounds) || siblingBounds.isEmpty()) continue;
            int gap = siblingBounds.top - bounds.bottom;
            if (gap < 0 || gap > maxGap) return false;
            if (bounds.left < siblingBounds.right && siblingBounds.left < bounds.right
                    && hasWechatMessageContent(sibling)) return true;
            return false;
        }
        return false;
    }

    private static boolean hasWechatMessageContent(View subtree) {
        ArrayDeque<View> pending = new ArrayDeque<>();
        pending.add(subtree);
        int visited = 0;
        while (!pending.isEmpty() && visited++ < 64) {
            View view = pending.removeFirst();
            if (!alive(view)) continue;
            if (isWechatNeatTextView(view) || view instanceof TextView) return true;
            if (view instanceof ImageView && !view.getClass().getName().contains("ChattingImageBGView"))
                return true;
            if (view instanceof ViewGroup group) {
                int count = Math.min(group.getChildCount(), 32);
                for (int i = 0; i < count; i++) {
                    View child = group.getChildAt(i);
                    if (child != null) pending.addLast(child);
                }
            }
        }
        return false;
    }

    /** 识别视频播放器与视频消息封面气泡（含播放按钮/视频时长标签），避免误把视频截成静态图片。 */
    private static boolean isVideoControl(View view) {
        if (view == null) return false;
        if (matchesVideoView(view)) return true;
        View current = view;
        for (int depth = 0; depth < 3 && current.getParent() instanceof ViewGroup parent; depth++) {
            // 仅在单个气泡/卡片级别检查（不超过屏幕宽度 85% 或高度 55%），不误伤整个聊天列表。
            int pW = parent.getWidth();
            int pH = parent.getHeight();
            View root = view.getRootView();
            if (root != null && root.getHeight() > 0 && pH > root.getHeight() * 6 / 10) break;
            if (matchesVideoView(parent)) return true;
            if (hasVideoSibling(parent, view)) return true;
            if (pW > 0 && pH > 0 && pW > view.getWidth() * 2 && pH > view.getHeight() * 2) break;
            current = parent;
        }
        return false;
    }

    private static boolean matchesVideoView(View view) {
        if (view instanceof android.view.SurfaceView || view instanceof android.view.TextureView
                || view instanceof android.widget.VideoView) return true;
        String cls = view.getClass().getName();
        if (cls.contains("Video") || cls.contains("Sight") || cls.contains("Player")
                || cls.contains("ShortVideo")) return true;
        CharSequence desc = view.getContentDescription();
        if (desc != null) {
            String text = desc.toString();
            if (text.contains("视频") || text.contains("播放")
                    || text.toLowerCase(java.util.Locale.ROOT).contains("video")) return true;
        }
        return false;
    }

    private static boolean hasVideoSibling(ViewGroup group, View self) {
        int count = Math.min(group.getChildCount(), 16);
        for (int i = 0; i < count; i++) {
            View child = group.getChildAt(i);
            if (child == null || child == self || !child.isShown()) continue;
            if (matchesVideoView(child)) return true;
            if (child instanceof TextView tv) {
                CharSequence raw = tv.getText();
                if (raw != null) {
                    String s = raw.toString().trim();
                    // 微信/TIM/相册视频封面角标时长：0:15、01:23、1:02:03。
                    if (s.matches("\\d{1,2}:\\d{2}(:\\d{2})?")) return true;
                }
            }
        }
        return false;
    }

    /** 非普通 ImageView 的声明式/自定义图片控件（如微信 WxImageView / Subsampling / Compose 图片节点）。 */
    private static boolean declaredImage(String pkg, View view) {
        if (view instanceof ImageView || view instanceof ViewGroup || view instanceof TextView
                || view instanceof android.view.SurfaceView || view instanceof android.view.TextureView)
            return false;
        if ("com.tencent.mm".equals(pkg)) {
            String cls = view.getClass().getName();
            if (cls.contains("Image") || cls.contains("Photo") || cls.contains("Thumb")
                    || cls.contains("Picture") || cls.contains("Subsampling") || cls.contains("Gallery"))
                return true;
            CharSequence desc = view.getContentDescription();
            if (desc != null && desc.toString().contains("图片")) return true;
        }
        return imageClass(view);
    }

    /** accessibilityClassName 为 ImageView 的声明式图片。 */
    private static boolean imageClass(View view) {
        CharSequence name = view.getAccessibilityClassName();
        return name != null && "android.widget.ImageView".contentEquals(name);
    }

    /** 视图仍然存活（异步回调后校验用，不再要求命中最初的按点）。 */
    private static boolean alive(View view) {
        return view != null && view.isAttachedToWindow() && view.isShown()
                && view.getAlpha() > 0f && view.getWidth() > 0 && view.getHeight() > 0;
    }

    /** 按点命中：既存活又在最初按点矩形内（findSource 用）。 */
    private static boolean hits(View view, Gesture gesture) {
        if (!alive(view)) return false;
        Rect visible = new Rect();
        // getGlobalVisibleRect 使用根视图坐标；严禁回退到最近距离候选。
        return view.getGlobalVisibleRect(visible)
                && MiStepContentSourcePolicy.containsTouch(visible.left, visible.top,
                        visible.right, visible.bottom, gesture.x, gesture.y);
    }

    private static Drawable imageDrawable(String pkg, View view) {
        if (view instanceof ImageView image) return image.getDrawable();
        // WeChat image controls can expose the displayed bitmap without being ImageViews.
        if ("com.tencent.mm".equals(pkg) && view.getClass().getName().contains("Image")) {
            try {
                Object drawable = XposedHelpers.getObjectField(view, "mDrawable");
                if (drawable instanceof BitmapDrawable bitmap) return bitmap;
            } catch (RuntimeException unavailable) {}
        }
        return null;
    }

    static boolean isPasswordVariation(int type) {
        int cls = type & android.text.InputType.TYPE_MASK_CLASS;
        int variation = type & android.text.InputType.TYPE_MASK_VARIATION;
        if (cls == android.text.InputType.TYPE_CLASS_TEXT) {
            return variation == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || variation == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD;
        }
        return cls == android.text.InputType.TYPE_CLASS_NUMBER
                && variation == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD;
    }

    static boolean isPasswordInput(TextView text) {
        return text.getTransformationMethod() instanceof android.text.method.PasswordTransformationMethod
                || isPasswordVariation(text.getInputType());
    }

    private static String readableText(View view, Gesture gesture) {
        if (!(view instanceof TextView text)) {
            if ("com.tencent.mm".equals(view.getContext().getPackageName())
                    && isWechatNeatTextView(view)) {
                String neatText = readableWechatNeatText(view);
                if (neatText != null) return neatText;
            }
            return MiStepDragSemanticText.at(view, gesture.screenX, gesture.screenY);
        }
        if (isPasswordInput(text)) return null;
        CharSequence value = text.getText();
        if (value == null) return null;
        int start = text.hasSelection() ? Math.min(text.getSelectionStart(), text.getSelectionEnd()) : 0;
        int end = text.hasSelection() ? Math.max(text.getSelectionStart(), text.getSelectionEnd()) : value.length();
        if (start < 0 || end > value.length() || end - start > MAX_TEXT || end <= start) return null;
        String selected = value.subSequence(start, end).toString();
        return selected.isBlank() ? null : selected;
    }

    private static String readableWechatNeatText(View view) {
        // 微信 NeatTextView 不继承 TextView，先按基类结构解析正文 getter，避免依赖混淆名。
        Class<?> neatClass = null;
        for (Class<?> type = view.getClass(); type != null && type != Object.class;
                type = type.getSuperclass()) {
            if (MiStepContentSourcePolicy.isWechatNeatTextClassName(type.getName())) {
                neatClass = type;
                break;
            }
        }
        if (neatClass != null) {
            java.lang.reflect.Method getter =
                    MiStepContentSourcePolicy.resolveNeatTextGetter(neatClass);
            if (getter != null) {
                try {
                    String directText = readCharSequence(getter.invoke(view), view, -1, -1);
                    if (directText != null) return directText;
                } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {}
            }
        }
        // 其次读公开无障碍节点和选区，并在本次读取后回收节点。
        AccessibilityNodeInfo node = null;
        CharSequence nodeText = null;
        int nodeSelectionStart = -1;
        int nodeSelectionEnd = -1;
        try {
            node = view.createAccessibilityNodeInfo();
            if (node != null) {
                nodeText = node.getText();
                nodeSelectionStart = node.getTextSelectionStart();
                nodeSelectionEnd = node.getTextSelectionEnd();
            }
        } catch (RuntimeException | LinkageError unavailable) {
            nodeText = null;
        } finally {
            if (node != null) {
                try {
                    node.recycle();
                } catch (RuntimeException unavailable) {}
            }
        }
        CharSequence description = null;
        try {
            description = view.getContentDescription();
        } catch (RuntimeException | LinkageError unavailable) {}
        String selected = readCharSequence(nodeText, view, nodeSelectionStart, nodeSelectionEnd);
        if (selected != null) return selected;
        if (nodeText == null || nodeText.toString().contentEquals(description == null ? "" : description)) {
            selected = readCharSequence(description, view, -1, -1);
            if (selected != null) return selected;
        }

        // 微信 getContentDescription() 受触控探索开关限制，直接读 View 稳定字段兜底。
        Object rawDescription = null;
        try {
            rawDescription = XposedHelpers.getObjectField(view, "mContentDescription");
        } catch (RuntimeException | LinkageError unavailable) {}
        selected = readCharSequence(rawDescription, view, -1, -1);
        if (selected != null) return selected;

        String full = boundedText(nodeText);
        if (full != null) return full;
        full = boundedText(description);
        if (full != null) return full;

        Object direct = invokeNoArg(view, "getText");
        selected = readReflectedText(direct, view);
        if (selected != null) return selected;
        Object wrapped = invokeNoArg(view, "getWrappedTextView");
        return readReflectedText(wrapped, view);
    }

    private static String readReflectedText(Object source, View view) {
        if (source == null) return null;
        CharSequence text = source instanceof CharSequence value ? value : null;
        if (text == null) text = invokeText(source, "getText");
        return readCharSequence(text, view, -1, -1);
    }

    private static String readCharSequence(Object source, View view, int preferredStart,
            int preferredEnd) {
        if (!(source instanceof CharSequence text)) return null;
        String selected = selectedText(text, preferredStart, preferredEnd);
        if (selected != null) return selected;
        try {
            selected = selectedText(text, Selection.getSelectionStart(text),
                    Selection.getSelectionEnd(text));
            if (selected != null) return selected;
        } catch (RuntimeException ignored) {}
        selected = selectedText(text, invokeInt(view, "getSelectionStart"),
                invokeInt(view, "getSelectionEnd"));
        return selected != null ? selected : boundedText(text);
    }

    private static CharSequence invokeText(Object target, String methodName) {
        Object value = invokeNoArg(target, methodName);
        return value instanceof CharSequence text ? text : null;
    }

    private static Object invokeNoArg(Object target, String methodName) {
        if (target == null) return null;
        try {
            return target.getClass().getMethod(methodName).invoke(target);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    private static int invokeInt(Object target, String methodName) {
        Object value = invokeNoArg(target, methodName);
        return value instanceof Number number ? number.intValue() : -1;
    }

    private static String selectedText(CharSequence text, int start, int end) {
        return MiStepContentSourcePolicy.selectedText(text, start, end);
    }

    private static String boundedText(CharSequence text) {
        return MiStepContentSourcePolicy.boundedText(text);
    }
}
