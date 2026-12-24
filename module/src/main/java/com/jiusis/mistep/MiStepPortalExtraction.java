package com.jiusis.mistep;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PointF;
import android.graphics.Rect;
import android.os.Binder;
import android.os.Bundle;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** Adapts the Xiaomi content extraction callbacks used by OneStepLite v1.1.4. */
final class MiStepPortalExtraction {
    static final String CATCHER = "com.miui.contentcatcher";
    static final String PORTAL = "com.miui.contentextension";
    private static final String IMAGE_MODE = "image_pick_mode";
    private static final String TEXT_MODE = "pick_mode";
    private static final String IMAGE_CALL = "mistep_portal_image";
    private static final ThreadLocal<ImagePick> IMAGE_PICK = new ThreadLocal<>();
    private static final ThreadLocal<Context> SUPPRESS_IMAGE_TASK = new ThreadLocal<>();

    private static final class ImagePick {
        final ImagePick previous;
        final Context context;
        final Bundle status;
        final Object mode;
        Bitmap bitmap;
        boolean offered;

        ImagePick(Context context, Bundle status, Object mode) {
            this.previous = IMAGE_PICK.get();
            this.context = context;
            this.status = status;
            this.mode = mode;
        }
    }

    private MiStepPortalExtraction() {}

    static void installCatcher(ClassLoader loader) {
        try {
            Class<?> service = XposedHelpers.findClass(CATCHER + ".ContentCatcherService", loader);
            boolean installed = !XposedBridge.hookAllMethods(service, "onContentCatched", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam call) {
                    if (call.args.length != 1 || call.args[0] == null) return;
                    try {
                        Object result = call.args[0];
                        Object map = XposedHelpers.getObjectField(result, "mResultMap");
                        if (!(map instanceof Map<?, ?> modes) || modes.isEmpty()) return;
                        Context context = (Context) XposedHelpers.callStaticMethod(
                                XposedHelpers.findClass("android.app.ActivityThread", null), "currentApplication");
                        if (context == null) return;
                        String source = source(result);
                        if (source == null) return;
                        long identity = Binder.clearCallingIdentity();
                        try {
                            Bundle status = status(context, source);
                            if (status != null && offerModes(context, status, modes)) call.setResult(null);
                        } finally {
                            Binder.restoreCallingIdentity(identity);
                        }
                    } catch (RuntimeException unavailable) {
                        // The original callback still owns this result when the adapter cannot read it.
                    }
                }
            }).isEmpty();
            XposedBridge.log("MiStep: ContentCatcher adapter ready=" + installed);
        } catch (RuntimeException | LinkageError unavailable) {
            XposedBridge.log("MiStep: ContentCatcher adapter unavailable: " + unavailable);
        }
    }

    private static boolean offerModes(Context context, Bundle status, Map<?, ?> modes) {
        Object[] candidates = new Object[2];
        int inspected = 0;
        for (Map.Entry<?, ?> entry : modes.entrySet()) {
            if (++inspected > 64) break;
            if (!(entry.getKey() instanceof String key) || !key.startsWith(PORTAL + "#")) continue;
            if (key.endsWith("#" + IMAGE_MODE)) candidates[0] = entry.getValue();
            if (key.endsWith("#" + TEXT_MODE)) candidates[1] = entry.getValue();
        }
        boolean two = status.getBoolean("two");
        for (int index = 0; index < candidates.length; index++) {
            int candidate = two ? 1 - index : index;
            Object mode = candidates[candidate];
            if (mode == null) continue;
            boolean image = candidate == 0;
            Bundle offer = payload(status, mode, image, null);
            if (offer != null && send(context, offer))
                return image || two || candidates[0] == null;
            Bundle region = image ? region(status, mode) : null;
            if (region != null) send(context, region);
        }
        if (candidates[0] != null || candidates[1] != null)
            android.util.Log.i("MiStepDrag", "extract offer rejected");
        return false;
    }

    static void installPortal(ClassLoader loader) {
        try {
            Class<?> service = XposedHelpers.findClass(PORTAL + ".services.TextContentExtensionService", loader);
            XposedBridge.hookAllMethods(service, "setBitmap", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam call) {
                    ImagePick active = IMAGE_PICK.get();
                    if (active != null && active.context == call.thisObject && !call.hasThrowable()
                            && call.args.length == 1 && call.args[0] instanceof Bitmap bitmap)
                        active.bitmap = bitmap;
                }
            });
            installImageWorker(loader, service);
            int installed = 0;
            for (String name : new String[]{"onPickText", "onPickImage"}) {
                boolean image = name.equals("onPickImage");
                if (!XposedBridge.hookAllMethods(service, name, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam call) {
                        if (call.args.length != 1 || call.args[0] == null || !(call.thisObject instanceof Context context))
                            return;
                        try {
                            String source = source(call.args[0]);
                            Bundle status = status(context, source);
                            if (status == null) return;
                            if (image && !status.getBoolean("two") && status.getBoolean("image_ready")) {
                                call.setResult(null);
                                return;
                            }
                            Object mode = XposedHelpers.callMethod(call.args[0], "getParams",
                                    image ? "image_pick" : "text_pick");
                            Bundle offer = payload(status, mode, image, null);
                            if (offer != null && send(context, offer)) {
                                call.setResult(null);
                            } else if (image) {
                                ImagePick pick = new ImagePick(context, status, mode);
                                call.setObjectExtra(IMAGE_CALL, pick);
                                IMAGE_PICK.set(pick);
                            }
                        } catch (RuntimeException unavailable) {
                            // Leave the OEM pick in charge.
                        }
                    }

                    @Override protected void afterHookedMethod(MethodHookParam call) {
                        if (!image) return;
                        ImagePick pick = (ImagePick) call.getObjectExtra(IMAGE_CALL);
                        if (pick == null) return;
                        if (pick.previous == null) IMAGE_PICK.remove(); else IMAGE_PICK.set(pick.previous);
                        if (call.hasThrowable() || pick.offered) return;
                        try {
                            Bundle offer = payload(pick.status, pick.mode, true, pick.bitmap);
                            if (offer == null) offer = region(pick.status, pick.mode);
                            if (offer != null) send(pick.context, offer);
                        } catch (RuntimeException unavailable) {
                            // There is no transferable payload for this image callback.
                        }
                    }
                }).isEmpty()) installed++;
            }
            XposedBridge.log("MiStep: Portal adapters ready=" + installed);
        } catch (RuntimeException | LinkageError unavailable) {
            XposedBridge.log("MiStep: Portal adapter unavailable: " + unavailable);
        }
    }

    private static void installImageWorker(ClassLoader loader, Class<?> service) {
        try {
            if (XposedBridge.hookAllMethods(service, "startPickImageTask", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam call) {
                    if (SUPPRESS_IMAGE_TASK.get() == call.thisObject) call.setResult(null);
                }
            }).isEmpty()) return;
            Class<?> worker = XposedHelpers.findClass(PORTAL + ".setting.TaplusWorker", loader);
            XposedBridge.hookAllMethods(worker, "postToMain", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam call) {
                    ImagePick pick = IMAGE_PICK.get();
                    if (pick == null || pick.offered || pick.bitmap == null
                            || call.args.length != 1 || !(call.args[0] instanceof Runnable original)) return;
                    try {
                        Bundle offer = payload(pick.status, pick.mode, true, pick.bitmap);
                        if (offer == null) return;
                        pick.offered = true;
                        if (!send(pick.context, offer)) return;
                        call.args[0] = (Runnable) () -> {
                            Context previous = SUPPRESS_IMAGE_TASK.get();
                            SUPPRESS_IMAGE_TASK.set(pick.context);
                            try {
                                original.run();
                            } finally {
                                if (previous == null) SUPPRESS_IMAGE_TASK.remove();
                                else SUPPRESS_IMAGE_TASK.set(previous);
                            }
                        };
                    } catch (RuntimeException unavailable) {
                        // Worker contracts vary by Portal version.
                    }
                }
            });
        } catch (RuntimeException | LinkageError unavailable) {
            // Direct payloads and the callback's synchronous bitmap remain available.
        }
    }

    private static String source(Object result) {
        Object token = XposedHelpers.callMethod(result, "getInjectorToken");
        Object pkg = token == null ? null : XposedHelpers.callMethod(token, "getPkgName");
        return pkg instanceof String name && !name.isEmpty() ? name : null;
    }

    private static Bundle status(Context context, String source) {
        if (source == null) return null;
        Bundle request = new Bundle();
        request.putString("source", source);
        return MiStepPortalRelay.call(context, MiStepPortalRelay.STATUS, request);
    }

    private static boolean send(Context context, Bundle offer) {
        return MiStepPortalRelay.isAccepted(MiStepPortalRelay.call(context, MiStepPortalRelay.OFFER, offer));
    }

    private static Bundle payload(Bundle status, Object mode, boolean image, Bitmap resolved) {
        Bundle out = new Bundle(status);
        copyGeometry(mode, image, out);
        if (image) {
            Object raw = resolved != null ? resolved : find(mode, "viewBitmap", IMAGE_MODE);
            if (!(raw instanceof Bitmap bitmap) || bitmap.isRecycled()
                    || (long) bitmap.getWidth() * bitmap.getHeight() > 16_000_000L
                    || transparent(bitmap)) return null;
            byte[] bytes = MiStepAppContentSource.encode(bitmap);
            if (bytes == null) return null;
            out.putByteArray("image", bytes);
        } else {
            Object raw = find(mode, "viewContent", TEXT_MODE);
            String result = text(raw == null ? configuredText(mode, status.getString("source")) : raw);
            if (result == null || result.isBlank() || "\u56fe\u7247".equals(result.strip())) return null;
            out.putString("text", result);
        }
        return out;
    }

    private static Bundle region(Bundle status, Object mode) {
        Bundle out = new Bundle(status);
        if (!copyGeometry(mode, true, out)) return null;
        out.putBoolean("region_only", true);
        return out;
    }

    private static boolean copyGeometry(Object mode, boolean image, Bundle out) {
        String wrapper = image ? IMAGE_MODE : TEXT_MODE;
        for (int depth = 0; depth < 3 && mode != null; depth++, mode = value(mode, wrapper)) {
            Object rect = value(mode, "view_rect");
            Object points = value(mode, "touch_points");
            if (rect instanceof Rect bounds && !bounds.isEmpty() && points instanceof Object[] array
                    && array.length > 0 && array.length <= 2 && array[0] instanceof PointF point
                    && Float.isFinite(point.x) && Float.isFinite(point.y)) {
                out.putParcelable("rect", new Rect(bounds));
                out.putFloatArray("touch", new float[]{point.x, point.y});
                return true;
            }
        }
        return false;
    }

    private static Object find(Object mode, String key, String wrapper) {
        Object imageFallback = null;
        for (int depth = 0; depth < 3 && mode != null; depth++, mode = value(mode, wrapper)) {
            if (mode instanceof Bitmap || mode instanceof CharSequence
                    || mode instanceof CharSequence[] || mode instanceof List<?>) return mode;
            Object direct = value(mode, key);
            if (!IMAGE_MODE.equals(wrapper) && direct != null) return direct;
            if (direct instanceof Bitmap bitmap && imageFallback == null) imageFallback = bitmap;
        }
        return imageFallback;
    }

    private static boolean transparent(Bitmap bitmap) {
        if (!bitmap.hasAlpha() || bitmap.getConfig() == Bitmap.Config.HARDWARE) return false;
        float scale = Math.min(1f, 256f / Math.max(bitmap.getWidth(), bitmap.getHeight()));
        Bitmap thumb = Bitmap.createScaledBitmap(bitmap,
                Math.max(1, Math.round(bitmap.getWidth() * scale)),
                Math.max(1, Math.round(bitmap.getHeight() * scale)), true);
        try {
            int width = thumb.getWidth();
            int[] row = new int[width];
            for (int y = 0; y < thumb.getHeight(); y++) {
                thumb.getPixels(row, 0, width, 0, y, width, 1);
                for (int pixel : row) if ((pixel >>> 24) != 0) return false;
            }
            return true;
        } finally {
            if (thumb != bitmap) thumb.recycle();
        }
    }

    @SuppressWarnings("deprecation")
    private static Object value(Object mode, String key) {
        if (mode instanceof Bundle bundle) return bundle.get(key);
        return mode instanceof Map<?, ?> values ? values.get(key) : null;
    }

    private static CharSequence configuredText(Object mode, String source) {
        Object nested = value(mode, TEXT_MODE);
        if (nested != null) mode = nested;
        if (!(mode instanceof Bundle bundle) || !source.equals(bundle.getString("apkName"))) return null;
        String[] fields = bundle.getStringArray("apkParamList");
        if (fields == null || fields.length > 64) return null;
        for (String key : fields) {
            if (key != null && key.startsWith("miuiCE_") && key.length() > 7 && key.length() < 256
                    && value(bundle, key.substring(7)) instanceof CharSequence chars) return chars;
        }
        return null;
    }

    private static String text(Object raw) {
        int maximum = MiStepAppContentSource.MAX_TEXT;
        if (raw instanceof CharSequence chars) return chars.length() <= maximum ? chars.toString() : null;
        List<?> parts = raw instanceof CharSequence[] array ? Arrays.asList(array)
                : raw instanceof List<?> list ? list : null;
        if (parts == null || parts.size() > 64) return null;
        StringBuilder result = new StringBuilder();
        for (Object part : parts) {
            if (!(part instanceof CharSequence chars) || chars.length() >= maximum - result.length()) return null;
            if (result.length() != 0) result.append('\n');
            result.append(chars);
        }
        return result.toString();
    }
}
