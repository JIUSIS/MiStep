"""Run the crop view against fitted bitmap geometry and actual touch handling."""
import os
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
out = Path(sys.argv[1]).resolve()
src = root / "module/src/main/java/com/jiusis/mistep"
jdk = Path(os.environ["MISTEP_JAVA_BIN"])
panel = (src / "MiStepCropPanel.java").read_text(encoding="utf-8-sig")
close_start = panel.index("    void close() {")
close_end = panel.index("\n    }", close_start) + len("\n    }")
files = {
    "android/content/Context.java": """package android.content;
public class Context {}""",
    "android/graphics/Bitmap.java": """package android.graphics;
public final class Bitmap {
    private final int width, height;
    private boolean recycled;
    public Bitmap(int width, int height) { this.width=width; this.height=height; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public boolean isRecycled() { return recycled; }
    public void recycle() { recycled=true; }
}""",
    "android/graphics/Canvas.java": """package android.graphics;
public class Canvas {
    public void drawBitmap(Bitmap b, Rect s, Rect r, Paint p) {}
    public void drawRect(float x, float y, float r, float b, Paint p) {}
    public void drawCircle(float x, float y, float r, Paint p) {}
}""",
    "android/graphics/Paint.java": """package android.graphics;
public class Paint {
    public static final int ANTI_ALIAS_FLAG = 1;
    public enum Style { STROKE }
    public Paint(int... flags) {}
    public void setStyle(Style style) {}
    public void setStrokeWidth(float width) {}
    public void setColor(int color) {}
}""",
    "android/view/MotionEvent.java": """package android.view;
public record MotionEvent(int action, float x, float y) {
    public static final int ACTION_DOWN=0, ACTION_UP=1, ACTION_MOVE=2, ACTION_CANCEL=3;
    public int getActionMasked() { return action; }
    public float getX() { return x; }
    public float getY() { return y; }
}""",
    "android/view/View.java": """package android.view;
import android.content.Context;
import android.graphics.Canvas;
public class View {
    int width, height;
    public View(Context context) {}
    public static class Metrics { public float density=1f; }
    public static class Resources { public Metrics getDisplayMetrics() { return new Metrics(); } }
    public Resources getResources() { return new Resources(); }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    protected void onSizeChanged(int w,int h,int ow,int oh) { width=w; height=h; }
    protected void onDraw(Canvas canvas) {}
    public boolean onTouchEvent(MotionEvent event) { return false; }
    public void invalidate() {}
}""",
    "com/jiusis/mistep/CropPanelCloseTest.java": """package com.jiusis.mistep;
import android.graphics.Bitmap;
public class CropPanelCloseTest {
    static class FrameLayout {
        Bitmap drawn;
        FrameLayout(Bitmap drawn) { this.drawn=drawn; }
        void drawPendingFrame() {
            if (drawn.isRecycled()) throw new AssertionError("pending draw uses recycled bitmap");
        }
    }
    static class WindowManager {
        FrameLayout pendingRemoval;
        void removeView(FrameLayout view) { pendingRemoval=view; }
    }
    static class Dialog { void dismiss() {} }
    static class Handler {
        final java.util.Set<Runnable> pending=new java.util.HashSet<>();
        void removeCallbacks(Runnable callback) { pending.remove(callback); }
    }
    static class MiStepDragOcr {
        int closes;
        void close() { closes++; }
    }
    static class MiStepCropPanel {
        static MiStepCropPanel current;
        final Handler main=new Handler();
        final Runnable dragTimeout=() -> {};
        final Runnable endDrag=() -> {};
        FrameLayout root;
        WindowManager wm;
        Bitmap capture, result;
        Object resultUri;
        Dialog words;
        MiStepDragOcr recognition;
        Runnable closed;
        __CLOSE__
    }
    public static void main(String[] args) {
        for (boolean preview : new boolean[]{false,true}) {
            MiStepCropPanel panel=new MiStepCropPanel();
            MiStepCropPanel.current=panel;
            panel.capture=new Bitmap(1080,2460);
            panel.result=preview ? new Bitmap(318,90) : null;
            panel.root=new FrameLayout(preview ? panel.result : panel.capture);
            WindowManager manager=panel.wm=new WindowManager();
            MiStepDragOcr recognition=panel.recognition=new MiStepDragOcr();
            panel.main.pending.add(panel.dragTimeout);
            panel.main.pending.add(panel.endDrag);
            int[] callbacks={0};
            panel.closed=() -> callbacks[0]++;
            panel.close();
            manager.pendingRemoval.drawPendingFrame();
            panel.close();
            if (panel.capture!=null || panel.result!=null || panel.root!=null
                    || MiStepCropPanel.current!=null || callbacks[0]!=1
                    || panel.recognition!=null || recognition.closes!=1 || !panel.main.pending.isEmpty())
                throw new AssertionError("close retained ownership or repeated callback");
        }
        System.out.println("MiStepCropPanel: 2 delayed draw and close lifecycle cases passed");
    }
}""",
    "com/jiusis/mistep/CropViewTest.java": """package com.jiusis.mistep;
import android.content.Context;
import android.graphics.Bitmap;
import android.view.MotionEvent;
import java.util.Arrays;
public class CropViewTest {
    static int checks;
    static void expect(int[] actual, int... wanted) {
        if (!Arrays.equals(actual, wanted))
            throw new AssertionError(Arrays.toString(actual)+" != "+Arrays.toString(wanted));
        checks++;
    }
    public static void main(String[] args) {
        Context context = new Context();
        MiStepCropView vertical = new MiStepCropView(context, new Bitmap(1200, 2000));
        vertical.onSizeChanged(600, 1200, 0, 0);
        expect(vertical.selection(), 60, 200, 540, 1000);
        expect(vertical.pixelSelection(), 120, 200, 1080, 1800);
        if (!vertical.onTouchEvent(new MotionEvent(MotionEvent.ACTION_DOWN, 60, 200)))
            throw new AssertionError("image-relative corner was not hit");
        vertical.onTouchEvent(new MotionEvent(MotionEvent.ACTION_MOVE, -100, -100));
        expect(vertical.selection(), 0, 100, 540, 1000);
        expect(vertical.pixelSelection(), 0, 0, 1080, 1800);

        MiStepCropView horizontal = new MiStepCropView(context, new Bitmap(900, 900));
        horizontal.onSizeChanged(1500, 750, 0, 0);
        expect(horizontal.selection(), 450, 75, 1050, 675);
        expect(horizontal.pixelSelection(), 90, 90, 810, 810);
        horizontal.onTouchEvent(new MotionEvent(MotionEvent.ACTION_DOWN, 750, 375));
        horizontal.onTouchEvent(new MotionEvent(MotionEvent.ACTION_MOVE, 1500, 375));
        expect(horizontal.selection(), 525, 75, 1125, 675);
        expect(horizontal.pixelSelection(), 180, 90, 900, 810);
        System.out.println("MiStepCropView: "+checks+" fitted image and touch checks passed");
    }
}""",
}
sources = [src / "MiStepCropView.java", src / "MiStepCropPolicy.java",
           root / "tools/test-stubs/android/graphics/Rect.java"]
for name, text in files.items():
    path = out / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text.replace("__CLOSE__",panel[close_start:close_end]), encoding="utf-8")
    sources.append(path)
subprocess.run([str(jdk / "javac.exe"), "-encoding", "UTF-8", "--release", "17",
                "-d", str(out), *map(str, sources)], check=True)
subprocess.run([str(jdk / "java.exe"), "-cp", str(out), "com.jiusis.mistep.CropViewTest"], check=True)
subprocess.run([str(jdk / "java.exe"), "-cp", str(out), "com.jiusis.mistep.CropPanelCloseTest"], check=True)
