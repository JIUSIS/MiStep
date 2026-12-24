"""Replay the production controller with a failing document provider and recreated pages."""
import subprocess


def run(root, out, jdk):
    dest = out / 'export-lifecycle'
    sources = {
        'android/content/Context.java': '''package android.content;
public class Context {
    private final ContentResolver resolver = new ContentResolver();
    public java.io.File getNoBackupFilesDir() { return new java.io.File(System.getProperty("test.private")); }
    public java.io.File getCacheDir() { return new java.io.File(getNoBackupFilesDir(), "cache"); }
    public Context getApplicationContext() { return this; }
    public ContentResolver getContentResolver() { return resolver; }
}''',
        'android/content/ContentResolver.java': '''package android.content;
import java.io.*;
public class ContentResolver {
    public static final ByteArrayOutputStream target = new ByteArrayOutputStream();
    public static boolean fail, canDelete = true, deleted;
    public OutputStream openOutputStream(android.net.Uri uri, String mode) {
        target.reset();
        deleted = false;
        return new OutputStream() {
            public void write(int value) { target.write(value); }
            public void close() throws IOException { if (fail) throw new IOException("provider close"); }
        };
    }
}''',
        'android/content/Intent.java': '''package android.content;
import android.net.Uri;
public class Intent {
    public static final String ACTION_CREATE_DOCUMENT="create", CATEGORY_OPENABLE="openable", EXTRA_TITLE="title";
    public String title;
    private Uri uri;
    public Intent(String action) {}
    public Intent addCategory(String category) { return this; }
    public Intent setType(String type) { return this; }
    public Intent putExtra(String key, String value) { title=value; return this; }
    public Intent setData(Uri uri) { this.uri=uri; return this; }
    public Uri getData() { return uri; }
}''',
        'android/app/Activity.java': '''package android.app;
import android.content.*;
public class Activity extends Context {
    public static final int RESULT_OK=-1, RESULT_CANCELED=0;
    public boolean finished, pickerMissing;
    public Intent opened;
    public Context getApplicationContext() { return new Context(); }
    public boolean isFinishing() { return finished; }
    public boolean isDestroyed() { return finished; }
    public void startActivityForResult(Intent intent, int request) {
        if (pickerMissing) throw new IllegalStateException("missing picker");
        opened=intent;
    }
}''',
        'android/net/Uri.java': '''package android.net;
public class Uri { public String getScheme() { return "content"; } }''',
        'android/provider/DocumentsContract.java': '''package android.provider;
import android.content.*;
import android.net.Uri;
public class DocumentsContract {
    public static boolean isDocumentUri(Context ctx, Uri uri) { return true; }
    public static boolean deleteDocument(ContentResolver resolver, Uri uri) {
        if (!ContentResolver.canDelete) return false;
        ContentResolver.deleted=true;
        ContentResolver.target.reset();
        return true;
    }
}''',
        'android/os/Bundle.java': '''package android.os;
public class Bundle {
    private final java.util.Map<String,String> values=new java.util.HashMap<>();
    public String getString(String key, String fallback) { return values.getOrDefault(key,fallback); }
    public String getString(String key) { return values.get(key); }
    public void putString(String key,String value) { values.put(key,value); }
}''',
        'android/os/Looper.java': '''package android.os;
public class Looper { public static Looper getMainLooper() { return new Looper(); } }''',
        'android/os/Handler.java': '''package android.os;
public class Handler {
    private static final java.util.concurrent.BlockingQueue<Runnable> posts=
            new java.util.concurrent.LinkedBlockingQueue<>();
    public Handler(Looper looper) {}
    public void post(Runnable action) { posts.add(action); }
    public static void step() throws Exception {
        Runnable action=posts.poll(5, java.util.concurrent.TimeUnit.SECONDS);
        if (action==null) throw new AssertionError("missing worker result");
        action.run();
    }
}''',
        'android/widget/Toast.java': '''package android.widget;
public class Toast {
    public static final int LENGTH_SHORT=0;
    public static Toast makeText(android.content.Context ctx,String text,int duration) { return new Toast(); }
    public void show() {}
}''',
        'android/util/Log.java': '''package android.util;
public class Log {
    public static void e(String tag,String text,Throwable error) { error.printStackTrace(); }
}''',
        'com/jiusis/mistep/RuntimeDiagnosticCollector.java': '''package com.jiusis.mistep;
import java.util.List;
class RuntimeDiagnosticCollector {
    static int captures;
    static RuntimeDiagnosticBundle collect(android.content.Context ctx,String description) {
        captures++;
        return new RuntimeDiagnosticBundle("test",List.of(new RuntimeDiagnosticBundle.Part(
                "02-root.txt","OK","root","0",0,1))).withDescription(description);
    }
}''',
        'com/jiusis/mistep/ExportLifecycleTest.java': '''package com.jiusis.mistep;
import android.app.Activity;
import android.content.*;
import android.os.*;
import android.net.Uri;
import java.nio.file.*;
import java.util.Arrays;

public class ExportLifecycleTest {
    private static void check(boolean ok,String message) { if (!ok) throw new AssertionError(message); }
    private static void test() throws Exception {
        Activity first = new Activity();
        RuntimeLogController logs = new RuntimeLogController(first,null);
        logs.setVisible(true);
        logs.resume();
        logs.description("fixture");
        logs.runAction();
        check(logs.busy(),"capture blocked");
        first.finished=true;
        logs.close();
        Handler.step();
        check(first.opened==null,"finished page launched picker");

        Activity next = new Activity();
        logs = new RuntimeLogController(next,null);
        logs.setVisible(true);
        logs.resume();
        check(logs.hasPending() && !logs.busy(),"recreated page lost capture");
        next.pickerMissing=true;
        logs.runAction();
        check(logs.hasPending() && !logs.busy(),"picker failure lost capture");
        next.pickerMissing=false;
        logs.runAction();
        String name = next.opened.title;
        Path archive = next.getNoBackupFilesDir().toPath().resolve("runtime-logs").resolve(name);
        byte[] original = Files.readAllBytes(archive);
        Bundle state = new Bundle();
        logs.save(state);
        logs.close();

        Activity recreated = new Activity();
        logs = new RuntimeLogController(recreated,state);
        check(logs.busy(),"lost in-flight picker after configuration change");
        logs.onResult(RuntimeLogController.EXPORT_REQUEST,Activity.RESULT_CANCELED,null);
        check(logs.hasPending() && !logs.busy(),"cancel lost capture");
        logs.runAction();
        check(name.equals(recreated.opened.title),"different archive opened on retry");
        Intent target = new Intent("result").setData(new Uri());
        ContentResolver.fail=true;
        logs.onResult(RuntimeLogController.EXPORT_REQUEST,Activity.RESULT_OK,target);
        Handler.step();
        check(ContentResolver.deleted,"partial output was not removed");
        check(logs.hasPending() && Arrays.equals(original,Files.readAllBytes(archive)),
                "write failure changed archive");
        logs.runAction();
        ContentResolver.fail=false;
        logs.onResult(RuntimeLogController.EXPORT_REQUEST,Activity.RESULT_OK,target);
        Handler.step();
        check(Arrays.equals(original,ContentResolver.target.toByteArray()),"retry did not write original bytes");
        check(!logs.hasPending() && !Files.exists(archive),"successful save left staged archive");
        check(RuntimeDiagnosticCollector.captures==1,"save triggered another capture");
        logs.runAction();
        Handler.step();
        logs.discard();
        Handler.step();
        check(!logs.hasPending() && !Files.exists(archive),"discard left staged archive");
    }
    public static void main(String[] args) {
        try {
            test();
            System.out.println("Production export lifecycle: page destruction, picker recreation, cancel, failed write, same-ZIP retry and discard passed");
            System.exit(0);
        } catch (Throwable error) {
            error.printStackTrace();
            System.exit(1);
        }
    }
}'''
    }
    for name, data in sources.items():
        path = dest / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(data, encoding='utf-8')
    prod = root / 'module/src/main/java/com/jiusis/mistep'
    subprocess.run([str(jdk / 'javac.exe'), '-encoding', 'UTF-8', '--release', '17', '-d', str(dest),
                    *[str(dest / name) for name in sources],
                    *[str(prod / name) for name in ('RuntimeLogController.java', 'RuntimeDiagnosticBundle.java',
                                                     'RuntimeLogText.java', 'RuntimeLogFiles.java')]],
                   check=True)
    subprocess.run([str(jdk / 'java.exe'), '-Dtest.private=' + str(dest / 'private'), '-cp', str(dest),
                    'com.jiusis.mistep.ExportLifecycleTest'], check=True, timeout=30)
