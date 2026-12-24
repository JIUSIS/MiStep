package com.jiusis.mistep;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.util.List;

final class MiStepTopBar extends FrameLayout {
    private final Listener listener;
    private final ControlsHeader header;
    private ControlsHeader tabletHeader;
    private WorkspaceOptions options = WorkspaceOptions.DEFAULT;
    private final QuickAppRail quickRail;
    private final View dockBase;
    private final QuickAppPicker appPicker = new QuickAppPicker();
    private final MiStepControlSurface.Backdrop controlBackdrop =
            new MiStepControlSurface.Backdrop();
    private List<QuickApp> availableApps;
    private final MiStepControlCenter controlCenter;
    private boolean mainOnRight;
    private Object directionOwner;
    private int statusBarInset;
    private TopBarGeometry geometry;
    private List<Rect> cutoutBounds = java.util.Collections.emptyList();
    private Bitmap glassWallpaper, backgroundWallpaper;
    private int glassWidth, glassHeight;
    private float wallpaperLuma = .5f;
    private int tabletHeaderHeight;
    private android.animation.ValueAnimator tabletToolsAnimator;
    private float tabletToolsProgress = 1f;
    private boolean tabletToolsExpanded;
    private boolean taskCellsCovered;

    interface Listener {
        void onOpenSettings();
        void onMoveMain(boolean right);
        void onOpenClipboard();
        void onToggleTorch();
        void onScreenshot();
        /** 长按截图按钮：主动框选主窗（短按仍是系统截屏）。 */
        void onCropMain();
        void onScreenRecord();
        void onDragEnd(MotionEvent event);
        void onDragMove(MotionEvent event);
        void onDragStart(MotionEvent event);
        void onExit();
        void onLaunch(QuickApp app);
        boolean canCustomizeApps();
        void onOpenLandscape();
        default void onTaskCellsCovered(boolean covered) {}
        /** Dock 上的运行中圆点：应用是否正占着某块任务区。 */
        default boolean isAppRunning(QuickApp app) { return false; }
    }

    MiStepTopBar(Context context, MiStepLayout layout, List<QuickApp> apps, Listener listener) {
        super(context);
        this.listener = listener;
        mainOnRight = layout.mainOnRight;
        setBackground(backdropFor(getContext()));
        setClipChildren(false);
        setClipToPadding(false);
        header = new ControlsHeader(context);
        addView(header, new FrameLayout.LayoutParams(-1, 1));
        availableApps = new java.util.ArrayList<>(apps);
        // Dock 底座独立于图标行：90° 翻转时底座留在原地，分享栏背面共用同一块玻璃。
        dockBase = new View(context);
        MiStepControlSurface base = new MiStepControlSurface(dockBase, controlBackdrop);
        base.setRadiusPx(HyperOsStyle.dp(context, DockGeometry.RADIUS_DP));
        base.setTone(MiStepControlSurface.Tone.NEUTRAL);
        dockBase.setBackground(base);
        dockBase.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(dockBase, new FrameLayout.LayoutParams(-1, 1));
        quickRail = new QuickAppRail(context, QuickAppPins.arrange(context, availableApps), new QuickAppRail.Listener() {
            public void onLaunch(QuickApp app) { listener.onLaunch(app); }
            public boolean isRunning(QuickApp app) { return listener.isAppRunning(app); }
            public void onCustomize() {
                if (!listener.canCustomizeApps()) return;
                controlCenter.closeTilePicker();
                MiStepClipboard.get(getContext()).close();
                MiStepScanner.closeImmediately();
                try {
                    appPicker.show(getContext(), availableApps,
                            () -> quickRail.setApps(QuickAppPins.arrange(getContext(), availableApps)));
                } catch (Throwable unavailable) {
                    appPicker.close();
                    android.widget.Toast.makeText(getContext(), "暂时无法打开应用选择框",
                            android.widget.Toast.LENGTH_SHORT).show();
                    android.util.Log.w("MiStepProbe", "quick app picker unavailable", unavailable);
                }
            }
        });
        addView(quickRail, new FrameLayout.LayoutParams(-1, 1));
        controlCenter = new MiStepControlCenter(context, this, controlBackdrop);
        addView(controlCenter, new FrameLayout.LayoutParams(-1, 1));
        refreshInk();
    }

