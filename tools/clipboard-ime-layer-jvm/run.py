"""Exercise the production API 34 IME layer hook with the real native-window identity checks."""
import ast
import os
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
src = root / 'module/src/main/java/com/jiusis/mistep'
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)

shared = ast.parse((root / 'tools/retained-window-jvm/run.py').read_text(encoding='utf-8-sig'))
fixtures = next(ast.literal_eval(node.value) for node in shared.body if isinstance(node, ast.Assign)
                and any(isinstance(name, ast.Name) and name.id == 'files' for name in node.targets))
files = {path: text for path, text in fixtures.items()
         if path.startswith(('android/', 'de/robv/')) and not path.endswith('XC_MethodHook.java')}
files['android/os/Build.java'] = '''package android.os;
public class Build {
    public static class VERSION { public static int SDK_INT; }
}
'''
files['de/robv/android/xposed/XC_MethodHook.java'] = '''package de.robv.android.xposed;
public class XC_MethodHook {
    protected void afterHookedMethod(MethodHookParam call) {}
    public void run(MethodHookParam call) { afterHookedMethod(call); }
    public static class MethodHookParam {
        public Object thisObject, result;
        public boolean failed, changed;
        public boolean hasThrowable() { return failed; }
        public Object getResult() { return result; }
        public void setResult(Object value) { result = value; changed = true; }
    }
}
'''
files['de/robv/android/xposed/XposedHelpers.java'] = files['de/robv/android/xposed/XposedHelpers.java'].replace(
    'public class XposedHelpers {', '''public class XposedHelpers {
public static void findAndHookMethod(Class<?> type, String method, XC_MethodHook hook) {
    if (!"needsRelativeLayeringToIme".equals(method)) throw new IllegalArgumentException(method);
    XposedBridge.hook = hook;
}
''')
source = (src / 'HostEntry.java').read_text(encoding='utf-8-sig')
start = source.index('    private void installClipboardImeLayerPolicy(ClassLoader cl) {')
end = source.index('\n    private void ', start + 10)
files['com/jiusis/mistep/HostEntry.java'] = '''package com.jiusis.mistep;
import android.view.WindowManager;
import de.robv.android.xposed.*;
class HostEntry {
    static class ZoomTarget {
        final Object display;
        final Object globalLock = new Object();
        ZoomTarget(Object display) { this.display = display; }
    }
    static class KeyguardZoom {
        boolean locked;
        boolean blocked() { return locked; }
    }
    static final KeyguardZoom sKeyguardZoom = new KeyguardZoom();
    static ZoomTarget sZoomTarget;
    static Object sDisplayContent;
    static boolean sZoomed;
    static void log(String message) {}
    static void install() { new HostEntry().installClipboardImeLayerPolicy(HostEntry.class.getClassLoader()); }
''' + source[start:end] + '\n}'
files['com/jiusis/mistep/MiStepWindowLayers.java'] = '''package com.jiusis.mistep;
class MiStepWindowLayers { static final int SYSTEM_UI_DIALOG = 2017; }
'''
files['com/jiusis/mistep/ClipboardImeLayerTest.java'] = '''package com.jiusis.mistep;
import android.content.Context;
import android.os.Build;
import android.view.WindowManager.LayoutParams;
import de.robv.android.xposed.*;

public final class ClipboardImeLayerTest {
    public static class Service { public Context mContext = new Context(); }
    public static class Display { public Service mWmService = new Service(); }
    public static class Session { public int mUid = 1000; }
    public static class Window {
        public final LayoutParams mAttrs = new LayoutParams();
        public final Session mSession = new Session();
        public int mOwnerUid = 1000;
        public Display display;
        public Display getDisplayContent() { return display; }
    }

    private static int checks;
    private static void check(boolean valid, String message) {
        checks++;
        if (!valid) throw new AssertionError(message);
    }

    private static Window fixture() {
        Window window = new Window();
        window.display = new Display();
        window.mAttrs.title = "MiStepClipboard";
        window.mAttrs.type = MiStepWindowLayers.SYSTEM_UI_DIALOG;
        HostEntry.sZoomed = true;
        HostEntry.sDisplayContent = window.display;
        HostEntry.sZoomTarget = new HostEntry.ZoomTarget(window.display);
        HostEntry.sKeyguardZoom.locked = false;
        return window;
    }

    private static XC_MethodHook.MethodHookParam call(Window window, boolean nativeValue, boolean failed) {
        var result = new XC_MethodHook.MethodHookParam();
        result.thisObject = window;
        result.result = nativeValue;
        result.failed = failed;
        return result;
    }

    private static void dispatch(XC_MethodHook.MethodHookParam result) {
        synchronized (HostEntry.sZoomTarget.globalLock) { XposedBridge.hook.run(result); }
    }

    private static void untouched(Window window, String message) {
        var result = call(window, true, false);
        dispatch(result);
        check(!result.changed && Boolean.TRUE.equals(result.result), message);
    }

    public static void main(String[] args) {
        for (int sdk : new int[]{35, 36, 37}) {
            Build.VERSION.SDK_INT = sdk;
            HostEntry.install();
            check(XposedBridge.hook == null, "API " + sdk + " must keep native behavior");
        }
        Build.VERSION.SDK_INT = 33;
        HostEntry.install();
        check(XposedBridge.hook != null, "API 33 must install the compatible IME layer hook");
        XposedBridge.hook = null;
        Build.VERSION.SDK_INT = 34;
        HostEntry.install();
        check(XposedBridge.hook != null, "the observed WMS method is hooked");
        var result = call(fixture(), true, false);
        dispatch(result);
        check(result.changed && Boolean.FALSE.equals(result.result), "keep the own popup at its absolute layer");
        result = call(fixture(), false, false);
        dispatch(result);
        check(!result.changed, "native absolute layering does not need an override");
        result = call(fixture(), true, true);
        dispatch(result);
        check(!result.changed, "native exception stays visible");
        result = call(fixture(), true, false);
        XposedBridge.hook.run(result);
        check(!result.changed, "no override outside the WMS lock");
        Window window = fixture();
        HostEntry.sZoomed = false;
        untouched(window, "ordinary display is unaffected");
        window = fixture();
        HostEntry.sKeyguardZoom.locked = true;
        untouched(window, "locked state stays native");
        window = fixture();
        HostEntry.sDisplayContent = new Display();
        untouched(window, "different zoom display stays native");
        window = fixture();
        window.display = new Display();
        untouched(window, "other-display clipboard stays native");
        window = fixture();
        window.mAttrs.title = "MiStepTilePicker";
        untouched(window, "other SystemUI dialog stays native");
        window = fixture();
        window.mAttrs.type = 2038;
        untouched(window, "different window type stays native");
        window = fixture();
        window.mAttrs.packageName = "different.app";
        untouched(window, "another app cannot claim the clipboard layer");
        window = fixture();
        window.mSession.mUid = 1001;
        untouched(window, "other WindowManager session stays native");
        window = fixture();
        window.display.mWmService.mContext.pm.fail = true;
        untouched(window, "unknown UID ownership keeps native layering");
        System.out.println("SDK34 clipboard IME window layering checks=" + checks + " passed");
    }
}
'''

paths = []
for name, text in files.items():
    path = out / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding='utf-8')
    paths.append(str(path))
paths.append(str(src / 'MiStepWindowIdentity.java'))
jdk = Path(os.environ['MISTEP_JAVA_BIN'])
subprocess.run([str(jdk / 'javac.exe'), '-encoding', 'UTF-8', '--release', '17', '-d', str(out),
                *paths], check=True)
subprocess.run([str(jdk / 'java.exe'), '-cp', str(out), 'com.jiusis.mistep.ClipboardImeLayerTest'],
               check=True)
