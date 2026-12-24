package com.jiusis.mistep;

import android.content.ClipDescription;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.util.Log;
import android.util.TypedValue;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 拖拽分享栏：内置动作在前，已安装分享目标在后；顶部被置顶窗占用时改用独立 2017 层窗口。 */
final class MiStepDragShareRail {
    private static final int MAX_TARGETS = 128;
    private static final int ACTION_DP = 38, APP_DP = 36, CONVERSATION_DP = 64, EDGE_DP = 7;
    private static final int GROUP_GAP_DP = 4, CAPTION_DP = 124;
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(0, 1, 10L,
            TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.DiscardOldestPolicy());

    /** 独立浮层收到的落点交回拖拽控制器执行投递。 */
    interface DropSink {
        boolean drop(DragEvent event, float screenX, float screenY);
    }

    /** 落点：内置动作为空组件名，应用目标为空动作。 */
    record RailTarget(ComponentName component, MiStepShareActions.Id action, String shortcutId) {
        boolean builtin() { return action != null; }
    }

    private record Icon(ComponentName single, ComponentName multiple, CharSequence label, Drawable image) {
        ComponentName forMultiple(boolean multiple) { return multiple ? this.multiple : single; }
    }

    private record Strip(View surface, HorizontalScrollView viewport, LinearLayout bar, TextView caption) {}

    private final FrameLayout host;
    private HorizontalScrollView scroll;
    private LinearLayout bar;
    private View railView;
    private TextView caption;
    private String captionText;
    private View highlighted;
    private FrameLayout overlayHost;
    private View quickRail;
    private MiStepShareRailTransition flip;
    private boolean closing;
    private WindowManager overlayManager;
    private DropSink sink;
    private int originX, originY;
    private long generation;
    private float lastX, lastY;
    private int scrollStep;
    private final Runnable scrollEdge = this::advanceEdge;

    MiStepDragShareRail(FrameLayout host) { this.host = host; }

    void attachQuickRail(View view) { quickRail = view; }

    void setCaption(String text) {
        captionText = text;
        if (caption != null) caption.setText(text);
    }

