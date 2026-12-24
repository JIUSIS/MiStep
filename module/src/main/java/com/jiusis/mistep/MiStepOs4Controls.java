package com.jiusis.mistep;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Bitmap;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import de.robv.android.xposed.XposedBridge;

/** MiStep 磁贴与竖向液柱滑杆：材质、色阶与手势都在这里收口。 */
final class MiStepOs4Controls {
    private static int failures = 4;

    /** 开启态图标统一白标，压在彩玻上。 */
    private static final int ON_INK = 0xfff8fbff;
    private static final float ICON_DP = 26f;

    static final class Tile extends View {
        private final MiStepControlSurface material;
        private final MiStepControlsIcon icon;
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int action;
        private final boolean code, nativeTile;
        private boolean toggle;
        private Bitmap nativeIcon;
        private final Rect nativeInk = new Rect();
        private final Paint nativePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF nativeBounds = new RectF();
        private int state = 1;

        Tile(Context context, int action, String label, MiStepControlSurface.Backdrop backdrop) {
            this(context, action, label, backdrop, false);
        }

        Tile(Context context, int action, String label, MiStepControlSurface.Backdrop backdrop, boolean nativeTile) {
            super(context);
            this.action = action;
            this.nativeTile = nativeTile;
            if (nativeTile) state = 0;
            material = new MiStepControlSurface(this, backdrop);
            material.setGlassButton(true);
            // 小按键走轻量纯平玻璃，绝不与父容器的原生玻璃叠成两层灰白。
            material.setFlat(true);
            code = ControlCenterTiles.isCode(action);
            toggle = action >= WorkspaceOptions.WIFI && action <= WorkspaceOptions.VPN
                    || action == WorkspaceOptions.DND || action == WorkspaceOptions.ROTATION_LOCK;
            icon = new MiStepControlsIcon(nativeTile ? MiStepIconButton.SETTINGS : symbol(action));
            setContentDescription(label);
            setTooltipText(label);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            setFocusable(true);
            setBackground(new RippleDrawable(ColorStateList.valueOf(
                    HyperOsStyle.dark(context) ? 0x28ffffff : 0x1c19293c), material, null));
            applyState();
        }

        void setNativeState(MiStepSystemActions.NativeState value) {
            if (!nativeTile) return;
            setContentDescription(value.label());
            setTooltipText(value.label());
            toggle = value.toggle();
            state = value.state();
            nativeIcon = null;
            nativeInk.setEmpty();
            Drawable drawable = value.icon();
            if (drawable != null) {
                Bitmap iconBitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
                Rect old = new Rect(drawable.getBounds());
                try {
                    int w = Math.max(1, drawable.getIntrinsicWidth());
                    int h = Math.max(1, drawable.getIntrinsicHeight());
                    float scale = 64f / Math.max(w, h);
                    int width = Math.round(w * scale), height = Math.round(h * scale);
                    drawable.setBounds((64 - width) / 2, (64 - height) / 2,
                            (64 + width) / 2, (64 + height) / 2);
                    drawable.draw(new Canvas(iconBitmap));
                    int[] pixels = new int[64 * 64];
                    iconBitmap.getPixels(pixels, 0, 64, 0, 0, 64, 64);
                    for (int y = 0; y < 64; y++) {
                        for (int x = 0; x < 64; x++) {
                            if ((pixels[y * 64 + x] >>> 24) > 24)
                                nativeInk.union(x, y, x + 1, y + 1);
                        }
                    }
                    if (!nativeInk.isEmpty()) nativeIcon = iconBitmap;
                } catch (RuntimeException unavailable) {
                    nativeInk.setEmpty();
                } finally {
                    drawable.setBounds(old);
                    if (nativeIcon == null) iconBitmap.recycle();
                }
            }
            applyState();
            invalidate();
        }

