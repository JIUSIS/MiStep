package com.jiusis.mistep;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** MIUI 14 专用：不再依赖旧 media_session_view，自绘与 HyperOS 4 对齐的统一音乐卡片内容。 */
final class MiStepUnifiedMediaView extends LinearLayout {
    interface Host {
        void onMediaClick();
        void onOutputClick();
        void onAction(Object tag);
        void onSeekTo(long positionMs);
    }

    /** 一个动作格：TransportControls 用 glyph，真实 MediaAction 用 Drawable（保留原色，如红心）。 */
    static final class ActionSpec {
        final Glyph glyph;
        final Drawable icon;
        final Object tag;
        final boolean enabled;
        final CharSequence label;

        ActionSpec(Glyph glyph, Drawable icon, Object tag, boolean enabled, CharSequence label) {
            this.glyph = glyph;
            this.icon = icon;
            this.tag = tag;
            this.enabled = enabled;
            this.label = label;
        }
    }

    enum Glyph { HEART, PREV, PLAY, PAUSE, NEXT, OUTPUT }

    private static final int TITLE_COLOR = 0xfff5f7fa;
    private static final int SUB_COLOR = 0xb8ffffff;
    private static final int TRACK_COLOR = 0x38ffffff;
    private static final int PLAYED_COLOR = 0xeeffffff;
    private static final String EMPTY_TITLE = "暂无播放内容";

    private final Context context;
    private final CoverView cover;
    private final TextView title, artist;
    private final GlyphButton output;
    private final LinearLayout actions;
    private final ProgressView progress;
    private final TextView elapsed, total;
    private final List<GlyphButton> actionButtons = new ArrayList<>();
    private Host host;
    private boolean playing, empty = true;
    private long durationMs;
    private GlyphButton playButton;

