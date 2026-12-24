package com.jiusis.mistep;

import android.app.KeyguardManager;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Bundle;
import android.os.Looper;
import android.os.PersistableBundle;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.os.UserHandle;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;
import java.util.function.Supplier;
import de.robv.android.xposed.XposedHelpers;

/** 顶栏内容面板：剪贴板 / 近期图片 / 近期文件 / 暂存 四个标签，均可长按起拖。 */
final class MiStepClipboard {
    private static final String ACTION_USER_SWITCHED = "android.intent.action.USER_SWITCHED";
    private static final int RECENT_LIMIT = 36;
    private static final long PASTE_FOCUS_TIMEOUT_MS = 450L;
    private static final long PASTE_FOCUS_RETRY_MS = 45L;
    /** 缩略图与预览解码专用：有界队列，弹窗关闭时清空，避免每条 new Thread 的风暴。 */
    private static final java.util.concurrent.ThreadPoolExecutor MEDIA =
            new java.util.concurrent.ThreadPoolExecutor(1, 2, 10L, java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>(24),
                    new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
    /** 图片/文件起拖中转专用：独立线程池，绝不和 36 张缩略图解码抢队列。 */
    private static final java.util.concurrent.ThreadPoolExecutor STAGER =
            new java.util.concurrent.ThreadPoolExecutor(2, 2, 15L, java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>(16),
                    new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    static { STAGER.allowCoreThreadTimeOut(true); }
    private static MiStepClipboard instance;
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ClipboardHistory history = new ClipboardHistory();
    private final ClipboardManager.OnPrimaryClipChangedListener listener = () -> main.post(() -> {
        history.primaryClipChanged();
        record();
    });
    private ClipboardManager clipboard;
    private Dialog popupDialog;
    private FrameLayout popup;
    private LinearLayout popupPanel;
    private LinearLayout popupHeader;
    private MiStepIconButton clearButton;
    private boolean closing;
    private long popupGeneration;
    private MiStepEditorPaste.Target pasteTarget;
    private Runnable onDragStarted;
    private boolean dragEnabled;
    private ClipData pickedFiles;
    /** 仅用已经完成的中转；长按回调不等待提供者。 */
    private record Staged(Uri uri, String mime, long expiry) {}
    private final java.util.Map<Uri, Staged> staged = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<Uri, Object> inflight =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<Uri, MiStepRecentMedia.Item> mediaItems =
            new java.util.concurrent.ConcurrentHashMap<>();
    private long pickedAt, pickGeneration;
    private int tab;
    private final java.util.LinkedHashSet<Uri> selected = new java.util.LinkedHashSet<>();
    private Supplier<Rect> cropSource;

    static void start(Context context) {
        new Handler(Looper.getMainLooper()).post(() -> {
            if (instance == null) instance = new MiStepClipboard(context);
        });
    }

    static MiStepClipboard get(Context context) {
        if (instance == null) instance = new MiStepClipboard(context);
        return instance;
    }

    private MiStepClipboard(Context context) {
        this.context = context;
        attachUser();
        IntentFilter filter = new IntentFilter(ACTION_USER_SWITCHED);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        context.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent intent) {
                close();
                pickGeneration++;
                pickedFiles = null;
                if (ACTION_USER_SWITCHED.equals(intent.getAction())) {
                    history.clear();
                    attachUser();
                }
            }
        }, filter);
    }

    /** 主区区域来源：内容面板的「框选主窗」和顶栏长按截图共用。 */
    void cropSource(Supplier<Rect> source) { cropSource = source; }

    private void attachUser() {
        try {
            if (clipboard != null) clipboard.removePrimaryClipChangedListener(listener);
            int user = (Integer) XposedHelpers.callStaticMethod(
                    Class.forName("android.app.ActivityManager"), "getCurrentUser");
            Context userContext = (Context) XposedHelpers.callMethod(context, "createContextAsUser",
                    XposedHelpers.callStaticMethod(UserHandle.class, "of", user), 0);
            clipboard = (ClipboardManager) userContext.getSystemService(Context.CLIPBOARD_SERVICE);
            clipboard.addPrimaryClipChangedListener(listener);
            record();
        } catch (Throwable unavailable) {
            clipboard = null;
        }
    }

    private boolean locked() {
        KeyguardManager keyguard = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        return keyguard != null && keyguard.isKeyguardLocked();
    }

    private void record() {
        if (clipboard == null || locked()) return;
        try {
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() != 1) return;
            PersistableBundle extras = clip.getDescription().getExtras();
            boolean sensitive = extras != null && extras.getBoolean("android.content.extra.IS_SENSITIVE", false);
            CharSequence text = clip.getItemAt(0).getText();
            history.add(text == null ? null : text.toString(), sensitive);
        } catch (Throwable ignored) { /* Access can be denied during a user or lock transition. */ }
    }

    private String primaryText() {
        if (clipboard == null) return null;
        try {
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() != 1) return null;
            PersistableBundle extras = clip.getDescription().getExtras();
            if (extras != null && extras.getBoolean("android.content.extra.IS_SENSITIVE", false)) return null;
            CharSequence text = clip.getItemAt(0).getText();
            if (text == null || text.length() == 0 || text.length() > ClipboardHistory.MAX_TEXT) return null;
            String value = text.toString();
            return value.trim().isEmpty() ? null : value;
        } catch (Throwable ignored) { return null; }
    }

    void toggle(ViewGroup host, boolean allowDrag, Runnable dragStarted) {
        if (popup != null) {
            if (popup.getVisibility() != View.VISIBLE) return;
            if (closing && popupPanel != null) animateOpen(popupPanel);
            else dismissAnimated();
            return;
        }
        if (locked() || host == null || !host.isAttachedToWindow()) return;
        ++popupGeneration;
        pasteTarget = MiStepEditorPaste.captureTarget(context);
        onDragStarted = dragStarted;
        dragEnabled = allowDrag;
        record();
        FrameLayout container = new FrameLayout(context);
        container.setClipChildren(true);
        container.setClipToPadding(true);
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(14), dp(10), dp(14), dp(12));
        MiStepControlSurface.Backdrop backdrop = host instanceof MiStepTopBar bar
                ? bar.controlBackdrop() : null;
        panel.setBackground(MiStepControlSurface.panel(panel, backdrop));
        container.addView(panel, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        View icon = glyph(MiStepIconButton.CLIPBOARD, ink(false), 19);
        header.addView(icon, new LinearLayout.LayoutParams(dp(30), dp(44)));
        TextView title = label("内容", 19);
        title.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        title.setSingleLine(true);
        title.setAccessibilityHeading(true);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        MiStepIconButton crop = button(MiStepIconButton.SCREENSHOT, "框选主窗");
        crop.setOnClickListener(v -> openCrop());
        header.addView(crop, new LinearLayout.LayoutParams(dp(44), dp(44)));
        clearButton = button(MiStepIconButton.CLEAR, "清空当前标签");
        clearButton.setOnClickListener(v -> clearTab(panel, header));
        header.addView(clearButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        MiStepIconButton close = button(MiStepIconButton.CLOSE, "关闭内容面板");
        close.setOnClickListener(v -> dismissAnimated());
        header.addView(close, new LinearLayout.LayoutParams(dp(44), dp(44)));
        popupHeader = header;
        render(panel, header);
        try {
            Dialog dialog = MiStepCenteredPopup.create(host.getContext(), "MiStepClipboard");
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            dialog.setContentView(container);
            popupDialog = dialog;
            popup = container;
            popupPanel = panel;
            dialog.setOnDismissListener(d -> { if (popupDialog == dialog) close(); });
            MiStepCenteredPopup.show(dialog, MiStepCenteredPopup.width(dialog.getContext(), 420),
                    MiStepCenteredPopup.height(dialog.getContext(), 560));
            MiStepCenteredPopup.animateOpen(panel);
        } catch (Throwable ignored) {
            close();
            Toast.makeText(context, "内容面板暂时不可用", Toast.LENGTH_SHORT).show();
        }
    }

    private void render(LinearLayout panel, LinearLayout header) {
        panel.removeAllViews();
        clearButton.setVisibility(tab == 0 || tab == 3 ? View.VISIBLE : View.INVISIBLE);
        panel.addView(header, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout tabs = new LinearLayout(context);
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        tabs.setBackground(surface(tabs, null, MiStepControlSurface.Tone.INACTIVE, 18, true));
        String[] names = {"剪贴板", "图片", "文件", "暂存"};
        for (int i = 0; i < names.length; i++) {
            TextView chip = new CapsuleLabel(context, 5f, 4f);
            chip.setText(names[i]);
            chip.setTextSize(13);
            chip.setSingleLine(true);
            chip.setAutoSizeTextTypeUniformWithConfiguration(9, 13, 1,
                    android.util.TypedValue.COMPLEX_UNIT_SP);
            chip.setGravity(Gravity.CENTER);
            chip.setSelected(i == tab);
            chip.setTypeface(Typeface.create(Typeface.DEFAULT, i == tab ? 650 : 500, false));
            chip.setBackground(i == tab ? itemSurface(chip, true, 15)
                    : new RippleDrawable(ColorStateList.valueOf(0x225d8fe3), null, mask(15)));
            chip.setTextColor(i == tab ? selectedInk() : ink(true));
            final int index = i;
            chip.setOnClickListener(v -> {
                if (tab == index) return;
                tab = index;
                selected.clear();
                render(panel, header);
            });
            tabs.addView(chip, new LinearLayout.LayoutParams(0, -1, 1));
        }
        LinearLayout.LayoutParams tabBounds = new LinearLayout.LayoutParams(-1, dp(48));
        tabBounds.topMargin = dp(6);
        tabBounds.bottomMargin = dp(10);
        panel.addView(tabs, tabBounds);
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        switch (tab) {
            case 1 -> renderImages(rows, panel, header);
            case 2 -> renderFiles(rows, panel, header);
            case 3 -> renderShelf(rows, panel, header);
            default -> renderClipboard(rows, panel, header);
        }
    }

    private void clearTab(LinearLayout panel, LinearLayout header) {
        switch (tab) {
            case 3 -> {
                MiStepContentShelf.removeAsync(context, null, saved -> shelfChanged(panel, header, saved));
                return;
            }
            case 0 -> history.clearKeepingPrimary(primaryText());
            default -> { return; }
        }
        render(panel, header);
    }

    private void renderClipboard(LinearLayout rows, LinearLayout panel, LinearLayout header) {
        List<String> texts = history.snapshot();
        if (texts.isEmpty()) {
            showEmpty(rows, MiStepIconButton.CLIPBOARD, "暂无文本记录");
        }
        for (String value : texts) {
            LinearLayout row = itemRow();
            row.setContentDescription(value);
            row.setOnClickListener(v -> {
                if (popupPanel == panel && !closing) pasteHistoryText(value);
            });
            if (dragEnabled) row.setOnLongClickListener(v ->
                    startDrag(v, ClipData.newPlainText("Mi Step", value), false));
            TextView text = label(value, 14);
            text.setMaxLines(4);
            text.setEllipsize(android.text.TextUtils.TruncateAt.END);
            text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
            if (dragEnabled) {
                MiStepIconButton words = button(MiStepIconButton.WORDS, "大爆炸");
                words.setOnClickListener(v -> showWords(panel, header, value));
                row.addView(words, new LinearLayout.LayoutParams(dp(44), dp(44)));
            }
            MiStepIconButton remove = button(MiStepIconButton.DELETE, "删除这条剪贴板记录");
            remove.setOnClickListener(v -> { history.remove(value); render(panel, header); });
            row.addView(remove, new LinearLayout.LayoutParams(dp(44), dp(44)));
            addRow(rows, row);
        }
    }

    private void renderImages(LinearLayout rows, LinearLayout panel, LinearLayout header) {
        rows.addView(label("正在读取最近图片…", 12), new LinearLayout.LayoutParams(-1, dp(40)));
        MEDIA.execute(() -> {
            List<MiStepRecentMedia.Item> items = MiStepRecentMedia.images(context, RECENT_LIMIT);
            main.post(() -> {
                if (popupPanel != panel || !rows.isAttachedToWindow() || tab != 1) return;
                rows.removeAllViews();
                if (items.isEmpty()) {
                    showEmpty(rows, MiStepIconButton.SCREENSHOT, "暂无最近图片");
                    return;
                }
                for (int i = 0; i < items.size(); i++) {
                    MiStepRecentMedia.Item item = items.get(i);
                    mediaItems.put(item.uri(), item);
                    addRow(rows, mediaRow(item, true, panel));
                    // 预热可见前 4 张小图，长按瞬间零等待。
                    if (i < 4 && item.size() > 0 && item.size() <= 16L * 1024 * 1024) stageAsync(item);
                }
            });
        });
    }

    private void renderFiles(LinearLayout rows, LinearLayout panel, LinearLayout header) {
        if (dragEnabled && pickedFiles != null
                && SystemClock.uptimeMillis() - pickedAt < MiStepDragPicker.TTL_MS) {
            ClipData files = pickedFiles;
            TextView row = label("已选文件  " + files.getItemCount() + " 个 · 长按拖出", 14);
            row.setPadding(dp(10), 0, dp(10), 0);
            row.setBackground(itemSurface(row, false, 12));
            row.setOnLongClickListener(v -> pickedFiles == files
                    && SystemClock.uptimeMillis() - pickedAt < MiStepDragPicker.TTL_MS
                    && dragClip(v, files));
            TextView clear = label("清除", 12);
            clear.setPadding(dp(8), 0, dp(8), 0);
            clear.setOnClickListener(v -> {
                pickedFiles = null;
                render(panel, header);
            });
            LinearLayout pickRow = new LinearLayout(context);
            pickRow.setGravity(Gravity.CENTER_VERTICAL);
            pickRow.addView(row, new LinearLayout.LayoutParams(0, dp(48), 1));
            pickRow.addView(clear, new LinearLayout.LayoutParams(-2, dp(48)));
            rows.addView(pickRow, new LinearLayout.LayoutParams(-1, dp(48)));
        }
        if (dragEnabled) {
            TextView more = label("更多文件…", 14);
            more.setGravity(Gravity.CENTER_VERTICAL);
            more.setPadding(dp(10), 0, dp(10), 0);
            more.setBackground(itemSurface(more, false, 12));
            more.setContentDescription("用系统文件选择器选择文件");
            more.setOnClickListener(v -> pickDocuments(panel, header));
            addRow(rows, more);
        }
        TextView loading = label("正在读取最近文件…", 12);
        rows.addView(loading, new LinearLayout.LayoutParams(-1, dp(40)));
        MEDIA.execute(() -> {
            List<MiStepRecentMedia.Item> items = MiStepRecentMedia.files(context, RECENT_LIMIT);
            main.post(() -> {
                if (popupPanel != panel || !rows.isAttachedToWindow() || tab != 2) return;
                rows.removeView(loading);
                if (items.isEmpty()) {
                    showEmpty(rows, MiStepIconButton.FOLDER, "暂无最近文件");
                    return;
                }
                for (int i = 0; i < items.size(); i++) {
                    MiStepRecentMedia.Item item = items.get(i);
                    mediaItems.put(item.uri(), item);
                    addRow(rows, mediaRow(item, false, panel));
                    if (i < 4 && item.size() > 0 && item.size() <= 16L * 1024 * 1024) stageAsync(item);
                }
            });
        });
    }

    private LinearLayout mediaRow(MiStepRecentMedia.Item item, boolean image, LinearLayout panel) {
        LinearLayout row = itemRow();
        LinearLayout.LayoutParams leading = new LinearLayout.LayoutParams(dp(42), dp(42));
        leading.setMarginEnd(dp(10));
        if (image) {
            ImageView thumb = new ImageView(context);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackground(mask(9));
            thumb.setClipToOutline(true);
            row.addView(thumb, leading);
            loadThumbnail(thumb, item.uri(), panel);
        } else row.addView(glyph(MiStepIconButton.FOLDER, ink(true), 19), leading);
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        TextView name = label(item.name().isEmpty() ? (image ? "图片" : "文件") : item.name(), 14);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        column.addView(name, new LinearLayout.LayoutParams(-1, -2));
        TextView size = label(MiStepRecentMedia.sizeLabel(item.size()), 11);
        size.setTextColor(ink(true));
        column.addView(size, new LinearLayout.LayoutParams(-1, -2));
        row.addView(column, new LinearLayout.LayoutParams(0, -2, 1));
        // 点按选中/取消，长按把选中项（或本条）批量拖出；图片另有预览按钮可识字。
        tint(row, item.uri());
        // 按住就先在后台预备模块自有 URI，长按时才来得及。
        row.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) stageAsync(item);
            return false;
        });
        row.setOnClickListener(v -> {
            if (!selected.remove(item.uri())) selected.add(item.uri());
            stageAsync(item);
            tint(row, item.uri());
        });
        if (dragEnabled) row.setOnLongClickListener(v -> {
            List<Uri> uris = new java.util.ArrayList<>(selected);
            if (!uris.contains(item.uri())) uris.add(item.uri());
            return drag(v, uris);
        });
        if (image) {
            MiStepIconButton preview = button(MiStepIconButton.WORDS, "预览图片");
            preview.setOnClickListener(v -> previewMedia(item, true, panel));
            row.addView(preview, new LinearLayout.LayoutParams(dp(44), dp(44)));
        }
        return row;
    }

    private void tint(LinearLayout row, Uri uri) {
        row.setSelected(selected.contains(uri));
        row.setBackground(itemSurface(row, row.isSelected(), 12));
    }

    /** 优先使用已就绪的模块 URI。近期条目仍可用原 URI 起拖。 */
    private boolean drag(View source, List<Uri> uris) {
        return drag(source, uris, MiStepDragFilePolicy.DEFAULT_MIME);
    }

    private boolean drag(View source, List<Uri> uris, String fallbackMime) {
        if (uris.isEmpty()) return false;
        java.util.List<Uri> ready = new java.util.ArrayList<>(uris.size());
        String mime = null;
        for (Uri raw : uris) {
            MiStepRecentMedia.Item known = mediaItems.get(raw);
            Staged hit = readyStage(raw);
            if (hit == null) stageAsync(known);
            Uri uri = hit != null ? hit.uri() : raw;
            String itemMime = hit != null ? hit.mime()
                    : known != null ? MiStepDragFilePolicy.normalizeMime(known.mime()) : fallbackMime;
            ready.add(uri);
            mime = mime == null ? itemMime : MiStepDragShare.commonMime(mime, itemMime);
        }
        ClipData data = new ClipData("Mi Step",
                new String[]{mime == null ? MiStepDragFilePolicy.DEFAULT_MIME : mime},
                new ClipData.Item(ready.get(0)));
        for (int i = 1; i < ready.size(); i++) data.addItem(new ClipData.Item(ready.get(i)));
        boolean started = startDrag(source, data, true);
        if (started) selected.clear();
        return started;
    }

    /** 「更多文件…」选出的文件：复用已预热的私有中转 URI。 */
    private boolean dragClip(View source, ClipData files) {
        if (files == null || files.getItemCount() == 0) return false;
        java.util.List<Uri> uris = new java.util.ArrayList<>(files.getItemCount());
        for (int i = 0; i < files.getItemCount(); i++) {
            Uri uri = files.getItemAt(i).getUri();
            if (uri != null) uris.add(uri);
        }
        if (uris.isEmpty()) return startDrag(source, files, true);
        return drag(source, uris, files.getDescription().getMimeTypeCount() > 0
                ? files.getDescription().getMimeType(0) : MiStepDragFilePolicy.DEFAULT_MIME);
    }

    private Staged readyStage(Uri raw) {
        Staged hit = staged.get(raw);
        if (hit == null || android.os.SystemClock.elapsedRealtime() < hit.expiry()) return hit;
        staged.remove(raw, hit);
        return null;
    }

    /** 独立线程池后台预备：始终写入模块私有缓存（0 字节写相册/外部存储），投递微信时再由代理页转隐藏目录。 */
    private boolean stageAsync(MiStepRecentMedia.Item item) {
        if (item == null || item.uri() == null
                || item.size() > 0 && !MiStepDragFilePolicy.sizeAllowed(item.size())) return false;
        Uri uri = item.uri();
        if (readyStage(uri) != null) return true;
        Object request = new Object();
        if (inflight.putIfAbsent(uri, request) != null) return true;
        try {
            STAGER.execute(() -> {
                Staged result = null;
                try {
                    result = stageToProvider(item);
                } finally {
                    synchronized (staged) {
                        if (inflight.remove(uri, request) && result != null) staged.put(uri, result);
                    }
                }
            });
            return true;
        } catch (RuntimeException rejected) {
            inflight.remove(uri, request);
            return false;
        }
    }

    private Staged stageToProvider(MiStepRecentMedia.Item item) {
        android.os.ParcelFileDescriptor fd = null;
        try {
            fd = MiStepContentShelf.isOwned(item.uri())
                    ? MiStepContentShelf.openPayload(context, item.uri())
                    : context.getContentResolver().openFileDescriptor(item.uri(), "r");
            if (fd == null) return null;
            Bundle extras = new Bundle();
            extras.putParcelable("fd", fd);
            extras.putString("name", item.name());
            String mime = MiStepDragFilePolicy.normalizeMime(item.mime());
            if (MiStepDragFilePolicy.DEFAULT_MIME.equals(mime) && !MiStepContentShelf.isOwned(item.uri()))
                mime = typeOf(item.uri());
            extras.putString("mime", mime);
            long started = android.os.SystemClock.elapsedRealtime();
            Bundle reply = context.getContentResolver().call(MiStepDragImageProvider.ROOT,
                    "stage_stream", null, extras);
            Uri uri = reply == null ? null : reply.getParcelable("uri", Uri.class);
            if (uri == null) return null;
            return new Staged(uri, reply.getString("mime", MiStepDragFilePolicy.DEFAULT_MIME),
                    started + MiStepDragFilePolicy.TTL_MS - 2000L);
        } catch (java.io.FileNotFoundException | RuntimeException unavailable) {
            android.util.Log.i("MiStepDrag", "stage_stream failed "
                    + unavailable.getClass().getSimpleName());
            return null;
        } finally {
            if (fd != null) try { fd.close(); } catch (java.io.IOException ignored) { }
        }
    }

    private void prestagePickedFiles(ClipData files) {
        if (files == null) return;
        int limit = Math.min(files.getItemCount(), 8);
        for (int i = 0; i < limit; i++) {
            Uri uri = files.getItemAt(i).getUri();
            if (uri == null) continue;
            String name = pickedDisplayName(uri);
            String mime = typeOf(uri);
            MiStepRecentMedia.Item item = new MiStepRecentMedia.Item(uri, name, mime, 0L, 0L);
            mediaItems.put(uri, item);
            stageAsync(item);
        }
    }

    private String pickedDisplayName(Uri uri) {
        try (android.database.Cursor cursor = context.getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String value = cursor.getString(0);
                if (value != null && !value.isBlank()) return value;
            }
        } catch (RuntimeException ignored) { }
        String last = uri.getLastPathSegment();
        return last == null || last.isBlank() ? "MiStep-file" : last;
    }

    private void loadThumbnail(ImageView view, Uri uri, LinearLayout panel) {
        MEDIA.execute(() -> {
            Bitmap thumb = MiStepRecentMedia.thumbnail(context, uri, 192);
            if (thumb == null) return;
            main.post(() -> {
                if (popupPanel != panel || view.getParent() == null) {
                    thumb.recycle();
                    return;
                }
                view.setImageBitmap(thumb);
            });
        });
    }

    /** 预览大图：可识字、可长按拖出。 */
    private void previewMedia(MiStepRecentMedia.Item item, boolean image, LinearLayout panel) {
        stageAsync(item);
        if (!image) {
            dragUri(panel, item.uri());
            return;
        }
        MEDIA.execute(() -> {
            Bitmap large = MiStepRecentMedia.thumbnail(context, item.uri(), 1024);
            main.post(() -> {
                if (popupPanel != panel) {
                    if (large != null) large.recycle();
                    return;
                }
                if (large == null) {
                    Toast.makeText(context, "无法读取这张图片", Toast.LENGTH_SHORT).show();
                    return;
                }
                showPreview(item, large, panel);
            });
        });
    }

    private void showPreview(MiStepRecentMedia.Item item, Bitmap large, LinearLayout panel) {
        selected.clear();
        panel.removeAllViews();
        ImageView view = new ImageView(context);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setImageBitmap(large);
        view.setContentDescription("预览图片，长按可拖出");
        view.setOnLongClickListener(v -> dragUri(v, item.uri()));
        panel.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = previewAction("返回", false);
        back.setOnClickListener(v -> render(panel, popupHeader));
        bar.addView(back, new LinearLayout.LayoutParams(0, dp(42), 1));
        TextView words = previewAction("识字", true);
        words.setOnClickListener(v -> recognize(item.uri(), large));
        LinearLayout.LayoutParams action = new LinearLayout.LayoutParams(0, dp(42), 1);
        action.setMarginStart(dp(8));
        bar.addView(words, action);
        panel.addView(bar, new LinearLayout.LayoutParams(-1, dp(46)));
    }

    private TextView previewAction(String name, boolean active) {
        TextView label = new CapsuleLabel(context, 6f, 4f);
        label.setText(name);
        label.setTextSize(14);
        label.setTextColor(active ? selectedInk() : ink(false));
        label.setGravity(Gravity.CENTER);
        label.setBackground(itemSurface(label, active, 16));
        return label;
    }

    private void recognize(Uri uri, Bitmap preview) {
        if (preview == null || preview.isRecycled()) return;
        // MiStepDragOcr 结束时会回收位图，只能交出拷贝，不能交出正在显示的那张。
        Bitmap source = preview.copy(Bitmap.Config.ARGB_8888, false);
        if (source == null) return;
        LinearLayout panel = popupPanel;
        MiStepDragOcr ocr = new MiStepDragOcr(context, source, text -> main.post(() -> {
            if (panel == null || popupPanel != panel) return;
            if (text == null || text.isBlank()) {
                Toast.makeText(context, MiStepDragOcr.failureMessage(text), Toast.LENGTH_SHORT).show();
                return;
            }
            showWords(panel, popupHeader, text);
        }));
        ocr.start(task -> new Thread(task, "MiStepShelfOcr").start());
    }

    private void renderShelf(LinearLayout rows, LinearLayout panel, LinearLayout header) {
        List<MiStepContentShelf.Entry> entries = MiStepContentShelf.load(context);
        if (entries.isEmpty()) {
            showEmpty(rows, MiStepIconButton.FOLDER, "暂无暂存内容");
            return;
        }
        for (int index = 0; index < entries.size(); index++) {
            MiStepContentShelf.Entry entry = entries.get(index);
            LinearLayout row = itemRow();
            row.setContentDescription("暂存：" + MiStepContentShelf.label(entry));
            TextView text = label(MiStepContentShelf.label(entry), 14);
            text.setMaxLines(3);
            text.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
            MiStepIconButton remove = button(MiStepIconButton.DELETE, "删除这条暂存");
            remove.setOnClickListener(v -> MiStepContentShelf.removeAsync(context, entry, saved -> {
                Uri raw = Uri.parse(entry.value());
                synchronized (staged) {
                    inflight.remove(raw);
                    staged.remove(raw);
                }
                shelfChanged(panel, header, saved);
            }));
            row.addView(remove, new LinearLayout.LayoutParams(dp(44), dp(44)));
            if (dragEnabled) {
                if (MiStepContentShelf.isAttachment(entry)) {
                    MiStepRecentMedia.Item item = MiStepContentShelf.mediaItem(entry);
                    row.setOnTouchListener((v, event) -> {
                        if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN)
                            stageAsync(item);
                        return false;
                    });
                }
                row.setOnLongClickListener(v -> dragShelf(v, entry));
            }
            addRow(rows, row);
        }
    }

    private void shelfChanged(LinearLayout panel, LinearLayout header, boolean saved) {
        if (popupPanel != panel || tab != 3) return;
        if (saved) render(panel, header);
        else Toast.makeText(context, "暂存架更新失败，请重试", Toast.LENGTH_SHORT).show();
    }

    private boolean dragShelf(View source, MiStepContentShelf.Entry entry) {
        if (locked() || !MiStepDragImageProvider.workspaceVisible(context)) return false;
        if ("text".equals(entry.kind()))
            return startDrag(source, ClipData.newPlainText("Mi Step", entry.value()), false);
        MiStepRecentMedia.Item item = MiStepContentShelf.mediaItem(entry);
        Staged hit = item == null ? null : readyStage(item.uri());
        if (hit == null) {
            boolean preparing = stageAsync(item);
            String message = item != null && MiStepContentShelf.isOwned(item.uri()) && preparing
                    ? "文件准备中，请稍后长按" : "暂存内容暂时无法读取";
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
            return true;
        }
        return startDrag(source, new ClipData("Mi Step",
                new String[]{hit.mime()}, new ClipData.Item(hit.uri())), true);
    }

    private boolean dragUri(View source, Uri uri) {
        if (locked() || !MiStepDragImageProvider.workspaceVisible(context)) return false;
        MiStepRecentMedia.Item known = mediaItems.get(uri);
        Staged hit = readyStage(uri);
        if (hit == null) stageAsync(known);
        Uri ready = hit == null ? uri : hit.uri();
        String mime = hit != null ? hit.mime() : MiStepDragFilePolicy.normalizeMime(
                known == null ? null : known.mime());
        return startDrag(source, new ClipData("Mi Step", new String[]{mime},
                new ClipData.Item(ready)), true);
    }

    private String typeOf(Uri uri) {
        try {
            String type = context.getContentResolver().getType(uri);
            return type == null ? "application/octet-stream" : type;
        } catch (RuntimeException unavailable) {
            return "application/octet-stream";
        }
    }

    private void openCrop() {
        Supplier<Rect> source = cropSource;
        Rect region = source == null ? null : source.get();
        if (region == null || region.isEmpty() || locked()) {
            Toast.makeText(context, "暂时无法框选主窗", Toast.LENGTH_SHORT).show();
            return;
        }
        close();
        MiStepCropPanel.open(context, region, null);
    }

    private void showWords(LinearLayout panel, LinearLayout header, String text) {
        if (popupPanel != panel || closing || locked()) return;
        MiStepWordPicker picker = new MiStepWordPicker(context, text,
                (view, selected) -> startDrag(view, ClipData.newPlainText("Mi Step", selected), false),
                selected -> copyText(selected, false), () -> render(panel, header), false);
        panel.removeAllViews();
        panel.addView(picker, new LinearLayout.LayoutParams(-1, -1));
    }

    private void copyText(String text, boolean dismiss) {
        if (clipboard == null || locked() || text.isEmpty()) return;
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText("Mi Step", text));
            if (dismiss) dismissAnimated();
            Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show();
        } catch (Throwable unavailable) {
            Toast.makeText(context, "复制失败", Toast.LENGTH_SHORT).show();
        }
    }

    private void pasteHistoryText(String text) {
        MiStepEditorPaste.Target target = pasteTarget;
        if (target == null) {
            copyText(text, true);
            return;
        }
        close();
        awaitPasteFocus(target, text, popupGeneration, SystemClock.uptimeMillis() + PASTE_FOCUS_TIMEOUT_MS);
    }

    private void awaitPasteFocus(MiStepEditorPaste.Target target, String text, long generation, long deadline) {
        if (popupGeneration != generation || locked()) return;
        MiStepEditorPaste.Result result = MiStepEditorPaste.pasteTo(context, target, text);
        if (result == MiStepEditorPaste.Result.PASTED) {
            Toast.makeText(context, "已粘贴", Toast.LENGTH_SHORT).show();
        } else if (result == MiStepEditorPaste.Result.FOCUS_PENDING && SystemClock.uptimeMillis() < deadline) {
            main.postDelayed(() -> awaitPasteFocus(target, text, generation, deadline), PASTE_FOCUS_RETRY_MS);
        } else copyText(text, false);
    }

    /** 起拖后保持面板存活到 ACTION_DRAG_ENDED，同时隐形放透，避免压住分享栏。 */
    private boolean startDrag(View source, ClipData data, boolean uriRead) {
        if (locked() || !MiStepDragImageProvider.workspaceVisible(context)) {
            Toast.makeText(context, "此内容暂时无法拖曳", Toast.LENGTH_SHORT).show();
            return false;
        }
        View anchor = source != null && source.isAttachedToWindow() ? source : popup;
        if (anchor == null) return false;
        int flags = View.DRAG_FLAG_GLOBAL | (uriRead ? View.DRAG_FLAG_GLOBAL_URI_READ : 0);
        boolean started = false;
        try {
            started = anchor.startDragAndDrop(data, new View.DragShadowBuilder(anchor), null, flags);
        } catch (RuntimeException unavailable) {
            android.util.Log.i("MiStepDrag", "panel drag failed " + unavailable.getClass().getSimpleName());
        }
        android.util.Log.i("MiStepDrag", "panel drag uriRead=" + uriRead + " count="
                + data.getItemCount() + " authority="
                + (data.getItemAt(0).getUri() == null ? "-" : data.getItemAt(0).getUri().getAuthority())
                + " started=" + started);
        if (started) keepForDrag();
        else Toast.makeText(context, "此内容暂时无法拖曳", Toast.LENGTH_SHORT).show();
        return started;
    }

    private void keepForDrag() {
        FrameLayout container = popup;
        if (container == null) return;
        container.setOnDragListener((view, event) -> {
            if (event.getAction() == DragEvent.ACTION_DRAG_ENDED && popup == container) {
                main.removeCallbacks(dragTimeout);
                main.postDelayed(() -> { if (popup == container) close(); }, 80L);
            }
            return event.getAction() != DragEvent.ACTION_DROP;
        });
        container.setAlpha(0f);
        container.setVisibility(View.INVISIBLE);
        if (popupDialog != null) {
            popupDialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            popupDialog.getWindow().addFlags(MiStepWindowLayers.passthroughFlags());
        }
        if (onDragStarted != null) onDragStarted.run();
        // 隐形后个别 ROM 不再派发 DRAG_ENDED，兜底按时收起。
        main.removeCallbacks(dragTimeout);
        main.postDelayed(dragTimeout, 10_000L);
    }

    private final Runnable dragTimeout = () -> {
        if (popup != null) close();
    };

    private void pickDocuments(LinearLayout panel, LinearLayout header) {
        if (locked() || !dragEnabled) return;
        final long generation = ++pickGeneration;
        ResultReceiver receiver = new ResultReceiver(main) {
            @Override protected void onReceiveResult(int code, Bundle result) {
                if (generation != pickGeneration || locked() || result == null
                        || !MiStepDragImageProvider.workspaceVisible(context)) return;
                ClipData files = result.getParcelable("clip", ClipData.class);
                if (code != android.app.Activity.RESULT_OK || files == null) return;
                pickedFiles = files;
                pickedAt = SystemClock.uptimeMillis();
                tab = 2;
                prestagePickedFiles(files);
                if (popupPanel == panel) render(panel, header);
                main.postDelayed(() -> {
                    if (pickedFiles != files) return;
                    pickedFiles = null;
                    if (popupPanel == panel && header.getParent() == panel) render(panel, header);
                }, MiStepDragPicker.TTL_MS);
            }
        };
        new Thread(() -> {
            PendingIntent picker = null;
            try {
                Bundle request = new Bundle();
                request.putParcelable("receiver", MiStepPortalRelay.ipcReceiver(receiver));
                Bundle reply = context.getContentResolver().call(MiStepDragImageProvider.ROOT,
                        "pick_documents", null, request);
                if (reply != null) picker = reply.getParcelable("picker", PendingIntent.class);
            } catch (RuntimeException unavailable) {
                android.util.Log.w("MiStepDrag", "Document picker unavailable");
            }
            PendingIntent launch = picker;
            main.post(() -> {
                if (generation != pickGeneration || popupPanel != panel || locked()) return;
                if (launch != null) {
                    try {
                        var options = ActivityOptionsCompat.allowPendingIntentBackgroundStart(
                                android.app.ActivityOptions.makeBasic(), false);
                        launch.send(context, 0, null, null, null, null, options.toBundle());
                        return;
                    } catch (PendingIntent.CanceledException unavailable) {
                        android.util.Log.w("MiStepDrag", "Document picker expired");
                    }
                }
                Toast.makeText(context, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
            });
        }, "MiStep drag documents").start();
    }

    private TextView label(String text, int size) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(ink(false));
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private int ink(boolean secondary) {
        return ControlCenterPalette.menuInk(ControlCenterPalette.darkBackground(context), secondary,
                secondary ? HyperOsStyle.textSecondary(context) : HyperOsStyle.textPrimary(context));
    }

    private int selectedInk() {
        return ControlCenterPalette.selectedInk(context);
    }

    private MiStepControlSurface surface(View owner, MiStepControlSurface.Backdrop backdrop,
            MiStepControlSurface.Tone tone, int radius, boolean flat) {
        MiStepControlSurface glass = new MiStepControlSurface(owner, backdrop);
        glass.setTone(tone);
        glass.setRadiusPx(dp(radius));
        if (flat) {
            glass.setGlassButton(true);
            glass.setFlat(true);
        }
        return glass;
    }

    private Drawable mask(int radius) {
        android.graphics.drawable.GradientDrawable mask = new android.graphics.drawable.GradientDrawable();
        mask.setCornerRadius(dp(radius));
        mask.setColor(0xffd6deeb);
        return mask;
    }

    private Drawable itemSurface(View view, boolean active, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x225d8fe3),
                surface(view, null, active ? MiStepControlSurface.Tone.ACTIVE
                        : MiStepControlSurface.Tone.INACTIVE, radius, true), mask(radius));
    }

    private MiStepIconButton button(int icon, String name) {
        MiStepIconButton view = new MiStepIconButton(context, icon, name,
                icon == MiStepIconButton.SCREENSHOT || icon == MiStepIconButton.CLOSE);
        view.setTint(ink(false));
        view.setTooltipText(name);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x225d8fe3), null, mask(16)));
        return view;
    }

    private View glyph(int icon, int color, int size) {
        View view = new View(context) {
            private final MiStepControlsIcon glyph = new MiStepControlsIcon(icon);
            @Override protected void onDraw(android.graphics.Canvas canvas) {
                glyph.drawCentered(canvas, getWidth(), getHeight(), dp(size), color, false);
            }
        };
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    private LinearLayout itemRow() {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(5), dp(4), dp(5));
        row.setMinimumHeight(dp(56));
        row.setBackground(itemSurface(row, false, 12));
        return row;
    }

    private void addRow(LinearLayout rows, View row) {
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(-1, -2);
        bounds.bottomMargin = dp(6);
        rows.addView(row, bounds);
    }

    private void showEmpty(LinearLayout rows, int icon, String message) {
        LinearLayout state = new LinearLayout(context);
        state.setOrientation(LinearLayout.VERTICAL);
        state.setGravity(Gravity.CENTER);
        state.addView(glyph(icon, ink(true), 24), new LinearLayout.LayoutParams(dp(40), dp(44)));
        TextView text = label(message, 14);
        text.setTextColor(ink(true));
        text.setGravity(Gravity.CENTER);
        state.addView(text, new LinearLayout.LayoutParams(-1, -2));
        rows.addView(state, new LinearLayout.LayoutParams(-1, dp(100)));
    }

    void close() {
        ++popupGeneration;
        pasteTarget = null;
        onDragStarted = null;
        main.removeCallbacks(dragTimeout);
        MEDIA.getQueue().clear();
        synchronized (staged) {
            STAGER.getQueue().clear();
            staged.clear();
            inflight.clear();
        }
        mediaItems.clear();
        if (popup == null) return;
        if (popupPanel != null) popupPanel.animate().cancel();
        popup = null;
        popupPanel = null;
        popupHeader = null;
        closing = false;
        Dialog dialog = popupDialog;
        popupDialog = null;
        try { if (dialog != null) dialog.dismiss(); } catch (RuntimeException ignored) {}
    }

    private void animateOpen(LinearLayout panel) {
        if (popup == null || popupPanel != panel || locked()) { close(); return; }
        ++popupGeneration;
        closing = false;
        panel.animate().cancel();
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(220L).setInterpolator(new PathInterpolator(.2f, 0f, .1f, 1f))
                .withEndAction(null).start();
    }

    private void dismissAnimated() {
        if (popup == null || popupPanel == null || closing) return;
        if (locked()) { close(); return; }
        FrameLayout expected = popup;
        long generation = ++popupGeneration;
        closing = true;
        popupPanel.animate().cancel();
        popupPanel.animate().alpha(0f).scaleX(.96f).scaleY(.96f)
                .setDuration(150L).withEndAction(() -> {
                    if (popup == expected && popupGeneration == generation) close();
                }).start();
    }

    private int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