        private static int symbol(int action) {
            return switch (action) {
                case WorkspaceOptions.WIFI -> MiStepControlsIcon.WIFI;
                case WorkspaceOptions.MOBILE_DATA -> MiStepControlsIcon.DATA;
                case WorkspaceOptions.BLUETOOTH -> MiStepControlsIcon.BLUETOOTH;
                case WorkspaceOptions.VPN -> MiStepControlsIcon.VPN;
                case WorkspaceOptions.DND -> MiStepControlsIcon.DND;
                case WorkspaceOptions.ROTATION_LOCK -> MiStepControlsIcon.ROTATION_LOCK;
                case WorkspaceOptions.PAYMENT -> MiStepControlsIcon.PAYMENT;
                case WorkspaceOptions.SCANNER -> MiStepControlsIcon.SCAN;
                case WorkspaceOptions.TRANSIT -> MiStepControlsIcon.TRANSIT;
                case WorkspaceOptions.CLIPBOARD -> MiStepIconButton.CLIPBOARD;
                case WorkspaceOptions.TORCH -> MiStepIconButton.TORCH;
                case WorkspaceOptions.SCREENSHOT -> MiStepIconButton.SCREENSHOT;
                case WorkspaceOptions.SCREEN_RECORD -> MiStepIconButton.RECORD;
                default -> MiStepIconButton.ADD;
            };
        }

        @Override public CharSequence getAccessibilityClassName() { return Button.class.getName(); }

        void setControlState(int state) {
            if (this.state == state) return;
            this.state = state;
            applyState();
            invalidate();
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            material.attach();
        }

        @Override protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
            super.onSizeChanged(w, h, oldWidth, oldHeight);
            // 10 颗按键统一 13dp 圆角，小尺寸时按控件自身收敛。
            material.setRadiusPx(Math.min(HyperOsStyle.dp(getContext(),
                    ControlCenterGeometry.KEY_RADIUS_DP), Math.min(w, h) * .36f));
        }

        @Override protected void onConfigurationChanged(android.content.res.Configuration config) {
            super.onConfigurationChanged(config);
            applyState();
            invalidate();
        }

