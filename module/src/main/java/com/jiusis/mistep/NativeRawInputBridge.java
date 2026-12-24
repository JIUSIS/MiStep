package com.jiusis.mistep;

import android.os.Build;

import java.io.FileInputStream;
import java.security.MessageDigest;

import de.robv.android.xposed.XposedBridge;

/** System-server-only raw-input bridge for the inspected arm64 ROM profiles. */
final class NativeRawInputBridge {
    private static boolean loaded;
    private static Boolean lastReady;

    private NativeRawInputBridge() {}

    static void install() {
        try {
            if (!java.util.Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a")) {
                RuntimeDiagnosticEvents.rawInput("unsupported-abi", "false");
                XposedBridge.log("MiStepProbe: native raw unsupported ABI; hook skipped");
                return;
            }
            String profile = null;
            try {
                profile = profileForDeviceLibraries();
            } catch (java.io.IOException absent) {
                // 非标准系统库路径或不可读：继续走通用回退判定。
            }
            // 未命中 4 个已知指纹时，只要是 arm64 且系统装有 inputflinger 仍加载原生库，
            // 由 C++ 侧按 ELF 符号动态定位（其余机型、平板与 OTA 不再直接放弃）。
            boolean generic = profile == null && genericFallbackAvailable();
            if (profile == null && !generic) {
                RuntimeDiagnosticEvents.rawInput("unsupported-profile", "false");
                XposedBridge.log("MiStepProbe: native raw profile unknown; hook skipped");
                return;
            }
            System.loadLibrary("mistep_raw");
            loaded = true;
            RuntimeDiagnosticEvents.rawInput(generic ? "arm64-dynamic" : profile, "UNKNOWN");
            XposedBridge.log("MiStepProbe: native raw library loaded profile="
                    + (generic ? "arm64-dynamic" : profile));
            update(1, 0, 0);
        } catch (Throwable error) {
            RuntimeDiagnosticEvents.rawInput("load-failed", "false");
            XposedBridge.log("MiStepProbe: native raw load unavailable " + error);
        }
    }

    /** 通用回退条件：arm64 且系统存在 inputflinger（符号定位可用）。 */
    private static boolean genericFallbackAvailable() {
        return new java.io.File("/system/lib64/libinputflinger.so").canRead();
    }

    private static String profileForDeviceLibraries() throws Exception {
        boolean popsicle = matches("/system/lib64/libinputflinger.so",
                "d5287b7356b6693fbab60b555073b7f28f8cfba720710ffd8aa53f949eaa4938")
                && matches("/system/lib64/libinput.so",
                "6866e046b0909072e77dcc80015e9b8986cf177cdb7e71e9bb625e81c4c636f2")
                && matches("/system/lib64/libui.so",
                "6ae57e67eb27dea87f5b9775d94d75f2c490f3c5418d859b1cc37f5ee52dfc35");
        if (popsicle) return "popsicle-17pm";
        boolean xaga = matches("/system/lib64/libinputflinger.so",
                "34df4cf5b6af3e6cfb16a06d5401fe23d302e05c4d082773f4e0bf22e5d8139f")
                && matches("/system/lib64/libinput.so",
                "94a7d234c897f6ce02b1ab74189380167923c86869358024072be51ec7f1a768")
                && matches("/system/lib64/libui.so",
                "67146e36c03eaac4f7016d933ab393de92f8901069820e1ceec6464cefd2e428");
        if (xaga) return "xaga-11t";
        boolean xagaOs3 = matches("/system/lib64/libinputflinger.so",
                "1ed8762e10ad9516c04ad1649434514ef0e31a9c6d0d5fbdaa350a119673a18a")
                && matches("/system/lib64/libinput.so",
                "eb6c4d8163d6d4e1eb708da7fdf4820a1fdef27ef3b9d3b8a680e538a6f9cedd")
                && matches("/system/lib64/libui.so",
                "23706afbedb5d735330bf971705884694b6b86e09796d2e4478d250f690b068e");
        if (xagaOs3) return "xaga-os3-3.0.301";
        boolean xagaOs2 = matches("/system/lib64/libinputflinger.so",
                "938f55e1fd457c9a4c3d096480b3044630cb807683973b50011565ba24e3bcb1")
                && matches("/system/lib64/libinput.so",
                "0807cee7785ea259923d8de741a4b24b572723dddd8327a245f4c723b4a12733")
                && matches("/system/lib64/libui.so",
                "11d33bcf1613a43b2ba898295dec6fafeb55d0c6675c79c1093f993e35415472");
        return xagaOs2 ? "xaga-os2-2.0.208" : null;
    }

    static void update(float scale, float offsetY, float offsetX) {
        update(scale, offsetY, offsetX, 0, 0, -1);
    }

    static void update(float scale, float offsetY, float offsetX, int width, int height, int rotation) {
        if (!loaded) return;
        try {
            boolean ready = updateNative(scale, offsetY, offsetX, width, height, rotation);
            if (lastReady == null || lastReady.booleanValue() != ready) {
                XposedBridge.log("MiStepProbe: native raw signed publish ready=" + ready);
                lastReady = ready;
                RuntimeDiagnosticEvents.rawInput(null, Boolean.toString(ready));
            }
        } catch (Throwable error) {
            if (lastReady != null) {
                lastReady = null;
                RuntimeDiagnosticEvents.rawInput(null, "UNKNOWN");
            }
            XposedBridge.log("MiStepProbe: native raw update unavailable " + error);
        }
    }

    private static boolean matches(String path, String expected) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(path)) {
            byte[] buffer = new byte[32768];
            for (int count; (count = input.read(buffer)) != -1;) digest.update(buffer, 0, count);
        }
        StringBuilder actual = new StringBuilder(64);
        for (byte value : digest.digest()) actual.append(String.format(java.util.Locale.ROOT,
                "%02x", value & 255));
        return expected.equals(actual.toString());
    }

    static void updateTop(int uid, float scale) {
        updateTop(uid,scale,0,0);
    }

    static void updateTop(int uid, float scale, float left, float top) {
        if (!loaded) return;
        try { updateTopNative(uid, scale, left, top); }
        catch (Throwable error) { XposedBridge.log("MiStepProbe: top raw update unavailable " + error); }
    }

    private static native boolean updateTopNative(int uid, float scale, float left, float top);

    private static native boolean updateNative(float scale, float offsetY, float offsetX,
            int width, int height, int rotation);
}
