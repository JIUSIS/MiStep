"""Measure every production controls symbol in its own 24-unit design box.

The fake graphics stack records path geometry (including curve control points and
sampled arcs) so this suite can prove one optical weight, one centring tolerance and
the absence of large solid shapes without a device or a renderer.
"""
from pathlib import Path
import os
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
src = root / "module/src/main/java/com/jiusis/mistep"
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)

files = {
    "android/graphics/RectF.java": """package android.graphics;
public class RectF {
    public float left, top, right, bottom;
    public RectF() {}
    public RectF(float l, float t, float r, float b) { set(l, t, r, b); }
    public void set(float l, float t, float r, float b) { left = l; top = t; right = r; bottom = b; }
}""",
    "android/graphics/Path.java": """package android.graphics;
import java.util.ArrayList;
import java.util.List;

public class Path {
    public enum Direction { CW, CCW }
    public enum FillType { WINDING, EVEN_ODD }
    public static final List<Path> ALL = new ArrayList<>();
    public int commands;
    public float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE;
    public float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
    public Paint.Style drawn;   // set by Canvas.drawPath
    public Path() { ALL.add(this); }
    public void reset() {
        commands = 0;
        minX = minY = Float.MAX_VALUE;
        maxX = maxY = -Float.MAX_VALUE;
        drawn = null;
    }
    public boolean empty() { return commands == 0; }
    public boolean isEmpty() { return empty(); }
    public float[] approximate(float error) {
        return new float[]{0, minX, minY, 1, maxX, maxY};
    }
    private void point(float x, float y) {
        commands++;
        minX = Math.min(minX, x); maxX = Math.max(maxX, x);
        minY = Math.min(minY, y); maxY = Math.max(maxY, y);
    }
    public void setFillType(FillType type) {}
    public void moveTo(float x, float y) { point(x, y); }
    public void lineTo(float x, float y) { point(x, y); }
    public void quadTo(float x1, float y1, float x2, float y2) { point(x1, y1); point(x2, y2); }
    public void cubicTo(float x1, float y1, float x2, float y2, float x3, float y3) {
        point(x1, y1); point(x2, y2); point(x3, y3);
    }
    public void close() {}
    public void addCircle(float x, float y, float radius, Direction direction) {
        point(x - radius, y - radius); point(x + radius, y + radius);
    }
    public void addRoundRect(RectF bounds, float rx, float ry, Direction direction) {
        point(bounds.left, bounds.top); point(bounds.right, bounds.bottom);
    }
    /** Sampled, so an arc's real extent rather than its oval bounds the glyph. */
    public void arcTo(RectF oval, float startAngle, float sweepAngle, boolean forceMoveTo) {
        float cx = (oval.left + oval.right) / 2f, cy = (oval.top + oval.bottom) / 2f;
        float rx = (oval.right - oval.left) / 2f, ry = (oval.bottom - oval.top) / 2f;
        int steps = 360;
        for (int i = 0; i <= steps; i++) {
            double angle = Math.toRadians(startAngle + sweepAngle * i / steps);
            point((float) (cx + rx * Math.cos(angle)), (float) (cy + ry * Math.sin(angle)));
        }
    }
}""",
    "android/graphics/Paint.java": """package android.graphics;
public class Paint {
    public enum Cap { BUTT, ROUND, SQUARE }
    public enum Join { MITER, ROUND, BEVEL }
    public enum Style { FILL, STROKE, FILL_AND_STROKE }
    public static final int ANTI_ALIAS_FLAG = 1;
    public static final java.util.List<Float> WIDTHS = new java.util.ArrayList<>();
    private float width = 1f;
    private Style style = Style.FILL;
    public Paint() {}
    public Paint(int flags) {}
    public void setStrokeWidth(float value) { width = value; WIDTHS.add(value); }
    public void setStrokeCap(Cap value) {}
    public void setStrokeJoin(Join value) {}
    public void setColor(int value) {}
    public void setStyle(Style value) { style = value; }
    public Style getStyle() { return style; }
}""",
    "android/graphics/Canvas.java": """package android.graphics;
public class Canvas {
    public int saves;
    public float x, y;
    public int save() { return ++saves; }
    public void translate(float x, float y) { this.x=x; this.y=y; }
    public void scale(float x, float y) {}
    public void scale(float x, float y, float px, float py) {}
    public void drawPath(Path path, Paint paint) { path.drawn = paint.getStyle(); }
    public void restoreToCount(int count) {}
}""",
    # The production switch labels its toolbar symbols with these constant names.
    "com/jiusis/mistep/MiStepIconButton.java": """package com.jiusis.mistep;

final class MiStepIconButton {
    static final int SETTINGS = 0, EXIT = 1, MAIN_LEFT = 2, MAIN_RIGHT = 3, CLIPBOARD = 4,
            TORCH = 5, SCREENSHOT = 6, RECORD = 7, CLEAR = 8, DELETE = 9, CLOSE = 10,
            TOOLS = 11, PORTRAIT_TASK = 12, FOLDER = 13, WORDS = 14, ADD = 15;
}""",
    "com/jiusis/mistep/ControlsIconOptics.java": r"""package com.jiusis.mistep;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

public class ControlsIconOptics {
    private static int checks;

    private static void check(boolean value, String why) {
        checks++;
        if (!value) throw new AssertionError(why);
    }

    /** Outline weight, hollow body, optical centre and margin. */
    private static final int[] GLYPHS = {MiStepControlsIcon.WIFI, MiStepControlsIcon.DATA,
            MiStepControlsIcon.BLUETOOTH, MiStepControlsIcon.VPN, MiStepControlsIcon.PAYMENT,
            MiStepControlsIcon.SCAN, MiStepControlsIcon.TRANSIT, MiStepControlsIcon.VOLUME,
            MiStepControlsIcon.MUTE, MiStepControlsIcon.BRIGHTNESS, MiStepControlsIcon.DND,
            MiStepControlsIcon.ROTATION_LOCK, MiStepIconButton.SETTINGS,
            MiStepIconButton.TOOLS, MiStepIconButton.CLIPBOARD, MiStepIconButton.TORCH,
            MiStepIconButton.RECORD, MiStepIconButton.SCREENSHOT, MiStepIconButton.EXIT,
            MiStepIconButton.MAIN_LEFT, MiStepIconButton.MAIN_RIGHT, MiStepIconButton.ADD,
            MiStepControlsIcon.SEARCH, MiStepIconButton.CLOSE};

    /** Symbols that used to be large solid blocks; they must stay pure outline. */
    private static final int[] OUTLINE_ONLY = {MiStepControlsIcon.VPN, MiStepControlsIcon.PAYMENT,
            MiStepControlsIcon.DATA, MiStepControlsIcon.VOLUME, MiStepControlsIcon.MUTE,
            MiStepControlsIcon.SCAN, MiStepIconButton.TORCH, MiStepIconButton.RECORD,
            MiStepIconButton.CLIPBOARD, MiStepIconButton.SETTINGS, MiStepIconButton.TOOLS,
            MiStepControlsIcon.DND, MiStepControlsIcon.ROTATION_LOCK};

    public static void main(String[] args) {
        check(MiStepControlsIcon.STROKE >= 1.85f && MiStepControlsIcon.STROKE <= 2.0f,
                "declared stroke sits inside the 1.85-2.0 band");
        for (int symbol : GLYPHS) inspect(symbol);
        for (int symbol : GLYPHS) inspectPlacement(symbol);
        for (int symbol : OUTLINE_ONLY)
            check(!solidShape(symbol), "symbol " + symbol + " still has a solid block");
        check(solidShape(MiStepControlsIcon.WIFI), "the Wi-Fi base dot stays a solid detail");
        check(solidShape(MiStepControlsIcon.TRANSIT), "the carriage keeps only small solid wheels");
        System.out.println("Controls icon optics checks=" + checks + " passed");
    }

    private static boolean solidShape(int symbol) {
        draw(symbol);
        for (Path shape : Path.ALL)
            if (shape.drawn == Paint.Style.FILL && !shape.empty()) return true;
        return false;
    }

    private static void inspectPlacement(int symbol) {
        for (Path shape : Path.ALL) shape.reset();
        MiStepControlsIcon icon = new MiStepControlsIcon(symbol);
        Path stroke = Path.ALL.get(Path.ALL.size() - 2), fill = Path.ALL.get(Path.ALL.size() - 1);
        float halfStroke = MiStepControlsIcon.STROKE * .5f;
        float left = Math.min(stroke.minX - halfStroke, fill.minX);
        float right = Math.max(stroke.maxX + halfStroke, fill.maxX);
        float top = Math.min(stroke.minY - halfStroke, fill.minY);
        float bottom = Math.max(stroke.maxY + halfStroke, fill.maxY);
        for (float size : new float[]{7, 17.5f, 49}) {
            Canvas normal = new Canvas(), mirror = new Canvas();
            icon.drawAt(normal, 50, 31.5f, size, 0, false);
            icon.drawAt(mirror, 50, 31.5f, size, 0, true);
            float scale = size / 24f;
            check(Math.abs(normal.x + (left + right) * .5f * scale - 50) < .01f, "ink x center");
            check(Math.abs(normal.y + (top + bottom) * .5f * scale - 31.5f) < .01f, "ink y center");
            check(Math.abs(mirror.x + (24f - (left + right) * .5f) * scale - 50) < .01f
                    && Math.abs(mirror.y - normal.y) < .01f, "mirrored ink center");
        }
    }

    private static void inspect(int symbol) {
        check(draw(symbol), "symbol " + symbol + " draws a stroke outline");
        Path stroke = null, fill = null;
        for (Path shape : Path.ALL) {
            if (shape.drawn == Paint.Style.STROKE) stroke = shape;
            if (shape.drawn == Paint.Style.FILL && !shape.empty()) fill = shape;
        }
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (Path shape : new Path[]{stroke, fill}) {
            if (shape == null || shape.empty()) continue;
            minX = Math.min(minX, shape.minX); minY = Math.min(minY, shape.minY);
            maxX = Math.max(maxX, shape.maxX); maxY = Math.max(maxY, shape.maxY);
        }
        check(minX >= 1f && minY >= 1f && maxX <= 23f && maxY <= 23f,
                "symbol " + symbol + " keeps its margin: " + minX + "," + minY + " - " + maxX + "," + maxY);
        check(Math.abs((minX + maxX) / 2f - 12f) <= 1.2f,
                "symbol " + symbol + " is horizontally centred: " + (minX + maxX) / 2f);
        check(Math.abs((minY + maxY) / 2f - 12f) <= 1.2f,
                "symbol " + symbol + " is vertically centred: " + (minY + maxY) / 2f);
    }

    /** Builds one glyph and returns whether it painted anything at all. */
    private static boolean draw(int symbol) {
        for (Path shape : Path.ALL) shape.reset();
        Canvas canvas = new Canvas();
        new MiStepControlsIcon(symbol).drawCentered(canvas, 24, 24, 24f, 0xff000000, false);
        check(canvas.saves == 1, "glyph " + symbol + " uses one save/restore");
        check(!Paint.WIDTHS.isEmpty(), "glyph " + symbol + " sets its stroke width");
        for (Float width : Paint.WIDTHS)
            check(width >= 1.85f && width <= 2.0f, "glyph " + symbol + " stroke width " + width);
        Paint.WIDTHS.clear();
        for (Path shape : Path.ALL) if (shape.drawn == Paint.Style.STROKE) return !shape.empty();
        return false;
    }
}
""",
}

paths = []
for name, value in files.items():
    path = out / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(value, encoding="utf-8")
    paths.append(str(path))

jdk = Path(os.environ["MISTEP_JAVA_BIN"])
sources = [str(src / name) for name in ("MiStepControlsIcon.java", "CapsuleContent.java")] + paths
subprocess.run([str(jdk / "javac.exe"), "-encoding", "UTF-8", "--release", "17",
                "-d", str(out), *sources], check=True)
subprocess.run([str(jdk / "java.exe"), "-cp", str(out),
                "com.jiusis.mistep.ControlsIconOptics"], check=True)
