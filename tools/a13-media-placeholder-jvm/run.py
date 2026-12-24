"""MIUI 14 media_session_view node absence: empty skeleton stays native and never throws."""
import os
import pathlib
import re
import subprocess
import sys

root = pathlib.Path(__file__).resolve().parents[2]
out = pathlib.Path(sys.argv[1]).resolve()
out.mkdir(parents=True, exist_ok=True)
native = (root / "module/src/main/java/com/jiusis/mistep/MiStepNativeMedia.java").read_text(encoding="utf-8")
legacy = (root / "module/src/main/java/com/jiusis/mistep/MiStepLegacyMedia.java").read_text(encoding="utf-8")


def method(text, signature):
    start = text.index(signature)
    end = text.index("{", start) + 1
    depth = 1
    while depth:
        depth += (text[end] == "{") - (text[end] == "}")
        end += 1
    return text[start:end]


placeholder = method(native, "private void showPlaceholder()")
enabled = method(native, "private void enablePlayer()")
measure = method(native, "private boolean measurePlayer()")
measure_placeholder = method(legacy, "static void measurePlaceholder(")
update = method(native, "private void update()")
for absent in ('child("icon")', 'child("media_bg")', 'child("media_seamless_button")',
               'child("media_seamless")', 'child("media_seamless_image")', 'child("action'):
    assert absent not in placeholder, absent
    assert absent not in enabled, absent
assert 'optionalChild("icon")' in placeholder
assert 'optionalChild("media_bg")' in placeholder
assert 'optionalChild("media_seamless_button")' in placeholder
assert '{"actionPrev", "actionPlayPause", "actionNext"}' in placeholder and "optionalChild(name)" in placeholder
assert "catch (Throwable" in measure_placeholder and "root.measure(" in measure_placeholder
assert "catch (Throwable failure)" in measure_placeholder
assert "showA13EmptyMedia()" in measure and "usesA13LegacyMedia() && !bound" in measure
assert "catch (Throwable e)" in update and update.index("showPlaceholder()") < update.index("showA13EmptyMedia()")

constants = "\n    ".join("static final %s %s = %s;" % (kind, name, value)
                           for kind, name, value in re.findall(
                               r"private static final (int|String) (\w+) = ([^;]+);", native))

