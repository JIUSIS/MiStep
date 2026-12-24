package com.jiusis.mistep;

import android.content.Context;
import android.content.res.Resources;
import android.hardware.display.DisplayManager;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.view.Display;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import de.robv.android.xposed.XposedHelpers;

/** Preview and commit through the display policy used by the system slider. */
final class MiStepBrightness {
    private static final int DISPLAY = Display.DEFAULT_DISPLAY;
    private static final String UTILS = "com.android.systemui.controlcenter.policy.BrightnessUtils";
    private static final String SETTINGS_UTILS = "com.android.settingslib.display.BrightnessUtils";
    private static final String TO_GAMMA = "convertLinearToGammaFloat";
    private static final int GAMMA_MAX_DEFAULT = 65535;
    // These are the display service operations used by HyperOSBrightnessPolicyV1.
    private static final String V1_INTERFACE = "android.view.android.hardware.display.IDisplayManager";
    private static final int V1_COMMIT = 16777200, V1_PREVIEW = 16777201, V1_READ = 16777202;
    private static final int V1_MAX = 16383;
    private static final Executor WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "MiStep-brightness");
        thread.setDaemon(true);
        return thread;
    });

    private final DisplayManager displays;
    private final boolean policyV1;
    private final ClassLoader loader;
    private final Class<?> utils;
    private final Class<?> gammaReader;
    private IBinder displayService;

    MiStepBrightness(Context context) {
        displays = context.getSystemService(DisplayManager.class);
        loader = context.getClassLoader();
        Resources framework = Resources.getSystem();
        int policy = framework.getIdentifier("config_refactor_brightness_policy", "bool", "android");
        policyV1 = policy != 0 && framework.getBoolean(policy);
        utils = policyV1 ? null : XposedHelpers.findClass(UTILS, loader);
        Class<?> reader = null;
        if (!policyV1) {
            if (hasGammaReader(utils)) reader = utils;
            else {
                Class<?> settings = XposedHelpers.findClassIfExists(SETTINGS_UTILS, loader);
                if (hasGammaReader(settings)) reader = settings;
            }
        }
        gammaReader = reader;
    }

    static void execute(Runnable runnable) { WORKER.execute(runnable); }

    int maxProgress() {
        if (policyV1) return V1_MAX;
        try { return XposedHelpers.getStaticIntField(utils, "GAMMA_SPACE_MAX"); }
        catch (NoSuchFieldError absent) { return GAMMA_MAX_DEFAULT; }
    }

    int progress() throws RemoteException {
        if (policyV1) return policyProgress();
        Range range = readRange();
        float value = range.clamp(range.value);
        if (gammaReader != null) return ((Number) XposedHelpers.callStaticMethod(gammaReader, TO_GAMMA,
                value, range.minimum, range.maximum)).intValue();
        // OS1 只保留了正向转换。反算时读取同一组 ROM 配置，确保读写使用同一刻度。
        return linearToGamma(value, range.minimum, range.maximum, maxProgress(),
                gammaConstant("R", 0.5f), gammaConstant("A", 0.17883277f),
                gammaConstant("B", 0.28466892f), gammaConstant("C", 0.55991073f));
    }

    private static boolean hasGammaReader(Class<?> type) {
        return type != null && ShellCompat.hasMethod(type, TO_GAMMA, float.class, float.class, float.class);
    }

    private float gammaConstant(String name, float fallback) {
        try { return XposedHelpers.getStaticFloatField(utils, name); }
        catch (NoSuchFieldError absent) { return fallback; }
    }

    static int linearToGamma(float value, float min, float max, int steps, float r, float a, float b, float c) {
        double norm = (value - (double) min) / (max - (double) min) * 12;
        double gamma = norm <= 1 ? r * Math.sqrt(Math.max(0, norm)) : a * Math.log(norm - b) + c;
        return (int) Math.round(Math.max(0, Math.min(1, gamma)) * steps);
    }

    void write(int progress, boolean tracking) throws RemoteException {
        if (policyV1) {
            writePolicyProgress(progress, tracking);
            return;
        }
        Range range = readRange();
        float brightness = range.clamp(convert(progress, range));
        if (tracking) {
            XposedHelpers.callMethod(displays, "setTemporaryBrightness", DISPLAY, brightness);
        } else {
            float stored = ((Number) XposedHelpers.callMethod(displays, "getBrightness", DISPLAY)).floatValue();
            if (stored == brightness)
                XposedHelpers.callMethod(displays, "setTemporaryBrightness", DISPLAY, Float.NaN);
            else
                XposedHelpers.callMethod(displays, "setBrightness", DISPLAY, brightness);
        }
    }

    private float convert(int progress, Range range) {
        if (ShellCompat.hasMethod(utils, "convertGammaToLinearFloat", int.class, float.class, float.class))
            return ((Number) XposedHelpers.callStaticMethod(utils, "convertGammaToLinearFloat",
                    progress, range.minimum, range.maximum)).floatValue();
        // OS2 exposes this order locally. Some OS3 builds keep it in SettingsLib.
        Class<?> inverse = ShellCompat.hasMethod(utils, "convertGammaToLinearFloat",
                float.class, float.class, int.class) ? utils : XposedHelpers.findClass(SETTINGS_UTILS, loader);
        return ((Number) XposedHelpers.callStaticMethod(inverse, "convertGammaToLinearFloat",
                range.minimum, range.maximum, progress)).floatValue();
    }

    private Range readRange() {
        Display display = displays.getDisplay(DISPLAY);
        if (display == null) throw new IllegalStateException("Default display unavailable");
        Object info = XposedHelpers.callMethod(display, "getBrightnessInfo");
        if (info == null) throw new IllegalStateException("BrightnessInfo unavailable");
        return new Range(XposedHelpers.getFloatField(info, "brightness"),
                XposedHelpers.getFloatField(info, "brightnessMinimum"),
                XposedHelpers.getFloatField(info, "brightnessMaximum"));
    }

    private int policyProgress() throws RemoteException {
        Parcel request = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            request.writeInterfaceToken(V1_INTERFACE);
            transactPolicy(V1_READ, request, reply);
            float[] values = reply.createFloatArray();
            if (values == null || values.length < 4 || !Float.isFinite(values[2]))
                throw new IllegalStateException("Unavailable HyperOS brightness target");
            return Math.round(Math.max(0f, Math.min(1f, values[2])) * V1_MAX);
        } finally {
            request.recycle();
            reply.recycle();
        }
    }

    private void writePolicyProgress(int progress, boolean tracking) throws RemoteException {
        Parcel request = Parcel.obtain();
        try {
            request.writeInterfaceToken(V1_INTERFACE);
            request.writeInt(DISPLAY);
            request.writeFloat(Math.max(0, Math.min(V1_MAX, progress)) / (float) V1_MAX);
            transactPolicy(tracking ? V1_PREVIEW : V1_COMMIT, request, null);
        } finally {
            request.recycle();
        }
    }

    private void transactPolicy(int code, Parcel request, Parcel reply) throws RemoteException {
        if (displayService == null || !displayService.isBinderAlive())
            displayService = (IBinder) XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("android.os.ServiceManager", loader), "getService", "display");
        if (displayService == null || !displayService.transact(code, request, reply, 0))
            throw new IllegalStateException("HyperOS brightness policy unavailable");
    }

    private record Range(float value, float minimum, float maximum) {
        Range {
            if (!Float.isFinite(value) || !Float.isFinite(minimum) || !Float.isFinite(maximum)
                    || minimum < 0f || maximum > 1f || maximum <= minimum)
                throw new IllegalStateException("Unavailable display brightness range");
        }

        float clamp(float value) {
            if (!Float.isFinite(value)) throw new IllegalStateException("Invalid brightness conversion");
            return Math.max(minimum, Math.min(maximum, value));
        }
    }
}
