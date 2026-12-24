package com.jiusis.mistep;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.icu.text.BreakIterator;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Locale;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Selects parts of user-provided text and lifts them as ordinary Android text. */
final class MiStepWordPicker extends LinearLayout {
    private static final int MAX_CHIPS = 600;
    private record Range(int start, int end) {}

    private final String source;
    private final BiPredicate<View, String> drag;
    private final ArrayList<Range> ranges = new ArrayList<>();
    private final BitSet selected = new BitSet();
    private final BitSet beforeSlide = new BitSet();
    private final Flow words;
    private final TextView selectAll;
    private final TextView mode;
    private final TextView copy;
    private final TextView title;
    private final MiStepIconButton closeButton;
    private final int slop;
    private Window fittedWindow;
    private boolean characters, sliding, slideAdds;
    private float downX, downY;
    private int slideEnd;

    MiStepWordPicker(Context context, String text, BiPredicate<View, String> drag,
            Consumer<String> onCopy, Runnable close) {
        this(context, text, drag, onCopy, close, true);
    }

    MiStepWordPicker(Context context, String text, BiPredicate<View, String> drag,
            Consumer<String> onCopy, Runnable close, boolean ownSurface) {
        super(context);
        this.source = text;
        this.drag = drag;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        setOrientation(VERTICAL);
        setForceDarkAllowed(false);
        if (ownSurface) {
            setBackground(MiStepControlSurface.panel(this, null));
            setPadding(dp(14), dp(10), dp(14), dp(12));
        }

        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        View symbol = new View(context) {
            private final MiStepControlsIcon glyph = new MiStepControlsIcon(MiStepIconButton.WORDS);
            @Override protected void onDraw(Canvas canvas) {
                glyph.drawCentered(canvas, getWidth(), getHeight(), dp(19),
                        ControlCenterPalette.surfaceInk(getContext()), false);
            }
        };
        symbol.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(symbol, new LayoutParams(dp(30), dp(42)));
        title = label("大爆炸", 19, 2f);
        title.setAutoSizeTextTypeUniformWithConfiguration(12, 19, 1, TypedValue.COMPLEX_UNIT_SP);
        title.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        title.setAccessibilityHeading(true);
        header.addView(title, new LayoutParams(0, dp(44), 1f));
        closeButton = new MiStepIconButton(context, MiStepIconButton.CLOSE, "关闭大爆炸", true);
        closeButton.setTooltipText("关闭大爆炸");
        closeButton.setOnClickListener(view -> close.run());
        header.addView(closeButton, new LayoutParams(dp(44), dp(44)));
        addView(header, new LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(context) {
            private float x, y;

            @Override public boolean onInterceptTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    x = event.getX();
                    y = event.getY();
                } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE
                        && Math.abs(event.getX() - x) > Math.abs(event.getY() - y)) {
                    return false;
                }
                return super.onInterceptTouchEvent(event);
            }
        };
        scroll.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, dp(6), 0, dp(8));
        words = new Flow(context);
        scroll.addView(words, new ScrollView.LayoutParams(-1, -2));
        addView(scroll, new LayoutParams(-1, 0, 1f));

        LinearLayout actions = new LinearLayout(context);
        actions.setPadding(0, dp(5), 0, 0);
        selectAll = action(actions, "全选", () -> {
            boolean all = selected.cardinality() == ranges.size();
            selected.set(0, ranges.size(), !all);
            refresh();
        });
        mode = action(actions, "拆字", () -> {
            characters = !characters;
            segment();
        });
        copy = action(actions, "复制", () -> onCopy.accept(selection()));
        addView(actions, new LayoutParams(-1, -2));
        segment();
        applyInk();
    }

    static MiStepWordPicker forWindow(Context context, String text, BooleanSupplier ready,
            Runnable onDragStart, Consumer<Boolean> onDragEnd, Runnable close) {
        MiStepWordPicker picker = new MiStepWordPicker(context, text,
                (view, selection) -> {
                    if (!ready.getAsBoolean()) return false;
                    ClipData clip = ClipData.newPlainText("Mi Step", selection);
                    boolean started = view.startDragAndDrop(clip, new DragShadowBuilder(view),
                            MiStepContentDrag.LOCAL, DRAG_FLAG_GLOBAL);
                    if (started && onDragStart != null) onDragStart.run();
                    return started;
                },
                selection -> {
                    if (ready.getAsBoolean()) copyText(context, selection);
                }, close);
        picker.setOnDragListener((view, event) -> {
            if (event.getAction() == DragEvent.ACTION_DRAG_ENDED) {
                if (onDragEnd != null) onDragEnd.accept(event.getResult());
            }
            return event.getAction() != DragEvent.ACTION_DROP;
        });
        return picker;
    }

    static void show(android.app.Activity activity, String text, BooleanSupplier ready) {
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Material_Dialog_NoActionBar);
        MiStepWordPicker picker = forWindow(dialog.getContext(), text, ready,
                null, null, dialog::dismiss);
        dialog.setContentView(picker);
        fitWindow(dialog.getWindow(), picker);
        dialog.show();
    }

    static void fitWindow(Window window, MiStepWordPicker picker) {
        picker.fittedWindow = window;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.CENTER);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        picker.resizeWindow();
    }

    private void resizeWindow() {
        if (fittedWindow == null) return;
        Context context = getContext();
        fittedWindow.setLayout(MiStepCenteredPopup.width(context, 420),
                MiStepCenteredPopup.height(context, 400));
    }

    private void segment() {
        BitSet offsets = new BitSet();
        for (int index = selected.nextSetBit(0); index >= 0; index = selected.nextSetBit(index + 1)) {
            Range range = ranges.get(index);
            offsets.set(range.start(), range.end());
        }
        selected.clear();
        ranges.clear();
        words.removeAllViews();
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        BreakIterator iterator = characters
                ? BreakIterator.getCharacterInstance(locale) : BreakIterator.getWordInstance(locale);
        iterator.setText(source);
        int start = iterator.first();
        for (int end = iterator.next(); end != BreakIterator.DONE; start = end, end = iterator.next()) {
            if (ranges.size() + 1 >= MAX_CHIPS) {
                ranges.add(new Range(start, source.length()));
                break;
            }
            if (!source.substring(start, end).isBlank()) ranges.add(new Range(start, end));
        }
        for (int index = 0; index < ranges.size(); index++) {
            Range span = ranges.get(index);
            int overlap = offsets.nextSetBit(span.start());
            if (overlap >= 0 && overlap < span.end()) selected.set(index);
            addChip(index, source.substring(span.start(), span.end()));
        }
        refresh();
    }

    private void addChip(int index, String text) {
        TextView chip = label(text, 14, 9f);
        chip.setSingleLine(false);
        chip.setMaxLines(2);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setMinWidth(dp(32));
        chip.setMinHeight(dp(36));
        chip.setPadding(0, dp(3), 0, dp(3));
        styleChip(chip);
        chip.setOnClickListener(view -> {
            selected.flip(index);
            refresh();
        });
        chip.setOnLongClickListener(view -> drag.test(view, selected.get(index) ? selection() : text));
        chip.setOnTouchListener((view, event) -> selectByTouch(view, event, index));
        words.addView(chip, new ViewGroup.LayoutParams(-2, -2));
    }

    private boolean selectByTouch(View chip, MotionEvent event, int index) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = event.getX();
                downY = event.getY();
                sliding = false;
            }
            case MotionEvent.ACTION_MOVE -> {
                float dx = Math.abs(event.getX() - downX);
                float dy = Math.abs(event.getY() - downY);
                if (!sliding && dx > Math.max(slop, dy)) {
                    sliding = true;
                    slideAdds = !selected.get(index);
                    slideEnd = -1;
                    beforeSlide.clear();
                    beforeSlide.or(selected);
                    chip.cancelLongPress();
                    chip.setPressed(false);
                    words.requestDisallowInterceptTouchEvent(true);
                }
                if (sliding) {
                    int end = words.indexAt(chip.getLeft() + event.getX(), chip.getTop() + event.getY());
                    if (end >= 0 && end != slideEnd) {
                        slideEnd = end;
                        selected.clear();
                        selected.or(beforeSlide);
                        selected.set(Math.min(index, end), Math.max(index, end) + 1, slideAdds);
                        refresh();
                    }
                    return true;
                }
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                if (!sliding) return false;
                sliding = false;
                words.requestDisallowInterceptTouchEvent(false);
                return true;
            }
            default -> {}
        }
        return false;
    }

    private String selection() {
        if (selected.cardinality() == ranges.size()) return source;
        StringBuilder result = new StringBuilder();
        int previous = -2, end = 0;
        for (int index = selected.nextSetBit(0); index >= 0; index = selected.nextSetBit(index + 1)) {
            Range range = ranges.get(index);
            int start = index == previous + 1 ? end : range.start();
            result.append(source, start, range.end());
            previous = index;
            end = range.end();
        }
        return result.toString();
    }

    private void refresh() {
        selectAll.setText(selected.cardinality() == ranges.size() ? "取消全选" : "全选");
        mode.setText(characters ? "分词" : "拆字");
        copy.setEnabled(!selected.isEmpty());
        copy.setAlpha(copy.isEnabled() ? 1f : .5f);
        for (int index = 0; index < words.getChildCount(); index++) {
            TextView chip = (TextView) words.getChildAt(index);
            boolean picked = selected.get(index);
            if (chip.isSelected() == picked) continue;
            chip.setSelected(picked);
            colorChip(chip);
        }
    }

    private void styleChip(TextView chip) {
        chip.setBackground(MiStepControlSurface.selectableKey(getContext(), 8f, false));
        colorChip(chip);
    }

    private void colorChip(TextView chip) {
        chip.setTextColor(chip.isSelected() ? ControlCenterPalette.selectedInk(getContext())
                : ControlCenterPalette.surfaceInk(getContext()));
    }

    private TextView action(LinearLayout row, String text, Runnable run) {
        TextView button = label(text, 13, 6f);
        button.setAutoSizeTextTypeUniformWithConfiguration(9, 13, 1, TypedValue.COMPLEX_UNIT_SP);
        button.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        button.setOnClickListener(view -> run.run());
        LayoutParams cell = new LayoutParams(0, dp(44), 1);
        if (row.getChildCount() > 0) cell.setMarginStart(dp(6));
        row.addView(button, cell);
        return button;
    }

    private TextView label(String text, int size, float clearance) {
        TextView view = new CapsuleLabel(getContext(), 8f, clearance);
        view.setTextSize(size);
        view.setText(text);
        return view;
    }

    private void applyInk() {
        Context context = getContext();
        int ink = ControlCenterPalette.surfaceInk(context);
        title.setTextColor(ink);
        closeButton.setTint(ink);
        for (TextView button : new TextView[]{selectAll, mode, copy}) {
            boolean primary = button == copy;
            button.setTextColor(primary ? ControlCenterPalette.selectedInk(context) : ink);
            button.setBackground(MiStepControlSurface.key(context, 13,
                    primary ? MiStepControlSurface.Tone.ACTIVE : MiStepControlSurface.Tone.INACTIVE));
        }
    }

    @Override protected void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        resizeWindow();
        applyInk();
        for (int index = 0; index < words.getChildCount(); index++)
            styleChip((TextView) words.getChildAt(index));
    }

    private static void copyText(Context context, String text) {
        ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
        if (clipboard == null || text.isEmpty()) return;
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText("Mi Step", text));
            Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show();
        } catch (RuntimeException blocked) {
            Toast.makeText(context, "复制失败", Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private static final class Flow extends ViewGroup {
        private final int gap;

        Flow(Context context) {
            super(context);
            gap = Math.round(5 * getResources().getDisplayMetrics().density);
        }

        @Override protected void onMeasure(int width, int height) {
            int available = MeasureSpec.getSize(width);
            int childWidth = MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST);
            int childHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            for (int index = 0; index < getChildCount(); index++)
                getChildAt(index).measure(childWidth, childHeight);
            setMeasuredDimension(available, resolveSize(place(available, false), height));
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            place(right - left, true);
        }

        private int place(int width, boolean layout) {
            int x = 0, y = 0, row = 0;
            boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            for (int index = 0; index < getChildCount(); index++) {
                View chip = getChildAt(index);
                int w = chip.getMeasuredWidth(), h = chip.getMeasuredHeight();
                if (x > 0 && x + w > width) {
                    x = 0;
                    y += row + gap;
                    row = 0;
                }
                if (layout) {
                    int left = rtl ? width - x - w : x;
                    chip.layout(left, y, left + w, y + h);
                }
                x += w + gap;
                row = Math.max(row, h);
            }
            return y + row;
        }

        int indexAt(float x, float y) {
            int nearest = -1;
            float distance = Float.MAX_VALUE;
            for (int index = 0; index < getChildCount(); index++) {
                View chip = getChildAt(index);
                if (y < chip.getTop() - gap || y > chip.getBottom()) continue;
                float delta = Math.max(0, Math.max(chip.getLeft() - x, x - chip.getRight()));
                if (delta < distance) {
                    nearest = index;
                    distance = delta;
                }
            }
            return nearest;
        }
    }
}
