"""MIUI 14 unified self-drawn music card: static wiring + pure helper JVM checks."""
import os
import pathlib
import re
import subprocess
import sys

root = pathlib.Path(__file__).resolve().parents[2]
out = pathlib.Path(sys.argv[1]).resolve()
out.mkdir(parents=True, exist_ok=True)
native = (root / "module/src/main/java/com/jiusis/mistep/MiStepNativeMedia.java").read_text(encoding="utf-8")
view = (root / "module/src/main/java/com/jiusis/mistep/MiStepUnifiedMediaView.java").read_text(encoding="utf-8")


def method(text, signature):
    start = text.index(signature)
    end = text.index("{", start) + 1
    depth = 1
    while depth:
        depth += (text[end] == "{") - (text[end] == "}")
        end += 1
    return text[start:end]


update = method(native, "private void update()")
unified = method(native, "private void updateA13Unified()")
schedule = method(native, "private void scheduleUnifiedProgress(")
tick = method(native, "private void tickUnifiedProgress()")
actions = method(native, "private java.util.List<MiStepUnifiedMediaView.ActionSpec> buildUnifiedActions(") \
    if "private java.util.List<MiStepUnifiedMediaView.ActionSpec> buildUnifiedActions(" in native \
    else method(native, "private List<MiStepUnifiedMediaView.ActionSpec> buildUnifiedActions(")
seek = method(native, "private void seekUnified(")
run = method(native, "private void runUnifiedAction(")
output = method(native, "private void openUnifiedOutput()")
open_media = method(native, "private void openUnifiedMedia()")
backdrop = method(native, "private void applyUnifiedBackdrop(")

assert "if (usesA13LegacyMedia())" in update and "updateA13Unified()" in update
assert "MiStepLegacyMedia.create" not in unified and "createController()" not in unified, "MIUI 14 unified branch must not copy MiuiMediaControlPanel"
assert "new MediaController(getContext(), sessionToken)" in unified
for field in ('"token"', '"song"', '"artist"', '"artwork"', '"appIcon"', '"actions"', '"clickIntent"', '"device"', '"isPlaying"'):
    assert field in native, field
assert "MiStepLegacyMedia.selected()" in unified
assert "unified.showEmpty()" in unified
assert "scheduleUnifiedProgress(nowPlaying)" in unified
assert "if (!playing || unified == null || !active || !bound || !isAttachedToWindow()) return;" in schedule
assert "postDelayed(unifiedTick, 500)" in schedule and "postDelayed(unifiedTick, 500)" in tick
assert "STATE_PLAYING" in tick and "if (!unified.isDragging())" in tick
assert "actions" in actions and "ACTION_PREV" in actions and "ACTION_TOGGLE" in actions and "ACTION_NEXT" in actions
assert "specs.size() >= 3" in actions and "specs.size() >= 5" in actions and "specs.clear()" in actions
assert "skipToPrevious" in run and "skipToNext" in run and "pause()" in run and "play()" in run
assert "getObjectField(tag, \"action\")" in run
assert "seekTo(" in seek
assert "PendingIntent" in open_media and "clickIntent" in open_media
assert "device" in output and "android.settings.panel.action.VOLUME" in output and "ACTION_SOUND_SETTINGS" in output
assert "unifiedScrimAlpha(blurred)" in backdrop and "0x1AFFFFFF" in backdrop
assert "0x5c" in native and "0x7a" in native and "0xcc0c1017" not in backdrop
for token in ("52.5f", "18f", "12f", "0x18ffffff", "0x1affffff", "0xb8ffffff", "0x38ffffff", "0xeeffffff"):
    assert token in view, token
assert "Glyph.HEART" in view and "Glyph.PREV" in view and "Glyph.PLAY" in view and "Glyph.PAUSE" in view and "Glyph.NEXT" in view

# Pure JVM: scrim alpha adapts within 0x5C..0x7A and formatTime matches 17PM labels.
scrim = method(native, "private static int unifiedScrimAlpha(")
fmt = method(view, "static String formatTime(")
bench = r'''
import java.util.*;
public final class UnifiedMediaTest {
    static int checks;
    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }
    public static void main(String[] args) {
        check("00:00".equals(UnifiedView.formatTime(0)), "empty elapsed");
        check("01:05".equals(UnifiedView.formatTime(65000)), "65s");
        check("02:00".equals(UnifiedView.formatTime(120000)), "120s");
        check("00:00".equals(UnifiedView.formatTime(-5)), "negative clamps to zero");
        check(Tint.unifiedScrimAlpha(null) == 0x5c, "null cover falls back to lightest allowed scrim");
        check(Tint.unifiedScrimAlpha(new Bitmap(new int[]{0xff000000, 0xff000000, 0xff000000, 0xff000000})) == 0x5c,
                "dark cover uses #5C000000");
        check(Tint.unifiedScrimAlpha(new Bitmap(new int[]{0xffffffff, 0xffffffff, 0xffffffff, 0xffffffff})) == 0x7a,
                "bright cover uses the deepest allowed #7A000000");
        int medium = Tint.unifiedScrimAlpha(new Bitmap(new int[]{0xff808080, 0xff808080, 0xff808080, 0xff808080}));
        check(medium > 0x5c && medium < 0x7a, "mid-tone cover stays between 0x5C and 0x7A: " + medium);
        System.out.println("MIUI 14 unified media card: " + checks + " JVM checks passed (wiring asserted statically)");
    }
}
class Bitmap {
    final int[] pixels; final int width, height; final boolean recycled;
    Bitmap(int[] data) {pixels = data; width = data.length; height = 1; recycled = false;}
    int getWidth() {return width;}
    int getHeight() {return height;}
    boolean isRecycled() {return recycled;}
    void getPixels(int[] out, int offset, int stride, int x, int y, int w, int h) {
        System.arraycopy(pixels, 0, out, offset, Math.min(out.length, w * h));
    }
}
class Color {
    static int red(int c) {return (c >> 16) & 255;}
    static int green(int c) {return (c >> 8) & 255;}
    static int blue(int c) {return c & 255;}
}
class Tint {
__SCRIM__
}
class UnifiedView {
__FORMAT__
}
'''
bench = bench.replace("__SCRIM__", "\n    ".join(scrim.replace("private static int", "static int").splitlines())).replace(
    "__FORMAT__", "\n    ".join(fmt.splitlines()))
test = out / "UnifiedMediaTest.java"
test.write_text(bench, encoding="utf-8")
jdk = pathlib.Path(os.environ.get("MISTEP_JAVA_BIN") or pathlib.Path(os.environ["JAVA_HOME"]) / "bin")
subprocess.run([str(jdk / "javac.exe"), "-encoding", "UTF-8", "--release", "17", "-d", str(out), str(test)],
               check=True, timeout=30)
subprocess.run([str(jdk / "java.exe"), "-cp", str(out), "UnifiedMediaTest"], check=True, timeout=30)