bench = r'''
import java.util.*;

public final class A13PlaceholderTest {
    static int checks;
    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }
    public static void main(String[] args) {
        Page page = miui14();
        page.runEnable();
        check(page.player.enabled && page.player.alpha == 1f, "enablePlayer re-enables the independent player");
        check(page.material.color == 0xb2353f49, "enablePlayer starts from the native translucent surface");
        page.runPlaceholder();
        check(page.material.color == Page.A13_GLASS, "MIUI 14 empty skeleton uses the unified dark glass");
        check(page.player.visibility == View.VISIBLE && page.empty.visibility == View.GONE, "the skeleton replaces the text-only fallback");
        check("暂无播放内容".equals(page.text("header_title").text), "empty title");
        check("".equals(page.text("header_artist").text), "empty artist");
        check("00:00".equals(page.text("media_elapsed_time").text) && "00:00".equals(page.text("media_total_time").text), "00:00 on both time labels");
        ImageView album = page.image("album_art");
        check(album.imageResource == page.drawable("ic_music_note") && album.tint.color == 0x99ffffff
                && album.scaleType == ImageView.ScaleType.CENTER_INSIDE && album.background == 0x18ffffff,
                "music-note cover placeholder");
        int[] shown = {1, 2, 3};
        for (int i : shown) {
            ImageView action = page.image("action" + i);
            check(action.visibility == View.VISIBLE && action.drawable != null && action.alpha == .45f
                    && !action.enabled && action.tint.color == 0xffffffff, "transport placeholder action" + i);
        }
        check(page.image("action0").visibility == View.INVISIBLE, "missing favorite icon is hidden, not a crash");
        check(page.image("action4").visibility == View.INVISIBLE, "trailing action is hidden");
        for (String key : new String[]{"actionPrev", "actionPlayPause", "actionNext"})
            check(page.image(key).visibility == View.GONE, "expanded native primary action hidden to avoid duplicates: " + key);
        check(page.image("media_seamless_image").imageResource == page.drawable("ic_media_seamless")
                && !page.image("media_seamless_image").enabled, "output icon placeholder");
        check(!page.image("media_seamless").enabled, "seamless anchor is inert");
        SeekBar seek = (SeekBar) page.seekBar;
        check(!seek.enabled && seek.progress == 0 && seek.secondaryProgress == 0 && seek.alpha == .45f, "progress bar is inert at 00:00");
        check(page.playerTextColors != null && page.playerTextColors[0] != null && page.playerTextColors[3] != null,
                "placeholder captured native ink for restore before binding");
        check(page.lyricRenders >= 1 && page.requests >= 1, "placeholder renders lyrics and requests layout");
        // These ids exist in the SystemUI resource table but not as children of MIUI 14's media_session_view:
        // icon / media_bg / media_seamless_button were declared without views above and must stay optional.
        Page sparse = new Page();
        sparse.player = sparse;
        sparse.empty = new TextView();
        sparse.runEnable();
        sparse.runPlaceholder();
        check(sparse.player.visibility == View.VISIBLE && sparse.empty.visibility == View.GONE, "sparse layout still shows the native skeleton");
        check(sparse.material.color == Page.A13_GLASS, "sparse layout still uses the dark glass");
        check(sparse.lyricRenders >= 1, "sparse layout still renders lyrics");
        System.out.println("MIUI 14 media placeholder node tolerance: " + checks + " checks passed");
    }
    static Page miui14() {
        Page page = new Page();
        page.player = page;
        page.empty = new TextView();
        page.text("header_title");
        page.text("header_artist");
        page.text("media_elapsed_time");
        page.text("media_total_time");
        page.text("app_name");
        page.text("media_seamless_text");
        page.image("album_art");
        page.image("media_seamless_image");
        page.image("media_seamless");
        for (String key : new String[]{"actionPrev", "actionPlayPause", "actionNext", "action0", "action1", "action2", "action3", "action4"})
            page.image(key);
        page.seekBar = page.seek("media_progress_bar");
        // ids present in the SystemUI resource table but NOT in media_session_view (as dumped from MIUI 14 V9.18).
        page.missing("icon");
        page.missing("media_bg");
        page.missing("media_seamless_button");
        page.missing("album_art_image");
        // MIUI 14 drawables used by the empty skeleton; the favorite icon is intentionally absent.
        page.drawable("ic_music_note");
        page.drawable("ic_media_prev");
        page.drawable("ic_media_play_light");
        page.drawable("ic_media_next");
        page.drawable("ic_media_seamless");
        return page;
    }
}
class Page extends View {
    __CONSTANTS__
    static final String[] PLAYER_TEXT = {"header_title", "header_artist", "media_elapsed_time", "media_total_time"};
    final Map<String, Integer> table = new HashMap<>();
    final Map<Integer, View> views = new HashMap<>();
    final Resources resources = new Resources(table);
    final Context context = new Context();
    final Material material = new Material();
    View player, seekBar = new SeekBar();
    View empty = new TextView();
    boolean legacy = true;
    ColorStateList[] playerTextColors;
    int lyricRenders, requests, next = 0x7f0b1000, nextDrawable = 0x7f081000;
    int id(String name) {return table.computeIfAbsent("id:" + name, key -> next++);}
    int drawable(String name) {return table.computeIfAbsent("drawable:" + name, key -> nextDrawable++);}
    void missing(String name) {id(name);}
    TextView text(String name) {
        View existing = views.get(id(name));
        if (existing instanceof TextView value) return value;
        TextView value = new TextView(); views.put(id(name), value); return value;
    }
    ImageView image(String name) {
        View existing = views.get(id(name));
        if (existing instanceof ImageView value) return value;
        ImageView value = new ImageView(); views.put(id(name), value); return value;
    }
    SeekBar seek(String name) {
        View existing = views.get(id(name));
        if (existing instanceof SeekBar value) return value;
        SeekBar value = new SeekBar(); views.put(id(name), value); return value;
    }
    Resources getResources() {return resources;}
    Context getContext() {return context;}
    View findViewById(int id) {return views.get(id);}
    View requireViewById(int id) {
        View value = views.get(id);
        if (value == null) throw new IllegalStateException("Missing native media id " + id);
        return value;
    }
    void applyConstraints(View root, String xml) {}
    View child(String name) {
        View value = optionalChild(name);
        if (value == null) throw new IllegalStateException("Missing native media view " + name);
        return value;
    }
    void anchorHeader(View root) {}
    void renderLyric() {lyricRenders++;}
    void requestLayout() {requests++;}
    void dropA13Artwork() {}
    void runEnable() {enablePlayer();}
    void runPlaceholder() {showPlaceholder();}
    __PRODUCTION_METHODS__
}
class Resources {
    final Map<String, Integer> table;
    Resources(Map<String, Integer> table) {this.table = table;}
    int getIdentifier(String name, String type, String pkg) {
        Integer value = table.get(type + ":" + name);
        return value == null ? 0 : value;
    }
}
class Context {
    Drawable getDrawable(int id) {return new Drawable(id);}
}
class Drawable {
    final int id;
    Drawable(int id) {this.id = id;}
}
class Material {
    int color, updates;
    void setColor(int value) {color = value; updates++;}
}
class ColorStateList {
    final int color;
    ColorStateList(int value) {color = value;}
    static ColorStateList valueOf(int value) {return new ColorStateList(value);}
}
class Color {static final int TRANSPARENT = 0;}
class Build {static class VERSION {static int SDK_INT = 33;}}
class MiStepLegacyMedia {static boolean usesOldMediaPackage() {return true;}}
class View {
    static final int VISIBLE = 0, INVISIBLE = 4, GONE = 8;
    int visibility = VISIBLE, background, imageResource;
    float alpha = 1f;
    boolean enabled = true, clickable;
    void setOnClickListener(Object listener) {}
    void setClickable(boolean value) {clickable = value;}
    void setEnabled(boolean value) {enabled = value;}
    void setAlpha(float value) {alpha = value;}
    void setVisibility(int value) {visibility = value;}
    void setBackgroundColor(int value) {background = value;}
    View findViewById(int id) {return null;}
}
class TextView extends View {
    String text = "";
    ColorStateList colors;
    void setText(String value) {text = value;}
    String getText() {return text;}
    void setTextColor(int value) {colors = ColorStateList.valueOf(value);}
    void setTextColor(ColorStateList value) {colors = value;}
    ColorStateList getTextColors() {return colors != null ? colors : ColorStateList.valueOf(0xff000000);}
}
class ImageView extends View {
    ColorStateList tint;
    Drawable drawable;
    ScaleType scaleType;
    void setImageResource(int id) {imageResource = id;}
    void setImageTintList(ColorStateList value) {tint = value;}
    void setImageDrawable(Drawable value) {drawable = value;}
    void setScaleType(ScaleType value) {scaleType = value;}
    static class ScaleType {
        static final ScaleType CENTER_INSIDE = new ScaleType(), CENTER_CROP = new ScaleType();
    }
}
class SeekBar extends View {
    int progress, secondaryProgress;
    void setOnTouchListener(Object listener) {}
    void setOnSeekBarChangeListener(Object listener) {}
    void setProgress(int value) {progress = value;}
    void setSecondaryProgress(int value) {secondaryProgress = value;}
}
'''
signatures = ("private boolean usesA13LegacyMedia()", "private View optionalChild(String name)",
              "private int resource(String type, String name)", "private void enablePlayer()",
              "private void showPlaceholder()")
body = bench.replace("__CONSTANTS__", constants).replace(
    "__PRODUCTION_METHODS__", "\n    ".join(method(native, s) for s in signatures))
test = out / "A13PlaceholderTest.java"
test.write_text(body, encoding="utf-8")
jdk = pathlib.Path(os.environ.get("MISTEP_JAVA_BIN") or pathlib.Path(os.environ["JAVA_HOME"]) / "bin")
subprocess.run([str(jdk / "javac.exe"), "-encoding", "UTF-8", "--release", "17", "-d", str(out), str(test)],
               check=True, timeout=30)
subprocess.run([str(jdk / "java.exe"), "-cp", str(out), "A13PlaceholderTest"], check=True, timeout=30)
