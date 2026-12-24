"""Render the production controls glyphs offscreen for a legibility sheet.

The path data comes from the production `MiStepControlsIcon`: this script compiles that
class against a recording fake graphics stack, dumps its flattened polylines and draws
them with Pillow at the toolbar's 17.5dp raster and a 24-unit reference. It is a
geometry reproduction, not a device or emulator frame.
"""
from pathlib import Path
import json
import os
import subprocess
import sys

from PIL import Image, ImageDraw, ImageFont

root = Path(__file__).resolve().parents[2]
src = root / "module/src/main/java/com/jiusis/mistep"
out = root / "build/tests/controls-icon-sheet"
out.mkdir(parents=True, exist_ok=True)

FAKE_PATH = r"""package android.graphics;
import java.util.ArrayList;
import java.util.List;

public class Path {
    public enum Direction { CW, CCW }
    public enum FillType { WINDING, EVEN_ODD }
    public static final List<Path> ALL = new ArrayList<>();
    public final List<float[]> ops = new ArrayList<>();
    public Paint.Style drawn;
    private float lastX, lastY;
    public Path() { ALL.add(this); }
    public void setFillType(FillType type) {}
    public void moveTo(float x, float y) { ops.add(new float[]{0, x, y}); lastX = x; lastY = y; }
    public void lineTo(float x, float y) { ops.add(new float[]{1, x, y}); lastX = x; lastY = y; }
    public void quadTo(float cx, float cy, float x, float y) {
        float ax = lastX, ay = lastY;
        for (int i = 1; i <= 12; i++) {
            float t = i / 12f, u = 1 - t;
            lineTo(u * u * ax + 2 * u * t * cx + t * t * x, u * u * ay + 2 * u * t * cy + t * t * y);
        }
    }
    public void cubicTo(float x1, float y1, float x2, float y2, float x3, float y3) {
        float ax = lastX, ay = lastY;
        for (int i = 1; i <= 16; i++) {
            float t = i / 16f, u = 1 - t;
            lineTo(u * u * u * ax + 3 * u * u * t * x1 + 3 * u * t * t * x2 + t * t * t * x3,
                   u * u * u * ay + 3 * u * u * t * y1 + 3 * u * t * t * y2 + t * t * t * y3);
        }
    }
    public void close() {}
    public void addCircle(float x, float y, float r, Direction d) {
        moveTo(x - r, y);
        for (int i = 1; i <= 48; i++) {
            double a = 2 * Math.PI * i / 48;
            lineTo(x + (float) (r * Math.cos(a)), y + (float) (r * Math.sin(a)));
        }
    }
    public void addRoundRect(RectF b, float rx, float ry, Direction d) {
        moveTo(b.left + rx, b.top);
        lineTo(b.right - rx, b.top);
        corner(b.right - rx, b.top + ry, rx, ry, -90, 4);
        lineTo(b.right, b.bottom - ry);
        corner(b.right - rx, b.bottom - ry, rx, ry, 0, 4);
        lineTo(b.left + rx, b.bottom);
        corner(b.left + rx, b.bottom - ry, rx, ry, 90, 4);
        lineTo(b.left, b.top + ry);
        corner(b.left + rx, b.top + ry, rx, ry, 180, 4);
    }
    private void corner(float cx, float cy, float rx, float ry, float from, int steps) {
        for (int i = 1; i <= steps; i++) {
            double a = Math.toRadians(from + 90.0 * i / steps);
            lineTo(cx + (float) (rx * Math.cos(a)), cy + (float) (ry * Math.sin(a)));
        }
    }
    public void arcTo(RectF oval, float startAngle, float sweepAngle, boolean forceMoveTo) {
        float cx = (oval.left + oval.right) / 2f, cy = (oval.top + oval.bottom) / 2f;
        float rx = (oval.right - oval.left) / 2f, ry = (oval.bottom - oval.top) / 2f;
        int steps = 64;
        for (int i = 0; i <= steps; i++) {
            double a = Math.toRadians(startAngle + sweepAngle * i / steps);
            float x = (float) (cx + rx * Math.cos(a)), y = (float) (cy + ry * Math.sin(a));
            if (i == 0 && forceMoveTo) moveTo(x, y); else lineTo(x, y);
        }
    }
}"""

