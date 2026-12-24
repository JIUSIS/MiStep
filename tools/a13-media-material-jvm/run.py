"""MIUI 14 (SDK 33 / old media package) card material: empty dark glass, blurred album art, light ink."""
import os
import pathlib
import re
import subprocess
import sys

root = pathlib.Path(__file__).resolve().parents[2]
out = pathlib.Path(sys.argv[1]).resolve()
out.mkdir(parents=True, exist_ok=True)
source = (root / "module/src/main/java/com/jiusis/mistep/MiStepNativeMedia.java").read_text(encoding="utf-8")


def method(signature):
    start = source.index(signature)
    end = source.index("{", start) + 1
    depth = 1
    while depth:
        depth += (source[end] == "{") - (source[end] == "}")
        end += 1
    return source[start:end]


update = method("private void update()")
refresh = method("private void refreshLyrics()")
release = method("private void releasePlayer()")
unbind = method("private void unbind()")
measure = method("private boolean measurePlayer()")
assert update.index('"bindPlayer"') < update.index("applyA13MediaMaterial(") < update.index("syncLyricController()")
assert update.index("if (data == null)") < update.index("createPlayer()") < update.index("showPlaceholder()") < update.index("showA13EmptyMedia()")
assert refresh.index("applyA13MediaMaterial(") < refresh.index("renderLyric()"), "metadata/session change refreshes cover and lyrics"
assert "dropA13Artwork()" in release and "dropA13Artwork()" in unbind, "inactive player recycles its ambient cover"
assert "showA13EmptyMedia()" in measure, "A13 placeholder measure failure falls back to text only"

constants = "\n    ".join("static final %s %s = %s;" % (kind, name, value)
                           for kind, name, value in re.findall(
                               r"private static final (int|String) (\w+) = ([^;]+);", source))

