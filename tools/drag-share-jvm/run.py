"""Exercise the production ClipData to share intent conversion."""
import os
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
out = Path(sys.argv[1]).resolve()
suite = Path(__file__).resolve().parent
android = Path(os.environ["MISTEP_ANDROID_JAR"])
classes = Path(os.environ["MISTEP_CLASSES"])
classpath = os.pathsep.join(map(str, (out, classes, android, root / "libs/xposed-api-82.jar")))
files = {
    "android/os/Parcelable.java": "package android.os; public interface Parcelable {}",
    "android/net/Uri.java": """package android.net;
public final class Uri implements android.os.Parcelable {
    private final java.net.URI uri;
    private Uri(String value) { uri = java.net.URI.create(value); }
    public static Uri parse(String s) { return new Uri(s); }
    public String getScheme() { return uri.getScheme(); }
    public String getAuthority() { return uri.getAuthority(); }
}""",
    "android/content/ClipDescription.java": """package android.content;
public final class ClipDescription {
    public static final String EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE";
    private final String[] mimeTypes;
    private android.os.PersistableBundle extras;
    ClipDescription(String[] mimeTypes) { this.mimeTypes = mimeTypes; }
    public int getMimeTypeCount() { return mimeTypes.length; }
    public String getMimeType(int i) { return mimeTypes[i]; }
    public android.os.PersistableBundle getExtras() { return extras; }
    public void setExtras(android.os.PersistableBundle extras) { this.extras = extras; }
}""",
    "android/os/PersistableBundle.java": """package android.os;
public class PersistableBundle {
    private final java.util.Map<String, Boolean> entries = new java.util.HashMap<>();
    public void putBoolean(String key, boolean value) { entries.put(key, value); }
    public boolean getBoolean(String key) { return entries.getOrDefault(key, false); }
}""",
    "android/content/ClipData.java": """package android.content;
import android.net.Uri;
public final class ClipData {
    public static final class Item {
        private final CharSequence text;
        private final Uri uri;
        private final Intent intent;
        public Item(Uri uri) { this(null, uri, null); }
        public Item(CharSequence text) { this(text, null, null); }
        public Item(Intent intent) { this(null, null, intent); }
        private Item(CharSequence text, Uri uri, Intent intent) {
            this.text = text;
            this.uri = uri;
            this.intent = intent;
        }
        public CharSequence getText() { return text; }
        public Uri getUri() { return uri; }
        public Intent getIntent() { return intent; }
    }
    private final ClipDescription description;
    private final java.util.List<Item> items = new java.util.ArrayList<>();
    public ClipData(CharSequence label, String[] types, Item first) {
        description = new ClipDescription(types);
        addItem(first);
    }
    public ClipDescription getDescription() { return description; }
    public void addItem(Item item) { items.add(item); }
    public int getItemCount() { return items.size(); }
    public Item getItemAt(int index) { return items.get(index); }
}""",
    "android/content/Intent.java": """package android.content;
import android.os.Parcelable;
import java.util.ArrayList;
public final class Intent {
    public static final String ACTION_SEND = "android.intent.action.SEND";
    public static final String ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE";
    public static final String EXTRA_STREAM = "android.intent.extra.STREAM";
    public static final String EXTRA_TEXT = "android.intent.extra.TEXT";
    public static final int FLAG_ACTIVITY_NEW_TASK = 0x10000000;
    public static final int FLAG_GRANT_READ_URI_PERMISSION = 1;
    public final String action;
    public final java.util.Map<String, Object> extras = new java.util.HashMap<>();
    public String type;
    public int flags;
    private ClipData data;
    public Intent(String action) { this.action = action; }
    public Intent addFlags(int flags) { this.flags |= flags; return this; }
    public Intent setType(String type) { this.type = type; return this; }
    public Intent putExtra(String k, String v) { extras.put(k, v); return this; }
    public Intent putExtra(String k, Parcelable v) { extras.put(k, v); return this; }
    public Intent putParcelableArrayListExtra(String k, ArrayList<? extends Parcelable> v) {
        extras.put(k, v); return this;
    }
    public void setClipData(ClipData data) { this.data = data; }
    public ClipData getClipData() { return data; }
}""",
}
for relative, content in files.items():
    path = out / "stubs" / relative
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")
subprocess.run([os.environ["MISTEP_JAVAC"], "--release", "17", "-cp", classpath,
                "-d", str(out), *map(str, sorted((out / "stubs").rglob("*.java"))),
                str(suite / "DragShareRegression.java")], check=True)
subprocess.run([os.environ["MISTEP_JAVA"], "-cp", classpath,
                "com.jiusis.mistep.DragShareRegression"], check=True)
