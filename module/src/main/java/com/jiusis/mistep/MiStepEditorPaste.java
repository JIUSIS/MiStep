package com.jiusis.mistep;

import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 剪贴板一键直贴：system_server 采集当前输入框快照，SystemUI 请求时校验同一编辑器后注入 PASTE。
 * 快照只在请求时读取，不缓存过期编辑器。
 */
final class MiStepEditorPaste {
    static final int STATUS = IBinder.FIRST_CALL_TRANSACTION + 301;
    static final int COMMIT = STATUS + 1;
    static final String DESCRIPTOR = "com.jiusis.mistep.EditorPaste";
    private static final String TAG = "MiStepDrag";
    private static final String MODULE = "com.jiusis.mistep";
    private static final String SYSTEM_UI = "com.android.systemui";

    private record Snapshot(int uid, int fieldId, IBinder window, IBinder editor, long issued) {}
    record Target(int uid, int fieldId, IBinder window, IBinder editor) {}
    enum Result { FOCUS_PENDING, COPIED_ONLY, PASTED }

    private static volatile Object serviceRef;
    private static volatile Supplier<Object> displaySupplier = () -> null;
    private static volatile BooleanSupplier activeSupplier = () -> false;

    private MiStepEditorPaste() {}

    /** 钩输入法服务，只记住服务对象；内容在请求时再采集。 */
    static boolean install(ClassLoader loader, Supplier<Object> display, BooleanSupplier active) {
        displaySupplier = display == null ? () -> null : display;
        activeSupplier = active == null ? () -> false : active;
        try {
            Class<?> service = XposedHelpers.findClass(
                    "com.android.server.inputmethod.InputMethodManagerService", loader);
            XposedBridge.hookAllConstructors(service, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam call) {
                    serviceRef = call.thisObject;
                }
            });
            XposedBridge.hookAllMethods(service, "startInputOrWindowGainedFocus",
                    new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam call) {
                            serviceRef = call.thisObject;
                        }
                    });
            return true;
        } catch (Throwable unavailable) {
            XposedBridge.log("MiStep: editor paste unavailable: " + unavailable);
            return false;
        }
    }

    static IBinder endpoint(Context context) {
        return new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                if (code != STATUS && code != COMMIT) return false;
                try {
                    data.enforceInterface(DESCRIPTOR);
                } catch (RuntimeException malformed) {
                    return false;
                }
                int moduleUid;
                try {
                    moduleUid = context.getPackageManager()
                            .getApplicationInfo(MODULE, 0).uid;
                } catch (Exception missing) {
                    throw new SecurityException("MiStep is not installed for this user");
                }
                if (Binder.getCallingUid() != moduleUid) return false;
                long identity = Binder.clearCallingIdentity();
                try {
                    Bundle input = data.readTypedObject(Bundle.CREATOR);
                    if (code == STATUS) {
                        Snapshot current = snapshot();
                        Bundle result = new Bundle();
                        result.putBoolean("ready", current != null);
                        if (current != null) {
                            result.putInt("uid", current.uid());
                            result.putInt("field", current.fieldId());
                            result.putBinder("window", current.window());
                            result.putBinder("editor", current.editor());
                            result.putLong("issued", current.issued());
                        }
                        reply.writeNoException();
                        reply.writeTypedObject(result, 0);
                        return true;
                    }
                    Bundle result = new Bundle();
                    result.putBoolean("pasted", commit(context, input));
                    reply.writeNoException();
                    reply.writeTypedObject(result, 0);
                    return true;
                } finally {
                    Binder.restoreCallingIdentity(identity);
                }
            }
        };
    }

    static Target captureTarget(Context context) {
        Bundle status = readStatus(context);
        return status == null ? null : new Target(status.getInt("uid", -1),
                status.getInt("field", -1), status.getBinder("window"), status.getBinder("editor"));
    }

    private static Bundle readStatus(Context context) {
        try {
            Bundle status = MiStepPortalRelay.call(context, "paste_status", null);
            return status != null && status.getBoolean("ready")
                    && status.getBinder("window") != null && status.getBinder("editor") != null
                    ? status : null;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    /** Use the fresh connection for commit, after verifying the editor from before the popup. */
    static Result pasteTo(Context context, Target target, String text) {
        if (!MiStepEditorPastePolicy.textAcceptable(text)) return Result.COPIED_ONLY;
        Bundle status = readStatus(context);
        if (status == null) return Result.FOCUS_PENDING;
        if (!MiStepEditorPastePolicy.sameRestoredEditor(target.uid(), target.fieldId(),
                target.window(), target.editor(), status.getInt("uid", -1),
                status.getInt("field", -1), status.getBinder("window"), status.getBinder("editor")))
            return Result.COPIED_ONLY;
        try {
            status.putString("text", text);
            Bundle reply = MiStepPortalRelay.call(context, "paste_commit", status);
            if (reply != null && reply.getBoolean("pasted")) return Result.PASTED;
        } catch (RuntimeException unavailable) {
            // A single commit per selection. Retry only while waiting for the original focus.
        }
        return Result.COPIED_ONLY;
    }

    /** 在 ImfLock 内取当前编辑器，释放 ImfLock 后再到 WMS 锁内核对焦点窗口（严防锁序死锁）。 */
    private static Snapshot snapshot() {
        Object service = serviceRef;
        Object display = displaySupplier == null ? null : displaySupplier.get();
        if (service == null || display == null || !activeSupplier.getAsBoolean()) return null;
        Object wm;
        Context context;
        try {
            wm = XposedHelpers.getObjectField(display, "mWmService");
            context = (Context) XposedHelpers.getObjectField(wm, "mContext");
            KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
            if (keyguard == null || keyguard.isKeyguardLocked()) return null;
        } catch (Throwable unavailable) {
            return null;
        }
        Snapshot draft;
        Object lock = imfLock(service);
        synchronized (lock) {
            Object data;
            try {
                Object user = XposedHelpers.getObjectField(service, "mCurrentImeUserId");
                data = user instanceof Integer id
                        ? XposedHelpers.callMethod(service, "getUserData", id) : service;
            } catch (Throwable unavailable) {
                data = service;
            }
            if (data == null) data = service;
            EditorInfo editor = (EditorInfo) field(data, "mCurEditorInfo", "mCurAttribute");
            Object connection = field(data, "mCurInputConnection", "mCurInputContext");
            Object client = field(data, "mCurClient");
            Object binding = field(data, "mImeBindingState");
            Object window = binding == null ? null
                    : field(binding, "mFocusedWindow", "mCurFocusedWindow");
            if (!(window instanceof IBinder)) window = field(data, "mCurFocusedWindow");
            if (editor == null || editor.inputType == 0
                    || SYSTEM_UI.equals(editor.packageName)
                    || !(connection instanceof android.os.IInterface)
                    || !(window instanceof IBinder binder) || client == null) return null;
            int uid = intField(client, "mUid", "uid");
            if (uid < 0 || uid / 100000 != 0) return null;
            draft = new Snapshot(uid, editor.fieldId, binder,
                    ((android.os.IInterface) connection).asBinder(), SystemClock.uptimeMillis());
        }
        // 必须先释放 ImfLock 再获取 WMS.mGlobalLock，避免与 system_server 常规锁序相反引发死锁。
        return focused(display, wm, draft) ? draft : null;
    }

    /** 焦点窗口必须与 IME 绑定窗口、UID 完全一致，且可见。 */
    private static boolean focused(Object display, Object wm, Snapshot snapshot) {
        try {
            synchronized (XposedHelpers.getObjectField(wm, "mGlobalLock")) {
                Object focus = XposedHelpers.getObjectField(display, "mCurrentFocus");
                if (focus == null) return false;
                Object client = XposedHelpers.getObjectField(focus, "mClient");
                if (!(client instanceof android.os.IInterface)) return false;
                if (!snapshot.window().equals(
                        ((android.os.IInterface) client).asBinder())) return false;
                if (XposedHelpers.getIntField(focus, "mOwnerUid") != snapshot.uid()) return false;
                return Boolean.TRUE.equals(XposedHelpers.callMethod(focus, "isVisible"));
            }
        } catch (Throwable unavailable) {
            return false;
        }
    }

    private static boolean commit(Context context, Bundle input) {
        if (input == null) return false;
        String text = input.getString("text");
        Snapshot current = snapshot();
        if (current == null || text == null) return false;
        boolean sameUid = input.getInt("uid", -1) == current.uid();
        boolean sameField = input.getInt("field", Integer.MIN_VALUE) == current.fieldId();
        IBinder expectedWindow = input.getBinder("window");
        IBinder expectedEditor = input.getBinder("editor");
        boolean sameWindow = expectedWindow != null && expectedWindow.equals(current.window());
        boolean sameEditorConn = expectedEditor != null && expectedEditor.equals(current.editor());
        boolean same = MiStepEditorPastePolicy.sameEditor(sameUid, sameField, sameWindow, sameEditorConn);
        boolean editable = current.editor() != null;
        long issued = input.getLong("issued", -1L);
        boolean allowed = MiStepEditorPastePolicy.allows(
                activeSupplier.getAsBoolean(), locked(context), true, same, editable, text,
                issued, SystemClock.uptimeMillis());
        if (!allowed) return false;
        try {
            ClipboardManager clipboard =
                    (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) return false;
            clipboard.setPrimaryClip(ClipData.newPlainText("Mi Step", text));
            Object global = inputManager();
            if (global == null) return false;
            long now = SystemClock.uptimeMillis();
            KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PASTE,
                    0, 0, -1, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
            KeyEvent up = new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_PASTE,
                    0, 0, -1, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
            // setDisplayId 是隐藏 API，反射调用失败也不影响注入。
            setDisplay(down);
            setDisplay(up);
            if (!inject(global, down, current.uid())) return false;
            return inject(global, up, current.uid());
        } catch (Throwable unavailable) {
            Log.w(TAG, "editor paste injection failed");
            return false;
        }
    }

    private static Object inputManager() throws ClassNotFoundException {
        Class<?> type;
        try {
            type = Class.forName("android.hardware.input.InputManagerGlobal");
        } catch (ClassNotFoundException missing) {
            // Android 13 的 InputManager 也提供带目标 UID 的三参注入，继续使用定向投递。
            type = Class.forName("android.hardware.input.InputManager");
        }
        return XposedHelpers.callStaticMethod(type, "getInstance");
    }

    private static void setDisplay(KeyEvent event) {
        try {
            XposedHelpers.callMethod(event, "setDisplayId", 0);
        } catch (Throwable unavailable) {
            // 旧版本没有该隐藏方法时保持默认显示。
        }
    }

    private static boolean inject(Object global, KeyEvent event, int uid) {
        return Boolean.TRUE.equals(XposedHelpers.callMethod(global, "injectInputEvent", event, 2, uid));
    }

    private static Object imfLock(Object service) {
        try {
            return XposedHelpers.findClass("com.android.server.inputmethod.ImfLock",
                    service.getClass().getClassLoader());
        } catch (Throwable unavailable) {
            return service;
        }
    }

    private static boolean locked(Context context) {
        try {
            KeyguardManager keyguard =
                    (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
            return keyguard == null || keyguard.isKeyguardLocked();
        } catch (RuntimeException unavailable) {
            return true;
        }
    }

    private static Object field(Object target, String... names) {
        if (target == null) return null;
        for (String name : names) {
            try {
                return XposedHelpers.getObjectField(target, name);
            } catch (Throwable unavailable) {
                // 换下一个候选字段名。
            }
        }
        return null;
    }

    private static int intField(Object target, String... names) {
        if (target == null) return -1;
        for (String name : names) {
            try {
                Object value = XposedHelpers.getObjectField(target, name);
                if (value instanceof Integer number) return number;
            } catch (Throwable unavailable) {
                // 换下一个候选字段名。
            }
        }
        return -1;
    }
}
