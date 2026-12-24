"""Run production slider hit testing and pointer ownership against a vertical capsule."""
from pathlib import Path
import os
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
src = root / "module/src/main/java/com/jiusis/mistep"
source = (src / "MiStepOs4Controls.java").read_text(encoding="utf-8-sig")
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)


def member(signature):
    start = source.index(signature)
    end = source.index("{", start) + 1
    depth = 1
    while depth:
        depth += (source[end] == "{") - (source[end] == "}")
        end += 1
    return source[start:end]


owns = member("        boolean owns(")
touch = "\n".join(member(signature) for signature in (
    "            @Override public boolean onTouchEvent(",
    "            private void moveTo(",
    "            private void finishTouch(",
))

java = r"""package com.jiusis.mistep;

class View {
    static final int VISIBLE = 0, INVISIBLE = 4;
    int left, top, right, bottom, visibility = VISIBLE;
    int getLeft() { return left; }
    int getTop() { return top; }
    int getRight() { return right; }
    int getBottom() { return bottom; }
    int getWidth() { return right - left; }
    int getHeight() { return bottom - top; }
    int redraws;
    void invalidate() { redraws++; }
    public boolean onTouchEvent(MotionEvent event) { return false; }
    int getVisibility() { return visibility; }
    float visibleInset() { return 0.9f; }
    float visibleRadius() { return 57f; }
    void layout(int l, int t, int r, int b) { left = l; top = t; right = r; bottom = b; }
}

record MotionEvent(int action, int actionIndex, int flags, int[] ids, float[] ys) {
    static final int ACTION_DOWN = 0, ACTION_UP = 1, ACTION_MOVE = 2, ACTION_CANCEL = 3,
            ACTION_POINTER_DOWN = 5, ACTION_POINTER_UP = 6, FLAG_CANCELED = 0x20;
    int getActionMasked() { return action; }
    int getActionIndex() { return actionIndex; }
    int getFlags() { return flags; }
    int getPointerId(int i) { return ids[i]; }
    float getX() { return 72f; }
    float getY() { return getY(0); }
    float getY(int i) { return ys[i]; }
    int findPointerIndex(int id) {
        for (int i = 0; i < ids.length; i++) if (ids[i] == id) return i;
        return -1;
    }
}

public class SliderOwnsRegression {
    private static int checks;
    private static void check(boolean value, String why) {
        checks++;
        if (!value) throw new AssertionError(why);
    }

    static final class TouchPill extends View {
        int activePointer = -1, starts, stops, writes, progress = 40, dragStartProgress;
        boolean dragging;
        float downY;
        final Range slider = new Range();
        final Watcher watcher = new Watcher();
        class Range {
            int getMax() { return 100; }
            int getProgress() { return progress; }
            void setProgress(int next, boolean user) { progress = next; writes++; }
        }
        class Watcher {
            void onStart() { starts++; }
            void onStop() { stops++; }
        }
        __TOUCH__
    }

    private static MotionEvent single(int action, float y) {
        return new MotionEvent(action, 0, 0, new int[]{7}, new float[]{y});
    }

    private static void checkDragOnly() {
        TouchPill pill = new TouchPill();
        pill.layout(0, 0, 144, 324);
        for (float y : new float[]{2, 160, 320}) {
            check(pill.onTouchEvent(single(MotionEvent.ACTION_DOWN, y)), "visible face accepts a press");
            pill.onTouchEvent(single(MotionEvent.ACTION_UP, y));
        }
        pill.onTouchEvent(single(MotionEvent.ACTION_DOWN, 220));
        pill.onTouchEvent(single(MotionEvent.ACTION_MOVE, 220));
        pill.onTouchEvent(single(MotionEvent.ACTION_MOVE, 220));
        pill.onTouchEvent(single(MotionEvent.ACTION_UP, 220));
        pill.onTouchEvent(single(MotionEvent.ACTION_DOWN, 50));
        pill.onTouchEvent(single(MotionEvent.ACTION_UP, 310));
        pill.onTouchEvent(single(MotionEvent.ACTION_DOWN, 200));
        pill.onTouchEvent(single(MotionEvent.ACTION_CANCEL, 270));
        check(pill.progress == 40 && pill.starts == 0 && pill.stops == 0 && pill.writes == 0
                && pill.redraws == 0 && pill.activePointer == -1,
                "taps, stationary moves, and canceled presses leave the value and drag feedback alone");

        pill.onTouchEvent(single(MotionEvent.ACTION_DOWN, 100));
        pill.progress = 55;  // The system may refresh the value while a finger only rests on the glass.
        pill.onTouchEvent(single(MotionEvent.ACTION_MOVE, 99.75f));
        check(pill.starts == 1 && pill.dragging && pill.progress == 55 && pill.writes == 0,
                "even a fraction of a pixel starts dragging without writing the same level");
        pill.onTouchEvent(single(MotionEvent.ACTION_MOVE, 68));
        check(pill.progress == 65, "raising the finger adds relative to that level");
        int[] offsets = {-4, 0, 4, 32, 4, 0, -4};
        int[] expected = {56, 55, 54, 45, 54, 55, 56};
        for (int i = 0; i < offsets.length; i++) {
            pill.onTouchEvent(single(MotionEvent.ACTION_MOVE, 100 + offsets[i]));
            check(pill.progress == expected[i], "crossing the starting point follows offset " + offsets[i]);
        }
        int writesBeforeRepeat = pill.writes;
        pill.onTouchEvent(single(MotionEvent.ACTION_MOVE, 96));
        check(pill.writes == writesBeforeRepeat, "repeated values are skipped");
        pill.onTouchEvent(single(MotionEvent.ACTION_UP, 164));
        check(pill.progress == 35 && pill.stops == 1 && !pill.dragging,
                "UP completes a drag at the last relative displacement");
    }

    private static void checkPointerOwnership() {
        TouchPill pill = new TouchPill();
        pill.layout(0, 0, 144, 324);
        pill.onTouchEvent(single(MotionEvent.ACTION_DOWN, 160));
        pill.onTouchEvent(new MotionEvent(5, 1, 0, new int[]{7, 4}, new float[]{160, 320}));
        pill.onTouchEvent(new MotionEvent(2, 0, 0, new int[]{4, 7}, new float[]{250, 160}));
        check(pill.starts == 0 && pill.writes == 0, "second finger alone cannot start or adjust the slider");
        pill.onTouchEvent(new MotionEvent(2, 0, 0, new int[]{4, 7}, new float[]{320, 81}));
        check(pill.progress == 65, "MOVE follows pointer ID, not pointer index zero");
        pill.onTouchEvent(new MotionEvent(6, 1, 0, new int[]{4, 7}, new float[]{320, 33}));
        check(pill.stops == 1 && pill.progress == 79 && !pill.dragging,
                "release commits the relative movement of the tracked pointer");
        pill.onTouchEvent(new MotionEvent(2, 0, 0, new int[]{4}, new float[]{320}));
        pill.onTouchEvent(new MotionEvent(1, 0, 0, new int[]{4}, new float[]{320}));
        check(pill.writes == 2 && pill.stops == 1 && pill.progress == 79, "other pointer never takes over");

        pill.onTouchEvent(single(MotionEvent.ACTION_DOWN, 161));
        pill.onTouchEvent(single(MotionEvent.ACTION_MOVE, 205));
        int beforeCancel = pill.writes;
        pill.onTouchEvent(new MotionEvent(1, 0, 0x20, new int[]{7}, new float[]{2}));
        check(pill.stops == 2 && pill.writes == beforeCancel && pill.progress == 65,
                "canceled pointer does not sample a final value");
        pill.onTouchEvent(single(MotionEvent.ACTION_DOWN, 161));
        pill.onTouchEvent(new MotionEvent(2, 0, 0, new int[]{4}, new float[]{280}));
        pill.onTouchEvent(new MotionEvent(2, 0, 0, new int[]{4}, new float[]{20}));
        check(pill.activePointer == -1 && pill.starts == 2 && pill.writes == beforeCancel,
                "losing the original pointer before movement cancels the pending drag");
    }

    static final class Pill {
        final View root = new View();

__OWNS__

        void layout(int left, int top, int width, int height) {
            root.layout(left, top, left + width, top + height);
        }
    }

    public static void main(String[] args) {
        Pill pill = new Pill();
        // 48×108dp at density 3: a 144×324 vertical capsule with a 19dp (57px) corner.
        pill.layout(900, 450, 144, 324);
        // 透明圆角与玻璃外 0.3dp 缩边都不属于滑杆：从这里起划应该切到音乐页。
        check(!pill.owns(900, 450), "the transparent top-left arc pages to the music card");
        check(!pill.owns(901, 451), "the arc keeps paging just inside the box corner");
        check(!pill.owns(1043, 773), "the transparent bottom-right arc pages too");
        check(!pill.owns(972, 450.4f), "the 0.3dp strip above the glass pages instead of claiming the slider");
        check(!pill.owns(899.4f, 600), "the 0.3dp strip left of the glass pages too");
        check(pill.owns(972, 450.95f), "the visible glass face already claims the slider");
        check(pill.owns(972, 600), "the rounded body belongs to the slider");
        check(pill.owns(972, 773), "the bottom of the capsule belongs to the slider");
        check(!pill.owns(1044, 600), "the right edge is exclusive");
        check(!pill.owns(972, 774), "the bottom edge is exclusive");
        check(!pill.owns(899, 600), "outside-left space still pages to the music card");
        check(!pill.owns(972, 449), "outside-top space still pages to the music card");

        final float faceTop = 450.9f, faceHeight = 322.2f;
        check(ControlCenterSliderGeometry.liquidTop(faceTop, faceHeight, 0, 15) == faceTop + faceHeight,
                "0% leaves no liquid above the bottom edge");
        check(ControlCenterSliderGeometry.liquidTop(faceTop, faceHeight, 15, 15) == faceTop,
                "100% fills up to the top edge");

        int inside = 0, total = 0;
        for (int y = 450; y < 774; y += 6) for (int x = 900; x < 1044; x += 6) {
            total++;
            if (pill.owns(x, y)) inside++;
        }
        check(inside > total * .88f && inside < total, "only the arcs and the 0.3dp rim are excluded");
        pill.root.visibility = View.INVISIBLE;
        check(!pill.owns(972, 600), "a hidden slider never claims the gesture");
        pill.layout(0, 0, 0, 0);
        check(!pill.owns(0, 0), "a collapsed capsule owns nothing");
        checkDragOnly();
        checkPointerOwnership();
        System.out.println("Production slider capsule and drag checks=" + checks + " passed");
    }
}
""".replace("__OWNS__", owns).replace("__TOUCH__", touch)

path = out / "com/jiusis/mistep/SliderOwnsRegression.java"
path.parent.mkdir(parents=True, exist_ok=True)
path.write_text(java, encoding="utf-8")
jdk = Path(os.environ["MISTEP_JAVA_BIN"])
subprocess.run([str(jdk / "javac.exe"), "-encoding", "UTF-8", "--release", "17", "-d", str(out),
                str(src / "ControlCenterSliderGeometry.java"), str(path)], check=True)
subprocess.run([str(jdk / "java.exe"), "-cp", str(out),
                "com.jiusis.mistep.SliderOwnsRegression"], check=True)