    void setMainOnRight(boolean right) {
        if (mainOnRight == right) return;
        mainOnRight = right;
        header.swap.confirm(right);
        if (tabletHeader != null) tabletHeader.swap.confirm(right);
    }

    /** 翻边起飞瞬间开始同拍镜像；落位 applyMainLayout 到同目标时只确认，不重播。 */
    void beginDirectionFlip(Object owner, boolean right, long totalMs) {
        directionOwner = owner;
        header.swap.steer(right, totalMs);
        if (tabletHeader != null) tabletHeader.swap.steer(right, totalMs);
    }

    void cancelDirectionFlip(Object owner, boolean original) {
        if (owner == null || owner != directionOwner) return;
        directionOwner = null;
        mainOnRight = original;
        header.swap.revert(original);
        if (tabletHeader != null) tabletHeader.swap.revert(original);
    }

    void applyOptions(WorkspaceOptions options) {
        this.options = options;
        applyHeaderOptions(header);
        if (tabletHeader != null) applyHeaderOptions(tabletHeader);
        controlCenter.applyOptions(options);
    }

    private void applyHeaderOptions(ControlsHeader header) {
        header.swap.settle(mainOnRight);
        for (int i = 0; i < header.buttons.length; i++)
            header.buttons[i].setVisibility(options.visible(WorkspaceOptions.HEADER_IDS[i]) ? View.VISIBLE : View.GONE);
        header.requestLayout();
    }

    FrameLayout createTabletHeader(int height, Runnable tools) {
        clearTabletHeader();
        setScaleY(1f);
        setTranslationY(0f);
        tabletHeaderHeight = Math.max(0, height);
        setBackground(null);
        header.setVisibility(View.GONE);
        tabletHeader = new ControlsHeader(getContext(), tools);
        tabletHeader.setDragHint(header.dragHint);
        applyHeaderOptions(tabletHeader);
        tabletHeader.applyInk();
        requestLayout();
        return tabletHeader;
    }

    void clearTabletHeader() {
        cancelTabletToolsAnimation();
        if (tabletHeader != null) tabletHeader.swap.settle(mainOnRight);
        tabletHeader = null;
        tabletHeaderHeight = 0;
        tabletToolsProgress = 1f;
        setBackground(backdropFor(getContext()));
        renderTabletTools();
        header.setVisibility(View.VISIBLE);
        requestLayout();
    }

    private void cancelTabletToolsAnimation() {
        android.animation.ValueAnimator old = tabletToolsAnimator;
        tabletToolsAnimator = null;
        if (old != null) old.cancel();
    }

