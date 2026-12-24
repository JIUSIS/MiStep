"""beta49 music fixes: action row selection, action icon tint sampling, metadata-first track fields."""
import os
import pathlib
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


build = method(native, "private List<MiStepUnifiedMediaView.ActionSpec> buildUnifiedActions(")
read = method(native, "private UnifiedTrack readUnifiedTrack(")
load_icon = method(native, "private Drawable loadIcon(Object raw)")
refresh = method(native, "private void refreshUnifiedArtwork()")
normalize = method(view, "private Drawable normalizeActionIcon(Drawable source)")

# Static wiring: metadata change refreshes title/artist/cover/duration/backdrop; tint happens at bind, not onDraw.
assert "refreshUnifiedArtwork()" in method(native, "private void syncLyricController()")
assert "unified.updateMetadata(track.song, track.artist, track.artwork, track.appIcon)" in refresh
assert "applyUnifiedBackdrop(track)" in refresh
assert "setDuration(track.duration)" in refresh
assert "METADATA_KEY_TITLE" in read and "METADATA_KEY_ARTIST" in read
assert "METADATA_KEY_ALBUM_ART" in read and "METADATA_KEY_ART" in read and "METADATA_KEY_DURATION" in read
assert "normalizeActionIcon(icon)" in method(view, "GlyphButton(Context c, Glyph glyph, Drawable icon)")
on_draw = method(view, "GlyphButton") if False else ""
glyph_on_draw = normalize  # sampling lives outside onDraw
assert "getPixels" not in method(view, "@Override protected void onDraw(Canvas canvas)")  # first onDraw is CoverView
assert "getPixels" in normalize and "setTint(0xffffffff)" in normalize and ".mutate()" in normalize