    void open(ClipDescription description, Rect area, String sourcePackage,
            List<MiStepShareActions.Id> actions, boolean separate, DropSink dropSink) {
        closeNow();
        if (area == null || area.isEmpty()) return;
        int height = Math.min(dp(48), area.height());
        if (height < dp(32) || area.width() < dp(32)) return;
        long request = generation;
        sink = dropSink;
        Context context = host.getContext();
        boolean text = description.hasMimeType("text/plain") && description.getMimeTypeCount() == 1;
        String mime = text ? "text/plain" : MiStepDragShare.streamType(description);
        List<MiStepShareActions.Id> builtins = actions == null ? List.of() : actions;
        WORKER.execute(() -> {
            LinkedHashMap<String, Icon> icons = new LinkedHashMap<>();
            PackageManager pm = context.getPackageManager();
            for (String action : text ? List.of(Intent.ACTION_SEND)
                    : List.of(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) {
                boolean multiple = Intent.ACTION_SEND_MULTIPLE.equals(action);
                try {
                    for (var route : MiStepDragShare.shareActivities(pm, new Intent(action).setType(mime))) {
                        ComponentName component = MiStepDragShare.component(route);
                        if (component == null) continue;
                        String pkg = component.getPackageName();
                        if ("com.android.systemui".equals(pkg)
                                || "com.jiusis.mistep".equals(pkg)) continue;
                        Icon previous = icons.get(pkg);
                        if (previous == null) {
                            if (icons.size() == MAX_TARGETS) continue;
                            icons.put(pkg, new Icon(multiple ? null : component, multiple ? component : null,
                                    route.loadLabel(pm), route.loadIcon(pm)));
                        } else if (multiple && previous.multiple() == null) {
                            icons.put(pkg, new Icon(previous.single(), component, previous.label(),
                                    previous.image()));
                        }
                    }
                } catch (RuntimeException unavailable) {
                    Log.w("MiStepDrag", "Share target discovery unavailable");
                }
            }
            // 常用应用排在前面；相同次数保持发现顺序，避免每次位置乱跳。
            List<Map.Entry<String, Icon>> ordered = new ArrayList<>(icons.entrySet());
            ordered.sort((left, right) -> Integer.compare(
                    MiStepShareActionSettings.targetRank(context, right.getKey()),
                    MiStepShareActionSettings.targetRank(context, left.getKey())));
            List<Icon> targets = new ArrayList<>();
            for (Map.Entry<String, Icon> entry : ordered) targets.add(entry.getValue());
            List<MiStepConversationShare.Target> conversations =
                    MiStepConversationShare.load(context, description, 1);
            host.post(() -> {
                if (generation != request || !host.isAttachedToWindow() || !host.isShown()) return;
                show(builtins, targets, conversations, area, height, separate);
            });
        });
    }

    private void show(List<MiStepShareActions.Id> actions, List<Icon> icons,
            List<MiStepConversationShare.Target> conversations, Rect area,
            int height, boolean separate) {
        if (actions.isEmpty() && icons.isEmpty() && conversations.isEmpty()) return;
        boolean inlineCube = quickRail != null && quickRail.isShown()
                && Math.abs(quickRail.getTop() - area.top) <= dp(24);
        boolean afterActions = !actions.isEmpty() && (!icons.isEmpty() || !conversations.isEmpty());
        int captionWidth = Math.min(dp(CAPTION_DP), area.width() / 4);
        if (captionWidth < dp(64)) captionWidth = 0;
        int contentWidth = Math.min(area.width(), captionWidth + dp(EDGE_DP) * 2 + actions.size() * dp(ACTION_DP)
                + icons.size() * dp(APP_DP) + conversations.size() * dp(CONVERSATION_DP)
                + (afterActions ? dp(GROUP_GAP_DP) : 0));
        int compactLeft = area.left + (area.width() - contentWidth) / 2;
        int compactTop = area.top + (area.height() - height) / 2;
        if (separate && showSeparate(actions, icons, conversations, height,
                compactLeft, compactTop, contentWidth, captionWidth))
            return;
        // 宿主内长方体翻转：严格复用快捷应用栏的尺寸、位置与顶栏背景，不叠白色卡片底。
        int width = inlineCube ? area.width() : contentWidth;
        int barHeight = inlineCube ? area.height() : height;
        int left = inlineCube ? area.left : compactLeft;
        int top = inlineCube ? area.top : compactTop;
        Strip strip = buildStrip(host.getContext(), actions, icons, conversations,
                barHeight, !inlineCube, inlineCube ? 0 : captionWidth);
        if (strip.bar().getChildCount() == 0) return;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(width, barHeight);
        lp.leftMargin = left;
        lp.topMargin = top;
        // 先隐藏再挂载：等布局拿到真实宽高后再翻转，避免首帧 0 尺寸闪叠。
        View incoming = strip.surface();
        incoming.setVisibility(View.INVISIBLE);
        host.addView(incoming, lp);
        incoming.post(() -> {
            if (railView != incoming) return;
            if (inlineCube && quickRail != null && quickRail.isShown()) {
                flip = new MiStepShareRailTransition(quickRail, incoming);
                flip.show(true, null);
            } else {
                incoming.setVisibility(View.VISIBLE);
            }
        });
        useStrip(strip);
        originX = 0;
        originY = 0;
        strip.viewport().post(() -> {
            if (scroll == strip.viewport()) locate(lastX, lastY);
        });
    }

    /** 独立 2017 层：容器与内容都用窗口上下文创建；被拒时用宿主上下文整体重建再挂 2038。 */
    private boolean showSeparate(List<MiStepShareActions.Id> actions, List<Icon> icons,
            List<MiStepConversationShare.Target> conversations,
            int height, int left, int top, int width, int captionWidth) {
        Context layer = MiStepWindowLayers.context(host.getContext());
        if (installSeparate(layer, MiStepWindowLayers.SYSTEM_UI_DIALOG, actions, icons, conversations,
                height, left, top, width, captionWidth)) return true;
        return installSeparate(host.getContext(), MiStepWindowLayers.APPLICATION_OVERLAY, actions, icons,
                conversations, height, left, top, width, captionWidth);
    }

    private boolean installSeparate(Context ui, int type, List<MiStepShareActions.Id> actions,
            List<Icon> icons, List<MiStepConversationShare.Target> conversations,
            int height, int left, int top, int width, int captionWidth) {
        Strip strip = buildStrip(ui, actions, icons, conversations, height, true, captionWidth);
        if (strip.bar().getChildCount() == 0) return false;
        FrameLayout window = new FrameLayout(ui);
        window.addView(strip.surface(), new FrameLayout.LayoutParams(width, height));
        // 不能 NOT_TOUCHABLE：拖拽落点必须落在浮层本身，否则会穿透到下面的置顶应用。
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(width, height, type,
                MiStepWindowLayers.dragLayerFlags(), PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.x = left;
        lp.y = top;
        lp.setTitle("MiStepShareRail");
        HostWindowPolicy.configure(lp);
        WindowManager manager = MiStepWindowLayers.windowManager(ui);
        if (manager == null) return false;
        try {
            manager.addView(window, lp);
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w("MiStepDrag", "share rail " + type + " rejected "
                    + unavailable.getClass().getSimpleName());
            return false;
        }
        overlayHost = window;
        overlayManager = manager;
        if (quickRail != null) quickRail.setVisibility(View.INVISIBLE);
        useStrip(strip);
        originX = left;
        originY = top;
        window.setOnDragListener((view, event) -> dragInOverlay(event));
        strip.viewport().post(() -> {
            if (scroll == strip.viewport()) locate(lastX, lastY);
        });
        return true;
    }

    private void useStrip(Strip strip) {
        railView = strip.surface();
        scroll = strip.viewport();
        bar = strip.bar();
        caption = strip.caption();
    }

    /** 浮层局部坐标折算回屏幕坐标，再走与宿主内分享栏相同的命中/投递逻辑。 */
    private boolean dragInOverlay(DragEvent event) {
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_LOCATION -> {
                locate(event.getX() + originX, event.getY() + originY);
                return true;
            }
            case DragEvent.ACTION_DRAG_EXITED -> {
                locate(-1, -1);
                return true;
            }
            case DragEvent.ACTION_DROP -> {
                DropSink dropSink = sink;
                return dropSink != null
                        && dropSink.drop(event, event.getX() + originX, event.getY() + originY);
            }
            case DragEvent.ACTION_DRAG_ENDED -> {
                locate(-1, -1);
                return true;
            }
            default -> {
                return true;
            }
        }
    }

    private Strip buildStrip(Context ui, List<MiStepShareActions.Id> actions, List<Icon> icons,
            List<MiStepConversationShare.Target> conversations, int height,
            boolean cardBackground, int captionWidth) {
        LinearLayout strip = new LinearLayout(ui);
        strip.setForceDarkAllowed(false);
        strip.setPadding(dp(EDGE_DP), 0, dp(EDGE_DP), 0);
        strip.setGravity(Gravity.CENTER);
        for (MiStepShareActions.Id action : actions) {
            TextView chip = railLabel(ui, MiStepShareActions.railLabel(action));
            chip.setTag(action);
            chip.setContentDescription("分享动作：" + MiStepShareActions.label(action));
            addTarget(strip, chip, ACTION_DP, height, false, false);
        }
        boolean firstAfterActions = !actions.isEmpty();
        for (Icon icon : icons) {
            ImageView image = new ImageView(ui);
            image.setTag(icon);
            image.setContentDescription(icon.label());
            image.setImageDrawable(icon.image());
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addTarget(strip, image, APP_DP, height, firstAfterActions, true);
            int vertical = Math.max(0, (height - dp(27)) / 2);
            image.setPadding(dp(4), vertical, dp(4), vertical);
            firstAfterActions = false;
        }
        for (MiStepConversationShare.Target conversation : conversations) {
            TextView chip = railLabel(ui, conversationTitle(conversation.label()));
            chip.setTag(conversation);
            chip.setContentDescription(conversation.label());
            addTarget(strip, chip, CONVERSATION_DP, height, firstAfterActions, false);
            firstAfterActions = false;
        }
        HorizontalScrollView viewport = new HorizontalScrollView(ui);
        viewport.setHorizontalScrollBarEnabled(false);
        viewport.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        viewport.setFillViewport(true);
        viewport.addView(strip, new FrameLayout.LayoutParams(-2, -1));
        View surface = viewport;
        TextView heading = null;
        if (captionWidth > 0) {
            LinearLayout row = new LinearLayout(ui);
            row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            heading = railLabel(ui, captionText);
            heading.setAccessibilityHeading(true);
            heading.setPadding(dp(10), 0, dp(4), 0);
            heading.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.addView(heading, new LinearLayout.LayoutParams(captionWidth, -1));
            row.addView(viewport, new LinearLayout.LayoutParams(0, -1, 1f));
            surface = row;
        }
        if (cardBackground) {
            surface.setElevation(dp(6));
            MiStepControlSurface glass = new MiStepControlSurface(surface, null);
            glass.setRadiusPx(dp(15));
            glass.setTone(MiStepControlSurface.Tone.NEUTRAL);
            surface.setBackground(glass);
        }
        return new Strip(surface, viewport, strip, heading);
    }

    private TextView railLabel(Context context, String label) {
        TextView view = new CapsuleLabel(context, 8f, 4f);
        view.setText(label);
        view.setTextColor(ControlCenterPalette.surfaceInk(context));
        view.setAutoSizeTextTypeUniformWithConfiguration(9, 12, 1, TypedValue.COMPLEX_UNIT_SP);
        view.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        return view;
    }

    private void addTarget(LinearLayout strip, View target, int widthDp, int height,
            boolean gap, boolean quiet) {
        target.setBackground(new InsetDrawable(
                MiStepControlSurface.selectableKey(strip.getContext(), 8f, quiet),
                dp(1), dp(4), dp(1), dp(4)));
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(dp(widthDp), height);
        if (gap) bounds.setMarginStart(dp(GROUP_GAP_DP));
        strip.addView(target, bounds);
    }

    boolean locate(float x, float y) {
        lastX = x;
        lastY = y;
        if (scroll == null) return false;
        float localX = x - left();
        int step = y < top() || y >= top() + scroll.getHeight()
                || localX < 0 || localX >= scroll.getWidth() ? 0
                : localX < dp(18) && scroll.canScrollHorizontally(-1) ? -dp(6)
                : localX > scroll.getWidth() - dp(18) && scroll.canScrollHorizontally(1) ? dp(6) : 0;
        if (step != scrollStep) {
            host.removeCallbacks(scrollEdge);
            scrollStep = step;
            if (step != 0) host.postDelayed(scrollEdge, 180L);
        }
        return hit(x, y) != null;
    }

    /** 当前高亮目标的展示名，供顶栏标题实时提示。 */
    CharSequence hint() {
        Object tag = highlighted == null ? null : highlighted.getTag();
        if (tag instanceof MiStepShareActions.Id id) return MiStepShareActions.railLabel(id);
        if (tag instanceof MiStepConversationShare.Target conversation)
            return conversationTitle(conversation.label());
        if (tag instanceof Icon icon) return icon.label();
        return null;
    }

    /** 命中落点：内置动作或已安装应用目标。 */
    RailTarget target(boolean multiple, float x, float y) {
        Object tag = hit(x, y);
        if (tag instanceof MiStepShareActions.Id action) return new RailTarget(null, action, null);
        if (tag instanceof MiStepConversationShare.Target conversation)
            return new RailTarget(conversation.activity(), null, conversation.shortcutId());
        if (tag instanceof Icon icon) {
            ComponentName component = icon.forMultiple(multiple);
            return component == null ? null : new RailTarget(component, null, null);
        }
        return null;
    }

    private Object hit(float x, float y) {
        if (scroll == null || bar == null || !scroll.isShown()) return null;
        float localX = x - left();
        boolean inside = localX >= 0 && localX < scroll.getWidth() && y >= top()
                && y < top() + scroll.getHeight();
        float contentX = localX + scroll.getScrollX() - bar.getLeft();
        View selected = null;
        if (inside) {
            for (int i = 0; i < bar.getChildCount(); i++) {
                View child = bar.getChildAt(i);
                if (contentX >= child.getLeft() && contentX < child.getRight()) {
                    selected = child;
                    break;
                }
            }
        }
        if (selected != highlighted) {
            if (highlighted != null) highlighted.setSelected(false);
            if (selected != null) selected.setSelected(true);
            highlighted = selected;
        }
        return selected == null ? null : selected.getTag();
    }

    private int left() { return originX + railView.getLeft() + (railView == scroll ? 0 : scroll.getLeft()); }

    private int top() { return originY + railView.getTop() + (railView == scroll ? 0 : scroll.getTop()); }

    private void advanceEdge() {
        if (scroll == null || scrollStep == 0 || !scroll.canScrollHorizontally(scrollStep)) return;
        scroll.scrollBy(scrollStep, 0);
        hit(lastX, lastY);
        host.postDelayed(scrollEdge, 32L);
    }

    void close() {
        if (closing) return;
        MiStepShareRailTransition anim = flip;
        if (anim == null) {
            teardown();
            return;
        }
        flip = null;
        closing = true;
        View closingView = railView;
        long token = generation;
        anim.show(false, () -> {
            // 只有仍是同一次拖拽的分享栏才允许移除，防止快速重入误删新栏。
            if (generation != token || railView != closingView) return;
            teardown();
        });
    }

    private void teardown() {
        closing = false;
        generation++;
        host.removeCallbacks(scrollEdge);
        scrollStep = 0;
        lastX = lastY = -1f;
        sink = null;
        View strip = railView;
        View overlay = overlayHost;
        WindowManager manager = overlayManager;
        scroll = null;
        bar = null;
        railView = null;
        caption = null;
        highlighted = null;
        overlayHost = null;
        overlayManager = null;
        originX = 0;
        originY = 0;
        if (strip != null && strip.getParent() instanceof ViewGroup parent) parent.removeView(strip);
        if (overlay != null && manager != null) try {
            manager.removeView(overlay);
        } catch (RuntimeException ignored) {
        }
        if (quickRail != null) {
            quickRail.setVisibility(View.VISIBLE);
            quickRail.setAnimationMatrix(null);
            quickRail.setAlpha(1f);
        }
    }

    void closeNow() {
        if (flip != null) {
            flip.reset();
            flip = null;
        }
        teardown();
    }

    private static String conversationTitle(String label) {
        if (label == null || label.isBlank()) return "会话";
        int dot = label.lastIndexOf(" · ");
        return dot < 0 ? label : label.substring(dot + 3);
    }

    private int dp(int value) {
        return Math.round(value * host.getResources().getDisplayMetrics().density);
    }
}