DUMP = r"""package com.jiusis.mistep;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

public class SheetDump {
    public static void main(String[] args) {
        int[] symbols = {MiStepControlsIcon.WIFI, MiStepControlsIcon.DATA, MiStepControlsIcon.BLUETOOTH,
                MiStepControlsIcon.VPN, MiStepControlsIcon.PAYMENT, MiStepControlsIcon.SCAN,
                MiStepControlsIcon.TRANSIT, MiStepControlsIcon.VOLUME, MiStepControlsIcon.MUTE,
                MiStepControlsIcon.BRIGHTNESS, MiStepIconButton.SETTINGS, MiStepIconButton.TOOLS,
                MiStepIconButton.CLIPBOARD, MiStepIconButton.TORCH, MiStepIconButton.RECORD,
                MiStepIconButton.SCREENSHOT, MiStepIconButton.EXIT, MiStepIconButton.MAIN_LEFT,
                MiStepIconButton.MAIN_RIGHT, MiStepIconButton.ADD};
        String[] names = {"wifi", "data", "bluetooth", "vpn", "payment", "scan", "transit",
                "volume", "mute", "brightness", "settings", "tools", "clipboard", "torch",
                "record", "screenshot", "exit", "main-left", "main-right", "add"};
        for (int i = 0; i < symbols.length; i++) {
            for (Path path : Path.ALL) path.ops.clear();
            new MiStepControlsIcon(symbols[i]).drawCentered(new Canvas(), 24, 24, 24f, 0xff000000, false);
            StringBuilder json = new StringBuilder();
            json.append("{\"name\":\"").append(names[i]).append("\",\"stroke\":[");
            boolean firstPoint = true;
            for (Path path : Path.ALL) {
                if (path.drawn != Paint.Style.STROKE) continue;
                for (float[] op : path.ops) {
                    if (!firstPoint) json.append(',');
                    json.append('[').append(op[0]).append(',').append(op[1]).append(',').append(op[2]).append(']');
                    firstPoint = false;
                }
            }
            json.append("],\"fill\":[");
            firstPoint = true;
            for (Path path : Path.ALL) {
                if (path.drawn != Paint.Style.FILL) continue;
                for (float[] op : path.ops) {
                    if (!firstPoint) json.append(',');
                    json.append('[').append(op[0]).append(',').append(op[1]).append(',').append(op[2]).append(']');
                    firstPoint = false;
                }
            }
            json.append("]}");
            System.out.println(json);
        }
    }
}"""

(out / "android/graphics/Path.java").parent.mkdir(parents=True, exist_ok=True)
(out / "android/graphics/Path.java").write_text(FAKE_PATH, encoding="utf-8")
(out / "android/graphics/RectF.java").write_text(
    "package android.graphics;\npublic class RectF {\n"
    " public float left,top,right,bottom;\n public RectF() {}\n"
    " public RectF(float l,float t,float r,float b){set(l,t,r,b);}\n"
    " public void set(float l,float t,float r,float b){left=l;top=t;right=r;bottom=b;}\n}\n",
    encoding="utf-8")
(out / "android/graphics/Paint.java").write_text(
    "package android.graphics;\npublic class Paint {\n"
    " public enum Cap { BUTT, ROUND, SQUARE }\n public enum Join { MITER, ROUND, BEVEL }\n"
    " public enum Style { FILL, STROKE, FILL_AND_STROKE }\n public static final int ANTI_ALIAS_FLAG = 1;\n"
    " private Style style = Style.FILL;\n public Paint() {}\n public Paint(int flags) {}\n"
    " public void setStrokeWidth(float v) {}\n public void setStrokeCap(Cap v) {}\n"
    " public void setStrokeJoin(Join v) {}\n public void setColor(int v) {}\n"
    " public void setStyle(Style v) { style = v; }\n public Style getStyle() { return style; }\n}\n",
    encoding="utf-8")
(out / "android/graphics/Canvas.java").write_text(
    "package android.graphics;\npublic class Canvas {\n"
    " public int save() { return 1; }\n public void translate(float x, float y) {}\n"
    " public void scale(float x, float y) {}\n public void scale(float x, float y, float px, float py) {}\n"
    " public void drawPath(Path path, Paint paint) { path.drawn = paint.getStyle(); }\n"
    " public void restoreToCount(int count) {}\n}\n",
    encoding="utf-8")
