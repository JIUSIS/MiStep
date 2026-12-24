package com.jiusis.mistep;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.OverScroller;
import java.util.Collections;
import java.util.List;

/**
 * macOS 分区快捷应用栏：左侧固定区（对接 QuickAppPins）、1dp 分隔线、
 * 右侧可横滑的常驻/最近应用与右缘柔和渐隐。底座玻璃由宿主 Dock 统一绘制。
 */
final class QuickAppRail extends View {
    private int activeIndex;
    private List<QuickApp> apps;
    private final RectF bounds;
    private final Path clip;
    private boolean down;
    private float downX;
    private float downY;
    private final float iconSize;
    private final Listener listener;
    private final Runnable longPress;
    private final float padding;
    private float scrollOffset;
    private final OverScroller scroller;
    private final int minimumVelocity;
    private final int maximumVelocity;
    private VelocityTracker velocity;
    private float lastX;
    private boolean scrolling;
    private boolean moved;
    private boolean vertical;
    private boolean editing;
    private final float tileWidth;
    private final float touchSlop;
    private int selectedIndex = -1;
    private int stackFromIndex = -1;
    private int stackToIndex = -1;
    private int stackDirection = 1;
    private int stackGeneration;
    private float stackProgress = 1f;
    private ValueAnimator stackAnimator;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fade = new Paint(Paint.ANTI_ALIAS_FLAG);

    interface Listener {
        void onLaunch(QuickApp quickApp);
        void onCustomize();
        /** 运行中应用在图标下方带一颗小圆点。 */
        default boolean isRunning(QuickApp quickApp) { return false; }
    }

    QuickAppRail(Context context, List<QuickApp> list, Listener listener) {
        super(context);
        this.clip = new Path();
        this.bounds = new RectF();
        this.longPress = this::openAppPicker;
        this.activeIndex = -1;
        this.apps = unique(list);
        this.listener = listener;
        float f = context.getResources().getDisplayMetrics().density;
        this.tileWidth = DockGeometry.TILE_DP * f;
        this.padding = DockGeometry.PADDING_DP * f;
        this.iconSize = DockGeometry.ICON_DP * f;
        ViewConfiguration config = ViewConfiguration.get(context);
        this.touchSlop = config.getScaledTouchSlop();
        this.minimumVelocity = config.getScaledMinimumFlingVelocity();
        this.maximumVelocity = config.getScaledMaximumFlingVelocity();
        this.scroller = new OverScroller(context);
        setLayerType(2, null);
        setBackground(null);
        setForeground(null);
        setElevation(0f);
        setClickable(true);
        setFocusable(true);
        setContentDescription("快捷应用栏，点击打开，左右滑动查看最近应用，长按图标自定义应用");
        setOnLongClickListener(view -> {
            if (this.listener == null) return false;
            this.listener.onCustomize();
            return true;
        });
    }

