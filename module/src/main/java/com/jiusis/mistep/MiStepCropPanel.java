package com.jiusis.mistep;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 用户主动发起的「框选主窗 → 拖曳 / 识字 / 暂存」。
 * 只在点击时截取一次主区画面，结果页的图片仅用于用户拖拽与识别，绝不作为窗口动画或异常兜底。
 */
final class MiStepCropPanel {
    private static MiStepCropPanel current;
    private final Context context;
    private final Context layer;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Rect region;
    private FrameLayout root;
    private WindowManager wm;
    private Runnable closed;
    private Bitmap capture;
    private Bitmap result;
    private Uri resultUri;
    private Dialog words;
    private MiStepDragOcr recognition;
    /** 隐形放透后个别 ROM 不再派发 DRAG_ENDED，兜底按时收起。 */
    private final Runnable dragTimeout = () -> { if (current == this) close(); };
    private final Runnable endDrag = () -> { if (current == this) close(); };

    private MiStepCropPanel(Context host, Rect region) {
        this.context = host;
        this.layer = MiStepWindowLayers.context(host);
        this.region = new Rect(region);
    }

    /** 再次点击即关闭；截图失败给出明确提示。 */
    static void open(Context host, Rect region, Runnable onClose) {
        if (current != null) {
            current.close();
            return;
        }
        MiStepCropPanel panel = new MiStepCropPanel(host, region);
        panel.closed = onClose;
        current = panel;
        panel.captureAndShow();
    }

    static void dismiss() {
        if (current != null) current.close();
    }

    /** 截图线程只产出 Bitmap，回到主线程后再挂窗口，避免碰未 attach 的 View。 */
    private void captureAndShow() {
        new Thread(() -> {
            Bitmap shot = null;
            try {
                shot = MiStepDragOcr.capture(context, region);
            } catch (RuntimeException | LinkageError unavailable) {
                Log.w("MiStepDrag", "crop capture failed " + unavailable.getClass().getSimpleName());
            }
            Bitmap ready = shot;
            main.post(() -> {
                if (current != this) {
                    if (ready != null) ready.recycle();
                    return;
                }
                if (ready == null) {
                    Log.w("MiStepDrag", "crop capture unavailable");
                    Toast.makeText(context, "无法截取主窗画面，请重试", Toast.LENGTH_SHORT).show();
                    close();
                    return;
                }
                capture = ready;
                showCrop();
            });
        }, "MiStepCropCapture").start();
    }