    void setTabletToolsExpanded(boolean expanded, boolean animate) {
        cancelTabletToolsAnimation();
        tabletToolsExpanded = expanded;
        float target = expanded ? 1f : 0f;
        if (!animate || !isAttachedToWindow() || !isLaidOut()
                || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            tabletToolsProgress = target;
            renderTabletTools();
            setVisibility(expanded ? View.VISIBLE : View.INVISIBLE);
            return;
        }
        setVisibility(View.VISIBLE);
        android.animation.ValueAnimator next = android.animation.ValueAnimator.ofFloat(tabletToolsProgress, target);
        tabletToolsAnimator = next;
        next.setDuration(220);
        next.setInterpolator(new android.view.animation.DecelerateInterpolator());
        next.addUpdateListener(value -> {
            if (tabletToolsAnimator != value) return;
            tabletToolsProgress = (float) value.getAnimatedValue();
            renderTabletTools();
        });
        next.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (tabletToolsAnimator != animation) return;
                tabletToolsAnimator = null;
                tabletToolsProgress = target;
                renderTabletTools();
                setVisibility(expanded ? View.VISIBLE : View.INVISIBLE);
            }
        });
        next.start();
    }

    private void renderTabletTools() {
        boolean covered = tabletHeaderHeight > 0 && (tabletToolsExpanded || tabletToolsProgress > 0f);
        if (taskCellsCovered != covered) {
            taskCellsCovered = covered;
            listener.onTaskCellsCovered(covered);
        }
        if (tabletHeaderHeight == 0) {
            setClipBounds(null);
            controlCenter.setAlpha(1f);
            quickRail.setAlpha(1f);
            return;
        }
        int top = Math.min(tabletHeaderHeight, getHeight());
        int bottom = top + Math.round(Math.max(0, getHeight() - top) * tabletToolsProgress);
        setClipBounds(new Rect(0, top, getWidth(), bottom));
        controlCenter.setAlpha(tabletToolsProgress);
        quickRail.setAlpha(tabletToolsProgress);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (tabletHeader != null && (!tabletToolsExpanded || tabletToolsAnimator != null)) return true;
        return super.dispatchTouchEvent(event);
    }

    void setQuickApps(List<QuickApp> apps) {
        availableApps = new java.util.ArrayList<>(apps);
        quickRail.setApps(QuickAppPins.arrange(getContext(), availableApps));
    }

    void closeQuickAppPicker() {
        appPicker.close();
        controlCenter.closeTilePicker();
    }

    boolean canCustomizeControls() { return isShown() && listener.canCustomizeApps(); }

    void runControlAction(int action) {
        switch (action) {
            case WorkspaceOptions.TORCH -> listener.onToggleTorch();
            case WorkspaceOptions.SCREENSHOT -> listener.onScreenshot();
            case WorkspaceOptions.SCREEN_RECORD -> listener.onScreenRecord();
            case WorkspaceOptions.CLIPBOARD -> listener.onOpenClipboard();
        }
    }

    void toggleClipboard(boolean dragEnabled, Runnable onDragStarted) {
        if (geometry == null) return;
        closeQuickAppPicker();
        MiStepScanner.closeImmediately();
        MiStepClipboard.get(getContext()).toggle(this, dragEnabled, onDragStarted);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        renderTabletTools();
        if (oldw > 0 && (w != oldw || h != oldh)) {
            closeQuickAppPicker();
            MiStepClipboard.get(getContext()).close();
            MiStepScanner.closeImmediately();
        }
    }

    @Override protected void onDetachedFromWindow() {
        closeQuickAppPicker();
        cancelTabletToolsAnimation();
        if (tabletHeader != null) tabletHeader.swap.settle(mainOnRight);
        header.swap.settle(mainOnRight);
        MiStepScanner.closeImmediately();
        MiStepClipboard.get(getContext()).close();
        super.onDetachedFromWindow();
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (controlCenter != null && !isShown()) closeQuickAppPicker();
    }

    void setStatusBarInset(int value) {
        int next = Math.max(0, value);
        if (next == statusBarInset) return;
        statusBarInset = next;
        MiStepClipboard.get(getContext()).close();
        requestLayout();
    }

    @Override public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        cutoutBounds = android.os.Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null
                ? insets.getDisplayCutout().getBoundingRects() : java.util.Collections.emptyList();
        FrameLayout.LayoutParams c = (FrameLayout.LayoutParams) controlCenter.getLayoutParams();
        controlCenter.setCutouts(cutoutBounds, c.leftMargin, c.topMargin);
        return insets;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = View.MeasureSpec.getSize(widthSpec);
        int height = View.MeasureSpec.getSize(heightSpec);
        geometry = new TopBarGeometry(width, height, Math.min(statusBarInset, height - 1),
                getResources().getDisplayMetrics().density, DeviceProfile.isTablet(getContext()), tabletHeaderHeight);
        FrameLayout.LayoutParams h = (FrameLayout.LayoutParams) header.getLayoutParams();
        h.height = geometry.headerHeight;
        h.topMargin = geometry.headerTop;
        FrameLayout.LayoutParams r = (FrameLayout.LayoutParams) quickRail.getLayoutParams();
        r.height = geometry.railHeight;
        r.topMargin = geometry.railTop;
        r.leftMargin = r.rightMargin = geometry.edge;
        FrameLayout.LayoutParams d = (FrameLayout.LayoutParams) dockBase.getLayoutParams();
        d.height = geometry.railHeight;
        d.topMargin = geometry.railTop;
        d.leftMargin = d.rightMargin = geometry.edge;
        FrameLayout.LayoutParams c = (FrameLayout.LayoutParams) controlCenter.getLayoutParams();
        c.width = geometry.controlWidth;
        c.height = Math.max(1, geometry.blankBottom - geometry.blankTop);
        c.leftMargin = (width - c.width) / 2;
        c.topMargin = geometry.blankTop;
        controlCenter.setCutouts(cutoutBounds, c.leftMargin, c.topMargin);
        super.onMeasure(widthSpec, heightSpec);
    }

    /**
     * 顶栏兜底底色：原生液态玻璃档留空，让宿主顶条的清晰壁纸透上来（否则盖住真玻璃）；
     * 其余档铺壁纸裁片，保证任何一帧都不露黑底。
     */
    private Drawable backdropFor(Context context) {
        if (MiStepLiquidGlass.tier() == LiquidGlassSpec.TIER_NATIVE) return null;
        if (backgroundWallpaper != null && !backgroundWallpaper.isRecycled())
            return new WallpaperCropDrawable(backgroundWallpaper, glassWidth,
                glassHeight, 0, 0, HyperOsStyle.topWallpaperTint(context));
        return HyperOsStyle.topBackground(context);
    }

    void setWallpaperBackdrop(Bitmap bitmap, Bitmap background, int width, int height) {
        if (bitmap == null || bitmap.isRecycled()) return;
        if (glassWallpaper != bitmap)
            wallpaperLuma = WallpaperInk.sampleTopBand(bitmap.getWidth(), bitmap.getHeight(), bitmap::getPixel);
        glassWallpaper = bitmap; glassWidth = width; glassHeight = height;
        backgroundWallpaper = background;
        controlBackdrop.set(bitmap, width, height);
        refreshInk();
        if (tabletHeaderHeight > 0) { setBackground(null); return; }
        setBackground(backdropFor(getContext()));
    }

    MiStepControlSurface.Backdrop controlBackdrop() { return controlBackdrop; }

    /** 快捷栏槽位：分享栏原地翻转时与之互换。 */
    View quickRailView() { return quickRail; }

    @Override protected void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        refreshInk();
        setBackground(tabletHeaderHeight > 0 ? null : backdropFor(getContext()));
    }

    private void refreshInk() {
        ControlCenterInk.setLight(WallpaperInk.lightInk(HyperOsStyle.dark(getContext()), wallpaperLuma));
        header.applyInk();
        if (tabletHeader != null) tabletHeader.applyInk();
        controlCenter.applyInk();
        controlCenter.onWallpaperBackdropChanged();
        dockBase.invalidate();
        quickRail.invalidate();
        MiStepScanner.refreshAppearance(this);
    }

    /** 拖拽期间把标题换成落点提示，结束后恢复；不改动按钮行。 */
    void setDragHint(String text) {
        if (header != null) header.setDragHint(text);
        if (tabletHeader != null) tabletHeader.setDragHint(text);
    }

    void scannerBubble(View anchor, String title, java.util.function.IntConsumer selected) {
        if (geometry == null) return;
        MiStepClipboard.get(getContext()).close();
        closeQuickAppPicker();
        controlCenter.showCodeMenu(anchor, title, selected);
    }

    private final class ControlsHeader extends FrameLayout {
        final TextView title;
        private String dragHint;

        void setDragHint(String text) {
            String next = text == null || text.isBlank() ? null : text;
            if (java.util.Objects.equals(next, dragHint)) return;
            dragHint = next;
            title.setText(next == null ? "Mi Step" : next);
            title.setContentDescription(next != null ? next : titleDescription());
            title.setVisibility(next != null && compact ? View.INVISIBLE : View.VISIBLE);
            requestLayout();
        }
        final MiStepIconButton exit, settings, clipboard, moveLeft, moveRight, torch, shot, record;
        final MiStepIconButton[] buttons, swapButtons;
        final MiStepIconButton tools;
        final TopBarSwapAnimation swap;
        private final boolean compact;
        /** Floating title capsule; shares the tile material and its wallpaper sample. */
        private final MiStepControlSurface capsule;
        private final RectF well = new RectF();
        private int edge, buttonWidth, titleInset, titleSlot;
        private boolean layoutMainOnRight = mainOnRight;
        private Runnable afterSwapLayout;

        ControlsHeader(Context context) {
            this(context, null);
        }

        ControlsHeader(Context context, Runnable toggleTools) {
            super(context);
            compact = toggleTools != null;
            setClipChildren(false);
            setClipToPadding(false);
            setWillNotDraw(false);
            capsule = new MiStepControlSurface(this, controlBackdrop());
            title = new CapsuleLabel(context, 0f, 4f);
            title.setText("Mi Step");
            title.setTextColor(HyperOsStyle.textPrimary(context));
            title.setGravity(android.view.Gravity.CENTER);
            title.setSingleLine(true);
            title.setIncludeFontPadding(false);
            title.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            title.setContentDescription(titleDescription());
            title.setOnClickListener(view->listener.onOpenLandscape());
            addView(title);
            exit = button(MiStepIconButton.EXIT, "退出 Mi Step", listener::onExit);
            settings = button(MiStepIconButton.SETTINGS, "打开系统设置", listener::onOpenSettings);
            clipboard = button(MiStepIconButton.CLIPBOARD, "剪贴板历史", listener::onOpenClipboard);
            moveLeft = button(MiStepIconButton.MAIN_LEFT, WorkspaceOptions.label(WorkspaceOptions.MAIN_LEFT),
                    () -> listener.onMoveMain(false));
            moveRight = button(MiStepIconButton.MAIN_RIGHT, WorkspaceOptions.label(WorkspaceOptions.MAIN_RIGHT),
                    () -> listener.onMoveMain(true));
            torch = button(MiStepIconButton.TORCH, "手电筒", listener::onToggleTorch);
            shot = button(MiStepIconButton.SCREENSHOT, "截图", listener::onScreenshot);
            shot.setOnLongClickListener(v -> {
                listener.onCropMain();
                return true;
            });
            record = button(MiStepIconButton.RECORD, "录屏", listener::onScreenRecord);
            buttons = new MiStepIconButton[]{exit, settings, clipboard, moveLeft, moveRight, torch, shot, record};
            tools = compact ? button(MiStepIconButton.TOOLS, "展开或收起工具", toggleTools) : null;
            swapButtons = compact
                    ? new MiStepIconButton[]{exit, settings, clipboard, moveLeft, moveRight, torch, shot, record, tools}
                    : buttons;
            exit.setExitLeft(mainOnRight);
            swap = new TopBarSwapAnimation(new TopBarSwapAnimation.Target() {
                public boolean ready() { return isAttachedToWindow() && isLaidOut(); }
                public void cancel() {
                    afterSwapLayout = null;
                    for (MiStepIconButton button : swapButtons) button.animate().cancel();
                }
                public void fade(float alpha, long duration, Runnable finished) {
                    java.util.ArrayList<MiStepIconButton> visible = new java.util.ArrayList<>();
                    for (MiStepIconButton button : swapButtons) if (button.getVisibility() == View.VISIBLE) visible.add(button);
                    if (visible.isEmpty()) { finished.run(); return; }
                    for (int i = 0; i < visible.size(); i++) {
                        MiStepIconButton button = visible.get(i);
                        button.setEnabled(false);
                        button.animate().alpha(alpha).setStartDelay(0).setDuration(duration)
                                .withEndAction(i == visible.size() - 1 ? finished : null).start();
                    }
                }
                public void move(boolean right, Runnable laidOut) {
                    layoutMainOnRight = right;
                    exit.setExitLeft(right);
                    afterSwapLayout = laidOut;
                    requestLayout();
                }
                public void finish() {
                    for (MiStepIconButton button : swapButtons) {
                        button.setAlpha(1f); button.setScaleX(1f); button.setScaleY(1f);
                        button.setEnabled(true);
                    }
                }
            }, mainOnRight);
        }

        private String titleDescription() {
            return compact ? "Mi Step，点按选择竖向窗口应用"
                    : "Mi Step，双指上下滑动翻转顶部，点按打开横屏窗口";
        }

        private MiStepIconButton button(int icon, String label, Runnable action) {
            MiStepIconButton view = new MiStepIconButton(getContext(), icon, label, true);
            view.setTooltipText(label);
            view.setOnClickListener(v -> action.run());
            addView(view);
            return view;
        }

        @Override protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
            super.onSizeChanged(w, h, oldWidth, oldHeight);
            updateWell(w, h);
        }

        @Override protected void onConfigurationChanged(android.content.res.Configuration config) {
            super.onConfigurationChanged(config);
            applyInk();
            updateWell(getWidth(), getHeight());
            invalidate();
        }

        void applyInk() {
            int ink = ControlCenterPalette.surfaceInk(getContext());
            title.setTextColor(ink);
            for (MiStepIconButton button : buttons) button.setTint(ink);
            if (tools != null) tools.setTint(ink);
            invalidate();
        }

        /** 通栏悬浮胶囊：八个工具键与中央标题共用一颗玻璃，左右对齐 edge、上下用满行高。 */
        private void updateWell(int w, int h) {
            well.set(ControlCenterCapsule.barLeft(edge), 0,
                    ControlCenterCapsule.barRight(edge, w), h);
            capsule.setRadiusPx(ControlCenterCapsule.radius(h));
            capsule.setBounds((int) well.left, (int) well.top, (int) well.right, (int) well.bottom);
            capsule.attach();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (well.isEmpty()) return;
            capsule.draw(canvas);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = View.MeasureSpec.getSize(widthSpec);
            int height = View.MeasureSpec.getSize(heightSpec);
            if (compact) {
                float density = getResources().getDisplayMetrics().density;
                edge = Math.max(2, Math.round(8f * density));
                // 紧凑模式沿用原动态公式，工具键触区不因标题槽缩水。
                buttonWidth = Math.max(1, Math.min(Math.round(44f * density),
                        (width - 2 * edge - Math.round(100f * density)) / 10));
                titleInset = edge + 5 * buttonWidth;
                titleSlot = Math.max(1, width - 2 * titleInset);
            } else {
                edge = geometry.edge;
                buttonWidth = geometry.buttonWidth;
                titleSlot = geometry.titleSlot;
                titleInset = geometry.titleInset;
            }
            int titleWidth = Math.max(1, width - 2 * titleInset);
            float preferred = (dragHint == null ? 15.5f : 13.5f)
                    * getResources().getDisplayMetrics().scaledDensity;
            float currentSize = Math.max(1f, title.getPaint().getTextSize());
            float ratio = preferred / currentSize;
            float textWidth = title.getPaint().measureText(dragHint == null ? "Mi Step" : dragHint) * ratio;
            android.graphics.Paint.FontMetrics metrics = title.getPaint().getFontMetrics();
            float titlePad = Math.min(titleWidth / 4f, HyperOsStyle.dp(getContext(), 4f));
            float widthFit = (titleWidth - 2f * titlePad) / Math.max(1f, textWidth);
            if (dragHint != null) widthFit = Math.max(.78f, widthFit);
            float fit = Math.min(widthFit,
                    height / Math.max(1f, (metrics.descent - metrics.ascent) * ratio));
            title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                    preferred * Math.min(1f, fit));
            title.measure(View.MeasureSpec.makeMeasureSpec(titleWidth, View.MeasureSpec.EXACTLY), heightSpec);
            for (MiStepIconButton button : buttons) if (button.getVisibility() != View.GONE)
                button.measure(View.MeasureSpec.makeMeasureSpec(buttonWidth, View.MeasureSpec.EXACTLY), heightSpec);
            if (compact) tools.measure(View.MeasureSpec.makeMeasureSpec(buttonWidth, View.MeasureSpec.EXACTLY), heightSpec);
            updateWell(width, height);
            setMeasuredDimension(width, height);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int width = r - l, height = b - t;
            title.layout(titleInset, 0, width - titleInset, height);
            MiStepIconButton[] left = compact
                    ? layoutMainOnRight
                    ? new MiStepIconButton[]{exit, settings, clipboard, shot}
                    : new MiStepIconButton[]{tools, moveLeft, moveRight, torch, record}
                    : layoutMainOnRight
                    ? new MiStepIconButton[]{exit, settings, clipboard, shot}
                    : new MiStepIconButton[]{moveLeft, moveRight, torch, record};
            MiStepIconButton[] right = compact
                    ? layoutMainOnRight
                    ? new MiStepIconButton[]{record, torch, moveLeft, moveRight, tools}
                    : new MiStepIconButton[]{shot, clipboard, settings, exit}
                    : layoutMainOnRight
                    ? new MiStepIconButton[]{record, torch, moveLeft, moveRight}
                    : new MiStepIconButton[]{shot, clipboard, settings, exit};
            int x = edge;
            for (MiStepIconButton button : left) if (button.getVisibility() != View.GONE) {
                button.setCapsuleEdge(x == edge ? 1 : 0);
                button.layout(x, 0, x + buttonWidth, height); x += buttonWidth;
            }
            int visibleRight = 0;
            for (MiStepIconButton button : right) if (button.getVisibility() != View.GONE) visibleRight++;
            x = width - edge - visibleRight * buttonWidth;
            for (MiStepIconButton button : right) if (button.getVisibility() != View.GONE) {
                button.setCapsuleEdge(x + buttonWidth == width - edge ? -1 : 0);
                button.layout(x, 0, x + buttonWidth, height); x += buttonWidth;
            }
            // Buttons move only at zero opacity. The fixed title never fades or gets crossed.
            Runnable laidOut = afterSwapLayout;
            afterSwapLayout = null;
            if (laidOut != null) laidOut.run();
        }
    }
}