    void stepAndLaunch(int direction) {
        if (apps.isEmpty() || listener == null) return;
        int step = direction < 0 ? -1 : 1;
        int target = selectedIndex < 0
                ? (step > 0 ? 0 : apps.size() - 1)
                : Math.floorMod(selectedIndex + step, apps.size());
        if (selectedIndex == target) {
            listener.onLaunch(apps.get(target));
            return;
        }
        int generation = ++stackGeneration;
        if (stackAnimator != null) stackAnimator.cancel();
        stackFromIndex = selectedIndex < 0
                ? Math.floorMod(target - step, apps.size()) : selectedIndex;
        stackToIndex = target;
        stackDirection = step;
        selectedIndex = target;
        activeIndex = -1;
        scroller.forceFinished(true);
        reveal(target);
        if (!DockGeometry.sameZone(stackFromIndex, stackToIndex, fixedCount())) {
            stackProgress = 1f;
            stackFromIndex = stackToIndex = -1;
            listener.onLaunch(apps.get(target));
            invalidate();
            return;
        }
        stackProgress = 0f;
        stackAnimator = ValueAnimator.ofFloat(0f, 1f);
        stackAnimator.setDuration(230L);
        stackAnimator.setInterpolator(new DecelerateInterpolator(1.3f));
        stackAnimator.addUpdateListener(animator -> {
            stackProgress = (Float) animator.getAnimatedValue();
            invalidate();
        });
        stackAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (generation != stackGeneration) return;
                stackProgress = 1f;
                stackFromIndex = stackToIndex = -1;
                listener.onLaunch(apps.get(target));
                invalidate();
            }
        });
        stackAnimator.start();
    }

    /** 把某一格滚进可见区（固定区永远可见，不需要滚）。 */
    private void reveal(int index) {
        if (index < fixedCount()) return;
        float left = rightStart() + (index - fixedCount()) * tileWidth;
        if (left - scrollOffset < rightStart()) setOffset(left - rightStart());
        else if (left + tileWidth - scrollOffset > getWidth()) setOffset(left + tileWidth - getWidth());
    }

    void setApps(List<QuickApp> next) {
        ++stackGeneration;
        if (stackAnimator != null) stackAnimator.cancel();
        removeCallbacks(longPress);
        resetTouch();
        apps = unique(next);
        selectedIndex = stackFromIndex = stackToIndex = -1;
        stackProgress = 1f;
        scroller.forceFinished(true);
        scrollOffset = 0f;
        invalidate();
    }

    private int fixedCount() { return DockGeometry.fixedCount(apps.size()); }

    /** 竖线左右各留 4dp：固定区右缘 + 4dp 是线，线后再 4dp 起画可滑区。 */
    private float dividerX() { return padding + fixedCount() * tileWidth + dp(4f); }

    private float rightStart() { return dividerX() + dp(DockGeometry.DIVIDER_GAP_DP); }

    private float rightContentWidth() { return Math.max(0, apps.size() - fixedCount()) * tileWidth; }

    private float rightViewport() { return Math.max(0f, getWidth() - rightStart()); }

    private float maxScroll() { return Math.max(0f, rightContentWidth() - rightViewport()); }

    /** 某一格在内容坐标里的中心 x（固定区不受滚动影响）。 */
    private float centerX(int index) {
        int fixed = fixedCount();
        return index < fixed ? padding + tileWidth * (index + .5f)
                : rightStart() + tileWidth * (index - fixed + .5f);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        bounds.set(0, 0, getWidth(), getHeight());
        clip.reset();
        clip.addRoundRect(bounds, HyperOsStyle.dp(getContext(), DockGeometry.RADIUS_DP),
                HyperOsStyle.dp(getContext(), DockGeometry.RADIUS_DP), Path.Direction.CW);
        int save = canvas.save();
        canvas.clipPath(clip);
        float iconY = getHeight() * .5f;
        int fixed = fixedCount();
        boolean stacking = stackProgress < 1f && stackFromIndex >= 0 && stackToIndex >= 0
                && DockGeometry.sameZone(stackFromIndex, stackToIndex, fixed);
        for (int i = 0; i < fixed; i++) {
            if (stacking && (i == stackFromIndex || i == stackToIndex)) continue;
            drawIcon(canvas, i, centerX(i), iconY, 1f, 255, 0f);
        }
        if (stacking && stackFromIndex < fixed) {
            int fixedClip = canvas.save();
            canvas.clipRect(0f, 0f, padding + fixed * tileWidth, getHeight());
            drawStack(canvas, iconY, 0f);
            canvas.restoreToCount(fixedClip);
        }
        if (DockGeometry.hasDivider(apps.size())) {
            ink.setShader(null);
            int tint = ControlCenterPalette.surfaceInk(getContext());
            ink.setColor((tint & 0x00ffffff) | 0x44000000);
            float x = dividerX();
            float half = Math.min(getHeight(), dp(DockGeometry.DIVIDER_HEIGHT_DP)) / 2f;
            canvas.drawRect(x, getHeight() / 2f - half, x + dp(1f), getHeight() / 2f + half, ink);
        }
        // 右侧可滑区单独成层：先画图标，再在同一个 layer 里擦出右缘渐隐。
        int layer = canvas.saveLayer(0f, 0f, getWidth(), getHeight(), null);
        canvas.save();
        canvas.clipRect(rightStart(), 0f, getWidth(), getHeight());
        for (int i = fixed; i < apps.size(); i++) {
            if (stacking && (i == stackFromIndex || i == stackToIndex)) continue;
            drawIcon(canvas, i, centerX(i), iconY, 1f, 255, scrollOffset);
        }
        if (stacking && stackFromIndex >= fixed) drawStack(canvas, iconY, scrollOffset);
        canvas.restore();
        drawRightFade(canvas);
        canvas.restoreToCount(layer);
        canvas.restoreToCount(save);
    }

    /** 「上一个/下一个」切换时的叠加滑动：只在同一区段内做位移动画。 */
    private void drawStack(Canvas canvas, float iconY, float offset) {
        float progress = stackProgress;
        float travel = tileWidth * stackDirection;
        drawIcon(canvas, stackFromIndex, centerX(stackFromIndex) + travel * progress, iconY,
                1f - .24f * progress, Math.round(255f * (1f - progress)), offset);
        drawIcon(canvas, stackToIndex, centerX(stackToIndex) - travel * (1f - progress), iconY,
                .76f + .24f * progress, Math.round(255f * progress), offset);
    }

    /** 右缘柔和渐隐：在已画好图标的同一个 layer 里擦除最右 14dp。 */
    private void drawRightFade(Canvas canvas) {
        if (maxScroll() <= 0f || getWidth() <= 0) return;
        float width = Math.min(getWidth() * .24f, dp(DockGeometry.FADE_DP));
        fade.setShader(new LinearGradient(getWidth() - width, 0f, getWidth(), 0f,
                new int[]{0x00000000, 0xff000000}, null, Shader.TileMode.CLAMP));
        fade.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        canvas.drawRect(getWidth() - width, 0f, getWidth(), getHeight(), fade);
        fade.setXfermode(null);
        fade.setShader(null);
    }

    /** 同一个应用只占一个槽位：Pins 排序或历史数据都可能带重复项。 */
    private static List<QuickApp> unique(List<QuickApp> source) {
        if (source == null) return Collections.emptyList();
        java.util.ArrayList<QuickApp> out = new java.util.ArrayList<>(source.size());
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (QuickApp app : source) {
            if (app == null || app.component == null) continue;
            if (!seen.add(app.component.flattenToString())) continue;
            out.add(app);
        }
        return Collections.unmodifiableList(out);
    }

    private float dp(float value) { return HyperOsStyle.dp(getContext(), value); }

    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                resetTouch();
                if (stackAnimator != null && stackAnimator.isRunning()) {
                    stackGeneration++;
                    stackAnimator.cancel();
                    stackProgress = 1f;
                    stackFromIndex = stackToIndex = -1;
                }
                // A tap can stop a moving row without opening the icon below it.
                moved = !scroller.isFinished();
                scroller.forceFinished(true);
                down = true;
                downX = lastX = event.getX();
                downY = event.getY();
                velocity = VelocityTracker.obtain();
                velocity.addMovement(event);
                if (!moved) {
                    activeIndex = indexAt(downX);
                    if (activeIndex >= 0) postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!down || editing) return true;
                velocity.addMovement(event);
                followFinger(event.getX(), event.getY());
                return true;
            case MotionEvent.ACTION_UP:
                if (down && !editing) {
                    velocity.addMovement(event);
                    followFinger(event.getX(), event.getY());
                    if (scrolling) {
                        velocity.computeCurrentVelocity(1000, maximumVelocity);
                        float speed = -velocity.getXVelocity(event.getPointerId(0));
                        if (Math.abs(speed) >= minimumVelocity) {
                            scroller.fling(Math.round(scrollOffset), 0, Math.round(speed), 0,
                                    0, Math.round(maxScroll()), 0, 0);
                            postInvalidateOnAnimation();
                        }
                    } else if (!moved && indexAt(event.getX()) == activeIndex) {
                        launchActive();
                    }
                }
                resetTouch();
                return true;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_DOWN:
                resetTouch();
                return true;
            default:
                return true;
        }
    }

    private void followFinger(float x, float y) {
        float dx = x - downX, dy = y - downY;
        if (!scrolling && Math.max(Math.abs(dx), Math.abs(dy)) > touchSlop && activeIndex >= 0) {
            removeCallbacks(longPress);
            activeIndex = -1;
            invalidate();
        }
        if (!scrolling && !vertical && Math.max(Math.abs(dx), Math.abs(dy)) > touchSlop) {
            moved = true;
            boolean inRight = downX >= rightStart();
            if (inRight && maxScroll() > 0f && Math.abs(dx) > Math.abs(dy)) {
                scrolling = true;
                lastX = downX + Math.copySign(touchSlop, dx);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            } else {
                vertical = true;
            }
        }
        if (scrolling) {
            setOffset(scrollOffset + lastX - x);
            lastX = x;
        }
    }

    private void setOffset(float value) {
        float next = clamp(value, 0f, maxScroll());
        if (next == scrollOffset) return;
        scrollOffset = next;
        invalidate();
    }

    @Override public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            setOffset(scroller.getCurrX());
            postInvalidateOnAnimation();
        }
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        if (w != oldW) scroller.forceFinished(true);
        setOffset(scrollOffset);
    }

    private void openAppPicker() {
        if (!this.down || this.scrolling || this.editing || this.activeIndex < 0) return;
        this.editing = true;
        this.activeIndex = -1;
        performLongClick();
        invalidate();
    }

    private void launchActive() {
        if (this.activeIndex >= 0 && this.activeIndex < this.apps.size() && this.listener != null) {
            this.selectedIndex = this.activeIndex;
            this.listener.onLaunch(this.apps.get(this.activeIndex));
        }
    }

    private void drawIcon(Canvas canvas, int index, float centerX, float centerY, float scale,
            int alpha, float offset) {
        QuickApp app = apps.get(index);
        if (app == null || app.icon == null || alpha <= 0) return;
        float center = centerX - offset;
        if (center < -tileWidth || center > getWidth() + tileWidth) return;
        int save = canvas.save();
        canvas.translate(center, centerY);
        canvas.scale(scale, scale);
        int half = Math.round(Math.min(iconSize, getHeight() / 1.5f) * 0.5f);
        app.icon.setBounds(-half, -half, half, half);
        Insets optical = app.icon.getOpticalInsets();
        if (optical.left + optical.right < 2 * half && optical.top + optical.bottom < 2 * half) {
            canvas.translate(CapsuleContent.center(0f, -half + optical.left, half - optical.right),
                    CapsuleContent.center(0f, -half + optical.top, half - optical.bottom));
        }
        app.icon.setAlpha(alpha);
        app.icon.draw(canvas);
        app.icon.setAlpha(255);
        canvas.restoreToCount(save);
        if (listener == null || alpha < 200 || !listener.isRunning(app)) return;
        // 运行中圆点：3.5dp，贴在图标下方。
        ink.setShader(null);
        ink.setColor(ControlCenterPalette.surfaceInk(getContext()));
        ink.setAlpha(0xdd);
        canvas.drawCircle(center, centerY + Math.min(iconSize, getHeight() / 1.5f) * .5f
                + HyperOsStyle.dp(getContext(), 2.4f),
                HyperOsStyle.dp(getContext(), DockGeometry.DOT_RADIUS_DP), ink);
    }

    private void resetTouch() {
        removeCallbacks(longPress);
        if (scrolling && getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
        }
        down = editing = scrolling = moved = vertical = false;
        activeIndex = -1;
        invalidate();
    }

    private int indexAt(float x) {
        return DockGeometry.indexAt(x, getWidth(), padding, tileWidth, rightStart(), scrollOffset,
                apps.size());
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(longPress);
        ++stackGeneration;
        if (stackAnimator != null) stackAnimator.cancel();
        resetTouch();
        scroller.forceFinished(true);
        super.onDetachedFromWindow();
    }

    private static float clamp(float f, float f2, float f3) {
        return Math.max(f2, Math.min(f3, f));
    }
}