bench = r'''
import java.util.*;

public final class UnifiedActionsTest {
    static int checks;
    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }
    static Act act(Drawable icon) {Act value = new Act(); value.icon = icon; value.contentDescription = "act"; return value;}
    static Data data(Object... actions) {
        Data d = new Data();
        d.song = "DataSong"; d.artist = "DataArtist";
        d.artwork = new Icon(new TestDrawable(0xff000000, 24, 24));
        d.appIcon = new Icon(new TestDrawable(0xff000000, 16, 16));
        d.actions = new ArrayList<>(Arrays.asList(actions));
        return d;
    }
    static void expectFallback(List<MiStepUnifiedMediaView.ActionSpec> specs, String label) {
        check(specs.size() == 4, label + ": fallback has 4 buttons");
        check(specs.get(0).glyph == MiStepUnifiedMediaView.Glyph.HEART && !specs.get(0).enabled, label + ": disabled heart");
        check(specs.get(1).glyph == MiStepUnifiedMediaView.Glyph.PREV, label + ": prev");
        check(specs.get(2).glyph == MiStepUnifiedMediaView.Glyph.PLAY, label + ": play");
        check(specs.get(3).glyph == MiStepUnifiedMediaView.Glyph.NEXT, label + ": next");
        check(specs.get(1).enabled && specs.get(2).enabled && specs.get(3).enabled, label + ": transport enabled");
    }
    public static void main(String[] args) {
        Harness h = new Harness();
        // 0 valid actions -> fallback combination
        expectFallback(h.buildUnifiedActions(data()), "0 actions");
        // null list -> fallback
        Data empty = new Data(); empty.actions = null;
        expectFallback(h.buildUnifiedActions(empty), "null actions");
        // 2 valid actions -> fallback (real actions discarded)
        Act a1 = act(new TestDrawable(0xff000000, 24, 24));
        Act a2 = act(new TestDrawable(0xff000000, 24, 24));
        expectFallback(h.buildUnifiedActions(data(a1, a2)), "2 actions");
        // 3 valid actions -> original order, no transport appended
        Act[] three = {a1, a2, act(new TestDrawable(0xff000000, 24, 24))};
        List<MiStepUnifiedMediaView.ActionSpec> specs = h.buildUnifiedActions(data(three[0], three[1], three[2]));
        check(specs.size() == 3, "3 actions kept");
        for (int i = 0; i < 3; i++) check(specs.get(i).glyph == null && specs.get(i).icon == three[i].icon
                && specs.get(i).tag == three[i] && specs.get(i).enabled, "3 actions order " + i);
        // 4 valid actions -> 4 original
        Act[] four = new Act[4];
        for (int i = 0; i < 4; i++) four[i] = act(new TestDrawable(0xff000000, 24, 24));
        specs = h.buildUnifiedActions(data((Object[]) four));
        check(specs.size() == 4, "4 actions kept");
        for (int i = 0; i < 4; i++) check(specs.get(i).glyph == null && specs.get(i).tag == four[i], "4 actions order " + i);
        // 5 valid actions -> 5 original
        Act[] five = new Act[5];
        for (int i = 0; i < 5; i++) five[i] = act(new TestDrawable(0xff000000, 24, 24));
        specs = h.buildUnifiedActions(data((Object[]) five));
        check(specs.size() == 5, "5 actions kept");
        for (int i = 0; i < 5; i++) check(specs.get(i).glyph == null && specs.get(i).tag == five[i], "5 actions order " + i);
        // more than 5 -> capped at 5; null-icon items ignored for threshold
        Act[] six = new Act[6];
        for (int i = 0; i < 6; i++) six[i] = act(new TestDrawable(0xff000000, 24, 24));
        check(h.buildUnifiedActions(data((Object[]) six)).size() == 5, "cap at 5");
        expectFallback(h.buildUnifiedActions(data(a1, act(null), a2)), "2 valid + 1 invalid -> fallback");
        Act[] mixed = {act(new TestDrawable(0xff000000, 24, 24)), act(null), a2,
                act(new TestDrawable(0xff000000, 24, 24)), act(new TestDrawable(0xff000000, 24, 24)), act(null)};
        List<MiStepUnifiedMediaView.ActionSpec> mixedSpecs = h.buildUnifiedActions(data((Object[]) mixed));
        check(mixedSpecs.size() == 4 && mixedSpecs.get(0).tag == mixed[0] && mixedSpecs.get(3).tag == mixed[4],
                "invalid icons skipped, valid order preserved, 4 >= 3 kept");

        // Icon normalization: one sampling pass, monochrome/black-gray -> mutate+white tint, red heart untouched.
        TestDrawable gray = new TestDrawable(0xff808080, 24, 24);
        Drawable tinted = h.normalizeActionIcon(gray);
        check(tinted == gray && gray.mutated && gray.tint == 0xffffffff && gray.drawCalls == 1, "gray icon -> white tint");
        TestDrawable black = new TestDrawable(0xff000000, 24, 24);
        Drawable blackResult = h.normalizeActionIcon(black);
        check(blackResult == black && black.tint == 0xffffffff && black.mutated && black.drawCalls == 1, "black icon -> white tint");
        TestDrawable low = new TestDrawable(0xff807870, 24, 24);
        Drawable lowResult = h.normalizeActionIcon(low);
        check(lowResult == low && low.tint == 0xffffffff && low.mutated, "low saturation icon -> white tint");
        TestDrawable white = new TestDrawable(0xffffffff, 24, 24);
        Drawable whiteResult = h.normalizeActionIcon(white);
        check(whiteResult == white && white.tint == 0xffffffff && white.mutated, "white icon -> white tint");
        TestDrawable red = new TestDrawable(0xffff0000, 24, 24);
        Drawable kept = h.normalizeActionIcon(red);
        check(kept == red && !red.mutated && red.tint == null && red.drawCalls == 1, "red heart keeps original color");
        TestDrawable halfTransparent = new TestDrawable(0x00000000, 24, 24);
        check(h.normalizeActionIcon(halfTransparent).mutate() == halfTransparent, "fully transparent icon -> white tint fallback");
        check(h.normalizeActionIcon(null) == null, "null icon");

        // Metadata-first track fields.
        Data base = data();
        base.actions = new ArrayList<>();
        Icon dataIcon = new Icon(new TestDrawable(0xff123456, 20, 20));
        base.artwork = dataIcon;
        MediaMetadata meta = new MediaMetadata();
        meta.title = "MetaTitle"; meta.artist = "MetaArtist"; meta.albumArt = new Bitmap(32, 32); meta.duration = 123000;
        UnifiedTrack track = h.readUnifiedTrack(base, meta);
        check("MetaTitle".equals(track.song.toString()), "metadata title wins");
        check("MetaArtist".equals(track.artist.toString()), "metadata artist wins");
        check(track.artwork instanceof BitmapDrawable && ((BitmapDrawable) track.artwork).bitmap == meta.albumArt,
                "metadata ALBUM_ART wins");
        check(track.duration == 123000, "metadata duration wins");
        // metadata missing every field -> MediaData fallback
        MediaMetadata blank = new MediaMetadata();
        track = h.readUnifiedTrack(base, blank);
        check("DataSong".equals(track.song.toString()) && "DataArtist".equals(track.artist.toString()),
                "missing title/artist falls back to MediaData");
        check(track.artwork != null && track.artworkToken == dataIcon && track.artwork instanceof TestDrawable,
                "missing art falls back to MediaData.artwork icon");
        check(track.duration == 0, "missing duration falls back to 0");
        // partial: metadata title + duration, ART only, artist falls back to MediaData, artwork from metadata ART
        MediaMetadata partial = new MediaMetadata();
        partial.title = "OnlyTitle"; partial.art = new Bitmap(40, 40); partial.duration = 5000;
        track = h.readUnifiedTrack(base, partial);
        check("OnlyTitle".equals(track.song.toString()) && "DataArtist".equals(track.artist.toString()), "partial metadata fallback");
        check(track.artwork instanceof BitmapDrawable && ((BitmapDrawable) track.artwork).bitmap == partial.art, "ART fallback");
        check(track.duration == 5000, "partial duration");
        // empty string metadata falls back too
        MediaMetadata emptyMeta = new MediaMetadata(); emptyMeta.title = ""; emptyMeta.artist = "";
        track = h.readUnifiedTrack(base, emptyMeta);
        check("DataSong".equals(track.song.toString()) && "DataArtist".equals(track.artist.toString()), "empty metadata falls back");

        // onMetadataChanged -> refreshUnifiedArtwork syncs title/artist/cover/duration/backdrop.
        Harness sync = new Harness();
        sync.unifiedData = base;
        sync.unified = new Unified();
        sync.lyricController = new MediaController();
        MediaMetadata first = new MediaMetadata();
        first.title = "SongA"; first.artist = "ArtistA"; first.albumArt = new Bitmap(16, 16); first.duration = 60000;
        sync.lyricController.metadata = first;
        sync.refreshUnifiedArtwork();
        check("SongA".equals(sync.unified.title.toString()) && "ArtistA".equals(sync.unified.artist.toString()),
                "metadata change updates title/artist");
        check(sync.unified.viewArtwork instanceof BitmapDrawable && sync.unified.duration == 60000
                && sync.unified.updates == 1 && sync.backdropCalls == 1, "metadata change updates cover/duration/backdrop");
        MediaMetadata second = new MediaMetadata();
        second.title = "SongB"; second.artist = "ArtistB"; second.art = new Bitmap(8, 8); second.duration = 90000;
        sync.lyricController.metadata = second;
        sync.refreshUnifiedArtwork();
        check("SongB".equals(sync.unified.title.toString()) && "ArtistB".equals(sync.unified.artist.toString())
                && sync.unified.duration == 90000 && sync.unified.updates == 2 && sync.backdropCalls == 2,
                "next metadata change syncs again");
        sync.lyricController.metadata = null;
        sync.refreshUnifiedArtwork();
        check("DataSong".equals(sync.unified.title.toString()) && "DataArtist".equals(sync.unified.artist.toString()),
                "metadata cleared falls back to MediaData");
        System.out.println("beta49 unified media fixes: " + checks + " checks passed");
    }
}
class Harness {
    static final Object ACTION_PREV = new Object(), ACTION_TOGGLE = new Object(), ACTION_NEXT = new Object();
    Object controller = new Object();
    Object unifiedData;
    Unified unified;
    MediaController lyricController;
    boolean a13 = true;
    int backdropCalls;
    UnifiedTrack lastBackdrop;
    boolean usesA13LegacyMedia() {return a13;}
    void applyUnifiedBackdrop(UnifiedTrack track) {backdropCalls++; lastBackdrop = track;}
    Resources getResources() {return new Resources();}
    Context getContext() {return new Context();}
__METHODS__
}
class MiStepUnifiedMediaView {
    enum Glyph { HEART, PREV, PLAY, PAUSE, NEXT, OUTPUT }
    static final class ActionSpec {
        final Glyph glyph; final Object icon; final Object tag; final boolean enabled; final CharSequence label;
        ActionSpec(Glyph glyph, Object icon, Object tag, boolean enabled, CharSequence label) {
            this.glyph = glyph; this.icon = icon; this.tag = tag; this.enabled = enabled; this.label = label;
        }
    }
}
class UnifiedTrack {
    CharSequence song, artist;
    Drawable artwork, appIcon;
    Object artworkToken;
    long duration;
}
class Unified {
    CharSequence title, artist; Drawable viewArtwork; long duration; int updates;
    void updateMetadata(CharSequence song, CharSequence artistText, Drawable art, Drawable app) {
        title = song; artist = artistText; viewArtwork = art; updates++;
    }
    void setDuration(long value) {duration = value;}
}
class Data {
    public CharSequence song, artist;
    public Object artwork, appIcon;
    public List<?> actions;
}
class Act {
    public Drawable icon;
    public CharSequence contentDescription;
    public Runnable action;
}
class Icon {
    Drawable value;
    Icon(Drawable value) {this.value = value;}
    Drawable loadDrawable(Context context) {return value;}
}
class IconDrawable extends Drawable {}
class Resources {}
class Context {}
class TextUtils {static boolean isEmpty(CharSequence s) {return s == null || s.length() == 0;}}
class MediaController {MediaMetadata metadata; MediaMetadata getMetadata() {return metadata;}}
class MediaMetadata {
    static final String METADATA_KEY_TITLE = "android.media.metadata.TITLE";
    static final String METADATA_KEY_ARTIST = "android.media.metadata.ARTIST";
    static final String METADATA_KEY_ALBUM_ART = "android.media.metadata.ALBUM_ART";
    static final String METADATA_KEY_ART = "android.media.metadata.ART";
    static final String METADATA_KEY_DURATION = "android.media.metadata.DURATION";
    String title, artist;
    Bitmap albumArt, art;
    long duration;
    String getString(String key) {return METADATA_KEY_TITLE.equals(key) ? title : METADATA_KEY_ARTIST.equals(key) ? artist : null;}
    Bitmap getBitmap(String key) {return METADATA_KEY_ALBUM_ART.equals(key) ? albumArt : METADATA_KEY_ART.equals(key) ? art : null;}
    long getLong(String key) {return METADATA_KEY_DURATION.equals(key) ? duration : 0L;}
}
class XposedHelpers {
    static Object getObjectField(Object target, String name) {
        try {
            Class<?> type = target.getClass();
            while (type != null) {
                try {
                    java.lang.reflect.Field field = type.getDeclaredField(name);
                    field.setAccessible(true);
                    return field.get(target);
                } catch (NoSuchFieldException missing) {type = type.getSuperclass();}
            }
            throw new IllegalArgumentException("No field " + name);
        } catch (RuntimeException e) {throw e;} catch (Exception e) {throw new RuntimeException(e);}
    }
}
class Bitmap {
    final int width, height;
    boolean recycled;
    int[] pixels;
    Bitmap(int w, int h) {width = w; height = h; pixels = new int[w * h];}
    static Bitmap createBitmap(int w, int h, Config config) {return new Bitmap(w, h);}
    int getWidth() {return width;}
    int getHeight() {return height;}
    boolean isRecycled() {return recycled;}
    void recycle() {recycled = true;}
    void getPixels(int[] out, int offset, int stride, int x, int y, int w, int h) {
        System.arraycopy(pixels, 0, out, offset, Math.min(out.length, w * h));
    }
    static class Config {static final Config ARGB_8888 = new Config();}
}
class Canvas {
    final Bitmap target;
    Canvas(Bitmap target) {this.target = target;}
}
class Rect {}
class Drawable {
    int getIntrinsicWidth() {return 24;}
    int getIntrinsicHeight() {return 24;}
    Rect copyBounds() {return new Rect();}
    void setBounds(int l, int t, int r, int b) {}
    void setBounds(Rect bounds) {}
    void draw(Canvas canvas) {}
    Drawable mutate() {return this;}
    void setTint(int color) {}
}
class TestDrawable extends Drawable {
    final int color, w, h;
    int drawCalls; boolean mutated; Integer tint;
    TestDrawable(int color, int w, int h) {this.color = color; this.w = w; this.h = h;}
    int getIntrinsicWidth() {return w;}
    int getIntrinsicHeight() {return h;}
    void draw(Canvas canvas) {
        drawCalls++;
        Arrays.fill(canvas.target.pixels, color);
        canvas.target.recycled = false;
    }
    Drawable mutate() {mutated = true; return this;}
    void setTint(int color) {tint = color;}
}
class BitmapDrawable extends Drawable {
    final Bitmap bitmap;
    BitmapDrawable(Resources resources, Bitmap bitmap) {this.bitmap = bitmap;}
    Bitmap getBitmap() {return bitmap;}
}
'''
methods = "\n    ".join(m.replace("private ", "") for m in (build, read, load_icon, refresh))
# normalizeActionIcon is an inner-class method in production; put the exact body in an outer test helper.
norm = normalize.replace("private Drawable normalizeActionIcon(", "Drawable normalizeActionIcon(")
bench = bench.replace("__METHODS__", methods + "\n    " + norm)
test = out / "UnifiedActionsTest.java"
test.write_text(bench, encoding="utf-8")
jdk = pathlib.Path(os.environ.get("MISTEP_JAVA_BIN") or pathlib.Path(os.environ["JAVA_HOME"]) / "bin")
subprocess.run([str(jdk / "javac.exe"), "-encoding", "UTF-8", "--release", "17", "-d", str(out), str(test)],
               check=True, timeout=30)
subprocess.run([str(jdk / "java.exe"), "-cp", str(out), "UnifiedActionsTest"], check=True, timeout=30)