    private void showCrop() {
        if (!attach(layer, MiStepWindowLayers.SYSTEM_UI_DIALOG)
                && !attach(context, MiStepWindowLayers.APPLICATION_OVERLAY)) {
            Toast.makeText(context, "无法显示框选页面", Toast.LENGTH_SHORT).show();
            close();
            return;
        }
        root.setBackgroundColor(0xff111318);
        root.addView(new MiStepCropView(ui(), capture), new FrameLayout.LayoutParams(-1, -1));
        LinearLayout bar = new LinearLayout(ui());
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(10), dp(16), dp(10));
        bar.addView(button("取消", () -> close()), new LinearLayout.LayoutParams(0, dp(46), 1));
        bar.addView(button("使用选区", this::useSelection), new LinearLayout.LayoutParams(0, dp(46), 1));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2);
        params.gravity = Gravity.BOTTOM;
        root.addView(bar, params);
    }

    /** 先挂 2017 窗口；被拒时改用宿主上下文重新创建容器与窗口再挂 2038。 */
    private boolean attach(Context host, int type) {
        FrameLayout candidate = new FrameLayout(host);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT);
        lp.setTitle("MiStepCropPanel");
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.setFitInsetsTypes(0);
        lp.setFitInsetsSides(0);
        HostWindowPolicy.configure(lp);
        WindowManager manager = MiStepWindowLayers.windowManager(host);
        if (manager == null) return false;
        try {
            manager.addView(candidate, lp);
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w("MiStepDrag", "crop window " + type + " rejected "
                    + unavailable.getClass().getSimpleName());
            return false;
        }
        root = candidate;
        wm = manager;
        return true;
    }

    private void useSelection() {
        if (root == null || root.getChildCount() == 0
                || !(root.getChildAt(0) instanceof MiStepCropView view)) return;
        int[] pixels = view.pixelSelection();
        if (pixels == null || capture == null || capture.isRecycled()) {
            Toast.makeText(context, "请先调整选区", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            result = Bitmap.createBitmap(capture, pixels[0], pixels[1],
                    pixels[2] - pixels[0], pixels[3] - pixels[1]);
        } catch (IllegalArgumentException | OutOfMemoryError unavailable) {
            Log.w("MiStepDrag", "crop bitmap failed");
            Toast.makeText(context, "选区无效，请重试", Toast.LENGTH_SHORT).show();
            return;
        }
        showResult();
    }

    private void showResult() {
        root.removeAllViews();
        // The crop view may still have an in-flight draw; drop our reference without recycling it.
        capture = null;
        ImageView image = new ImageView(ui());
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImageBitmap(result);
        image.setContentDescription("框选结果，长按可拖到副任务或分享栏");
        root.addView(image, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout bar = new LinearLayout(ui());
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(10), dp(16), dp(10));
        bar.addView(button("识字", this::recognize), new LinearLayout.LayoutParams(0, dp(46), 1));
        bar.addView(button("暂存", this::shelve), new LinearLayout.LayoutParams(0, dp(46), 1));
        bar.addView(button("关闭", () -> close()), new LinearLayout.LayoutParams(0, dp(46), 1));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2);
        params.gravity = Gravity.BOTTOM;
        root.addView(bar, params);
        image.setOnLongClickListener(view -> startDrag(image, true));
        // 拖拽期间窗口保持存活但放透，落点交给下面的副任务或分享栏。
        root.setOnDragListener((view, event) -> {
            if (event.getAction() == DragEvent.ACTION_DRAG_ENDED) {
                main.removeCallbacks(endDrag);
                main.postDelayed(endDrag, 80L);
            }
            return event.getAction() != DragEvent.ACTION_DROP;
        });
    }

    private boolean startDrag(View source, boolean image) {
        if (result == null || result.isRecycled()) return false;
        if (!image) return false;
        Bundle request = new Bundle();
        byte[] bytes = MiStepAppContentSource.encode(result);
        if (bytes == null) return false;
        request.putByteArray("image", bytes);
        Bundle stored = MiStepPortalRelay.call(context, MiStepPortalRelay.STORE, request);
        Uri uri = stored == null ? null : stored.getParcelable("uri", Uri.class);
        if (uri == null) {
            Toast.makeText(context, "暂时无法拖出这张图片", Toast.LENGTH_SHORT).show();
            return false;
        }
        resultUri = uri;
        ClipData clip = new ClipData("Mi Step", new String[]{"image/jpeg"}, new ClipData.Item(uri));
        int flags = View.DRAG_FLAG_GLOBAL | View.DRAG_FLAG_GLOBAL_URI_READ;
        boolean started = source.startDragAndDrop(clip, new View.DragShadowBuilder(source),
                MiStepContentDrag.LOCAL, flags);
        if (started) fadeForDrag();
        return started;
    }

    /** 起拖后本窗透明且不接收触摸，否则会压住副任务与分享栏并吞掉 ACTION_DROP。 */
    private void fadeForDrag() {
        if (root == null || wm == null) return;
        root.setAlpha(0f);
        try {
            root.setVisibility(View.INVISIBLE);
            WindowManager.LayoutParams lp =
                    (WindowManager.LayoutParams) root.getLayoutParams();
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            wm.updateViewLayout(root, lp);
        } catch (RuntimeException unavailable) {
            Log.w("MiStepDrag", "crop drag passthrough unavailable");
        }
        main.removeCallbacks(dragTimeout);
        main.postDelayed(dragTimeout, 10_000L);
    }

    private void recognize() {
        if (recognition != null || words != null || result == null || result.isRecycled()) return;
        // MiStepDragOcr 结束时会回收位图，必须传入拷贝，绝不能交出正在显示的这张。
        Bitmap source = result.copy(Bitmap.Config.ARGB_8888, false);
        if (source == null) {
            Toast.makeText(context, "暂时无法识别这张图片", Toast.LENGTH_SHORT).show();
            return;
        }
        recognition = new MiStepDragOcr(layer, source, text -> {
            recognition = null;
            if (current != this || root == null) return;
            if (text == null || text.isBlank()) {
                Toast.makeText(context, MiStepDragOcr.failureMessage(text), Toast.LENGTH_SHORT).show();
                Log.w("MiStepDrag", text == null ? "crop ocr unavailable" : "crop ocr empty");
                return;
            }
            showWords(text);
        });
        recognition.start(task -> new Thread(task, "MiStepCropOcr").start());
    }

    private void showWords(String text) {
        if (words != null) return;
        Dialog dialog = new Dialog(layer, android.R.style.Theme_Material_Dialog_NoActionBar);
        Window window = dialog.getWindow();
        window.setType(MiStepWindowLayers.SYSTEM_UI_DIALOG);
        WindowManager.LayoutParams attrs = window.getAttributes();
        attrs.setTitle("MiStepCropWords");
        attrs.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        HostWindowPolicy.configure(attrs);
        window.setAttributes(attrs);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        MiStepWordPicker picker = new MiStepWordPicker(layer, text,
                (view, selected) -> dragText(view, selected),
                selected -> copy(selected), dialog::dismiss);
        dialog.setContentView(picker);
        MiStepWordPicker.fitWindow(window, picker);
        dialog.setOnDismissListener(d -> { if (words == dialog) words = null; });
        try {
            words = dialog;
            dialog.show();
        } catch (RuntimeException unavailable) {
            Log.w("MiStepDrag", "crop words failed " + unavailable.getClass().getSimpleName());
            words = null;
        }
    }

    private boolean dragText(View view, String text) {
        if (text == null || text.isBlank()) return false;
        return view.startDragAndDrop(ClipData.newPlainText("Mi Step", text),
                new View.DragShadowBuilder(view), MiStepContentDrag.LOCAL,
                View.DRAG_FLAG_GLOBAL | View.DRAG_FLAG_GLOBAL_URI_READ);
    }

    private void copy(String text) {
        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null || text == null) return;
        clipboard.setPrimaryClip(ClipData.newPlainText("Mi Step", text));
        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show();
    }

    private void shelve() {
        if (result == null || result.isRecycled()) return;
        Uri uri = publish();
        if (uri == null) {
            Toast.makeText(context, "暂存失败，请重试", Toast.LENGTH_SHORT).show();
            return;
        }
        MiStepContentShelf.addAsync(context, new ClipData("Mi Step", new String[]{"image/*"},
                new ClipData.Item(uri)), saved -> {
            if (!saved && uri.equals(resultUri)) resultUri = null;
            Toast.makeText(context, saved ? "已暂存到内容面板" : "暂存失败，请重试",
                    Toast.LENGTH_SHORT).show();
        });
    }

    /** 结果图落到模块 Provider；成功一次后复用同一个 URI。 */
    private Uri publish() {
        if (resultUri != null) return resultUri;
        if (result == null || result.isRecycled()) return null;
        byte[] bytes = MiStepAppContentSource.encode(result);
        if (bytes == null) return null;
        Bundle request = new Bundle();
        request.putByteArray("image", bytes);
        Bundle stored = MiStepPortalRelay.call(context, MiStepPortalRelay.STORE, request);
        resultUri = stored == null ? null : stored.getParcelable("uri", Uri.class);
        return resultUri;
    }

    private TextView button(String text, Runnable action) {
        TextView view = new CapsuleLabel(ui(), 16f, 4f);
        view.setText(text);
        view.setTextSize(15);
        view.setGravity(Gravity.CENTER);
        view.setTextColor(0xffffffff);
        view.setBackground(HyperOsStyle.controlButton(ui(), true, 16));
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private Context ui() { return root == null ? layer : root.getContext(); }

    void close() {
        main.removeCallbacks(dragTimeout);
        main.removeCallbacks(endDrag);
        if (recognition != null) {
            recognition.close();
            recognition = null;
        }
        if (words != null) {
            try { words.dismiss(); } catch (RuntimeException ignored) { }
            words = null;
        }
        FrameLayout view = root;
        WindowManager manager = wm;
        root = null;
        wm = null;
        if (view != null && manager != null) {
            try { manager.removeView(view); } catch (RuntimeException ignored) { }
        }
        // 移除窗口可能延迟到下一帧，已经交给 View 绘制的位图由 GC 回收。
        result = null;
        capture = null;
        resultUri = null;
        if (current == this) current = null;
        Runnable done = closed;
        closed = null;
        if (done != null) done.run();
    }

    private int dp(int value) {
        return Math.round(value * layer.getResources().getDisplayMetrics().density);
    }
}
