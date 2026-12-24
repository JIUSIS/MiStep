package com.jiusis.mistep;

import android.app.KeyguardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.BadParcelableException;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import de.robv.android.xposed.XposedHelpers;

/** One explicit main-region capture and one local Xiaomi AICR request. */
final class MiStepDragOcr implements AutoCloseable {
    private static final String ENGINE = "com.xiaomi.aicr";
    private static final String CORE = ENGINE + ".IAiCrCoreService";
    private static final String VISION = ENGINE + ".plugin.IVisionService";
    private static final String CALLBACK = ENGINE + ".ICoreServiceCallback";
    private static final int VISION_NEEDS_UPGRADE = 2;
    private static final int VISION_TYPE_TEXT_LINE = 0x01000001;
    private static final long LEGACY_AICR_BUILD = 20240429L;
    private static final AtomicBoolean BUSY = new AtomicBoolean();
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Consumer<String> completed;
    private final AtomicReference<Bitmap> pending;
    private final CountDownLatch connected = new CountDownLatch(1);
    private final String address = UUID.randomUUID().toString();
    private final Runnable timeout = () -> {
        note("timeout");
        finish(null);
    };
    private volatile IBinder service;
    private volatile boolean closed;
    private boolean bound;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = binder;
            connected.countDown();
        }
        @Override public void onServiceDisconnected(ComponentName name) { disconnected(); }
        @Override public void onBindingDied(ComponentName name) { disconnected(); }
        @Override public void onNullBinding(ComponentName name) { disconnected(); }
    };

    MiStepDragOcr(Context context, Bitmap image, Consumer<String> completed) {
        this.context = context;
        this.completed = completed;
        pending = new AtomicReference<>(image);
    }

    static Bitmap capture(Context context, Rect region) {
        try {
            return captureRegion(context, region);
        } catch (RuntimeException | LinkageError unavailable) {
            note("capture error " + unavailable.getClass().getSimpleName());
            throw unavailable;
        }
    }

    private static Bitmap captureRegion(Context context, Rect region) {
        if (region == null || region.isEmpty()) {
            note("capture skipped region");
            return null;
        }
        if (!unlocked(context)) {
            note("capture skipped locked");
            return null;
        }
        ClassLoader loader = context.getClassLoader();
        Class<?> capture = XposedHelpers.findClassIfExists("android.window.ScreenCaptureInternal", loader);
        if (capture == null) capture = XposedHelpers.findClassIfExists("android.window.ScreenCapture", loader);
        float scale = Math.min(1f, (float) MiStepDragImageProvider.MAX_EDGE
                / Math.max(region.width(), region.height()));
        Object result;
        if (capture == null && android.os.Build.VERSION.SDK_INT == 33) {
            result = captureLegacyDisplay(loader, region, scale);
        } else {
            if (capture == null) throw new IllegalStateException("ScreenCapture unavailable");
            Object builder = XposedHelpers.newInstance(
                    XposedHelpers.findClass(capture.getName() + "$CaptureArgs$Builder", loader));
            XposedHelpers.callMethod(builder, "setSourceCrop", new Rect(region));
            XposedHelpers.callMethod(builder, "setFrameScale", scale);
            Object listener = XposedHelpers.callStaticMethod(capture, "createSyncCaptureListener");
            Class<?> global = XposedHelpers.findClass("android.view.WindowManagerGlobal", loader);
            Object wm = XposedHelpers.callStaticMethod(global, "getWindowManagerService");
            XposedHelpers.callMethod(wm, "captureDisplay", 0, XposedHelpers.callMethod(builder, "build"), listener);
            result = XposedHelpers.callMethod(listener, "getBuffer");
        }
        if (result == null) {
            note("capture no_result");
            return null;
        }
        try (HardwareBuffer buffer = (HardwareBuffer) XposedHelpers.callMethod(result, "getHardwareBuffer")) {
            if (capture == null && Boolean.TRUE.equals(XposedHelpers.callMethod(result, "containsSecureLayers"))) {
                note("capture secure");
                return null;
            }
            if (buffer == null || !unlocked(context)) {
                note("capture buffer_missing_or_locked");
                return null;
            }
            if (Math.abs(buffer.getWidth() - region.width() * scale) > 2f
                    || Math.abs(buffer.getHeight() - region.height() * scale) > 2f) {
                note("capture buffer_mismatch actual=" + buffer.getWidth() + "x" + buffer.getHeight()
                        + " expected=" + Math.round(region.width() * scale)
                        + "x" + Math.round(region.height() * scale));
                return null;
            }
            Bitmap frame = (Bitmap) XposedHelpers.callMethod(result, "asBitmap");
            if (frame == null) {
                note("capture no_frame");
                return null;
            }
            try {
                return frame.copy(Bitmap.Config.ARGB_8888, false);
            } finally {
                frame.recycle();
            }
        }
    }

    private static Object captureLegacyDisplay(ClassLoader loader, Rect region, float scale) {
        // Android 13 的截图由 SurfaceControl 完成。把逻辑主屏映射到实际物理屏，
        // 避免将另一块屏幕交给用户主动触发的取词或裁剪功能。
        Class<?> displayManager = XposedHelpers.findClass("android.hardware.display.DisplayManagerGlobal", loader);
        Object manager = XposedHelpers.callStaticMethod(displayManager, "getInstance");
        Object info = XposedHelpers.callMethod(manager, "getDisplayInfo", 0);
        if (info == null) return null;
        Object address = XposedHelpers.getObjectField(info, "address");
        Class<?> physical = XposedHelpers.findClass("android.view.DisplayAddress$Physical", loader);
        if (!physical.isInstance(address)) return null;
        long displayId = (Long) XposedHelpers.callMethod(address, "getPhysicalDisplayId");
        Class<?> surface = XposedHelpers.findClass("android.view.SurfaceControl", loader);
        Object token = XposedHelpers.callStaticMethod(surface, "getPhysicalDisplayToken", displayId);
        if (!(token instanceof IBinder)) return null;
        Object builder = XposedHelpers.newInstance(
                XposedHelpers.findClass("android.view.SurfaceControl$DisplayCaptureArgs$Builder", loader), token);
        XposedHelpers.callMethod(builder, "setSourceCrop", new Rect(region));
        // A13 display capture defaults to the whole display's output size, even with a crop.
        XposedHelpers.callMethod(builder, "setSize", Math.max(1, Math.round(region.width() * scale)),
                Math.max(1, Math.round(region.height() * scale)));
        XposedHelpers.callMethod(builder, "setCaptureSecureLayers", false);
        XposedHelpers.callMethod(builder, "setAllowProtected", false);
        return XposedHelpers.callStaticMethod(surface, "captureDisplay", XposedHelpers.callMethod(builder, "build"));
    }

    /** 只输出简短原因码，绝不打印识别文本或截图内容。 */
    private static void note(String reason) {
        android.util.Log.w("MiStepDrag", "ocr " + reason);
        if (android.os.Build.VERSION.SDK_INT == 33) RuntimeDiagnosticEvents.event("OCR " + reason);
    }

    static String failureMessage(String text) {
        return text == null ? "本机文字识别暂不可用" : "没有识别到文字";
    }

    static boolean unlocked(Context context) {
        KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
        return keyguard != null && !keyguard.isKeyguardLocked();
    }

    void start(java.util.concurrent.Executor worker) {
        if (!BUSY.compareAndSet(false, true)) {
            note("busy");
            finish(null);
            return;
        }
        try {
            context.getPackageManager().getApplicationInfo(ENGINE, 0);
            Intent intent = new Intent(ENGINE + ".access.AICR_ENGINE")
                    .setComponent(new ComponentName(ENGINE, ENGINE + ".access.AiCrCoreService"))
                    .putExtra("bind_type", address);
            bound = context.bindService(intent, connection, Context.BIND_AUTO_CREATE);
            if (!bound) {
                note("bind failed");
                throw new IllegalStateException("Local OCR service unavailable");
            }
            main.postDelayed(timeout, 25_000L);
            worker.execute(this::recognize);
        } catch (Exception unavailable) {
            note("bind error " + unavailable.getClass().getSimpleName());
            BUSY.set(false);
            finish(null);
        }
    }

    private void disconnected() {
        service = null;
        connected.countDown();
    }

    private void recognize() {
        String text = null;
        Bitmap bitmap = null;
        IBinder core = null;
        try {
            if (!connected.await(10, TimeUnit.SECONDS)) note("no_service");
            else if (!closed && unlocked(context)) {
                core = service;
                bitmap = pending.getAndSet(null);
                if (core == null || bitmap == null) note("no_binding");
                else if (!CORE.equals(core.getInterfaceDescriptor())) note("core_descriptor");
                else text = recognize(core, bitmap);
            } else note("locked_or_closed");
        } catch (Exception unavailable) {
            // 即使系统装了 AICR，插件也可能未就绪或使用未知协议。
            note("recognize error " + unavailable.getClass().getSimpleName());
        } finally {
            if (core != null) try {
                exchange(core, CORE, 2, p -> p.writeString(address), p -> null);
            } catch (Exception unavailable) {
                // The binding is closed on the UI thread even if the service has died.
            }
            if (bitmap != null) bitmap.recycle();
            BUSY.set(false);
            String result = text;
            main.post(() -> finish(result));
        }
    }

    private String recognize(IBinder core, Bitmap bitmap) throws RemoteException {
        Binder callback = new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                    throws RemoteException {
                if (code == INTERFACE_TRANSACTION) {
                    if (reply != null) reply.writeString(CALLBACK);
                    return true;
                }
                if (code != 1 && code != 2) return super.onTransact(code, data, reply, flags);
                data.enforceInterface(CALLBACK);
                if (code == 1) data.readStrongBinder();
                else {
                    data.readString();
                    data.readLong();
                }
                if (reply != null) reply.writeNoException();
                return true;
            }
        };
        VisionBinding binding = requestVision(core, callback, "V2");
        boolean legacy = !closed && binding.binder == null && supportsLegacyVision(binding.status);
        if (legacy) binding = requestVision(core, callback, "9.0");
        IBinder vision = binding.binder;
        if (closed || binding.status != 0 || vision == null
                || !VISION.equals(vision.getInterfaceDescriptor())) {
            note("protocol_mismatch");
            return null;
        }
        Boolean version2 = exchange(vision, VISION, 6, p -> {},
                p -> "V2".equals(p.readString()), true);
        if (!Boolean.TRUE.equals(version2) && !(legacy && version2 == null)) {
            note("unsupported_protocol");
            return null;
        }
        legacy = version2 == null;
        if (closed || !unlocked(context)) return null;
        if (legacy) note("legacy_vision_9");
        int session = exchange(vision, VISION, 1, p -> p.writeTypedObject(bitmap, 0), Parcel::readInt);
        if (closed || session < 0) {
            note("session_rejected");
            return null;
        }
        if (legacy) {
            // 9.0 的 doDetect 才会初始化 OCR 引擎，并把文字区域留给随后 doOCRRecognize。
            int status = exchange(vision, VISION, 5, p -> {
                p.writeInt(session);
                p.writeInt(1);
                p.writeInt(VISION_TYPE_TEXT_LINE);
                p.writeBoolean(false);
                p.writeBundle(Bundle.EMPTY);
                p.writeBoolean(false);
                p.writeBoolean(false);
            }, Parcel::readInt);
            if (status != 0) {
                note("legacy_detect_failed");
                return null;
            }
        } else {
            int detected = exchange(vision, VISION, 3, p -> p.writeInt(session), Parcel::readInt);
            if (detected < 0) {
                note("detect_failed");
                return null;
            }
            if (detected == 0) return "";
        }
        if (closed || !unlocked(context)) return null;
        boolean hasEntities = !legacy;
        String text = exchange(vision, VISION, 4, p -> p.writeInt(session),
                p -> readResult(p, hasEntities));
        if (text == null) note("no_result");
        return text;
    }

    private boolean supportsLegacyVision(int status) {
        if (status != VISION_NEEDS_UPGRADE || android.os.Build.VERSION.SDK_INT != 34) return false;
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(ENGINE, 0);
            // 只在已核对的系统 AICR 上启用旧协议，不把未知插件的返回当作旧结构。
            return info.applicationInfo != null
                    && (info.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    && info.getLongVersionCode() == LEGACY_AICR_BUILD;
        } catch (android.content.pm.PackageManager.NameNotFoundException unavailable) {
            return false;
        }
    }

    private record VisionBinding(IBinder binder, int status) { }

    private VisionBinding requestVision(IBinder core, Binder callback, String minimum)
            throws RemoteException {
        return exchange(core, CORE, 1, p -> {
            p.writeStrongBinder(callback);
            p.writeString(address);
            p.writeString(VISION);
            p.writeString(minimum);
        }, p -> {
            IBinder engine = p.readStrongBinder();
            Bundle status = p.readTypedObject(Bundle.CREATOR);
            return new VisionBinding(engine, status != null ? status.getInt("Status", -1) : -1);
        });
    }

    private static <T> T exchange(IBinder binder, String descriptor, int code,
            Consumer<Parcel> write, Function<Parcel, T> read) throws RemoteException {
        return exchange(binder, descriptor, code, write, read, false);
    }

    private static <T> T exchange(IBinder binder, String descriptor, int code,
            Consumer<Parcel> write, Function<Parcel, T> read, boolean optional)
            throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(descriptor);
            write.accept(data);
            if (!binder.transact(code, data, reply, 0)) {
                if (optional) return null;
                throw new RemoteException("OCR operation unavailable");
            }
            reply.readException();
            return read.apply(reply);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static String readResult(Parcel p, boolean hasEntities) {
        if (!present(p)) return null;
        for (int paragraphs = count(p); paragraphs > 0; paragraphs--) {
            if (!present(p)) continue;
            for (int lines = count(p); lines > 0; lines--) {
                if (!present(p)) continue;
                location(p, !hasEntities);
                p.readString();
                p.readInt();
                for (int chars = count(p); chars > 0; chars--) {
                    if (!present(p)) continue;
                    location(p, !hasEntities);
                    p.readString();
                    p.readFloat();
                }
                p.readFloat();
            }
            p.readString();
        }
        if (p.dataAvail() < 4) throw new BadParcelableException("Missing OCR text");
        String text = p.readString();
        if (hasEntities) {
            for (int entities = count(p); entities > 0; entities--) {
                if (!present(p)) continue;
                location(p, false);
                p.readString();
                for (int field = 0; field < 4; field++) p.readInt();
            }
        } else if (p.dataAvail() != 0) {
            throw new BadParcelableException("Invalid legacy OCR result tail");
        }
        if (text == null || text.isBlank()) return "";
        return text.length() <= MiStepAppContentSource.MAX_TEXT ? text : null;
    }

    private static boolean present(Parcel p) {
        if (p.dataAvail() < 4) throw new BadParcelableException("Missing OCR result marker");
        int value = p.readInt();
        if (value != 0 && value != 1) throw new BadParcelableException("Invalid OCR result marker");
        return value == 1;
    }

    private static int count(Parcel p) {
        if (p.dataAvail() < 4) throw new BadParcelableException("Missing OCR result size");
        int value = p.readInt();
        if (value < -1 || value > 100_000 || value > p.dataAvail() / 4)
            throw new BadParcelableException("Invalid OCR result size");
        return Math.max(0, value);
    }

    private static void location(Parcel p, boolean legacy) {
        String type = p.readString();
        if (type == null) return;
        // 旧引擎的实际对象是 OCRRes.Location 的子类，Binder 会写入具体类型名。
        if (!type.equals(ENGINE + ".vision.ocr.OCRRes$Location")
                && !(legacy && type.equals("com.xiaomi.ocr.sdk_ocr.OCRData$Location")))
            throw new BadParcelableException("Invalid OCR result location");
        for (int axis = 0; axis < 2; axis++)
            for (int points = count(p); points > 0; points--) p.readFloat();
    }

    private void finish(String text) {
        if (closed) return;
        close();
        completed.accept(text);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        main.removeCallbacks(timeout);
        connected.countDown();
        Bitmap bitmap = pending.getAndSet(null);
        if (bitmap != null) bitmap.recycle();
        if (bound) {
            bound = false;
            try {
                context.unbindService(connection);
            } catch (RuntimeException unavailable) {
                // The remote process may already have exited.
            }
        }
    }
}
