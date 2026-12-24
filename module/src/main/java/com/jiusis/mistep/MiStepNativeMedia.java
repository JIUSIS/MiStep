package com.jiusis.mistep;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.app.PendingIntent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** An independent instance of OS4's notification player, fed by its native top-media selection. */
final class MiStepNativeMedia extends FrameLayout {
    private static final String BASE = "com.android.systemui.statusbar.notification.mediacontrol.";
    private static final String CONTROLLER = BASE + "MiuiMediaViewControllerImpl";
    private static final int EMPTY_SURFACE = 0xdb353f49;
    private static final int EMPTY_PRIMARY = 0xfff5f7fa;
    private static final int EMPTY_SECONDARY = 0xffe1e6ed;
    private static final String NO_PLAYBACK = "暂无播放内容";
    private static final String[] PLAYER_TEXT = {"header_title", "header_artist", "media_elapsed_time", "media_total_time"};
    private static final int A13_GLASS = 0xe61b2029;
    private static final int A13_SCRIM = 0xcc0c1017;
    private static final int A13_COVER_WIDTH = 64;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ArrayList<WeakReference<MiStepNativeMedia>> listeners = new ArrayList<>();
    private static final ThreadLocal<Boolean> creating = new ThreadLocal<>();
    private static final ThreadLocal<Object> createdScope = new ThreadLocal<>();
    private static final ThreadLocal<WeakReference<Object>> freshlyConstructed = new ThreadLocal<>();
    private static Object factory;
    private static String factoryMethod;
    private static final Object NO_SCOPE = new Object();
    private static WeakReference<Object> source = new WeakReference<>(null);
    private static boolean installed;
    private static boolean legacy;
    private final TextView empty, lyrics;
    private final AmbientDrawable material = new AmbientDrawable();
    private Bitmap ambientArt;
    private Object ambientToken;
    private ColorStateList[] playerTextColors;
    private MediaController lyricController;
    private MediaController.Callback lyricCallback;
    private PlaybackState lyricPlayback;
    private MediaLyrics timeline = MediaLyrics.EMPTY;
    private String metadataLyrics = "", extraLyrics = "", currentLyrics = "";
    private String fallbackLyrics = "", lookupKey = "";
    private MediaLyricLookup lyricLookup;
    private boolean lookingUp;
    private final Runnable lyricTick = this::renderLyric;
    private final Runnable lookupStart = this::startLyricLookup;
    private Object controller, scope;
    private View player, seekBar;
    private MiStepUnifiedMediaView unified;
    private Object unifiedData;
    private boolean unifiedTickPosted;
    private static final Object ACTION_PREV = new Object(), ACTION_TOGGLE = new Object(), ACTION_NEXT = new Object();
    private final Runnable unifiedTick = this::tickUnifiedProgress;
    private boolean active, bound;
    private int nativeWidth, nativeHeight;
    private int lyricRows = 5;
    private float fit = 1f;
    private final Runnable lyricsLayoutRefresh = this::renderLyric;

