package com.jiusis.mistep;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/**
 * Original 24-unit symbols for the workspace controls. Every glyph is an open outline
 * drawn with the same round 1.9-unit stroke, so the whole set carries one optical
 * weight; only dots that would vanish at 17dp stay solid.
 */
final class MiStepControlsIcon {
    static final int WIFI = 16, DATA = 17, BLUETOOTH = 18, VPN = 19, PAYMENT = 20,
            SCAN = 21, TRANSIT = 22, VOLUME = 23, MUTE = 24, BRIGHTNESS = 25, DND = 26,
            ROTATION_LOCK = 27, SEARCH = 28;
    /** One weight for every symbol, inside the requested 1.85–2.0 unit band. */
    static final float STROKE = 1.9f;
    private static final Path.Direction CW = Path.Direction.CW;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path stroke = new Path();
    private final Path fill = new Path();
    private final RectF ink = new RectF();

    MiStepControlsIcon(int symbol) {
        paint.setStrokeWidth(STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        fill.setFillType(Path.FillType.EVEN_ODD);
        switch (symbol) {
            case WIFI -> {
                arc(-1f, 4.6f, 25f, 30.6f, 226f, 88f);
                arc(3.6f, 9.2f, 20.4f, 26f, 226f, 88f);
                arc(8.2f, 13.8f, 15.8f, 21.4f, 226f, 88f);
                fill.addCircle(12, 19.4f, 1.35f, CW);
            }
            case DATA -> {
                line(7, 19.6f, 7, 4.4f);
                line(3.9f, 7.5f, 7, 4.4f, 10.1f, 7.5f);
                line(17, 4.4f, 17, 19.6f);
                line(13.9f, 16.5f, 17, 19.6f, 20.1f, 16.5f);
            }
            case BLUETOOTH -> {
                line(12, 3.2f, 12, 20.8f, 17.2f, 16.35f, 6.9f, 7.8f);
                line(6.9f, 16.2f, 17.2f, 7.65f, 12, 3.2f);
            }
            case VPN -> {
                stroke.moveTo(12, 3.2f);
                stroke.cubicTo(14.4f, 4.9f, 17.4f, 5.8f, 19.6f, 6.1f);
                stroke.quadTo(20.4f, 6.2f, 20.4f, 7.1f);
                stroke.lineTo(20.4f, 11.3f);
                stroke.cubicTo(20.4f, 16.1f, 16.6f, 19.4f, 12.25f, 21.4f);
                stroke.quadTo(12, 21.55f, 11.75f, 21.4f);
                stroke.cubicTo(7.4f, 19.4f, 3.6f, 16.1f, 3.6f, 11.3f);
                stroke.lineTo(3.6f, 7.1f);
                stroke.quadTo(3.6f, 6.2f, 4.4f, 6.1f);
                stroke.cubicTo(6.6f, 5.8f, 9.6f, 4.9f, 12, 3.2f);
                stroke.close();
                stroke.addCircle(12, 10.4f, 2.1f, CW);
                line(12, 12.5f, 12, 15.4f);
            }
            case PAYMENT -> {
                roundRect(2.7f, 5.4f, 21.3f, 18.6f, 3.1f);
                line(2.7f, 9.4f, 21.3f, 9.4f);
                line(6.1f, 13.1f, 9.3f, 13.1f);
                line(11.2f, 13.1f, 14.4f, 13.1f);
                line(6.1f, 16.1f, 10.2f, 16.1f);
            }
            case SCAN -> {
                corners(2.9f, 6.9f);
                finder(6.9f, 6.9f);
                finder(12.85f, 6.9f);
                finder(6.9f, 12.85f);
                roundRect(12.85f, 12.85f, 17.6f, 17.6f, .95f);
            }
            case TRANSIT -> {
                roundRect(4.6f, 3.3f, 19.4f, 17.7f, 4.2f);
                roundRect(7.3f, 6.6f, 16.7f, 11.1f, 1.3f);
                fill.addCircle(8.8f, 14.6f, 1.05f, CW);
                fill.addCircle(15.2f, 14.6f, 1.05f, CW);
                line(8.9f, 17.7f, 6.7f, 20.7f);
                line(15.1f, 17.7f, 17.3f, 20.7f);
            }
            case MiStepIconButton.ADD -> {
                line(12, 5.5f, 12, 18.5f);
                line(5.5f, 12, 18.5f, 12);
            }
            case MiStepIconButton.MAIN_LEFT, MiStepIconButton.MAIN_RIGHT -> {
                line(11.5f, 5.3f, 4.8f, 12, 11.5f, 18.7f);
                line(4.8f, 12, 19.2f, 12);
            }
            case MiStepIconButton.EXIT -> {
                line(5.2f, 18.8f, 18.8f, 5.2f);
                line(10.4f, 5.2f, 18.8f, 5.2f, 18.8f, 13.6f);
            }
            case MiStepIconButton.TORCH -> {
                stroke.moveTo(6.8f, 7.2f);
                stroke.lineTo(17.2f, 7.2f);
                stroke.lineTo(14.9f, 12.1f);
                stroke.lineTo(14.9f, 19.9f);
                stroke.quadTo(14.9f, 20.6f, 14.2f, 20.6f);
                stroke.lineTo(9.8f, 20.6f);
                stroke.quadTo(9.1f, 20.6f, 9.1f, 19.9f);
                stroke.lineTo(9.1f, 12.1f);
                stroke.close();
                line(9.1f, 12.1f, 14.9f, 12.1f);
                line(8.4f, 4.6f, 7.3f, 3.5f);
                line(12, 4.1f, 12, 2.7f);
                line(15.6f, 4.6f, 16.7f, 3.5f);
            }
            case MiStepIconButton.RECORD -> {
                roundRect(3f, 6.6f, 15.2f, 17.4f, 2.7f);
                stroke.moveTo(16.3f, 10.5f);
                stroke.lineTo(20.7f, 8.2f);
                stroke.quadTo(21.4f, 7.8f, 21.4f, 8.8f);
                stroke.lineTo(21.4f, 15.2f);
                stroke.quadTo(21.4f, 16.2f, 20.7f, 15.8f);
                stroke.lineTo(16.3f, 13.5f);
                stroke.close();
            }
            case MiStepIconButton.SCREENSHOT -> {
                corners(2.9f, 6.9f);
                stroke.addCircle(12, 12, 3.6f, CW);
            }
            case MiStepIconButton.CLIPBOARD -> {
                roundRect(4.3f, 4.9f, 19.7f, 20.9f, 2.6f);
                roundRect(8.6f, 2.9f, 15.4f, 7.1f, 1.5f);
                line(8.1f, 12, 15.9f, 12);
                line(8.1f, 15.9f, 13.9f, 15.9f);
            }
            case MiStepIconButton.FOLDER -> {
                stroke.moveTo(3.3f, 8.1f);
                stroke.lineTo(3.3f, 6.3f);
                stroke.quadTo(3.3f, 4.8f, 4.8f, 4.8f);
                stroke.lineTo(9.7f, 4.8f);
                stroke.lineTo(12.1f, 8.1f);
                stroke.lineTo(19.2f, 8.1f);
                stroke.quadTo(20.7f, 8.1f, 20.7f, 9.6f);
                stroke.lineTo(20.7f, 17.7f);
                stroke.quadTo(20.7f, 19.2f, 19.2f, 19.2f);
                stroke.lineTo(4.8f, 19.2f);
                stroke.quadTo(3.3f, 19.2f, 3.3f, 17.7f);
                stroke.close();
            }
            case MiStepIconButton.SETTINGS -> {
                gear();
                stroke.addCircle(12, 12, 3f, CW);
            }
            case MiStepIconButton.TOOLS -> {
                roundRect(4.3f, 4.3f, 10.1f, 10.1f, 1.5f);
                roundRect(13.9f, 4.3f, 19.7f, 10.1f, 1.5f);
                roundRect(4.3f, 13.9f, 10.1f, 19.7f, 1.5f);
                roundRect(13.9f, 13.9f, 19.7f, 19.7f, 1.5f);
            }
            case VOLUME, MUTE -> {
                stroke.moveTo(4.5f, 8.8f);
                stroke.lineTo(7.1f, 8.8f);
                stroke.lineTo(11.4f, 4.9f);
                stroke.lineTo(11.4f, 19.1f);
                stroke.lineTo(7.1f, 15.2f);
                stroke.lineTo(4.5f, 15.2f);
                stroke.close();
                if (symbol == MUTE) {
                    line(15.4f, 9.9f, 20.2f, 14.7f);
                    line(20.2f, 9.9f, 15.4f, 14.7f);
                } else {
                    arc(10.4f, 8.6f, 17.4f, 15.4f, -50, 100);
                    arc(8.6f, 6f, 21.4f, 18f, -47, 94);
                }
            }
            case BRIGHTNESS -> {
                stroke.addCircle(12, 12, 4.6f, CW);
                for (int i = 0; i < 8; i++) {
                    double angle = i * Math.PI / 4;
                    float dx = (float) Math.cos(angle);
                    float dy = (float) Math.sin(angle);
                    line(12 + dx * 7.4f, 12 + dy * 7.4f, 12 + dx * 9.9f, 12 + dy * 9.9f);
                }
            }
            case DND -> {
                // 月牙：勿扰模式的通用符号，只留轮廓。
                stroke.moveTo(13.35f, 3.4f);
                stroke.cubicTo(7.85f, 4.9f, 5.25f, 11.1f, 8.65f, 16.3f);
                stroke.cubicTo(11.35f, 20.3f, 16.45f, 20.6f, 18.75f, 16.7f);
                stroke.cubicTo(13.45f, 17.4f, 10.05f, 11.3f, 13.35f, 3.4f);
                stroke.close();
            }
            case ROTATION_LOCK -> {
                // 竖立机身 + 挂锁：方向锁定。
                roundRect(7.4f, 3.4f, 16.6f, 20.6f, 2.6f);
                roundRect(10.2f, 13.4f, 13.8f, 17.2f, .9f);
                arc(10.5f, 11.2f, 13.5f, 14.2f, 180f, 180f);
            }
            case SEARCH -> {
                stroke.addCircle(9.6f, 9.6f, 6.6f, CW);
                line(14.4f, 14.4f, 20.4f, 20.4f);
            }
            case MiStepIconButton.WORDS -> {
                line(6, 5, 18, 5);
                line(12, 5, 12, 14.5f);
                line(9, 14.5f, 15, 14.5f);
                line(5, 19.5f, 8, 19.5f);
                line(11, 19.5f, 14, 19.5f);
                line(17, 19.5f, 20, 19.5f);
            }
            case MiStepIconButton.CLOSE -> {
                line(6, 6, 18, 18);
                line(18, 6, 6, 18);
            }
            default -> throw new IllegalArgumentException("Unknown controls icon " + symbol);
        }
        ink.set(24f, 24f, 0f, 0f);
        includeInk(stroke, STROKE * .5f);
        if (!fill.isEmpty()) includeInk(fill, 0f);
    }

    private void includeInk(Path path, float outset) {
        // Path.computeBounds also counts off-curve handles. Use points on the silhouette.
        float[] points = path.approximate(.04f);
        for (int i = 0; i < points.length; i += 3) {
            float x = points[i + 1], y = points[i + 2];
            ink.left = Math.min(ink.left, x - outset);
            ink.top = Math.min(ink.top, y - outset);
            ink.right = Math.max(ink.right, x + outset);
            ink.bottom = Math.max(ink.bottom, y + outset);
        }
    }

    float inkWidth(float size) { return (ink.right - ink.left) * size / 24f; }

    float inkHeight(float size) { return (ink.bottom - ink.top) * size / 24f; }

    void drawCentered(Canvas canvas, int width, int height, float preferredSize, int color,
            boolean mirrored) {
        drawAt(canvas, width * .5f, height * .5f, Math.min(preferredSize, Math.min(width, height)),
                color, mirrored);
    }

    void drawAt(Canvas canvas, float centerX, float centerY, float size, int color, boolean mirrored) {
        if (size <= 0f) return;
        float unit = size / 24f;
        float left = mirrored ? 24f - ink.right : ink.left;
        float right = mirrored ? 24f - ink.left : ink.right;
        int save = canvas.save();
        canvas.translate(CapsuleContent.center(centerX, left * unit, right * unit),
                CapsuleContent.center(centerY, ink.top * unit, ink.bottom * unit));
        canvas.scale(unit, unit);
        if (mirrored) canvas.scale(-1, 1, 12, 12);
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawPath(stroke, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawPath(fill, paint);
        canvas.restoreToCount(save);
    }

    private void roundRect(float left, float top, float right, float bottom, float radius) {
        stroke.addRoundRect(new RectF(left, top, right, bottom), radius, radius, CW);
    }

    private void gear() {
        int vertices = 32;
        float[] x = new float[vertices];
        float[] y = new float[vertices];
        for (int i = 0; i < vertices; i++) {
            double angle = (i - .5) * Math.PI / 16 - Math.PI / 2;
            float radius = i % 4 < 2 ? 9.6f : 6.3f;
            x[i] = 12 + (float) Math.cos(angle) * radius;
            y[i] = 12 + (float) Math.sin(angle) * radius;
        }
        float rounding = .23f;
        for (int i = 0; i < vertices; i++) {
            int before = (i + vertices - 1) % vertices;
            int after = (i + 1) % vertices;
            float startX = x[i] + (x[before] - x[i]) * rounding;
            float startY = y[i] + (y[before] - y[i]) * rounding;
            if (i == 0) stroke.moveTo(startX, startY); else stroke.lineTo(startX, startY);
            stroke.quadTo(x[i], y[i], x[i] + (x[after] - x[i]) * rounding,
                    y[i] + (y[after] - y[i]) * rounding);
        }
        stroke.close();
    }

    private void finder(float left, float top) {
        roundRect(left, top, left + 4.75f, top + 4.75f, .8f);
    }

    private void arc(float left, float top, float right, float bottom, float start, float sweep) {
        stroke.arcTo(new RectF(left, top, right, bottom), start, sweep, true);
    }

    private void line(float... points) {
        stroke.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) stroke.lineTo(points[i], points[i + 1]);
    }

    private void corners(float edge, float reach) {
        float far = 24 - edge;
        float inner = 24 - reach;
        float radius = 2.3f;
        stroke.moveTo(edge, reach);
        stroke.lineTo(edge, edge + radius);
        stroke.quadTo(edge, edge, edge + radius, edge);
        stroke.lineTo(reach, edge);
        stroke.moveTo(inner, edge);
        stroke.lineTo(far - radius, edge);
        stroke.quadTo(far, edge, far, edge + radius);
        stroke.lineTo(far, reach);
        stroke.moveTo(far, inner);
        stroke.lineTo(far, far - radius);
        stroke.quadTo(far, far, far - radius, far);
        stroke.lineTo(inner, far);
        stroke.moveTo(reach, far);
        stroke.lineTo(edge + radius, far);
        stroke.quadTo(edge, far, edge, far - radius);
        stroke.lineTo(edge, inner);
    }
}