(out / "com/jiusis/mistep/MiStepIconButton.java").parent.mkdir(parents=True, exist_ok=True)
(out / "com/jiusis/mistep/MiStepIconButton.java").write_text(
    "package com.jiusis.mistep;\n\nfinal class MiStepIconButton {\n"
    "    static final int SETTINGS = 0, EXIT = 1, MAIN_LEFT = 2, MAIN_RIGHT = 3, CLIPBOARD = 4,\n"
    "            TORCH = 5, SCREENSHOT = 6, RECORD = 7, CLEAR = 8, DELETE = 9, CLOSE = 10,\n"
    "            TOOLS = 11, PORTRAIT_TASK = 12, FOLDER = 13, WORDS = 14, ADD = 15;\n}\n",
    encoding="utf-8")
(out / "com/jiusis/mistep/SheetDump.java").write_text(DUMP, encoding="utf-8")

jdk = Path(os.environ["MISTEP_JAVA_BIN"])
sources = [str(src / "MiStepControlsIcon.java")] + [str(p) for p in sorted(out.rglob("*.java"))]
subprocess.run([str(jdk / "javac.exe"), "-encoding", "UTF-8", "--release", "17", "-d", str(out), *sources],
               check=True)
dump = subprocess.run([str(jdk / "java.exe"), "-cp", str(out), "com.jiusis.mistep.SheetDump"],
                      capture_output=True, text=True, encoding="utf-8", check=True)
glyphs = [json.loads(line) for line in dump.stdout.splitlines() if line.startswith("{")]
(out / "glyphs.json").write_text(json.dumps(glyphs, indent=1), encoding="utf-8")


def draw_glyph(canvas, glyph, size, scale_ink):
    """size = painted box in pixels; the glyph lives in a 24-unit design box."""
    k = size / 24.0
    ink = scale_ink
    stroke = max(1, round(size * 1.9 / 24.0))
    cap = size * 0.95 / 24.0
    for chunk in (glyph["stroke"], glyph["fill"]):
        run = []
        for op, x, y in chunk:
            if op == 0:
                if len(run) > 1:
                    canvas.line([(p[0] * k, p[1] * k) for p in run], fill=ink, width=stroke, joint="curve")
                    for px, py in run:
                        canvas.ellipse([px * k - cap, py * k - cap, px * k + cap, py * k + cap], fill=ink)
                run = [(x, y)]
            else:
                run.append((x, y))
        if len(run) > 1:
            canvas.line([(p[0] * k, p[1] * k) for p in run], fill=ink, width=stroke, joint="curve")
            for px, py in run:
                canvas.ellipse([px * k - cap, py * k - cap, px * k + cap, py * k + cap], fill=ink)


def sheet(scale, title, cell=150, columns=4):
    rows = (len(glyphs) + columns - 1) // columns
    image = Image.new("RGB", (columns * cell, rows * cell + 44), "#f2f3f5")
    canvas = ImageDraw.Draw(image)
    try:
        font = ImageFont.truetype("C:/Windows/Fonts/segoeui.ttf", 13)
    except OSError:
        font = ImageFont.load_default()
    canvas.text((14, 14), title, fill="#3a3f47", font=font)
    for index, glyph in enumerate(glyphs):
        column, row = index % columns, index // columns
        x0, y0 = column * cell, row * cell + 38
        half = (cell - 14) // 2
        for tone, background, ink in (("light", "#e9ecf1", "#17181b"), ("dark", "#1c2026", "#f5f6f8")):
            left = x0 + 6 + (0 if tone == "light" else half + 4)
            box = [left, y0 + 6, left + half - 4, y0 + cell - 26]
            canvas.rounded_rectangle(box, radius=18, fill=background)
            size = round(17.5 * scale)
            gx = box[0] + (box[2] - box[0] - size) / 2
            gy = box[1] + (box[3] - box[1] - size) / 2
            tile = Image.new("RGBA", (max(1, round(size)), max(1, round(size))), (0, 0, 0, 0))
            draw_glyph(ImageDraw.Draw(tile), glyph, size, ink)
            image.paste(tile, (round(gx), round(gy)), tile)
        canvas.text((x0 + 10, y0 + cell - 20), glyph["name"], fill="#6b7280", font=font)
    return image


for name, scale in (("controls-glyphs-3x.png", 3.0), ("controls-glyphs-8x.png", 8.0)):
    image = sheet(scale, f"MiStep controls glyphs / production paths / {scale}x ({round(17.5 * scale)}px)")
    image.save(out / name)
    print("wrote", out / name, image.size)