    MiStepUnifiedMediaView(Context context) {
        super(context);
        this.context = context;
        setOrientation(VERTICAL);
        setWillNotDraw(true);
        setClipChildren(false);
        setClipToPadding(false);
        setPadding(dp(16), dp(10), dp(14), dp(10));

        LinearLayout top = new LinearLayout(context);
        top.setOrientation(HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        addView(top, new LayoutParams(-1, dp(53)));

        cover = new CoverView(context);
        top.addView(cover, new LayoutParams(dp(52.5f), dp(52.5f)));

        LinearLayout text = new LinearLayout(context);
        text.setOrientation(VERTICAL);
        text.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams textParams = new LayoutParams(0, -2, 1f);
        textParams.setMarginStart(dp(12));
        textParams.setMarginEnd(dp(8));
        top.addView(text, textParams);
        title = new TextView(context);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(TITLE_COLOR);
        title.setIncludeFontPadding(false);
        text.addView(title, new LayoutParams(-1, -2));
        artist = new TextView(context);
        artist.setSingleLine(true);
        artist.setEllipsize(TextUtils.TruncateAt.END);
        artist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        artist.setTextColor(SUB_COLOR);
        artist.setIncludeFontPadding(false);
        LayoutParams artistParams = new LayoutParams(-1, -2);
        artistParams.topMargin = dp(4);
        text.addView(artist, artistParams);

        output = new GlyphButton(context, Glyph.OUTPUT);
        output.setContentDescription("音频输出");
        output.setOnClickListener(v -> {
            if (host != null) host.onOutputClick();
        });
        top.addView(output, new LayoutParams(dp(40), dp(40)));

        actions = new LinearLayout(context);
        actions.setOrientation(HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams actionParams = new LayoutParams(-1, dp(44));
        actionParams.topMargin = dp(4);
        addView(actions, actionParams);

        LinearLayout bottom = new LinearLayout(context);
        bottom.setOrientation(HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams bottomParams = new LayoutParams(-1, dp(22));
        bottomParams.topMargin = dp(2);
        addView(bottom, bottomParams);
        elapsed = timeLabel();
        bottom.addView(elapsed, new LayoutParams(dp(40), -2));
        progress = new ProgressView(context);
        LayoutParams progressParams = new LayoutParams(0, dp(22), 1f);
        progressParams.setMarginStart(dp(7));
        progressParams.setMarginEnd(dp(7));
        bottom.addView(progress, progressParams);
        total = timeLabel();
        total.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        bottom.addView(total, new LayoutParams(dp(40), -2));

        cover.setClickable(true);
        cover.setOnClickListener(v -> {
            if (host != null) host.onMediaClick();
        });
        title.setOnClickListener(v -> {
            if (host != null) host.onMediaClick();
        });
        artist.setOnClickListener(v -> {
            if (host != null) host.onMediaClick();
        });

        showEmpty();
    }

    private TextView timeLabel() {
        TextView view = new TextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        view.setTextColor(SUB_COLOR);
        view.setSingleLine(true);
        view.setIncludeFontPadding(false);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setText("00:00");
        return view;
    }

    void setHost(Host host) {
        this.host = host;
    }

    View progressView() {
        return progress;
    }

    TextView titleView() {
        return title;
    }

    TextView artistView() {
        return artist;
    }

    void showEmpty() {
        empty = true;
        playing = false;
        title.setText(EMPTY_TITLE);
        artist.setText("");
        artist.setVisibility(INVISIBLE);
        cover.setArtwork(null, null);
        output.setEnabled(false);
        output.setAlpha(.45f);
        progress.setEnabled(false);
        progress.setAlpha(.45f);
        progress.setProgress(0, 0);
        durationMs = 0;
        elapsed.setText("00:00");
        total.setText("00:00");
        List<ActionSpec> specs = new ArrayList<>();
        specs.add(new ActionSpec(Glyph.HEART, null, null, false, "收藏"));
        specs.add(new ActionSpec(Glyph.PREV, null, null, false, "上一首"));
        specs.add(new ActionSpec(Glyph.PLAY, null, null, false, "播放"));
        specs.add(new ActionSpec(Glyph.NEXT, null, null, false, "下一首"));
        setActions(specs);
    }

    void bind(CharSequence song, CharSequence artistText, Drawable artwork, Drawable appIcon,
              boolean isPlaying, long duration) {
        empty = false;
        playing = isPlaying;
        title.setText(song == null || song.length() == 0 ? "未知歌曲" : song);
        boolean hasArtist = artistText != null && artistText.length() > 0;
        artist.setText(hasArtist ? artistText : "");
        artist.setVisibility(hasArtist ? VISIBLE : INVISIBLE);
        cover.setArtwork(artwork, appIcon);
        output.setEnabled(true);
        output.setAlpha(1f);
        progress.setEnabled(true);
        progress.setAlpha(1f);
        durationMs = Math.max(0, duration);
        total.setText(formatTime(durationMs));
        progress.setProgress(0, durationMs);
        elapsed.setText("00:00");
        updatePlayGlyph();
    }

    /** onMetadataChanged 的轻量同步：只换歌名/歌手/封面，不重置正在走的进度与按钮。 */
    void updateMetadata(CharSequence song, CharSequence artistText, Drawable artwork, Drawable appIcon) {
        if (empty) return;
        title.setText(song == null || song.length() == 0 ? "未知歌曲" : song);
        boolean hasArtist = artistText != null && artistText.length() > 0;
        artist.setText(hasArtist ? artistText : "");
        artist.setVisibility(hasArtist ? VISIBLE : INVISIBLE);
        cover.setArtwork(artwork, appIcon);
    }

    void setActions(List<ActionSpec> specs) {
        actions.removeAllViews();
        actionButtons.clear();
        playButton = null;
        for (ActionSpec spec : specs) {
            GlyphButton button = new GlyphButton(context, spec.glyph, spec.icon);
            button.setContentDescription(spec.label);
            button.setEnabled(spec.enabled);
            button.setAlpha(spec.enabled ? 1f : .45f);
            final Object tag = spec.tag;
            button.setOnClickListener(v -> {
                if (host != null) host.onAction(tag);
            });
            if (spec.glyph == Glyph.PLAY || spec.glyph == Glyph.PAUSE) playButton = button;
            LayoutParams params = new LayoutParams(0, -1, 1f);
            actions.addView(button, params);
            actionButtons.add(button);
        }
        updatePlayGlyph();
    }

    private void updatePlayGlyph() {
        if (playButton != null) playButton.setGlyph(playing ? Glyph.PAUSE : Glyph.PLAY);
        if (playButton != null) playButton.setContentDescription(playing ? "暂停" : "播放");
    }

    void setPlaying(boolean value) {
        if (playing == value) return;
        playing = value;
        updatePlayGlyph();
    }

    boolean isPlaying() {
        return playing;
    }

    void setDuration(long value) {
        durationMs = Math.max(0, value);
        total.setText(formatTime(durationMs));
        progress.setProgress(progress.positionMs, durationMs);
    }

    void setPosition(long positionMs, long duration) {
        if (duration > 0) durationMs = duration;
        progress.setProgress(positionMs, durationMs);
        if (!progress.dragging) elapsed.setText(formatTime(positionMs));
    }

    void previewElapsed(long positionMs) {
        elapsed.setText(formatTime(positionMs));
    }

    boolean isDragging() {
        return progress.dragging;
    }

    boolean isEmpty() {
        return empty;
    }

    void release() {
        host = null;
        cover.setArtwork(null, null);
        actions.removeAllViews();
        actionButtons.clear();
        playButton = null;
    }

    View actionButton(int index) {
        return actionButtons.get(index);
    }

    int actionCount() {
        return actionButtons.size();
    }

    ProgressView progressForTest() {
        return progress;
    }

    static String formatTime(long ms) {
        long seconds = Math.max(0, ms) / 1000;
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /** 封面方块：52.5dp 圆角 10dp、1dp 亮边；空态音符；可选 16dp 播放器角标。 */
    private final class CoverView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path note = new Path();
        private Drawable artwork, appIcon;

        CoverView(Context c) {
            super(c);
            setClipToOutline(true);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline outline) {
                    outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(10));
                }
            });
        }

