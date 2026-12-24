package com.jiusis.mistep;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.text.Layout;
import android.text.Spanned;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.TextView;
import java.text.Bidi;

/** Native label. Single-line optical offsets only affect ink, not hit geometry. */
final class CapsuleLabel extends TextView {
    private final Rect ink = new Rect();
    private final float cornerDp, clearanceDp;
    private Layout alignedLayout;
    private int alignedWidth, alignedHeight, alignedBaseline, alignedGravity, alignedLeft, alignedRight;
    private float dx, dy;

    CapsuleLabel(Context context, float cornerDp, float clearanceDp) {
        super(context);
        this.cornerDp = cornerDp;
        this.clearanceDp = clearanceDp;
        setGravity(Gravity.CENTER);
        setSingleLine(true);
        setHorizontallyScrolling(false);
        setIncludeFontPadding(false);
        setEllipsize(TextUtils.TruncateAt.END);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        float density = getResources().getDisplayMetrics().density;
        int width = MeasureSpec.getSize(widthSpec);
        int height = MeasureSpec.getSize(heightSpec);
        float halfBand = (getPaint().descent() - getPaint().ascent()) * .5f;
        float clearance = clearanceDp * density;
        float inset = MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY && width > 0
                ? CapsuleContent.inset(width, height, cornerDp * density, clearance, halfBand)
                : clearance;
        int pad = (int) Math.ceil(inset);
        if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED)
            pad = Math.min(pad, Math.max(0, (width - 1) / 4));
        if (getPaddingLeft() != pad || getPaddingRight() != pad)
            setPadding(pad, getPaddingTop(), pad, getPaddingBottom());
        super.onMeasure(widthSpec, heightSpec);
        alignedLayout = null;
    }

    @Override protected void onDraw(Canvas canvas) {
        Layout layout = getLayout();
        if (layout != null && layout.getLineCount() == 1 && getScrollX() == 0) {
            int baseline = getBaseline();
            int gravity = Gravity.getAbsoluteGravity(getGravity(), getLayoutDirection());
            int left = getCompoundPaddingLeft(), right = getWidth() - getCompoundPaddingRight();
            if (layout != alignedLayout || getWidth() != alignedWidth || getHeight() != alignedHeight
                    || baseline != alignedBaseline || gravity != alignedGravity
                    || left != alignedLeft || right != alignedRight) {
                alignedLayout = layout;
                alignedWidth = getWidth();
                alignedHeight = getHeight();
                alignedBaseline = baseline;
                alignedGravity = gravity;
                alignedLeft = left;
                alignedRight = right;
                align(layout, baseline, gravity, left, right);
            }
            if (dx != 0f || dy != 0f) {
                int save = canvas.save();
                canvas.translate(dx, dy);
                super.onDraw(canvas);
                canvas.restoreToCount(save);
                return;
            }
        }
        super.onDraw(canvas);
    }

    @Override protected void onTextChanged(CharSequence text, int start, int before, int count) {
        super.onTextChanged(text, start, before, count);
        alignedLayout = null;
    }

    private void align(Layout layout, int baseline, int gravity, int left, int right) {
        dx = dy = 0f;
        CharSequence shown = layout.getText();
        int end = layout.getLineVisibleEnd(0);
        if (end <= 0) return;
        getPaint().getTextBounds(shown, 0, end, ink);
        if (ink.isEmpty()) return;
        float limit = getPaint().getTextSize() * .19f;
        if ((gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.CENTER_VERTICAL)
            dy = CapsuleContent.boundedShift(getHeight() * .5f, baseline + ink.top,
                    baseline + ink.bottom, 0f, getHeight(), limit);
        // The native layout owns shaping and directional placement for styled or bidi runs.
        if (shown instanceof Spanned || layout.getParagraphDirection(0) < 0) return;
        char[] line = new char[end];
        TextUtils.getChars(shown, 0, end, line, 0);
        if (Bidi.requiresBidi(line, 0, end)) return;
        float first = left + layout.getLineLeft(0) + ink.left;
        float last = left + layout.getLineLeft(0) + ink.right;
        float half = (last - first) * .5f;
        float target = switch (gravity & Gravity.HORIZONTAL_GRAVITY_MASK) {
            case Gravity.LEFT -> left + half;
            case Gravity.RIGHT -> right - half;
            default -> (left + right) * .5f;
        };
        dx = CapsuleContent.boundedShift(target, first, last, left, right, limit);
    }

    static void drawInk(Canvas canvas, String text, float x, float y, Paint paint, Rect ink) {
        paint.setTextAlign(Paint.Align.LEFT);
        paint.getTextBounds(text, 0, text.length(), ink);
        if (!ink.isEmpty()) canvas.drawText(text, CapsuleContent.center(x, ink.left, ink.right),
                CapsuleContent.center(y, ink.top, ink.bottom), paint);
    }
}