    static void install(ClassLoader loader) {
        if (installed) return;
        installed = true;
        MediaLyricLookup.setDiagnostics(message -> XposedBridge.log("[Mi Step] lyric " + message));
        try {
            if (XposedHelpers.findClassIfExists(CONTROLLER, loader) == null) {
                // 先固定代际，旧钩子局部失败时也不能误走新版媒体布局。
                legacy = true;
                MiStepLegacyMedia.install(loader, () -> MAIN.post(MiStepNativeMedia::notifyPages));
                return;
            }
            Class<?> provider = XposedHelpers.findClass(
                    "com.android.systemui.dagger.DaggerReferenceGlobalRootComponent$ReferenceSysUIComponentImpl$SwitchingProvider", loader);
            XC_MethodHook factoryHook = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Object result = p.getResult();
                    WeakReference<Object> fresh = freshlyConstructed.get();
                    if (!Boolean.TRUE.equals(creating.get()) && result != null
                            && fresh != null && fresh.get() == result) {
                        // Only the inner provider that actually constructed a fresh controller.
                        // Outer providers returning the cached notification singleton must not win.
                        factoryMethod = p.method.getName();
                        factory = p.thisObject;
                        freshlyConstructed.remove();
                    }
                }
            };
            for (java.lang.reflect.Method method : provider.getDeclaredMethods())
                if (method.getParameterCount() == 0 && method.getReturnType() == Object.class
                        && method.getName().matches("get[0-9]+")) XposedBridge.hookMethod(method, factoryHook);
            Class<?> type = XposedHelpers.findClass(CONTROLLER, loader);
            XposedBridge.hookAllConstructors(type, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (!Boolean.TRUE.equals(creating.get())) return;
                    // 参数个数与顺序随 OS3/OS4 变化：按类型找 SeekBarViewModel 与 CoroutineScope，
                    // 含 uiScope 字段的依赖对象按字段存在性匹配。
                    try {
                        Object[] args = p.args;
                        int uiScope = MediaConstructorArgs.indexOfUiScope(args);
                        int scope = MediaConstructorArgs.indexOfCoroutineScope(args, uiScope);
                        int seek = MediaConstructorArgs.indexOfClassLike(args, "SeekBarViewModel");
                        boolean ownScope = false;
                        // OS4：uiScope 依赖对象与协程作用域同时存在时，建本控件自己的可取消作用域。
                        if (uiScope >= 0 && scope >= 0) {
                            Object context = XposedHelpers.callMethod(args[scope], "getCoroutineContext");
                            Object key = XposedHelpers.getStaticObjectField(XposedHelpers.findClass(
                                    "kotlinx.coroutines.Job$Key", loader), "$$INSTANCE");
                            context = XposedHelpers.callMethod(context, "minusKey", key);
                            Object own = XposedHelpers.callStaticMethod(XposedHelpers.findClass(
                                    "kotlinx.coroutines.CoroutineScopeKt", loader), "CoroutineScope", context);
                            createdScope.set(own);
                            args[scope] = own;
                            XposedHelpers.setObjectField(args[uiScope], "uiScope", own);
                            ownScope = true;
                        }
                        // OS3：detach 会销毁共享进度模型，这里一律复制独立模型；
                        // 已建独立作用域时保留它，避免退出时把 SystemUI 的任务一起取消。
                        if (seek >= 0) {
                            Object shared = args[seek];
                            args[seek] = XposedHelpers.newInstance(shared.getClass(),
                                    XposedHelpers.getObjectField(shared, "bgExecutor"),
                                    XposedHelpers.getObjectField(shared, "falsingManager"));
                            if (!ownScope) createdScope.set(NO_SCOPE);
                        }
                    } catch (Throwable e) {
                        // Xposed otherwise logs a callback exception and still invokes the
                        // original ctor, which would leak a job into the application scope.
                        p.setThrowable(e);
                    }
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!p.hasThrowable() && !Boolean.TRUE.equals(creating.get()))
                        freshlyConstructed.set(new WeakReference<>(p.thisObject));
                }
            });
            Class<?> notifications = XposedHelpers.findClass(BASE + "MiuiMediaNotificationControllerImpl", loader);
            XposedBridge.hookAllConstructors(notifications, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!p.hasThrowable()) source = new WeakReference<>(p.thisObject);
                }
            });
            XposedBridge.hookAllMethods(notifications, "access$setTopMediaData", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || p.args.length != 2) return;
                    source = new WeakReference<>(p.args[0]);
                    notifyPagesAsync();
                }
            });
            // Kotlin 合成名（access$…）改名时，按“写入/刷新 topMediaData”的方法特征兜底。
            XC_MethodHook refresh = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable()) return;
                    Object owner = notifications.isInstance(p.thisObject) ? p.thisObject
                            : p.args.length > 0 && notifications.isInstance(p.args[0]) ? p.args[0] : null;
                    if (owner == null) return;
                    source = new WeakReference<>(owner);
                    notifyPagesAsync();
                }
            };
            for (java.lang.reflect.Method method : notifications.getDeclaredMethods())
                if (!method.getName().equals("access$setTopMediaData") && writesTopMediaData(method))
                    XposedBridge.hookMethod(method, refresh);
        } catch (Throwable e) { MiStepOs4Controls.failed("native music hooks", e); }
    }

    private static void notifyPages() {
        for (WeakReference<MiStepNativeMedia> ref : new ArrayList<>(listeners)) {
            MiStepNativeMedia page = ref.get();
            if (page != null && page.active) page.update();
        }
    }

    /** 系统侧写入音乐数据可能发生在任意线程，统一切回主线程刷新。 */
    private static void notifyPagesAsync() {
        MAIN.post(MiStepNativeMedia::notifyPages);
    }

    /** 是否为写入/刷新 topMediaData 的方法：void 返回，且名字或 MediaData 参数符合写入特征。 */
    private static boolean writesTopMediaData(java.lang.reflect.Method method) {
        if (method.getReturnType() != void.class) return false;
        String name = method.getName();
        if (name.contains("TopMedia") || name.contains("topMedia")) return true;
        if (!name.contains("set") && !name.contains("update")) return false;
        for (Class<?> type : method.getParameterTypes())
            if (type.getName().contains("MediaData")) return true;
        return false;
    }

    MiStepNativeMedia(Context context) {
        super(context);
        setClipChildren(true);
        setClipToPadding(true);
        material.setColor(EMPTY_SURFACE);
        material.setCornerRadius(MiStepOs4Controls.cornerRadius(context));
        setBackground(material);
        setClipToOutline(true);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), MiStepOs4Controls.cornerRadius(context));
            }
        });
        empty = new TextView(context);
        empty.setText(NO_PLAYBACK);
        empty.setTextSize(14);
        empty.setGravity(Gravity.CENTER);
        empty.setTextColor(EMPTY_PRIMARY);
        addView(empty, new LayoutParams(-1, -1));
        lyrics = new TextView(context);
        lyrics.setText("暂无歌词");
        lyrics.setTextColor(EMPTY_SECONDARY);
        lyrics.setGravity(Gravity.CENTER);
        lyrics.setMaxLines(5);
        lyrics.setEllipsize(TextUtils.TruncateAt.END);
        lyrics.setIncludeFontPadding(false);
        lyrics.setClickable(false);
        lyrics.setFocusable(false);
        lyrics.setVisibility(View.GONE);
        addView(lyrics, new LayoutParams(0, 0));
        setContentDescription("原生音乐控件，左右滑动切换控制页");
    }

    void setActive(boolean value) {
        if (active == value) return;
        active = value;
        if (value && isAttachedToWindow()) update();
        else if (!value && usesA13LegacyMedia()) releasePlayer();
        else unbind();
    }

    private void update() {
        if (!active || !isAttachedToWindow()) return;
        try {
            if (usesA13LegacyMedia()) {
                updateA13Unified();
                return;
            }
            Object original = source.get();
            Object[] selected = legacy ? MiStepLegacyMedia.selected() : null;
            Object data = legacy ? (selected == null ? null : selected[0])
                    : original == null ? null : XposedHelpers.getObjectField(original, "topMediaData");
            if (data == null) {
                boolean a13Fallback = usesA13LegacyMedia();
                // 旧会话的原生配色动画和监听器不能继续作用在新空卡上。
                if (legacy && bound) releasePlayer();
                else unbind();
                try {
                    if (player == null) createPlayer();
                    showPlaceholder();
                } catch (Throwable e) {
                    // MIUI 14 只有布局本身不可用（不可恢复）时才退回纯文字空态。
                    if (!a13Fallback) throw e;
                    showA13EmptyMedia();
                }
                return;
            }
            if (player == null) createPlayer();
            if (controller == null) createController();
            if (!bound) {
                enablePlayer();
                bound = true;
                XposedHelpers.callMethod(controller, legacy ? "attachPlayer" : "attach",
                        XposedHelpers.getAdditionalInstanceField(player, "mistep.media.holder"));
            }
            if (legacy) {
                MiStepLegacyMedia.measure(controller, Math.max(nativeWidth,
                        Math.round(300 * getResources().getDisplayMetrics().density)));
                XposedHelpers.callMethod(controller, "bindPlayer", data, selected[1]);
                MiStepLegacyMedia.measure(controller, Math.max(nativeWidth,
                        Math.round(300 * getResources().getDisplayMetrics().density)));
                applyA13MediaMaterial(getResources().getConfiguration());
            } else XposedHelpers.callMethod(controller, "bindMediaData", data);
            try { syncLyricController(); }
            catch (Throwable e) {
                clearLyricController();
                MiStepOs4Controls.failed("native music lyric binding", e);
            }
            renderLyric();
            player.setVisibility(View.VISIBLE);
            empty.setVisibility(View.GONE);
            requestLayout();
        } catch (Throwable e) {
            if (usesA13LegacyMedia()) {
                // 自绘卡片自身异常也绝不出现「原生音乐控件未就绪」，退回暗玻文字空态。
                try { showA13EmptyMedia(); } catch (Throwable ignored) { }
                MiStepOs4Controls.failed("native music unified", e);
                return;
            }
            showUnavailable("native music", e);
        }
    }

    private boolean usesA13LegacyMedia() {
        return Build.VERSION.SDK_INT == 33 && legacy && MiStepLegacyMedia.usesOldMediaPackage();
    }

    private void showA13EmptyMedia() {
        // With no session there is no native player to display or measure.
        if (player != null || controller != null) releasePlayer();
        if (!TextUtils.equals(empty.getText(), NO_PLAYBACK)) empty.setText(NO_PLAYBACK);
    }

    // ---- MIUI 14 (SDK 33 / old media package): self-drawn 17PM-style card, no old panel copy ----

    private boolean ensureUnifiedPlayer() {
        if (unified != null && player == unified) return true;
        try {
            MiStepUnifiedMediaView view = new MiStepUnifiedMediaView(getContext());
            view.setHost(new MiStepUnifiedMediaView.Host() {
                @Override public void onMediaClick() { openUnifiedMedia(); }
                @Override public void onOutputClick() { openUnifiedOutput(); }
                @Override public void onAction(Object tag) { runUnifiedAction(tag); }
                @Override public void onSeekTo(long positionMs) { seekUnified(positionMs); }
            });
            unified = view;
            player = view;
            seekBar = view.progressView();
            addView(view, 0, new LayoutParams(-1, -2));
            return true;
        } catch (Throwable e) {
            unified = null;
            player = null;
            seekBar = null;
            MiStepOs4Controls.failed("native music unified view", e);
            return false;
        }
    }

    private void updateA13Unified() {
        Object[] selected = MiStepLegacyMedia.selected();
        Object data = selected == null ? null : selected[0];
        if (data == null) {
            releaseUnifiedSession();
            if (ensureUnifiedPlayer()) {
                unified.showEmpty();
                resetUnifiedEmpty();
                player.setVisibility(View.VISIBLE);
                empty.setVisibility(View.GONE);
                renderLyric();
                requestLayout();
            }
            return;
        }
        if (!ensureUnifiedPlayer()) return;
        Object rawToken = XposedHelpers.getObjectField(data, "token");
        MediaSession.Token sessionToken = rawToken instanceof MediaSession.Token ? (MediaSession.Token) rawToken : null;
        MediaController next = null;
        if (sessionToken != null) {
            next = lyricController != null && sessionToken.equals(lyricController.getSessionToken())
                    ? lyricController : new MediaController(getContext(), sessionToken);
        }
        if (next != controller) {
            clearLyricController();
            controller = next;
        }
        bound = next != null;
        unifiedData = data;
        UnifiedTrack track = readUnifiedTrack(data, next == null ? null : next.getMetadata());
        PlaybackState state = next == null ? null : next.getPlaybackState();
        boolean playing = state != null ? state.getState() == PlaybackState.STATE_PLAYING
                : Boolean.TRUE.equals(XposedHelpers.getObjectField(data, "isPlaying"));
        unified.bind(track.song, track.artist, track.artwork, track.appIcon, playing, track.duration);
        unified.setActions(buildUnifiedActions(data));
        unified.setPosition(statePosition(state, playing), track.duration);
        applyUnifiedBackdrop(track);
        try { syncLyricController(); }
        catch (Throwable e) {
            clearLyricController();
            MiStepOs4Controls.failed("native music lyric binding", e);
        }
        PlaybackState current = lyricPlayback != null ? lyricPlayback : state;
        boolean nowPlaying = current != null ? current.getState() == PlaybackState.STATE_PLAYING : playing;
        unified.setPlaying(nowPlaying);
        unified.setDuration(track.duration);
        unified.setPosition(statePosition(current, nowPlaying), track.duration);
        player.setVisibility(View.VISIBLE);
        empty.setVisibility(View.GONE);
        renderLyric();
        scheduleUnifiedProgress(nowPlaying);
        requestLayout();
    }

    private static final class UnifiedTrack {
        CharSequence song, artist;
        Drawable artwork, appIcon;
        Object artworkToken;
        long duration;
    }

    private UnifiedTrack readUnifiedTrack(Object data, MediaMetadata metadata) {
        UnifiedTrack track = new UnifiedTrack();
        // 优先活动会话 MediaMetadata 的标准字段，缺字段才回退 SystemUI 的 MediaData。
        String title = metadata == null ? null : metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = metadata == null ? null : metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
        track.song = TextUtils.isEmpty(title) ? (CharSequence) XposedHelpers.getObjectField(data, "song") : title;
        track.artist = TextUtils.isEmpty(artist) ? (CharSequence) XposedHelpers.getObjectField(data, "artist") : artist;
        track.artwork = null;
        track.artworkToken = null;
        if (metadata != null) {
            track.duration = Math.max(0, metadata.getLong(MediaMetadata.METADATA_KEY_DURATION));
            Bitmap art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (art == null || art.isRecycled()) art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (art != null && !art.isRecycled() && art.getWidth() > 0 && art.getHeight() > 0) {
                track.artwork = new BitmapDrawable(getResources(), art);
                track.artworkToken = art;
            }
        }
        if (track.artwork == null) {
            Object rawArt = XposedHelpers.getObjectField(data, "artwork");
            track.artwork = loadIcon(rawArt);
            track.artworkToken = rawArt;
        }
        track.appIcon = loadIcon(XposedHelpers.getObjectField(data, "appIcon"));
        return track;
    }

    private Drawable loadIcon(Object raw) {
        if (!(raw instanceof Icon icon)) return null;
        try { return icon.loadDrawable(getContext()); }
        catch (Throwable e) { return null; }
    }

    private void applyUnifiedBackdrop(UnifiedTrack track) {
        if (unified == null) return;
        if (track.artwork == null || track.artworkToken == null) {
            dropA13Artwork();
            material.setColor(EMPTY_SURFACE);
            material.setStroke(1, 0x1AFFFFFF);
            return;
        }
        if (track.artworkToken == ambientToken && ambientArt != null && !ambientArt.isRecycled()) {
            material.setCover(ambientArt);
            material.setColor(unifiedScrimAlpha(ambientArt) << 24);
            material.setStroke(1, 0x1AFFFFFF);
            return;
        }
        Bitmap small = null, blurred = null;
        try {
            small = drawableCover(track.artwork);
            if (small != null) blurred = HyperOsStyle.blurredBitmap(small, small.getWidth(), small.getHeight());
        } catch (Throwable e) {
            MiStepOs4Controls.failed("native music unified cover", e);
            blurred = null;
        } finally {
            if (small != null) small.recycle();
        }
        if (blurred == null) {
            dropA13Artwork();
            material.setColor(EMPTY_SURFACE);
            material.setStroke(1, 0x1AFFFFFF);
            return;
        }
        Bitmap old = ambientArt;
        ambientArt = blurred;
        ambientToken = track.artworkToken;
        material.setCover(blurred);
        material.setColor(unifiedScrimAlpha(blurred) << 24);
        material.setStroke(1, 0x1AFFFFFF);
        if (old != null && old != blurred) old.recycle();
    }

    /** 17PM 同款 #5C000000 压层；按模糊封面亮度在 0x5C..0x7A 内微调（亮封面取更深的 0x7A）。 */
    private static int unifiedScrimAlpha(Bitmap cover) {
        if (cover == null || cover.isRecycled() || cover.getWidth() <= 0 || cover.getHeight() <= 0) return 0x5c;
        int w = cover.getWidth(), h = cover.getHeight();
        int[] pixels = new int[w * h];
        try { cover.getPixels(pixels, 0, w, 0, 0, w, h); }
        catch (Throwable e) { return 0x5c; }
        double sum = 0;
        int n = 0, step = Math.max(1, pixels.length / 256);
        for (int i = 0; i < pixels.length; i += step) {
            int p = pixels[i];
            sum += (0.299 * Color.red(p) + 0.587 * Color.green(p) + 0.114 * Color.blue(p)) / 255.0;
            n++;
        }
        float lum = n == 0 ? 0f : (float) (sum / n);
        float t = Math.max(0f, Math.min(1f, (lum - 0.15f) / 0.55f));
        return 0x5c + Math.round(t * (0x7a - 0x5c));
    }

    private void resetUnifiedEmpty() {
        dropA13Artwork();
        material.setColor(EMPTY_SURFACE);
        material.setStroke(1, 0x1AFFFFFF);
    }

    private List<MiStepUnifiedMediaView.ActionSpec> buildUnifiedActions(Object data) {
        ArrayList<MiStepUnifiedMediaView.ActionSpec> specs = new ArrayList<>();
        Object raw = data == null ? null : XposedHelpers.getObjectField(data, "actions");
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item == null || specs.size() >= 5) continue;
                Drawable icon = null;
                CharSequence label = null;
                try { icon = (Drawable) XposedHelpers.getObjectField(item, "icon"); }
                catch (Throwable ignored) { }
                if (icon == null) continue;
                try { label = (CharSequence) XposedHelpers.getObjectField(item, "contentDescription"); }
                catch (Throwable ignored) { }
                specs.add(new MiStepUnifiedMediaView.ActionSpec(null, icon, item, true, label));
            }
        }
        // 真实动作 >= 3 个时整行按原顺序使用；不足 3 个则全部让位给标准回退组合。
        if (specs.size() >= 3) return specs;
        specs.clear();
        specs.add(new MiStepUnifiedMediaView.ActionSpec(
                MiStepUnifiedMediaView.Glyph.HEART, null, null, false, "收藏"));
        boolean transport = controller != null;
        specs.add(new MiStepUnifiedMediaView.ActionSpec(
                MiStepUnifiedMediaView.Glyph.PREV, null, ACTION_PREV, transport, "上一首"));
        specs.add(new MiStepUnifiedMediaView.ActionSpec(
                MiStepUnifiedMediaView.Glyph.PLAY, null, ACTION_TOGGLE, transport, "播放"));
        specs.add(new MiStepUnifiedMediaView.ActionSpec(
                MiStepUnifiedMediaView.Glyph.NEXT, null, ACTION_NEXT, transport, "下一首"));
        return specs;
    }

    private void runUnifiedAction(Object tag) {
        try {
            if (tag == ACTION_PREV) { transport().skipToPrevious(); return; }
            if (tag == ACTION_TOGGLE) {
                MediaController.TransportControls controls = transport();
                boolean playing = lyricPlayback != null && lyricPlayback.getState() == PlaybackState.STATE_PLAYING;
                if (playing) controls.pause(); else controls.play();
                return;
            }
            if (tag == ACTION_NEXT) { transport().skipToNext(); return; }
            if (tag != null) {
                Object runnable = XposedHelpers.getObjectField(tag, "action");
                if (runnable instanceof Runnable r) r.run();
            }
        } catch (Throwable e) { MiStepOs4Controls.failed("native music unified action", e); }
    }

    private MediaController.TransportControls transport() {
        MediaController current = lyricController != null ? lyricController
                : controller instanceof MediaController ? (MediaController) controller : null;
        return current == null ? null : current.getTransportControls();
    }

    private void seekUnified(long positionMs) {
        try {
            MediaController.TransportControls controls = transport();
            if (controls != null) controls.seekTo(Math.max(0, positionMs));
            if (unified != null) unified.setPosition(positionMs, unifiedDuration());
        } catch (Throwable e) { MiStepOs4Controls.failed("native music unified seek", e); }
    }

    private void openUnifiedMedia() {
        try {
            if (unifiedData == null) return;
            Object intent = XposedHelpers.getObjectField(unifiedData, "clickIntent");
            if (intent instanceof PendingIntent pending) pending.send();
        } catch (Throwable e) { MiStepOs4Controls.failed("native music unified open", e); }
    }

    private void openUnifiedOutput() {
        try {
            if (unifiedData != null) {
                Object device = XposedHelpers.getObjectField(unifiedData, "device");
                Object intent = device == null ? null : XposedHelpers.getObjectField(device, "intent");
                if (intent instanceof PendingIntent pending) { pending.send(); return; }
            }
        } catch (Throwable e) { MiStepOs4Controls.failed("native music unified output", e); }
        try {
            Intent panel = new Intent("android.settings.panel.action.VOLUME");
            panel.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(panel);
        } catch (Throwable first) {
            try {
                Intent settings = new Intent(android.provider.Settings.ACTION_SOUND_SETTINGS);
                settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(settings);
            } catch (Throwable second) { MiStepOs4Controls.failed("native music unified output fallback", second); }
        }
    }

    private long unifiedDuration() {
        MediaMetadata metadata = lyricController == null ? null : lyricController.getMetadata();
        return metadata == null ? 0 : Math.max(0, metadata.getLong(MediaMetadata.METADATA_KEY_DURATION));
    }

    private static long statePosition(PlaybackState state, boolean playing) {
        if (state == null) return 0;
        return Math.max(0, MediaLyrics.position(state.getPosition(), state.getLastPositionUpdateTime(),
                SystemClock.elapsedRealtime(), state.getPlaybackSpeed(), playing));
    }

    private void scheduleUnifiedProgress(boolean playing) {
        stopUnifiedProgress();
        if (!playing || unified == null || !active || !bound || !isAttachedToWindow()) return;
        unifiedTickPosted = true;
        MAIN.postDelayed(unifiedTick, 500);
    }

    private void stopUnifiedProgress() {
        MAIN.removeCallbacks(unifiedTick);
        unifiedTickPosted = false;
    }

    private void tickUnifiedProgress() {
        unifiedTickPosted = false;
        if (unified == null || !active || !bound || !isAttachedToWindow()) return;
        if (player != null && player.getVisibility() != View.VISIBLE) return;
        PlaybackState state = lyricPlayback;
        if (state == null || state.getState() != PlaybackState.STATE_PLAYING) return;
        long duration = unifiedDuration();
        if (!unified.isDragging()) unified.setPosition(statePosition(state, true), duration);
        unifiedTickPosted = true;
        MAIN.postDelayed(unifiedTick, 500);
    }

    private void refreshUnifiedArtwork() {
        if (!usesA13LegacyMedia() || unified == null) return;
        MediaMetadata metadata = lyricController == null ? null : lyricController.getMetadata();
        UnifiedTrack track = unifiedData == null ? null : readUnifiedTrack(unifiedData, metadata);
        if (track != null) {
            // 切歌/歌词广播都会走 onMetadataChanged：同步封面方块、歌名歌手、时长与模糊底图。
            unified.updateMetadata(track.song, track.artist, track.artwork, track.appIcon);
            applyUnifiedBackdrop(track);
            unified.setDuration(track.duration);
        }
    }

    private void releaseUnifiedSession() {
        stopUnifiedProgress();
        clearLyricController();
        controller = null;
        unifiedData = null;
        bound = false;
    }

    private boolean usesA13MediaMaterial() {
        return usesA13LegacyMedia() && player != null && !(player instanceof MiStepUnifiedMediaView)
                && optionalChild("media_bg") == null;
    }

    private void applyA13MediaMaterial(Configuration configuration) {
        if (!usesA13MediaMaterial()) return;
        // MIUI 14 的展开卡片没有 media_bg：用封面模糊氛围暗底（无封面回退统一暗玻），
        // 文字/图标始终走暗底亮色体系，不再随系统亮暗切成灰白平涂。
        updateA13Artwork();
        int primary = EMPTY_PRIMARY;
        int secondary = EMPTY_SECONDARY;
        if (optionalChild("header_title") instanceof TextView title) title.setTextColor(primary);
        for (String name : new String[]{"app_name", "header_artist", "media_elapsed_time", "media_total_time"}) {
            if (optionalChild(name) instanceof TextView text) text.setTextColor(secondary);
        }
        if (optionalChild("media_seamless_text") instanceof TextView output) output.setTextColor(secondary);
        ColorStateList ink = ColorStateList.valueOf(primary);
        for (String name : new String[]{"action0", "action1", "action2", "action3", "action4",
                "media_seamless_image", "actionPrev", "actionPlayPause", "actionNext"}) {
            if (optionalChild(name) instanceof ImageView image) image.setImageTintList(ink);
        }
        if (seekBar instanceof SeekBar seek) {
            seek.setThumbTintList(ink);
            seek.setProgressTintList(ink);
            seek.setProgressBackgroundTintList(ColorStateList.valueOf(0xff8994a6));
        }
    }

    /** 播放态封面氛围底：metadata 的 ALBUM_ART/ART 优先，其次已绑定的 album_art；失活/无封面回收。 */
    private void updateA13Artwork() {
        Bitmap source = null;
        Object token = null;
        MediaMetadata metadata = lyricController == null ? null : lyricController.getMetadata();
        if (metadata != null) {
            Bitmap art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (art == null || art.isRecycled()) art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (art != null && !art.isRecycled() && art.getWidth() > 0 && art.getHeight() > 0) {
                source = art;
                token = art;
            }
        }
        if (source == null && optionalChild("album_art") instanceof ImageView album) {
            Drawable drawable = album.getDrawable();
            if (drawable instanceof BitmapDrawable bitmap) {
                Bitmap art = bitmap.getBitmap();
                if (art != null && !art.isRecycled() && art.getWidth() > 0 && art.getHeight() > 0) {
                    source = art;
                    token = art;
                }
            } else if (drawable != null) token = drawable;
        }
        if (token == null) {
            dropA13Artwork();
            material.setColor(A13_GLASS);
            return;
        }
        if (token == ambientToken && ambientArt != null && !ambientArt.isRecycled()) {
            material.setCover(ambientArt);
            material.setColor(A13_SCRIM);
            return;
        }
        Bitmap small = null;
        Bitmap blurred = null;
        try {
            small = source != null ? smallCover(source) : drawableCover(token);
            if (small != null) blurred = HyperOsStyle.blurredBitmap(small, small.getWidth(), small.getHeight());
        } catch (Throwable e) {
            MiStepOs4Controls.failed("native music a13 cover", e);
            blurred = null;
        } finally {
            if (small != null) small.recycle();
        }
        if (blurred == null) {
            dropA13Artwork();
            material.setColor(A13_GLASS);
            return;
        }
        Bitmap old = ambientArt;
        ambientArt = blurred;
        ambientToken = token;
        material.setCover(blurred);
        material.setColor(A13_SCRIM);
        if (old != null && old != blurred) old.recycle();
    }

    private static Bitmap smallCover(Bitmap source) {
        int width = Math.min(A13_COVER_WIDTH, source.getWidth());
        int height = Math.max(1, Math.round(source.getHeight() * (width / (float) source.getWidth())));
        Bitmap small = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        new Canvas(small).drawBitmap(source, (Rect) null, new RectF(0, 0, width, height),
                new Paint(Paint.FILTER_BITMAP_FLAG));
        return small;
    }

    private static Bitmap drawableCover(Object token) {
        if (!(token instanceof Drawable drawable)) return null;
        int intrinsicWidth = drawable.getIntrinsicWidth(), intrinsicHeight = drawable.getIntrinsicHeight();
        if (intrinsicWidth <= 0 || intrinsicHeight <= 0) return null;
        int width = Math.min(A13_COVER_WIDTH, intrinsicWidth);
        int height = Math.max(1, Math.round(intrinsicHeight * (width / (float) intrinsicWidth)));
        Bitmap small = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Rect oldBounds = drawable.copyBounds();
        try {
            drawable.setBounds(0, 0, width, height);
            drawable.draw(new Canvas(small));
            return small;
        } catch (Throwable e) {
            small.recycle();
            return null;
        } finally {
            drawable.setBounds(oldBounds);
        }
    }

    private void dropA13Artwork() {
        ambientToken = null;
        material.setCover(null);
        if (ambientArt != null) {
            Bitmap old = ambientArt;
            ambientArt = null;
            if (!old.isRecycled()) old.recycle();
        }
    }

    @Override protected void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (!bound || !usesA13MediaMaterial()) return;
        applyA13MediaMaterial(configuration);
        renderLyric();
    }

    private void showUnavailable(String phase, Throwable failure) {
        try { releasePlayer(); }
        catch (Throwable e) { MiStepOs4Controls.failed("native music cleanup", e); }
        if (player != null) player.setVisibility(View.GONE);
        empty.setVisibility(View.VISIBLE);
        empty.setText("原生音乐控件未就绪");
        MiStepOs4Controls.failed(phase, failure);
    }

    private void createController() throws Exception {
        if (legacy) {
            controller = MiStepLegacyMedia.create();
            return;
        }
        Object provider = factory;
        if (provider == null) throw new IllegalStateException("OS4 media factory not ready");
        ClassLoader loader = getContext().getClassLoader();
        creating.set(true);
        try {
            controller = XposedHelpers.callMethod(provider, factoryMethod);
        } finally {
            scope = createdScope.get();
            creating.remove();
            createdScope.remove();
        }
        if (controller == null || scope == null || !CONTROLLER.equals(controller.getClass().getName()))
            throw new IllegalStateException("OS4 independent media controller unavailable");
    }

    private void createPlayer() throws Exception {
        ClassLoader loader = getContext().getClassLoader();
        if (legacy) {
            LayoutInflater inflater = LayoutInflater.from(getContext());
            Class<?> holderType = XposedHelpers.findClassIfExists(
                    "com.android.systemui.media.controls.ui.view.MediaViewHolder", loader);
            View root;
            Object holder;
            if (holderType != null) {
                root = inflater.inflate(resource("layout", "media_session_view"), this, false);
                holder = XposedHelpers.newInstance(holderType, root);
            } else if (MiStepLegacyMedia.usesOldMediaPackage()) {
                // Android 13 的工厂是 Companion 实例方法，保留其原生布局与初始化。
                Class<?> type = MiStepLegacyMedia.resolveUiClass(loader, "view", "MediaViewHolder");
                holder = XposedHelpers.callMethod(XposedHelpers.getStaticObjectField(type, "Companion"),
                        "create", inflater, this);
                root = (View) XposedHelpers.getObjectField(holder, "player");
            } else {
                // OS1 的原生工厂还会初始化卡片圆角和布局方向。
                holder = XposedHelpers.callStaticMethod(XposedHelpers.findClass(
                        "com.android.systemui.media.controls.models.player.MediaViewHolder$Companion", loader),
                        "create", inflater, this);
                root = (View) XposedHelpers.getObjectField(holder, "player");
            }
            SeekBar nativeSeek = root.requireViewById(resource("id", "media_progress_bar"));
            MiStepLegacyMedia.preparePlaceholderProgress(holder, nativeSeek.getProgressDrawable());
            XposedHelpers.setAdditionalInstanceField(root, "mistep.media.holder", holder);
            player = root;
            seekBar = nativeSeek;
            addView(root, 0, new LayoutParams(-1, -2));
            return;
        }
        View root = LayoutInflater.from(getContext()).inflate(resource("layout", "miui_media_session"), this, false);
        Object holder = allocate(XposedHelpers.findClass(BASE + "MiuiMediaViewHolder", loader));
        XposedHelpers.setObjectField(holder, "player", root);
        String[][] fields = {
                {"mediaBg", "media_bg"}, {"elapsedTimeView", "media_elapsed_time"}, {"totalTimeView", "media_total_time"},
                {"albumView", "album_art"}, {"albumImageView", "album_art_image"}, {"appIcon", "icon"},
                {"titleText", "header_title"}, {"artistText", "header_artist"}, {"seamless", "media_seamless"},
                {"seamlessIcon", "media_seamless_image"}, {"seamlessButton", "media_seamless_button"},
                {"seekBar", "media_progress_bar"}, {"action0", "action0"}, {"action1", "action1"},
                {"action2", "action2"}, {"action3", "action3"}, {"action4", "action4"}};
        for (String[] entry : fields)
            XposedHelpers.setObjectField(holder, entry[0], root.requireViewById(resource("id", entry[1])));
        round(root.requireViewById(resource("id", "album_art")), "album_art_bg_radius");
        round(root.requireViewById(resource("id", "icon")), "media_app_icon_bg_radius");
        round(root.requireViewById(resource("id", "media_bg")), "notification_item_bg_radius");
        applyConstraints(root, "miui_media_session_normal");
        anchorHeader(root);
        applyConstraints(root.requireViewById(resource("id", "album_art")), "miui_media_session_album_normal");
        seekBar = root.requireViewById(resource("id", "media_progress_bar"));
        seekBar.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        XposedHelpers.setAdditionalInstanceField(root, "mistep.media.holder", holder);
        player = root;
        addView(root, 0, new LayoutParams(-1, -2));
    }

    private void syncLyricController() {
        // Follow exactly the player selected by SystemUI, without a package allowlist.
        Object value = usesA13LegacyMedia() ? controller
                : XposedHelpers.getObjectField(controller, legacy ? "mController" : "mediaController");
        MediaController next = value instanceof MediaController ? (MediaController) value : null;
        // Native bindMediaData may create another controller for the same session.
        // Keep our callback and in-flight lookup until the actual session changes.
        if (next == lyricController || (next != null && lyricController != null
                && next.getSessionToken().equals(lyricController.getSessionToken()))) return;
        clearLyricController();
        if (next == null) { renderLyric(); return; }
        lyricController = next;
        lyricCallback = new MediaController.Callback() {
            private boolean current() { return active && bound && lyricController == next; }
            @Override public void onMetadataChanged(MediaMetadata metadata) {
                if (!current()) return;
                metadataLyrics = readLyrics(metadata, null);
                // Session extras may belong to the previous song until refreshed.
                extraLyrics = "";
                prepareLyricLookup(metadata);
                refreshLyrics();
                if (usesA13LegacyMedia()) refreshUnifiedArtwork();
            }
            @Override public void onPlaybackStateChanged(PlaybackState state) {
                if (!current()) return;
                lyricPlayback = state;
                renderLyric();
                if (usesA13LegacyMedia() && unified != null) {
                    boolean playing = state != null && state.getState() == PlaybackState.STATE_PLAYING;
                    unified.setPlaying(playing);
                    unified.setPosition(statePosition(state, playing), unifiedDuration());
                    scheduleUnifiedProgress(playing);
                }
            }
            @Override public void onExtrasChanged(Bundle extras) {
                if (!current()) return;
                extraLyrics = readLyrics(null, extras);
                refreshLyrics();
            }
            @Override public void onSessionDestroyed() {
                if (!current()) return;
                clearLyricController();
                if (usesA13LegacyMedia()) {
                    stopUnifiedProgress();
                    controller = null;
                    unifiedData = null;
                    bound = false;
                    if (unified != null) {
                        unified.showEmpty();
                        resetUnifiedEmpty();
                    }
                }
                renderLyric();
            }
        };
        next.registerCallback(lyricCallback, MAIN);
        metadataLyrics = readLyrics(next.getMetadata(), null);
        extraLyrics = readLyrics(null, next.getExtras());
        lyricPlayback = next.getPlaybackState();
        prepareLyricLookup(next.getMetadata());
        refreshLyrics();
    }

    private void prepareLyricLookup(MediaMetadata metadata) {
        String key = songKey(metadata);
        if (key.equals(lookupKey)) return;
        cancelLyricLookup();
        lookupKey = key;
        fallbackLyrics = "";
        if (!key.isEmpty() && metadataLyrics.isEmpty() && extraLyrics.isEmpty()) {
            lookingUp = true;
            MAIN.postDelayed(lookupStart, 400);
        }
    }

    private String songKey(MediaMetadata metadata) {
        if (metadata == null || lyricController == null) return "";
        String pkg = lyricController.getPackageName();
        String id = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
        // MIUI's NotificationLyricHelper replaces TITLE with each lyric line;
        // its QQ songmid remains the identity of the actual recording.
        if (MediaLyricLookup.usesMiuiSongId(pkg, id))
            return pkg+"\n"+id+"\n"+metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (TextUtils.isEmpty(title) || TextUtils.isEmpty(artist)) return "";
        return lyricController.getPackageName()+"\n"+title+"\n"+artist+"\n"
                +metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)+"\n"+metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
    }

    private void startLyricLookup() {
        if (!active || !bound || lyricController == null || !metadataLyrics.isEmpty() || !extraLyrics.isEmpty()) return;
        final MediaController selected = lyricController;
        final String key = lookupKey;
        MediaMetadata metadata = selected.getMetadata();
        if (metadata == null || !key.equals(songKey(metadata))) return;
        lyricLookup = MediaLyricLookup.start(r -> MAIN.post(r), metadata.getString(MediaMetadata.METADATA_KEY_TITLE),
                metadata.getString(MediaMetadata.METADATA_KEY_ARTIST), metadata.getLong(MediaMetadata.METADATA_KEY_DURATION),
                selected.getPackageName(), metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID), raw -> {
                    if (!active || !bound || lyricController != selected || !key.equals(lookupKey)) return;
                    lookingUp = false;
                    lyricLookup = null;
                    fallbackLyrics = raw;
                    refreshLyrics();
                });
    }

    private void cancelLyricLookup() {
        MAIN.removeCallbacks(lookupStart);
        if (lyricLookup != null) { lyricLookup.cancel(); lyricLookup = null; }
        lookingUp = false;
    }

    private static String readLyrics(MediaMetadata metadata, Bundle extras) {
        try {
            ArrayList<String> keys = new ArrayList<>();
            for (String key : metadata != null ? metadata.keySet() : extras != null ? extras.keySet() : Collections.<String>emptySet())
                if (key != null && MediaLyrics.isLyricKey(key)) keys.add(key);
            Collections.sort(keys);
            // Prefer conventional full-song metadata, then discover other publishers' fields.
            String[] preferred = {"android.media.metadata.LYRIC", "android.media.metadata.LYRICS", "ucar.media.metadata.LYRICS_WHOLE"};
            for (int i=preferred.length-1; i>=0; i--) if (keys.remove(preferred[i])) keys.add(0, preferred[i]);
            for (String key : keys) {
                try {
                    Object raw = metadata != null ? metadata.getText(key) : extras.get(key);
                    if (!(raw instanceof CharSequence)) continue;
                    String text = raw.toString().trim();
                    if (text.length() > 262144) text = text.substring(0,262144);
                    if (MediaLyrics.isLyricText(text) && MediaLyrics.parse(text).hasLyrics()) return text;
                } catch (RuntimeException ignored) { /* A non-text custom field must not mask another publisher's lyrics. */ }
            }
        } catch (Throwable e) { MiStepOs4Controls.failed("native music lyric data", e); }
        return "";
    }

    private void refreshLyrics() {
        String raw = !metadataLyrics.isEmpty() ? metadataLyrics : !extraLyrics.isEmpty() ? extraLyrics : fallbackLyrics;
        if (!metadataLyrics.isEmpty() || !extraLyrics.isEmpty()) cancelLyricLookup();
        if (!raw.equals(currentLyrics)) {
            currentLyrics = raw;
            timeline = MediaLyrics.parse(raw);
        }
        // 切歌/换会话后重读活动 MediaController 的封面，封面氛围底与歌词一起刷新。
        if (usesA13MediaMaterial()) applyA13MediaMaterial(getResources().getConfiguration());
        renderLyric();
    }

    private void renderLyric() {
        MAIN.removeCallbacks(lyricTick);
        if (!active || !isAttachedToWindow()) return;
        boolean playing = lyricPlayback != null && lyricPlayback.getState() == PlaybackState.STATE_PLAYING;
        float speed = lyricPlayback == null ? 0 : lyricPlayback.getPlaybackSpeed();
        long position = lyricPlayback == null ? 0 : MediaLyrics.position(lyricPlayback.getPosition(),
                lyricPlayback.getLastPositionUpdateTime(), SystemClock.elapsedRealtime(), speed, playing);
        MediaLyrics.Window window=timeline.hasLyrics()
                ? timeline.windowAt(position,lyricRows)
                : new MediaLyrics.Window(lookingUp ? "正在获取歌词…" : "暂无歌词",0,1);
        String text=window.text.isEmpty()?"♪":window.text;
        if (!TextUtils.equals(lyrics.getText(), text) || window.currentLine >= 0) {
            if (timeline.hasLyrics() && window.lineCount > 1 && player != null) {
                SpannableStringBuilder styled=new SpannableStringBuilder(text);
                int base=titleView().getCurrentTextColor();
                int dimmed=usesA13MediaMaterial()?184:92;
                int start=0;
                for (int row=0;row<window.lineCount;row++) {
                    int end=start;
                    while(end<text.length()&&text.charAt(end)!='\n')end++;
                    int alpha=row==window.currentLine?255:dimmed;
                    styled.setSpan(new ForegroundColorSpan(Color.argb(alpha,Color.red(base),Color.green(base),Color.blue(base))),
                            start,end,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                    start=Math.min(text.length(),end+1);
                }
                lyrics.setText(styled);
            } else lyrics.setText(text);
        }
        lyrics.setAlpha(unified != null ? (timeline.hasLyrics() ? 1f : .55f)
                : (!bound || timeline.hasLyrics() ? 1f : .55f));
        lyrics.setVisibility(View.VISIBLE);
        if (bound) lyrics.setTextColor(titleView().getTextColors());
        else lyrics.setTextColor(EMPTY_SECONDARY);
        long delay = timeline.nextDelay(position, speed, playing);
        if (bound && delay >= 0) MAIN.postDelayed(lyricTick, delay);
    }

    private void clearLyricController() {
        cancelLyricLookup();
        MAIN.removeCallbacks(lyricTick);
        MediaController old = lyricController;
        MediaController.Callback callback = lyricCallback;
        lyricController = null;
        lyricCallback = null;
        if (old != null && callback != null) try { old.unregisterCallback(callback); }
        catch (Throwable e) { MiStepOs4Controls.failed("native music lyric detach", e); }
        lyricPlayback = null;
        metadataLyrics = extraLyrics = currentLyrics = "";
        fallbackLyrics = lookupKey = "";
        timeline = MediaLyrics.EMPTY;
        lyrics.setText("暂无歌词");
        lyrics.setVisibility(View.GONE);
    }

    private View child(String name) {
        return player.requireViewById(resource("id", name));
    }

    private View optionalChild(String name) {
        int id = getResources().getIdentifier(name, "id", "com.android.systemui");
        return id == 0 ? null : player.findViewById(id);
    }

    private TextView titleView() {
        return unified != null ? unified.titleView() : (TextView) child("header_title");
    }

    private void enablePlayer() {
        if (playerTextColors != null) {
            for (int i = 0; i < PLAYER_TEXT.length; i++)
                if (playerTextColors[i] != null && optionalChild(PLAYER_TEXT[i]) instanceof TextView text)
                    text.setTextColor(playerTextColors[i]);
            playerTextColors = null;
        }
        material.setColor(0xb2353f49);
        player.setEnabled(true);
        player.setAlpha(1f);
        if (optionalChild(legacy ? "album_art" : "album_art_image") instanceof ImageView album) {
            album.setImageTintList(null);
            album.setBackgroundColor(Color.TRANSPARENT);
            album.setScaleType(ImageView.ScaleType.CENTER_CROP);
            // 清掉空态音符占位，等原生绑定/元数据给出真正封面，别把占位符当专辑氛围图。
            if (usesA13LegacyMedia()) album.setImageDrawable(null);
        }
        for (String name : new String[]{"media_progress_bar", "media_seamless", "media_seamless_button",
                "media_seamless_image", "action0", "action1", "action2", "action3", "action4"}) {
            // MIUI 14 的 media_session_view 缺 media_seamless_button 等节点，不能强引用。
            View view = optionalChild(name);
            if (view == null) continue;
            view.setEnabled(true);
            view.setAlpha(1f);
            // The empty LaunchableLinearLayout is only an output-dialog anchor.
            // Its native GONE state must not become a separate accent-colored pill.
            if (!"media_seamless_button".equals(name)) view.setVisibility(View.VISIBLE);
            if (name.startsWith("action") && view instanceof ImageView action) action.setImageTintList(null);
        }
    }

    private void showPlaceholder() {
        // Keep the OEM layout and its native drawables even before a media session exists.
        // No fabricated MediaData/token/actions: controls remain inert until native binding.
        dropA13Artwork();
        material.setColor(usesA13LegacyMedia() ? A13_GLASS : EMPTY_SURFACE);
        if (playerTextColors == null) {
            playerTextColors = new ColorStateList[PLAYER_TEXT.length];
            for (int i = 0; i < PLAYER_TEXT.length; i++) {
                if (!(optionalChild(PLAYER_TEXT[i]) instanceof TextView text)) continue;
                playerTextColors[i] = text.getTextColors();
                text.setTextColor(i == 0 ? EMPTY_PRIMARY : EMPTY_SECONDARY);
            }
        }
        player.setOnClickListener(null);
        player.setClickable(false);
        player.setEnabled(false);
        if (legacy) {
            applyConstraints(player, "media_session_expanded");
        } else {
            applyConstraints(player, "miui_media_session_normal");
            anchorHeader(player);
            if (optionalChild("album_art") != null)
                applyConstraints(child("album_art"), "miui_media_session_album_normal");
        }
        if (optionalChild("header_title") instanceof TextView text) text.setText("暂无播放内容");
        if (optionalChild("header_artist") instanceof TextView text) text.setText("");
        if (optionalChild("media_elapsed_time") instanceof TextView text) text.setText("00:00");
        if (optionalChild("media_total_time") instanceof TextView text) text.setText("00:00");
        if (optionalChild(legacy ? "album_art" : "album_art_image") instanceof ImageView album) {
            album.setImageResource(resource("drawable", "ic_music_note"));
            album.setImageTintList(ColorStateList.valueOf(0x99ffffff));
            album.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            album.setBackgroundColor(0x18ffffff);
        }
        if (optionalChild("icon") instanceof ImageView icon) icon.setImageDrawable(null);
        // MIUI 14 的原生布局没有独立背景图层，两个 Android 13 布局都没有输出占位锚点。
        View mediaBg = optionalChild("media_bg");
        if (mediaBg instanceof ImageView bg) bg.setImageDrawable(null);
        String[] icons = {"miuix_action_icon_favorite_normal_light", "ic_media_prev", "ic_media_play_light", "ic_media_next"};
        for (int i = 0; i < 5; i++) {
            if (!(optionalChild("action" + i) instanceof ImageView action)) continue;
            action.setOnClickListener(null);
            action.setEnabled(false);
            action.setAlpha(.45f);
            int icon = 0;
            if (i < icons.length) {
                // 旧版有些固件裁掉收藏图标，空媒体卡仍要保留播放与切歌占位。
                if (legacy && i == 0)
                    icon = getResources().getIdentifier(icons[i], "drawable", "com.android.systemui");
                else icon = resource("drawable", icons[i]);
            }
            action.setVisibility(icon != 0 ? View.VISIBLE : View.INVISIBLE);
            action.setImageDrawable(icon != 0 ? getContext().getDrawable(icon) : null);
            action.setImageTintList(ColorStateList.valueOf(0xffffffff));
        }
        if (legacy) {
            for (String name : new String[] {"actionPrev", "actionPlayPause", "actionNext"}) {
                View control = optionalChild(name);
                if (control != null) control.setVisibility(View.GONE);
            }
        }
        View output = optionalChild("media_seamless_button");
        if (output != null) {
            output.setVisibility(View.GONE);
            output.setEnabled(false);
            output.setAlpha(.45f);
        }
        if (optionalChild("media_seamless_image") instanceof ImageView outputIcon) {
            outputIcon.setImageResource(resource("drawable", "ic_media_seamless"));
            outputIcon.setImageTintList(ColorStateList.valueOf(0xffffffff));
            outputIcon.setEnabled(false);
            outputIcon.setOnClickListener(null);
        }
        View seamless = optionalChild("media_seamless");
        if (seamless != null) seamless.setEnabled(false);
        if (seekBar instanceof SeekBar seek) {
            seek.setOnTouchListener(null);
            seek.setOnSeekBarChangeListener(null);
            seek.setEnabled(false);
            seek.setProgress(0);
            seek.setSecondaryProgress(0);
            seek.setAlpha(.45f);
        }
        player.setVisibility(View.VISIBLE);
        empty.setVisibility(View.GONE);
        renderLyric();
        requestLayout();
    }

    private void round(View view, String dimension) {
        int id = getResources().getIdentifier(dimension, "dimen", "com.android.systemui");
        if (id == 0) return;
        float radius = getResources().getDimension(id);
        view.setClipToOutline(true);
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
    }

    private int resource(String type, String name) {
        int id = getResources().getIdentifier(name, type, "com.android.systemui");
        if (id == 0) throw new IllegalStateException("Missing native media " + type + "/" + name);
        return id;
    }

    private void applyConstraints(View root, String xml) {
        Class<?> type = XposedHelpers.findClass("androidx.constraintlayout.widget.ConstraintSet", getContext().getClassLoader());
        Object set = XposedHelpers.newInstance(type);
        ShellCompat.loadConstraints(set, getContext(), resource("xml", xml));
        XposedHelpers.callMethod(set, "applyTo", root);
    }

    private void anchorHeader(View root) {
        Class<?> type = XposedHelpers.findClass("androidx.constraintlayout.widget.ConstraintSet", getContext().getClassLoader());
        Object set = XposedHelpers.newInstance(type);
        XposedHelpers.callMethod(set, "clone", root);
        // OEM cover END <-> title START forms a spread chain. Fixed title widths
        // would spread its free space before BOTH widgets and squeeze the lyrics.
        // Keep the native START/top margins, with no horizontal end dependency.
        for (String name : new String[]{"album_art", "header_title", "header_artist"})
            XposedHelpers.callMethod(set, "clear", resource("id", name), 7); // ConstraintSet.END
        XposedHelpers.callMethod(set, "applyTo", root);
    }

    private static Object allocate(Class<?> type) throws Exception {
        // R8 inlined this data holder's Object constructor, so no declared ctor remains.
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
        for (Field field : unsafeType.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == unsafeType) {
                field.setAccessible(true);
                return XposedHelpers.callMethod(field.get(null), "allocateInstance", type);
            }
        }
        throw new IllegalStateException("Native holder allocation unavailable");
    }

    private void unbind() {
        clearLyricController();
        if (bound) {
            bound = false;
            try {
                if (legacy) {
                    Object own = controller;
                    controller = null;
                    MiStepLegacyMedia.release(own);
                } else XposedHelpers.callMethod(controller, "detach");
            }
            catch (Throwable e) { MiStepOs4Controls.failed("native music detach", e); }
        }
        if (player != null) player.setVisibility(View.GONE);
        empty.setVisibility(View.VISIBLE);
        dropA13Artwork();
        material.setColor(EMPTY_SURFACE);
    }

    private void releasePlayer() {
        stopUnifiedProgress();
        unbind();
        dropA13Artwork();
        if (unified != null) {
            unified.release();
            unified = null;
        }
        unifiedData = null;
        if (player != null) {
            XposedHelpers.removeAdditionalInstanceField(player, "mistep.media.holder");
            removeView(player);
        }
        player = seekBar = null;
        playerTextColors = null;
        if (legacy) MiStepLegacyMedia.release(controller);
        controller = null;
        if (scope != null && scope != NO_SCOPE) try {
            XposedHelpers.callStaticMethod(XposedHelpers.findClass("kotlinx.coroutines.CoroutineScopeKt", getContext().getClassLoader()),
                    "cancel", new Class<?>[]{XposedHelpers.findClass("kotlinx.coroutines.CoroutineScope", getContext().getClassLoader()),
                            CancellationException.class}, scope, null);
        } catch (Throwable e) { MiStepOs4Controls.failed("native music scope", e); }
        scope = null;
    }

    boolean ownsHorizontalGesture(float x, float y) {
        if (!bound || seekBar == null || !seekBar.isShown()) return false;
        Rect bounds = new Rect();
        if (!seekBar.getGlobalVisibleRect(bounds)) return false;
        int[] origin = new int[2];
        getLocationOnScreen(origin);
        bounds.offset(-origin[0], -origin[1]);
        bounds.inset(0, -Math.round(8 * getResources().getDisplayMetrics().density));
        return bounds.contains(Math.round(x), Math.round(y));
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        listeners.add(new WeakReference<>(this));
        if (active) update();
    }

    @Override protected void onDetachedFromWindow() {
        listeners.removeIf(ref -> ref.get() == null || ref.get() == this);
        releasePlayer();
        super.onDetachedFromWindow();
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs);
        empty.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        setMeasuredDimension(w, h);
        if (player != null && player.getVisibility() != View.GONE && w > 0 && h > 0) {
            MediaPanelGeometry panel = panelGeometry(w,h);
            int leftWidth = panel.playerWidth;
            int minimum = Math.round(300 * getResources().getDisplayMetrics().density);
            nativeWidth = Math.max(leftWidth,minimum);
            if (!measurePlayer()) return;
            fit = Math.max(.001f,Math.min(leftWidth / (float)nativeWidth, h / (float) nativeHeight));
            nativeWidth = Math.max(minimum, Math.round(leftWidth / fit));
            if (!measurePlayer()) return;
            fit = Math.min(leftWidth / (float) nativeWidth, h / (float) nativeHeight);
        }
    }

    private boolean measurePlayer() {
        try {
            if (usesA13LegacyMedia()) {
                // 自绘统一卡片自己完成三行布局测量，不触碰 MiuiMediaControlPanel 状态机。
            } else if (legacy) {
                if (bound) MiStepLegacyMedia.measure(controller, nativeWidth);
                else MiStepLegacyMedia.measurePlaceholder(player, nativeWidth);
            } else {
                fitHeader(nativeWidth);
            }
            player.measure(MeasureSpec.makeMeasureSpec(nativeWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            nativeHeight = Math.max(1, player.getMeasuredHeight());
            return true;
        } catch (Throwable e) {
            if (!legacy) throw e;
            if (usesA13LegacyMedia() && !bound) {
                // MIUI 14 空态骨架仍不可测时，只退回纯文字空态，绝不报「原生音乐控件未就绪」。
                MiStepOs4Controls.failed("native music legacy placeholder measure", e);
                try { showA13EmptyMedia(); } catch (Throwable ignored) { }
                return false;
            }
            // 旧版原生卡片测量失败时隔离卡片，保住 SystemUI 和工作区。
            showUnavailable("native music legacy measure", e);
            return false;
        }
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r-l, h = b-t;
        empty.layout(0, 0, w, h);
        if (player != null && player.getVisibility() != View.GONE) {
            MediaPanelGeometry panel = panelGeometry(w,h);
            int x = Math.round((panel.playerWidth - nativeWidth * fit) / 2), y = Math.round((h - nativeHeight * fit) / 2);
            player.layout(x, y, x+nativeWidth, y+nativeHeight);
            player.setPivotX(0); player.setPivotY(0);
            player.setScaleX(fit); player.setScaleY(fit);
            layoutLyrics(panel);
        }
    }

    private MediaPanelGeometry panelGeometry(int width,int height) {
        float density=getResources().getDisplayMetrics().density;
        return new MediaPanelGeometry(width,height,Math.round(12*density),Math.round(14*density));
    }

    private void fitHeader(int width) {
        ViewGroup.MarginLayoutParams cover = (ViewGroup.MarginLayoutParams) child("album_art").getLayoutParams();
        ViewGroup.MarginLayoutParams output = (ViewGroup.MarginLayoutParams) child("media_seamless").getLayoutParams();
        ViewGroup.MarginLayoutParams title = (ViewGroup.MarginLayoutParams) child("header_title").getLayoutParams();
        int available = width - player.getPaddingStart() - player.getPaddingEnd() - cover.getMarginStart()
                - Math.max(0,cover.width) - title.getMarginStart() - output.getMarginEnd()
                - Math.max(0,output.width) - title.getMarginEnd();
        int metadataWidth = Math.max(0,available);
        for (String name : new String[]{"header_title", "header_artist"}) {
            View text = child(name);
            ViewGroup.LayoutParams lp = text.getLayoutParams();
            if (lp.width != metadataWidth) { lp.width = metadataWidth; text.setLayoutParams(lp); }
        }
    }

    private void layoutLyrics(MediaPanelGeometry panel) {
        TextView nativeArtist = unified != null ? unified.artistView() : (TextView) child("header_artist");
        TextView nativeTitle = titleView();
        float scaledDensity=getResources().getDisplayMetrics().scaledDensity;
        lyrics.setTextSize(TypedValue.COMPLEX_UNIT_PX,nativeTitle.getTextSize()*fit+scaledDensity);
        lyrics.setTypeface(nativeArtist.getTypeface());
        lyrics.setLineSpacing(0,1.12f);
        int availableHeight=Math.max(1,panel.lyricBottom-panel.lyricTop);
        lyricRows=Math.max(3,Math.min(7,availableHeight/Math.max(1,lyrics.getLineHeight()+Math.round(3*scaledDensity))));
        lyrics.setMaxLines(lyricRows);
        lyrics.measure(MeasureSpec.makeMeasureSpec(panel.lyricRight-panel.lyricLeft,MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(panel.lyricBottom-panel.lyricTop,MeasureSpec.EXACTLY));
        lyrics.layout(panel.lyricLeft,panel.lyricTop,panel.lyricRight,panel.lyricBottom);
        MAIN.removeCallbacks(lyricsLayoutRefresh);
        MAIN.post(lyricsLayoutRefresh);
    }

    /** 圆角暗玻底：封面模糊图铺底，其上再由 GradientDrawable 的半透明压层提对比度。 */
    private static final class AmbientDrawable extends GradientDrawable {
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private Bitmap cover;

        void setCover(Bitmap bitmap) {
            if (cover == bitmap) return;
            cover = bitmap;
            invalidateSelf();
        }

        @Override public void draw(Canvas canvas) {
            Bitmap art = cover;
            Rect bounds = getBounds();
            if (art != null && !art.isRecycled() && bounds.width() > 0 && bounds.height() > 0) {
                float scale = Math.max(bounds.width() / (float) art.getWidth(), bounds.height() / (float) art.getHeight());
                float width = art.getWidth() * scale, height = art.getHeight() * scale;
                float left = bounds.left + (bounds.width() - width) / 2f;
                float top = bounds.top + (bounds.height() - height) / 2f;
                canvas.save();
                canvas.clipRect(bounds);
                canvas.drawBitmap(art, (Rect) null, new RectF(left, top, left + width, top + height), paint);
                canvas.restore();
            }
            super.draw(canvas);
        }
    }
}