        void setArtwork(Drawable art, Drawable badge) {
            artwork = art;
            appIcon = badge;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), r = dp(10);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x18ffffff);
            canvas.drawRoundRect(new RectF(0, 0, w, h), r, r, paint);
            if (artwork != null) {
                int save = canvas.save();
                Path clip = new Path();
                clip.addRoundRect(new RectF(0, 0, w, h), r, r, Path.Direction.CW);
                canvas.clipPath(clip);
                drawCenterCrop(canvas, artwork, w, h);
                canvas.restoreToCount(save);
            } else {
                drawNote(canvas, w / 2f, h / 2f, Math.min(w, h) * 0.34f, 0x99ffffff);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1, dp(1)));
            paint.setColor(0x1affffff);
            canvas.drawRoundRect(new RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f), r, r, paint);
            if (appIcon != null) {
                float size = dp(16), rad = dp(5);
                RectF badge = new RectF(0, 0, size, size);
                int save = canvas.save();
                Path clip = new Path();
                clip.addRoundRect(badge, rad, rad, Path.Direction.CW);
                canvas.clipPath(clip);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xff20242c);
                canvas.drawRoundRect(badge, rad, rad, paint);
                drawCenterCrop(canvas, appIcon, size, size);
                canvas.restoreToCount(save);
            }
        }

        private void drawCenterCrop(Canvas canvas, Drawable d, float w, float h) {
            int iw = d.getIntrinsicWidth(), ih = d.getIntrinsicHeight();
            if (iw <= 0 || ih <= 0) { d.setBounds(0, 0, (int) w, (int) h); d.draw(canvas); return; }
            float scale = Math.max(w / iw, h / ih), dw = iw * scale, dh = ih * scale;
            d.setBounds(Math.round((w - dw) / 2f), Math.round((h - dh) / 2f),
                    Math.round((w + dw) / 2f), Math.round((h + dh) / 2f));
            d.draw(canvas);
        }

        private void drawNote(Canvas canvas, float cx, float cy, float size, int color) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            float s = size / 2f;
            canvas.drawOval(new RectF(cx - s, cy + s * .45f, cx - s * .15f, cy + s * .95f), paint);
            canvas.drawOval(new RectF(cx + s * .15f, cy + s * .15f, cx + s, cy + s * .65f), paint);
            float stem = Math.max(2, size * .10f);
            canvas.drawRect(cx - s * .30f, cy - s * .85f, cx - s * .30f + stem, cy + s * .75f, paint);
            canvas.drawRect(cx + s * .72f, cy - s * 1.05f, cx + s * .72f + stem, cy + s * .45f, paint);
            canvas.drawRect(cx - s * .30f, cy - s * .90f, cx + s * .72f + stem, cy - s * .90f + stem * 1.9f, paint);
        }
    }

    /** 自绘 24dp 图标按钮：纯白线性/实心路径、轻按缩放、无界水波纹、可选真实 Drawable。 */
    private final class GlyphButton extends View {
        private Glyph glyph;
        private Drawable icon;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        GlyphButton(Context c, Glyph glyph) {
            this(c, glyph, null);
        }

        GlyphButton(Context c, Glyph glyph, Drawable icon) {
            super(c);
            this.glyph = glyph;
            this.icon = normalizeActionIcon(icon);
            setClickable(true);
            setFocusable(true);
            setBackground(new RippleDrawable(ColorStateList.valueOf(0x24ffffff), null, null));
        }

        void setGlyph(Glyph value) {
            if (glyph == value) return;
            glyph = value;
            invalidate();
        }

        /** 绑定真实 MediaAction 图标时采样一次非透明像素：黑灰/低饱和图标 mutate 后染纯白；红心等高饱和保留原色。 */
        private Drawable normalizeActionIcon(Drawable source) {
            if (source == null) return null;
            int w = source.getIntrinsicWidth(), h = source.getIntrinsicHeight();
            if (w <= 0 || h <= 0) { w = 24; h = 24; }
            float scale = Math.min(1f, 24f / Math.max(w, h));
            int sw = Math.max(1, Math.round(w * scale)), sh = Math.max(1, Math.round(h * scale));
            Bitmap sample = null;
            try {
                sample = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
                Rect oldBounds = source.copyBounds();
                source.setBounds(0, 0, sw, sh);
                source.draw(new Canvas(sample));
                source.setBounds(oldBounds);
                int[] pixels = new int[sw * sh];
                sample.getPixels(pixels, 0, sw, 0, 0, sw, sh);
                boolean colored = false;
                for (int p : pixels) {
                    if ((p >>> 24) < 32) continue;
                    int r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
                    int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
                    if (max >= 64 && (max - min) * 100 >= max * 32) { colored = true; break; }
                }
                if (!colored) {
                    Drawable tinted = source.mutate();
                    tinted.setTint(0xffffffff);
                    return tinted;
                }
            } catch (Throwable ignored) {
            } finally {
                if (sample != null) sample.recycle();
            }
            return source;
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (icon != null) {
                float size = Math.min(w, h) * 0.62f;
                float left = (w - size) / 2f, top = (h - size) / 2f;
                icon.setBounds(Math.round(left), Math.round(top), Math.round(left + size), Math.round(top + size));
                icon.draw(canvas);
                return;
            }
            paint.setColor(0xffffffff);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            float s = Math.min(w, h) * 0.60f / 24f;
            float ox = (w - 24 * s) / 2f, oy = (h - 24 * s) / 2f;
            canvas.save();
            canvas.translate(ox, oy);
            canvas.scale(s, s);
            paint.setStrokeWidth(2.0f);
            switch (glyph == null ? Glyph.PLAY : glyph) {
                case PLAY:
                    paint.setStyle(Paint.Style.FILL);
                    path.reset(); path.moveTo(8, 5); path.lineTo(19, 12); path.lineTo(8, 19); path.close();
                    canvas.drawPath(path, paint);
                    break;
                case PAUSE:
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawRoundRect(6, 5, 10, 19, 1.2f, 1.2f, paint);
                    canvas.drawRoundRect(14, 5, 18, 19, 1.2f, 1.2f, paint);
                    break;
                case PREV:
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawRoundRect(5, 6, 7.2f, 18, 1f, 1f, paint);
                    path.reset(); path.moveTo(18, 6); path.lineTo(18, 18); path.lineTo(8.6f, 12); path.close();
                    canvas.drawPath(path, paint);
                    break;
                case NEXT:
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawRoundRect(16.8f, 6, 19, 18, 1f, 1f, paint);
                    path.reset(); path.moveTo(6, 6); path.lineTo(6, 18); path.lineTo(15.4f, 12); path.close();
                    canvas.drawPath(path, paint);
                    break;
                case HEART:
                    paint.setStyle(Paint.Style.STROKE);
                    path.reset();
                    path.moveTo(12, 20);
                    path.cubicTo(4.5f, 15.2f, 2.5f, 11.6f, 3.4f, 8.6f);
                    path.cubicTo(4.3f, 5.4f, 8.8f, 4.6f, 12, 8.2f);
                    path.cubicTo(15.2f, 4.6f, 19.7f, 5.4f, 20.6f, 8.6f);
                    path.cubicTo(21.5f, 11.6f, 19.5f, 15.2f, 12, 20);
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
                case OUTPUT:
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawRoundRect(new RectF(3.5f, 5.5f, 20.5f, 17.5f), 2.2f, 2.2f, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawArc(new RectF(4.5f, 12.5f, 12.5f, 20.5f), 270, 90, true, paint);
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawArc(new RectF(6.5f, 9.5f, 16.5f, 19.5f), 270, 90, false, paint);
                    break;
                default:
                    break;
            }
            canvas.restore();
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (!isEnabled()) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    animate().scaleX(.86f).scaleY(.86f).setDuration(70).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    animate().scaleX(1f).scaleY(1f).setDuration(110).start();
                    break;
                default:
                    break;
            }
            return super.onTouchEvent(event);
        }
    }

    /** 胶囊进度条：3.5dp 轨道、圆头、可拖动；松手回调 seekTo。 */
    final class ProgressView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean dragging;
        long positionMs, durationMs;

        ProgressView(Context c) {
            super(c);
            setClickable(true);
        }

        void setProgress(long position, long duration) {
            positionMs = Math.max(0, position);
            durationMs = Math.max(0, duration);
            if (!dragging) invalidate();
        }

        float fraction() {
            return durationMs <= 0 ? 0f : Math.max(0f, Math.min(1f, positionMs / (float) durationMs));
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float track = dp(3.5f);
            float left = dp(4), right = w - dp(4), cy = h / 2f;
            float radius = track / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(TRACK_COLOR);
            canvas.drawRoundRect(new RectF(left, cy - radius, right, cy + radius), radius, radius, paint);
            float x = left + (right - left) * fraction();
            paint.setColor(PLAYED_COLOR);
            canvas.drawRoundRect(new RectF(left, cy - radius, Math.max(left + radius, x), cy + radius), radius, radius, paint);
            canvas.drawCircle(x, cy, dp(4.5f), paint);
        }

        private void updateFromX(float x) {
            float left = dp(4), right = Math.max(left + 1, getWidth() - dp(4));
            float f = Math.max(0f, Math.min(1f, (x - left) / (right - left)));
            positionMs = Math.round(f * durationMs);
            if (unifiedHost() != null) unifiedHost().previewElapsed(positionMs);
            invalidate();
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (!isEnabled() || durationMs <= 0) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragging = true;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    updateFromX(event.getX());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (dragging) updateFromX(event.getX());
                    return true;
                case MotionEvent.ACTION_UP:
                    if (dragging) {
                        dragging = false;
                        updateFromX(event.getX());
                        if (host != null) host.onSeekTo(positionMs);
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    invalidate();
                    return true;
                default:
                    return super.onTouchEvent(event);
            }
        }
    }

    private MiStepUnifiedMediaView unifiedHost() {
        return this;
    }
}