        /** 三层色阶：开启彩玻 > 三码晶透亮白 > 关闭/添加清透水玻。 */
        private void applyState() {
            Context context = getContext();
            MiStepControlSurface.Tone tone = state == 2 ? MiStepControlSurface.Tone.ACTIVE
                    : code ? MiStepControlSurface.Tone.CODE
                    : MiStepControlSurface.Tone.INACTIVE;
            material.setTone(tone);
            material.setAccent(code ? ControlCenterPalette.code(action)
                    : ControlCenterPalette.accent(action));
            ((RippleDrawable) getBackground()).setColor(ColorStateList.valueOf(
                    HyperOsStyle.dark(context) ? 0x28ffffff : 0x161b2635));
            if (toggle || nativeTile && state == 0) setStateDescription(switch (state) {
                case 0 -> "暂不可用";
                case 2 -> "已开启";
                default -> "已关闭";
            });
            else setStateDescription(null);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float size = ControlCenterTileGeometry.iconSize(getWidth(), getHeight(),
                    dp(getContext(), ICON_DP));
            boolean darkBackground = ControlCenterPalette.darkBackground(getContext());
            int color = state == 2 ? ON_INK
                    : code ? ControlCenterPalette.code(action, darkBackground)
                    : ControlCenterPalette.surfaceInk(getContext());
            if (state == 0) color = (color & 0x00ffffff) | 0x99000000;
            if (nativeIcon != null && !nativeInk.isEmpty()) {
                float scale = size / Math.max(nativeInk.width(), nativeInk.height());
                float left = CapsuleContent.center(getWidth() * .5f,
                        nativeInk.left * scale, nativeInk.right * scale);
                float top = CapsuleContent.center(getHeight() * .5f,
                        nativeInk.top * scale, nativeInk.bottom * scale);
                nativeBounds.set(left, top, left + 64 * scale, top + 64 * scale);
                nativePaint.setColorFilter(new android.graphics.PorterDuffColorFilter(color,
                        android.graphics.PorterDuff.Mode.SRC_IN));
                canvas.drawBitmap(nativeIcon, null, nativeBounds, nativePaint);
            } else icon.drawCentered(canvas, getWidth(), getHeight(), size, color, false);
            if (!code) return;
            // 右下微圆点：提示这一格还有二级菜单。
            dot.setColor(ControlCenterPalette.code(action,
                    ControlCenterPalette.darkBackground(getContext())));
            dot.setAlpha(state == 0 ? 0x88 : 0xdd);
            canvas.drawCircle(getWidth() - dp(getContext(), 7f), getHeight() - dp(getContext(), 7f),
                    dp(getContext(), 1.6f), dot);
        }
    }

    /** 竖向液柱滑杆：整颗胶囊就是进度轴，上下拖动调节。 */
    static final class Slider {
        interface Watcher {
            void onProgress(int value, boolean fromUser);
            void onStart();
            void onStop();
        }

        final Pill root;
        final Range slider;
        private final MiStepControlSurface material;
        private final MiStepControlsIcon normal, muted;
        private final boolean volume;
        private final int liquidColor;
        private final RectF face = new RectF();
        private final Path clip = new Path();
        private final Paint liquid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect percentInk = new Rect();
        private final Rect percentEnvelope = new Rect();
        private String percentLabel;
        private Watcher watcher;

        Slider(Context context, String title, MiStepControlSurface.Backdrop backdrop) {
            volume = "音量".equals(title);
            liquidColor = ControlCenterPalette.liquid(volume);
            root = new Pill(context, title);
            material = new MiStepControlSurface(root, backdrop);
            material.setGlassButton(true);
            material.setRadiusPx(dp(context, ControlCenterGeometry.SLIDER_RADIUS_DP));
            root.material = material;
            normal = new MiStepControlsIcon(volume ? MiStepControlsIcon.VOLUME : MiStepControlsIcon.BRIGHTNESS);
            muted = volume ? new MiStepControlsIcon(MiStepControlsIcon.MUTE) : null;
            ink.setTypeface(Typeface.create(Typeface.MONOSPACE, 600, false));
            slider = new Range();
            slider.setMax(1);
            refreshAppearance();
            showValue();
        }

        void setWatcher(Watcher next) { watcher = next; }

        void refreshAppearance() {
            material.setTone(MiStepControlSurface.Tone.NEUTRAL);
            root.invalidate();
        }

        /** 百分比只在拖动时浮显，但无障碍描述始终是当前值。 */
        void showValue() {
            percentLabel = Math.round(ControlCenterSliderGeometry.percent(slider.getProgress(), slider.getMax())) + "%";
            root.setContentDescription(root.title + "，" + percentLabel);
            root.invalidate();
        }

        /** 可见玻璃面内属于滑杆；透明圆角留给切页手势。 */
        boolean owns(float x, float y) {
            if (root.getVisibility() != View.VISIBLE) return false;
            return ControlCenterSliderGeometry.ownsInset(root.getLeft(), root.getTop(),
                    root.getRight(), root.getBottom(), root.visibleInset(), root.visibleRadius(), x, y);
        }

        private void emit(int value, boolean fromUser) {
            if (watcher != null) watcher.onProgress(value, fromUser);
        }

        /** 进度轴本身：最大值/当前值/无障碍范围都在这里，绘制与手势共用。 */
        final class Range {
            private int max = 1, progress;

            int getMax() { return max; }

            void setMax(int value) {
                max = Math.max(1, value);
                progress = Math.min(progress, max);
                showValue();
            }

            int getProgress() { return progress; }

            void setProgress(int value) { setProgress(value, false); }

            void setProgress(int value, boolean fromUser) {
                int next = Math.max(0, Math.min(max, value));
                boolean changed = next != progress;
                progress = next;
                if (changed || fromUser) {
                    showValue();
                    emit(next, fromUser);
                }
            }
        }

        /** 液柱、图标与百分比都画在这块玻璃上。 */
        final class Pill extends View {
            private final String title;
            private MiStepControlSurface material;
            private boolean dragging;
            private int activePointer = -1;
            private float downY;
            private int dragStartProgress;

            Pill(Context context, String title) {
                super(context);
                this.title = title;
                setWillNotDraw(false);
                setClickable(true);
                setFocusable(true);
                setContentDescription(title);
            }

            float visibleInset() { return material == null ? 0f : material.visibleInset(); }

            float visibleRadius() { return material == null ? 0f : material.visibleRadius(); }

            @Override protected void onAttachedToWindow() {
                super.onAttachedToWindow();
                if (material != null) material.attach();
            }

            @Override public boolean onTouchEvent(MotionEvent event) {
                int action = event.getActionMasked();
                switch (action) {
                    case MotionEvent.ACTION_DOWN:
                        // 事件坐标是控件自身坐标系，命中判定必须用同一套坐标。
                        if (!ControlCenterSliderGeometry.ownsInset(0f, 0f, getWidth(), getHeight(),
                                visibleInset(), visibleRadius(), event.getX(), event.getY())) return false;
                        activePointer = event.getPointerId(0);
                        downY = event.getY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (activePointer == -1) return true;
                        int pointerIndex = event.findPointerIndex(activePointer);
                        if (pointerIndex < 0) finishTouch();
                        else moveTo(event.getY(pointerIndex));
                        return true;
                    case MotionEvent.ACTION_POINTER_UP:
                    case MotionEvent.ACTION_UP:
                        if (event.getPointerId(event.getActionIndex()) == activePointer) {
                            if (dragging && (event.getFlags() & MotionEvent.FLAG_CANCELED) == 0)
                                moveTo(event.getY(event.getActionIndex()));
                            finishTouch();
                        } else if (action == MotionEvent.ACTION_UP) {
                            finishTouch();
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        finishTouch();
                        return true;
                    default:
                        return true;
                }
            }

            private void moveTo(float y) {
                float delta = downY - y;
                if (!dragging) {
                    if (delta == 0f) return;
                    dragStartProgress = slider.getProgress();
                    dragging = true;
                    if (watcher != null) watcher.onStart();
                    invalidate();
                }
                int next = ControlCenterSliderGeometry.progressAfterDrag(dragStartProgress, delta,
                        getHeight() - 2f * visibleInset(), slider.getMax());
                if (next != slider.getProgress()) slider.setProgress(next, true);
            }

            private void finishTouch() {
                activePointer = -1;
                if (!dragging) return;
                dragging = false;
                if (watcher != null) watcher.onStop();
                invalidate();
            }

            @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(info);
                info.setClassName(android.widget.SeekBar.class.getName());
                info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                        AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT, 0f, 100f,
                        ControlCenterSliderGeometry.percent(slider.getProgress(), slider.getMax())));
                info.setClickable(false);
                info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
                if (!isEnabled()) return;
                info.setScrollable(true);
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
                if (slider.getProgress() < slider.getMax())
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
                if (slider.getProgress() > 0)
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
            }

            @Override public boolean performAccessibilityAction(int action, android.os.Bundle args) {
                boolean forward = action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
                boolean backward = action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
                boolean set = action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId();
                if (forward || backward || set) {
                    if (!isEnabled() || dragging) return false;
                    int current = slider.getProgress(), max = slider.getMax();
                    int next;
                    if (set) {
                        float percent = args == null ? Float.NaN : args.getFloat(
                                AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, Float.NaN);
                        if (!Float.isFinite(percent) || percent < 0f || percent > 100f) return false;
                        next = ControlCenterSliderGeometry.progressAtPercent(percent, max);
                    } else {
                        next = ControlCenterSliderGeometry.progressAfterStep(current, max, forward);
                    }
                    if (next == current) return false;
                    slider.setProgress(next, true);
                    return true;
                }
                return super.performAccessibilityAction(action, args);
            }

            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                if (material == null || getWidth() <= 0 || getHeight() <= 0) return;
                material.setBounds(0, 0, getWidth(), getHeight());
                material.visibleFace(face);
                if (face.isEmpty()) return;
                int save = canvas.save();
                float scale = ControlCenterSliderGeometry.pressedScale(dragging);
                if (scale != 1f) canvas.scale(scale, scale, getWidth() / 2f, getHeight() / 2f);
                material.draw(canvas);
                float top = ControlCenterSliderGeometry.liquidTop(face.top, face.height(),
                        slider.getProgress(), slider.getMax());
                drawLiquid(canvas, top);
                drawIcon(canvas, top);
                drawPercent(canvas, top);
                canvas.restoreToCount(save);
            }

            /** The open liquid level has a subtle highlight only below full. */
            private void drawLiquid(Canvas canvas, float top) {
                if (top >= face.bottom - .5f) return;
                clip.reset();
                clip.addRoundRect(face, material.visibleRadius(), material.visibleRadius(), Path.Direction.CW);
                int save = canvas.save();
                canvas.clipPath(clip);
                liquid.setShader(null);
                liquid.setColor(liquidColor);
                liquid.setAlpha(0xe8);
                canvas.drawRect(face.left, top, face.right, face.bottom, liquid);
                if (top > face.top + .5f) {
                    liquid.setColor(0x66ffffff);
                    canvas.drawRect(face.left, top, face.right, top + 1f, liquid);
                }
                canvas.restoreToCount(save);
            }

            /** 底部居中的太阳/喇叭图标：液面高过它时反白。 */
            private void drawIcon(Canvas canvas, float top) {
                MiStepControlsIcon glyph = volume && slider.getProgress() == 0 && muted != null ? muted : normal;
                float size = Math.min(dp(getContext(), 17f), Math.min(face.width(), face.height()) * .72f);
                float endInset = CapsuleContent.inset(face.height(), face.width(), material.visibleRadius(),
                        dp(getContext(), 3f), glyph.inkWidth(size) * .5f);
                float centerY = CapsuleContent.fitCenter(face.bottom - dp(getContext(), 13f),
                        face.centerY(), face.bottom - endInset, glyph.inkHeight(size) * .5f);
                int color = ControlCenterSliderGeometry.inkAt(top, centerY, 0xffffffff,
                        ControlCenterPalette.surfaceInk(getContext()));
                glyph.drawAt(canvas, face.centerX(), centerY, size, color, false);
            }

            /** 顶部浮显百分比：拖动才出现，底色随液面反色。 */
            private void drawPercent(Canvas canvas, float top) {
                if (!dragging) return;
                ink.setTextSize(dp(getContext(), 11f));
                ink.setTextAlign(Paint.Align.LEFT);
                ink.getTextBounds("100%", 0, 4, percentEnvelope);
                float maxWidth = Math.max(0f, face.width() - 2f * dp(getContext(), 2f));
                if (maxWidth <= 0f || percentEnvelope.isEmpty()) return;
                if (percentEnvelope.width() > maxWidth) {
                    ink.setTextSize(ink.getTextSize() * maxWidth / percentEnvelope.width());
                    ink.getTextBounds("100%", 0, 4, percentEnvelope);
                }
                float endInset = CapsuleContent.inset(face.height(), face.width(), material.visibleRadius(),
                        dp(getContext(), 2f), percentEnvelope.width() * .5f);
                float centerY = CapsuleContent.fitCenter(face.top + dp(getContext(), 15f),
                        face.top + endInset, face.centerY(), percentEnvelope.height() * .5f);
                ink.setColor(ControlCenterSliderGeometry.inkAt(top, centerY, 0xffffffff,
                        HyperOsStyle.textPrimary(getContext())));
                CapsuleLabel.drawInk(canvas, percentLabel, face.centerX(), centerY, ink, percentInk);
            }
        }
    }

    /** 媒体卡片等其它表面沿用的圆角（22dp）。 */
    static int cornerRadius(Context context) {
        return dp(context, ControlCenterGeometry.ISLAND_RADIUS_DP);
    }

    static synchronized void failed(String label, Throwable error) {
        if (failures <= 0) return;
        failures--;
        XposedBridge.log("[Mi Step] OS4 controls " + label + ": " + error);
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
