"""Run the production brightness adapter against the inspected display APIs."""
from pathlib import Path
import os
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
out = Path(sys.argv[1])
jdk = Path(os.environ['MISTEP_JAVA_BIN'])
files = {
    'android/content/Context.java': """package android.content;
import android.hardware.display.DisplayManager;
public class Context {
    public final DisplayManager displays = new DisplayManager();
    public <T> T getSystemService(Class<T> type) { return type.cast(displays); }
    public ClassLoader getClassLoader() { return getClass().getClassLoader(); }
}""",
    'android/content/res/Resources.java': """package android.content.res;
public class Resources {
    public static int policy;
    public static Resources getSystem() { return new Resources(); }
    public int getIdentifier(String name, String type, String pkg) {
        if (!name.equals("config_refactor_brightness_policy") || !type.equals("bool")
                || !pkg.equals("android")) throw new AssertionError(name);
        return policy < 0 ? 0 : 1;
    }
    public boolean getBoolean(int id) { return policy == 1; }
}""",
    'android/view/Display.java': """package android.view;
public class Display {
    public static final int DEFAULT_DISPLAY = 0;
    public static class Info {
        public float brightness = .4f, brightnessMinimum = .1f, brightnessMaximum = .8f;
    }
    public final Info info = new Info();
    public Info getBrightnessInfo() { return info; }
}""",
    'android/hardware/display/DisplayManager.java': """package android.hardware.display;
import android.view.Display;
public class DisplayManager {
    public final Display display = new Display();
    public int previews, commits;
    public float temporary = Float.NaN, stored = .4f;
    public Display getDisplay(int id) { requireDefault(id); return display; }
    public float getBrightness(int id) { requireDefault(id); return stored; }
    public void setTemporaryBrightness(int id, float value) {
        requireDefault(id); previews++; temporary = value;
    }
    public void setBrightness(int id, float value) {
        requireDefault(id); commits++; stored = value; temporary = Float.NaN;
    }
    private static void requireDefault(int id) {
        if (id != Display.DEFAULT_DISPLAY) throw new AssertionError(id);
    }
}""",
    'android/os/RemoteException.java': 'package android.os; public class RemoteException extends Exception {}',
    'android/os/IBinder.java': """package android.os;
public interface IBinder {
    boolean isBinderAlive();
    boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException;
}""",
    'android/os/Parcel.java': """package android.os;
import java.util.ArrayList;
public class Parcel {
    public static int live;
    public String token;
    public final ArrayList<Number> values = new ArrayList<>();
    public float[] reply;
    public static Parcel obtain() { live++; return new Parcel(); }
    public void writeInterfaceToken(String value) { token = value; }
    public void writeInt(int value) { values.add(value); }
    public void writeFloat(float value) { values.add(value); }
    public float[] createFloatArray() { return reply; }
    public void recycle() { live--; }
}""",
    'android/os/ServiceManager.java': """package android.os;
public class ServiceManager {
    public static IBinder binder;
    public static IBinder getService(String name) {
        if (!name.equals("display")) throw new AssertionError(name);
        return binder;
    }
}""",
    'de/robv/android/xposed/XposedHelpers.java': """package de.robv.android.xposed;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
public class XposedHelpers {
    public static Class<?> findClass(String name, ClassLoader loader) {
        if (name.equals("com.android.systemui.controlcenter.policy.BrightnessUtils"))
            return com.jiusis.mistep.BrightnessRegression.utils;
        if (name.equals("com.android.settingslib.display.BrightnessUtils"))
            return com.jiusis.mistep.BrightnessRegression.settings;
        try { return Class.forName(name, true, loader); }
        catch (ClassNotFoundException error) { throw new IllegalStateException(error); }
    }
    public static Class<?> findClassIfExists(String name, ClassLoader loader) {
        try { return findClass(name, loader); } catch (IllegalStateException absent) { return null; }
    }
    public static float getFloatField(Object target, String name) {
        try { return target.getClass().getField(name).getFloat(target); }
        catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }
    public static Object getObjectField(Object target, String name) {
        try { return target.getClass().getField(name).get(target); }
        catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }
    public static void setBooleanField(Object target, String name, boolean value) {
        try { target.getClass().getField(name).setBoolean(target, value); }
        catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }
    public static int getStaticIntField(Class<?> type, String name) {
        try { return type.getField(name).getInt(null); }
        catch (NoSuchFieldException absent) { throw new NoSuchFieldError(name); }
        catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }
    public static float getStaticFloatField(Class<?> type, String name) {
        try { return type.getField(name).getFloat(null); }
        catch (NoSuchFieldException absent) { throw new NoSuchFieldError(name); }
        catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }
    public static Object callStaticMethod(Class<?> type, String name, Object... args) {
        return invoke(type, null, name, args);
    }
    public static Object callMethod(Object target, String name, Object... args) {
        return invoke(target.getClass(), target, name, args);
    }
    private static Object invoke(Class<?> type, Object target, String name, Object[] args) {
        Class<?>[] signature = new Class<?>[args.length];
        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            signature[i] = arg instanceof Float ? float.class
                    : arg instanceof Integer ? int.class : arg.getClass();
        }
        try {
            Method method = type.getMethod(name, signature);
            return method.invoke(target, args);
        } catch (InvocationTargetException error) {
            if (error.getCause() instanceof RuntimeException cause) throw cause;
            throw new IllegalStateException(error);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException(error);
        }
    }
}""",
    'com/android/settingslib/display/BrightnessUtils.java': """package com.android.settingslib.display;
public class BrightnessUtils {
    public static int calls;
    public static float convertGammaToLinearFloat(float min, float max, int progress) {
        if (min != .1f || max != .8f || progress != 123) throw new AssertionError("SettingsLib arguments");
        calls++;
        return .45f;
    }
}""",
    'com/jiusis/mistep/BrightnessRegression.java': """package com.jiusis.mistep;

import android.content.Context;
import android.content.res.Resources;
import android.hardware.display.DisplayManager;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ServiceManager;
import java.util.ArrayList;
import java.util.List;

public class BrightnessRegression {
    public static Class<?> utils;
    public static Class<?> settings = com.android.settingslib.display.BrightnessUtils.class;
    private static int checks;
    private static void check(boolean value, String label) {
        checks++;
        if (!value) throw new AssertionError(label);
    }

    public static class Os3 {
        public static final int GAMMA_SPACE_MAX = 1023;
        public static int convertLinearToGammaFloat(float value, float min, float max) {
            check(value == .4f && min == .1f && max == .8f, "current display range");
            return 321;
        }
    }
    public static class Os2 extends Os3 {
        public static float convertGammaToLinearFloat(float min, float max, int progress) {
            check(progress == 234 && min == .1f && max == .8f, "OS2 min/max-first inverse");
            return .61f;
        }
    }
    public static class Os4 extends Os3 {
        public static float convertGammaToLinearFloat(int progress, float min, float max) {
            check(progress == 456 && min == .1f && max == .8f, "OS4 gamma-first inverse");
            return 1.2f;
        }
    }
    public static class Invalid extends Os4 {
        public static float convertGammaToLinearFloat(int progress, float min, float max) {
            return Float.NaN;
        }
    }
    public static class Reject extends Os4 {
        public static float convertGammaToLinearFloat(int progress, float min, float max) {
            throw new IllegalStateException("native rejected");
        }
    }

    public static class Os1 {
        public static final int GAMMA_SPACE_MAX = 1023;
        public static final float R = 0.5f, A = .17883277f, B = .28466892f, C = .55991073f;
        public static float convertGammaToLinearFloat(float min, float max, int progress) {
            return gammaToLinear(min, max, progress, GAMMA_SPACE_MAX);
        }
    }

    public static class SettingsReader {
        public static int convertLinearToGammaFloat(float value, float min, float max) {
            check(value == .4f && min == .1f && max == .8f, "SettingsLib reader receives live range");
            return 19;
        }
    }

    private static float gammaToLinear(float min, float max, int progress, int steps) {
        float norm = progress / (float) steps;
        float s = norm / Os1.R;
        float linear = norm <= Os1.R ? s * s : (float) Math.exp((norm - Os1.C) / Os1.A) + Os1.B;
        return min + (max - min) * (Math.min(12f, linear) / 12f);
    }

    private static void os1() throws Exception {
        Resources.policy = 0;
        Context context = new Context();
        utils = Os1.class;
        MiStepBrightness brightness = new MiStepBrightness(context);
        check(brightness.maxProgress() == 1023, "OS1 uses the ROM progress scale");
        int worst = 0;
        for (int i = 0; i <= brightness.maxProgress(); i++) {
            context.displays.display.info.brightness = Os1.convertGammaToLinearFloat(.1f, .8f, i);
            worst = Math.max(worst, Math.abs(i - brightness.progress()));
        }
        check(worst <= 1, "OS1 nonzero display range round trip error " + worst);
        utils = Object.class;
        brightness = new MiStepBrightness(context);
        check(brightness.maxProgress() == 65535, "absent max uses AOSP scale");
        worst = 0;
        for (int i = 0; i <= 65535; i++) {
            int actual = MiStepBrightness.linearToGamma(gammaToLinear(0f, .8f, i, 65535), 0f, .8f,
                    65535, Os1.R, Os1.A, Os1.B, Os1.C);
            worst = Math.max(worst, Math.abs(i - actual));
        }
        check(worst <= 1, "AOSP full scale round trip error " + worst);
        context.displays.display.info.brightness = .8f;
        check(brightness.progress() == 65535, "fallback constants reach the upper endpoint");
        settings = SettingsReader.class;
        utils = Os1.class;
        context.displays.display.info.brightness = .4f;
        check(new MiStepBrightness(context).progress() == 19, "SettingsLib native reader precedes HLG fallback");
        settings = com.android.settingslib.display.BrightnessUtils.class;
    }

    private static final class VendorDisplay implements IBinder {
        final List<Integer> operations = new ArrayList<>();
        float target = .31f, preview = Float.NaN;
        boolean malformed, unavailable;

        public boolean isBinderAlive() { return true; }
        public boolean transact(int code, Parcel data, Parcel reply, int flags) {
            operations.add(code);
            check(data.token.equals("android.view.android.hardware.display.IDisplayManager")
                    && flags == 0, "OEM display protocol");
            if (unavailable) return false;
            if (code == 16777202) {
                check(reply != null && data.values.isEmpty(), "V1 read has no payload");
                reply.reply = malformed ? new float[]{.7f, 100} : new float[]{.7f, 100, target, .9f};
            } else {
                check(reply == null && data.values.size() == 2 && data.values.get(0).equals(0),
                        "V1 write targets the main display");
                float value = data.values.get(1).floatValue();
                if (code == 16777201) preview = value;
                else if (code == 16777200) { target = value; preview = Float.NaN; }
                else throw new AssertionError("Unexpected transaction " + code);
            }
            return true;
        }
    }

    private static void legacy(Context context) throws Exception {
        DisplayManager displays = context.displays;
        Resources.policy = -1;
        utils = Os2.class;
        MiStepBrightness os2 = new MiStepBrightness(context);
        check(os2.maxProgress() == 1023 && os2.progress() == 321, "legacy progress");
        os2.write(234, true);
        check(displays.previews == 1 && displays.temporary == .61f && displays.commits == 0,
                "drag previews without saving");
        os2.write(234, false);
        check(displays.previews == 1 && displays.stored == .61f && displays.commits == 1,
                "release commits the changed value");
        os2.write(234, false);
        check(displays.previews == 2 && displays.commits == 1 && Float.isNaN(displays.temporary),
                "release at the stored brightness clears preview");

        Resources.policy = 0;
        utils = Os3.class;
        new MiStepBrightness(context).write(123, false);
        check(displays.commits == 2 && displays.stored == .45f, "OS3 direct adjustment");
        check(com.android.settingslib.display.BrightnessUtils.calls == 1, "OS3 SettingsLib inverse");
        utils = Os4.class;
        new MiStepBrightness(context).write(456, false);
        check(displays.commits == 3 && displays.stored == .8f, "non-V1 keeps current brightness cap");
        for (Class<?> badConverter : new Class<?>[]{Reject.class, Invalid.class}) {
            utils = badConverter;
            try {
                new MiStepBrightness(context).write(1, true);
                throw new AssertionError("Invalid conversion accepted");
            } catch (IllegalStateException expected) {
                check(displays.previews == 2 && displays.commits == 3, "invalid conversion performs no write");
            }
        }
        check(com.android.settingslib.display.BrightnessUtils.calls == 1, "rejection does not fall through");
    }

    private static void vendor(Context context) throws Exception {
        Resources.policy = 1;
        utils = null;
        VendorDisplay service = new VendorDisplay();
        ServiceManager.binder = service;
        MiStepBrightness brightness = new MiStepBrightness(context);
        check(brightness.maxProgress() == 16383, "V1 progress range");
        check(brightness.progress() == Math.round(.31f * 16383), "V1 reads slider target");
        brightness.write(9000, true);
        check(service.preview == 9000f / 16383 && service.target == .31f, "V1 preview");
        brightness.write(9000, false);
        check(service.target == 9000f / 16383 && Float.isNaN(service.preview), "V1 commit");
        check(brightness.progress() == 9000, "V1 committed position round-trips");
        brightness.write(20000, false);
        check(service.target == 1f, "V1 input clamp");
        check(service.operations.equals(List.of(16777202, 16777201, 16777200, 16777202, 16777200)),
                "V1 read, preview and commit sequence");
        check(context.displays.previews == 2 && context.displays.commits == 3, "V1 owns all writes");
        service.malformed = true;
        try {
            brightness.progress();
            throw new AssertionError("Truncated reply accepted");
        } catch (IllegalStateException expected) {
            check(Parcel.live == 0, "read parcels recycled on a malformed reply");
        }
        service.unavailable = true;
        try {
            brightness.write(10, true);
            throw new AssertionError("Rejected operation accepted");
        } catch (IllegalStateException expected) {
            check(Parcel.live == 0, "write parcel recycled on failure");
        }
    }

    public static void main(String[] args) throws Exception {
        Context context = new Context();
        legacy(context);
        vendor(context);
        os1();
        System.out.println("Actual brightness dispatch checks=" + checks + " passed");
    }
}""",
}

paths = []
for name, source in files.items():
    path = out / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(source, encoding='utf-8')
    paths.append(str(path))

src = root / 'module/src/main/java/com/jiusis/mistep'
paths.extend(str(src / name) for name in ('ShellCompat.java', 'MiStepBrightness.java'))
subprocess.run([str(jdk / 'javac.exe'), '-encoding', 'UTF-8', '--release', '17',
                '-d', str(out), *paths], check=True)
subprocess.run([str(jdk / 'java.exe'), '-cp', str(out), 'com.jiusis.mistep.BrightnessRegression'], check=True)