bench = r'''
import java.util.*;

public final class A13MediaMaterialTest {
    static int checks;
    static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
        checks++;
    }
    static double channel(int c) {
        double s = c / 255.0;
        return s <= .04045 ? s / 12.92 : Math.pow((s + .055) / 1.055, 2.4);
    }
    static double luminance(int c) {
        return .2126 * channel(c >> 16 & 255) + .7152 * channel(c >> 8 & 255)
                + .0722 * channel(c & 255);
    }
    static double contrast(int a, int b) {
        double x = luminance(a) + .05, y = luminance(b) + .05;
        return Math.max(x, y) / Math.min(x, y);
    }
    static int composite(int fg, int bg) {
        int alpha = fg >>> 24, rgb = 0;
        for (int shift : new int[]{0, 8, 16}) {
            int value = ((fg >> shift & 255) * alpha + (bg >> shift & 255) * (255 - alpha)) / 255;
            rgb |= value << shift;
        }
        return rgb;
    }
    static void checkLightText(Page page, String label) {
        TextView title = (TextView) page.child("header_title");
        // Worst case: pure white wallpaper *and* pure white album cover behind the translucent layer.
        int background = composite(page.material.color, 0xffffffff);
        check(contrast(title.color, background) >= 4.5, label + ": title contrast " + contrast(title.color, background));
        for (String key : new String[]{"app_name", "header_artist", "media_elapsed_time", "media_total_time"}) {
            TextView text = (TextView) page.child(key);
            check(text.color == Page.EMPTY_SECONDARY, label + ": " + key + " light secondary ink");
            check(contrast(text.color, background) >= 4.5, label + ": " + key + " contrast " + contrast(text.color, background));
        }
        int dimmed = composite(184 << 24 | title.color & 0xffffff, background);
        check(contrast(dimmed, background) >= 4.5, label + ": dimmed lyric line contrast " + contrast(dimmed, background));
        SeekBar seek = (SeekBar) page.seekBar;
        check(seek.thumb == title.color && seek.progress == title.color && seek.track != seek.thumb,
                label + ": native progress keeps distinct active and inactive tints");
        for (String key : new String[]{"action0", "action1", "action2", "action3", "action4",
                "media_seamless_image", "actionPrev", "actionPlayPause", "actionNext"})
            check(((ImageView) page.child(key)).tint == title.color, label + ": light tint " + key);
        check(((ImageView) page.child("album_art")).tint == 0, label + ": publisher art is untouched");
        check(((TextView) page.child("media_seamless_text")).color == Page.EMPTY_SECONDARY, label + ": output label secondary");
    }
    public static void main(String[] args) {
        Page page = new Page();
        Configuration day = new Configuration(0x11), night = new Configuration(0x21);
        page.restyle(day);
        check(page.material.cover == null && page.material.color == Page.A13_GLASS,
                "no cover falls back to the unified dark glass");
        check(((TextView) page.child("header_title")).color == Page.EMPTY_PRIMARY, "primary text is light");
        checkLightText(page, "day");
        page.restyle(night);
        checkLightText(page, "night");
        check(page.material.color == Page.A13_GLASS, "light ink system is independent of system day/night");
        page.onConfigurationChanged(day);
        check(page.lyricRenders == 1, "bound card refreshes theme and lyrics");
        page.bound = false;
        page.onConfigurationChanged(night);
        check(page.lyricRenders == 1, "unbound card does not render");
        page.bound = true;

        Page art = new Page();
        Bitmap cover = new Bitmap(300, 300);
        art.lyricController = new MediaController(new MediaMetadata().album(cover));
        art.restyle(day);
        Bitmap small = art.material.cover;
        check(small != null && small.getWidth() <= 64 && small.getHeight() <= 64, "cover is reduced to <=64px before/after blur");
        check(HyperOsStyle.lastInputWidth <= 64, "blur input is <=64px wide");
        check(art.material.color == Page.A13_SCRIM, "cover uses the dark translucent scrim");
        checkLightText(art, "cover");
        int built = Bitmap.created;
        art.restyle(night);
        check(Bitmap.created == built && art.material.cover == small, "same cover is not rebuilt when restyled");
        Bitmap previous = small;
        art.lyricController.metadata.albumArt = null;
        art.lyricController.metadata.art = new Bitmap(120, 90);
        art.restyle(day);
        check(art.material.cover != previous && previous.isRecycled(), "song/cover change replaces and recycles the old bitmap");
        check(art.material.cover.getWidth() == 64 && art.material.cover.getHeight() == 48, "cover width capped at 64px, aspect preserved");
        check(HyperOsStyle.lastInputWidth == 64, "blur input width is 64");
        previous = art.material.cover;
        art.lyricController.metadata.art = null;
        art.restyle(day);
        check(art.material.cover == null && art.material.color == Page.A13_GLASS, "metadata without art falls back to dark glass");
        check(previous.isRecycled(), "removed cover bitmap is recycled");

        Page bound = new Page();
        ((ImageView) bound.child("album_art")).drawable = new BitmapDrawable(new Bitmap(50, 50));
        bound.restyle(day);
        check(bound.material.cover != null && bound.material.cover.getWidth() <= 64, "bound album_art BitmapDrawable is extracted small");
        check(bound.material.color == Page.A13_SCRIM, "drawable cover uses the dark scrim");

        Page plain = new Page();
        ((ImageView) plain.child("album_art")).drawable = new PlainDrawable(80, 80);
        plain.restyle(day);
        check(plain.material.cover != null && plain.material.cover.getWidth() <= 64, "generic album_art drawable is extracted small");
        checkLightText(plain, "drawable cover");

        Page dropped = new Page();
        dropped.lyricController = new MediaController(new MediaMetadata().album(new Bitmap(64, 64)));
        dropped.restyle(day);
        Bitmap held = dropped.ambientArt;
        check(held != null && dropped.material.cover == held, "ambient bitmap is held while playing");
        dropped.dropArt();
        check(dropped.ambientArt == null && dropped.ambientToken == null && dropped.material.cover == null && held.isRecycled(),
                "inactive state recycles the ambient bitmap and clears the backdrop");

        Page guarded = new Page();
        guarded.lyricController = new MediaController(new MediaMetadata().album(new Bitmap(100, 100)));
        guarded.restyle(night);
        int updates = guarded.material.updates;
        built = Bitmap.created;
        for (int sdk : new int[]{34, 35, 36, 37}) {
            Build.VERSION.SDK_INT = sdk;
            guarded.restyle(night);
            guarded.onConfigurationChanged(night);
            check(guarded.material.updates == updates, "HyperOS path is unchanged on " + sdk);
        }
        Build.VERSION.SDK_INT = 33;
        guarded.children.put("media_bg", new View());
        guarded.restyle(night);
        check(guarded.material.updates == updates, "keep an existing OEM backdrop");
        guarded.children.remove("media_bg");
        MiStepLegacyMedia.old = false;
        guarded.restyle(night);
        check(guarded.material.updates == updates, "newer media package excluded");
        MiStepLegacyMedia.old = true;
        guarded.legacy = false;
        guarded.restyle(night);
        check(guarded.material.updates == updates, "non-legacy player excluded");
        guarded.legacy = true;
        guarded.player = null;
        guarded.restyle(night);
        check(guarded.material.updates == updates, "not-yet-created view excluded");
        check(Bitmap.created == built, "excluded paths never build a cover bitmap");

        Page lifetime = new Page();
        lifetime.empty.setText("previous unavailable state");
        lifetime.controller = new Object();
        lifetime.clearSession();
        check(lifetime.releases == 1 && lifetime.player == null && lifetime.controller == null,
                "losing the session releases the independent player");
        int assignments = lifetime.empty.assignments;
        for (int i = 0; i < 20; i++) lifetime.clearSession();
        check(Page.NO_PLAYBACK.equals(lifetime.empty.getText()) && lifetime.empty.assignments == assignments
                && lifetime.releases == 1, "steady empty state lacks a player and avoids repeat layout changes");
        lifetime.setActive(true);
        check(lifetime.updates == 1, "reentry still runs the native binding");
        lifetime.player = new View();
        lifetime.controller = new Object();
        lifetime.setActive(false);
        check(lifetime.releases == 2 && lifetime.player == null && lifetime.controller == null,
                "switching away drops the native player view as well as subs");
        Build.VERSION.SDK_INT = 34;
        lifetime.setActive(true);
        lifetime.player = new View();
        lifetime.setActive(false);
        check(lifetime.unbinds == 1 && lifetime.releases == 2 && lifetime.player != null,
                "HyperOS keeps the earlier inactive-view behavior");
        System.out.println("A13 media material and lifecycle: " + checks + " checks passed");
    }
}
class Page extends View {
    __CONSTANTS__
    boolean legacy = true, bound = true, active;
    View player = new View(), seekBar = new SeekBar();
    Object controller;
    MediaController lyricController;
    Bitmap ambientArt;
    Object ambientToken;
    TextView empty = new TextView();
    Material material = new Material();
    int lyricRenders, releases, unbinds, updates;
    Map<String, View> children = new HashMap<>();
    Page() {
        for (String key : new String[]{"header_title", "header_artist", "media_elapsed_time", "media_total_time",
                "app_name", "media_seamless_text"})
            children.put(key, new TextView());
        for (String key : new String[]{"action0", "action1", "action2", "action3", "action4",
                "media_seamless_image", "album_art", "actionPrev", "actionPlayPause", "actionNext"})
            children.put(key, new ImageView());
        for (String key : new String[]{"media_progress_bar", "media_seamless", "media_seamless_button", "media_seamless_text_bg"})
            children.put(key, new View());
    }
    View optionalChild(String key) {return children.get(key);}
    View child(String key) {return Objects.requireNonNull(optionalChild(key));}
    void renderLyric() {lyricRenders++;}
    void releasePlayer() {releases++; player = null; controller = null;}
    void unbind() {unbinds++;}
    void update() {updates++;}
    void clearSession() {showA13EmptyMedia();}
    void restyle(Configuration c) {applyA13MediaMaterial(c);}
    void dropArt() {dropA13Artwork();}
    __PRODUCTION_METHODS__
}
class View {
    protected void onConfigurationChanged(Configuration c) {}
    boolean isAttachedToWindow() {return true;}
}
class TextView extends View {
    int color, assignments;
    String text = "";
    void setTextColor(int value) {color = value;}
    void setText(String value) {text = value; assignments++;}
    String getText() {return text;}
}
class TextUtils {static boolean equals(CharSequence a, CharSequence b) {return Objects.equals(a,b);}}
class ImageView extends View {
    int tint;
    Drawable drawable;
    void setImageTintList(ColorStateList value) {tint = value.color;}
    Drawable getDrawable() {return drawable;}
}
class SeekBar extends View {
    int thumb, progress, track;
    void setThumbTintList(ColorStateList c) {thumb = c.color;}
    void setProgressTintList(ColorStateList c) {progress = c.color;}
    void setProgressBackgroundTintList(ColorStateList c) {track = c.color;}
}
class Material {
    int color, updates;
    Bitmap cover;
    void setColor(int value) {color = value; updates++;}
    void setCover(Bitmap bitmap) {cover = bitmap;}
}
class ColorStateList {
    final int color;
    ColorStateList(int c) {color = c;}
    static ColorStateList valueOf(int c) {return new ColorStateList(c);}
}
class Configuration {
    static final int UI_MODE_NIGHT_MASK = 0x30, UI_MODE_NIGHT_YES = 0x20;
    final int uiMode;
    Configuration(int mode) {uiMode = mode;}
}
class Build {static class VERSION {static int SDK_INT = 33;}}
class MiStepUnifiedMediaView extends View {}
class MiStepLegacyMedia {static boolean old = true; static boolean usesOldMediaPackage() {return old;}}
class MiStepOs4Controls {static void failed(String label, Throwable error) {}}
class Bitmap {
    static int created;
    final int width, height;
    boolean recycled;
    Bitmap(int w, int h) {width = w; height = h; created++;}
    static Bitmap createBitmap(int w, int h, Config c) {return new Bitmap(w, h);}
    int getWidth() {return width;}
    int getHeight() {return height;}
    boolean isRecycled() {return recycled;}
    void recycle() {recycled = true;}
    static class Config {static final Config ARGB_8888 = new Config();}
}
class Rect {
    int left, top, right, bottom;
    Rect() {}
    Rect(int l, int t, int r, int b) {left = l; top = t; right = r; bottom = b;}
}
class RectF {
    RectF(float l, float t, float r, float b) {}
}
class Paint {
    static final int FILTER_BITMAP_FLAG = 2, DITHER_FLAG = 4;
    Paint(int flags) {}
}
class Canvas {
    Canvas(Bitmap target) {}
    void drawBitmap(Bitmap src, Rect srcRect, RectF dst, Paint p) {}
}
class Drawable {
    int getIntrinsicWidth() {return 0;}
    int getIntrinsicHeight() {return 0;}
    Rect copyBounds() {return new Rect();}
    void setBounds(Rect bounds) {}
    void setBounds(int l, int t, int r, int b) {}
    void draw(Canvas canvas) {}
}
class BitmapDrawable extends Drawable {
    final Bitmap bitmap;
    BitmapDrawable(Bitmap value) {bitmap = value;}
    Bitmap getBitmap() {return bitmap;}
}
class PlainDrawable extends Drawable {
    final int w, h;
    PlainDrawable(int width, int height) {w = width; h = height;}
    int getIntrinsicWidth() {return w;}
    int getIntrinsicHeight() {return h;}
}
class HyperOsStyle {
    static int calls, lastInputWidth;
    static Bitmap blurredBitmap(Bitmap source, int width, int height) {
        calls++;
        lastInputWidth = source.getWidth();
        return new Bitmap(width, height);
    }
}
class MediaMetadata {
    static final String METADATA_KEY_ALBUM_ART = "android.media.metadata.ALBUM_ART";
    static final String METADATA_KEY_ART = "android.media.metadata.ART";
    Bitmap albumArt, art;
    MediaMetadata album(Bitmap value) {albumArt = value; return this;}
    MediaMetadata art(Bitmap value) {art = value; return this;}
    Bitmap getBitmap(String key) {
        return METADATA_KEY_ALBUM_ART.equals(key) ? albumArt : METADATA_KEY_ART.equals(key) ? art : null;
    }
}
class MediaController {
    final MediaMetadata metadata;
    MediaController(MediaMetadata value) {metadata = value;}
    MediaMetadata getMetadata() {return metadata;}
}
'''
signatures = ("private boolean usesA13LegacyMedia()", "private boolean usesA13MediaMaterial()",
              "private void applyA13MediaMaterial(", "protected void onConfigurationChanged(",
              "void setActive(", "private void showA13EmptyMedia()", "private void updateA13Artwork()",
              "private static Bitmap smallCover(", "private static Bitmap drawableCover(", "private void dropA13Artwork()")
test = out / "A13MediaMaterialTest.java"
test.write_text(bench.replace("__CONSTANTS__", constants).replace("__PRODUCTION_METHODS__", "\n    ".join(map(method, signatures))),
                encoding="utf-8")
jdk = pathlib.Path(os.environ.get("MISTEP_JAVA_BIN") or pathlib.Path(os.environ["JAVA_HOME"]) / "bin")
subprocess.run([str(jdk / "javac.exe"), "-encoding", "UTF-8", "--release", "17", "-d", str(out), str(test)],
               check=True, timeout=30)
subprocess.run([str(jdk / "java.exe"), "-cp", str(out), "A13MediaMaterialTest"], check=True, timeout=30)
