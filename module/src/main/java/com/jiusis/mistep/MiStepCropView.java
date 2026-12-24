package com.jiusis.mistep;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;

/** 框选页的画布：显示截图、暗化外部、可拖动四角/四边调整选区。 */
final class MiStepCropView extends View {
    private final Bitmap bitmap;
    private final Paint dim = new Paint();
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect image = new Rect();
    private final int minSide;
    // 选区使用图片内部坐标，留白不参与拖动和像素换算。
    private int[] selection;
    private int dragging;
    private float lastX, lastY;

    MiStepCropView(Context context, Bitmap bitmap) {
        super(context);
        this.bitmap = bitmap;
        minSide = Math.round(48 * getResources().getDisplayMetrics().density);
        dim.setColor(0x99000000);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(Math.max(2f, getResources().getDisplayMetrics().density * 2f));
        border.setColor(0xff2f86ff);
        handle.setColor(0xffffffff);
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (bitmap == null || bitmap.isRecycled() || width <= 0 || height <= 0) {
            image.setEmpty();
            selection = null;
            return;
        }
        float scale = Math.min(width / (float) bitmap.getWidth(), height / (float) bitmap.getHeight());
        int shownWidth = Math.max(1, Math.round(bitmap.getWidth() * scale));
        int shownHeight = Math.max(1, Math.round(bitmap.getHeight() * scale));
        int left = (width - shownWidth) / 2, top = (height - shownHeight) / 2;
        image.set(left, top, left + shownWidth, top + shownHeight);
        selection = MiStepCropPolicy.clamp(new int[]{shownWidth / 10, shownHeight / 10,
                shownWidth - shownWidth / 10, shownHeight - shownHeight / 10},
                shownWidth, shownHeight, minSelectionSide());
    }

    private int minSelectionSide() {
        return Math.max(1, Math.min(minSide, Math.min(image.width(), image.height())));
    }

    @Override protected void onDraw(Canvas canvas) {
        if (bitmap == null || bitmap.isRecycled() || selection == null) return;
        int left = image.left + selection[0], top = image.top + selection[1];
        int right = image.left + selection[2], bottom = image.top + selection[3];
        canvas.drawBitmap(bitmap, null, image, null);
        canvas.drawRect(0, 0, getWidth(), top, dim);
        canvas.drawRect(0, bottom, getWidth(), getHeight(), dim);
        canvas.drawRect(0, top, left, bottom, dim);
        canvas.drawRect(right, top, getWidth(), bottom, dim);
        canvas.drawRect(left, top, right, bottom, border);
        float radius = Math.max(6f, getResources().getDisplayMetrics().density * 6f);
        canvas.drawCircle(left, top, radius, handle);
        canvas.drawCircle(right, top, radius, handle);
        canvas.drawCircle(right, bottom, radius, handle);
        canvas.drawCircle(left, bottom, radius, handle);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        float tolerance = 28 * getResources().getDisplayMetrics().density;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                dragging = MiStepCropPolicy.handleAt(selection, event.getX() - image.left,
                        event.getY() - image.top, Math.round(tolerance));
                lastX = event.getX();
                lastY = event.getY();
                return dragging != MiStepCropPolicy.NONE;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (dragging == MiStepCropPolicy.NONE) return false;
                int[] next = MiStepCropPolicy.drag(selection, dragging,
                        event.getX() - lastX, event.getY() - lastY,
                        image.width(), image.height(), minSelectionSide());
                lastX = event.getX();
                lastY = event.getY();
                if (next != null && !java.util.Arrays.equals(next, selection)) {
                    selection = next;
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = MiStepCropPolicy.NONE;
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    /** 视图坐标选区。 */
    int[] selection() {
        return selection == null ? null : new int[]{image.left + selection[0], image.top + selection[1],
                image.left + selection[2], image.top + selection[3]};
    }

    /** 选区对应的位图像素矩形。 */
    int[] pixelSelection() {
        if (selection == null || bitmap == null || bitmap.isRecycled()) return null;
        float[] ratio = MiStepCropPolicy.ratio(selection, image.width(), image.height());
        return MiStepCropPolicy.toPixels(ratio, bitmap.getWidth(), bitmap.getHeight());
    }
}
