package com.jiusis.mistep;

import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.util.Log;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * system_server 侧的 DROP 读权限委派桥：
 * 只把本次拖拽原本就带读权限的 URI，临时授予 com.jiusis.mistep（60 秒或调用方死亡即释放）。
 */
final class MiStepContentPermissionBridge {
    private static final String TAG = "MiStepDrag";
    private static final String SYSTEM_UI = "com.android.systemui";
    private static final String MODULE = "com.jiusis.mistep";
    private static final long LEASE_MS = 60_000L;
    private static final int MAX_ITEMS = 128;

    private MiStepContentPermissionBridge() {}

    static boolean install(ClassLoader loader, Supplier<Object> display, BooleanSupplier zoomed) {
        try {
            Class<?> stub = XposedHelpers.findClass(
                    "com.android.internal.view.IDragAndDropPermissions$Stub", loader);
            XposedHelpers.findAndHookMethod(stub, "onTransact", int.class, Parcel.class,
                    Parcel.class, int.class, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam call) {
                            if ((Integer) call.args[0] != MiStepDropPermissionContract.DELEGATE) return;
                            Object handler = call.thisObject;
                            if (handler == null || !"com.android.server.wm.DragAndDropPermissionsHandler"
                                    .equals(handler.getClass().getName())) return;
                            try {
                                if (delegate(handler, (Parcel) call.args[1], (Parcel) call.args[2],
                                        display, zoomed)) call.setResult(true);
                            } catch (Throwable unavailable) {
                                Log.w(TAG, "drop delegation skipped: "
                                        + unavailable.getClass().getSimpleName());
                            }
                        }
                    });
            return true;
        } catch (Throwable unavailable) {
            XposedBridge.log("MiStep: drop permission bridge unavailable: " + unavailable);
            return false;
        }
    }

    private static boolean delegate(Object handler, Parcel data, Parcel reply,
            Supplier<Object> display, BooleanSupplier zoomed) {
        data.enforceInterface(MiStepDropPermissionContract.DESCRIPTOR);
        ClipData clip = data.readTypedObject(ClipData.CREATOR);
        IBinder owner = data.readStrongBinder();
        if (clip == null || clip.getItemCount() < 1 || clip.getItemCount() > MAX_ITEMS
                || owner == null) {
            reject(reply, "missing_clip");
            return true;
        }
        Object dc = display.get();
        if (dc == null) {
            reject(reply, "no_display");
            return true;
        }
        // AOSP 的 handler 没有 mWmService/mToken：上下文与锁都从 DisplayContent 取。
        Object wm = XposedHelpers.getObjectField(dc, "mWmService");
        Context context = (Context) XposedHelpers.getObjectField(wm, "mContext");
        int caller = Binder.getCallingUid();
        long identity = Binder.clearCallingIdentity();
        try {
            String callerPackage = packageOf(context, caller, SYSTEM_UI);
            if (callerPackage == null) {
                reject(reply, "caller");
                return true;
            }
            int mode = XposedHelpers.getIntField(handler, "mMode");
            int sourceUser = XposedHelpers.getIntField(handler, "mSourceUserId");
            int myUser = currentUser(context);
            boolean locked = locked(context);
            Set<String> original = originalUris(handler, sourceUser);
            List<String> requested = new ArrayList<>();
            for (int index = 0; index < clip.getItemCount(); index++) {
                Uri uri = clip.getItemAt(index).getUri();
                if (uri == null) continue;
                requested.add(key(uri, sourceUser));
            }
            boolean allowed = MiStepDropDelegationPolicy.allows(callerPackage, sourceUser == myUser,
                    zoomed.getAsBoolean(), locked, mode, requested, new ArrayList<>(original));
            if (!allowed || requested.isEmpty()) {
                Log.w(TAG, "drop delegation refused caller=" + callerPackage);
                reject(reply, "policy");
                return true;
            }
            Object delegated = XposedHelpers.newInstance(handler.getClass(),
                    XposedHelpers.getObjectField(handler, "mGlobalLock"), clip,
                    XposedHelpers.getIntField(handler, "mSourceUid"), MODULE,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION, sourceUser, sourceUser);
            XposedHelpers.callMethod(delegated, "takeTransient");
            reply.writeNoException();
            reply.writeStrongBinder(new Lease(delegated, owner).binder());
            Log.i(TAG, "drop delegated uris=" + requested.size());
            return true;
        } catch (Throwable unavailable) {
            Log.w(TAG, "drop delegation failed: " + unavailable.getClass().getSimpleName());
            reject(reply, "exception");
            return true;
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private static void reject(Parcel reply, String reason) {
        Log.i(TAG, "drop delegation rejected: " + reason);
        reply.writeNoException();
        reply.writeStrongBinder(null);
    }

    private static String packageOf(Context context, int uid, String expected) {
        try {
            String[] packages = context.getPackageManager().getPackagesForUid(uid);
            if (packages != null) for (String name : packages)
                if (expected.equals(name)) return name;
        } catch (RuntimeException unavailable) {
            // 取不到包名按拒绝处理。
        }
        return null;
    }

    private static boolean locked(Context context) {
        try {
            KeyguardManager keyguard =
                    (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
            return keyguard == null || keyguard.isKeyguardLocked();
        } catch (Throwable unavailable) {
            return true; // 判断不了就按锁定拒绝，绝不放大权限。
        }
    }

    private static int currentUser(Context context) {
        try {
            return (Integer) XposedHelpers.callStaticMethod(
                    Class.forName("android.app.ActivityManager"), "getCurrentUser");
        } catch (Throwable unavailable) {
            return -10000;
        }
    }

    /** 原授权 URI 统一成 user|uri 形式，跨用户 URI 直接丢弃。 */
    private static Set<String> originalUris(Object handler, int user) {
        Set<String> result = new HashSet<>();
        try {
            Object value = XposedHelpers.getObjectField(handler, "mUris");
            if (value instanceof Iterable<?> uris)
                for (Object uri : uris) if (uri instanceof Uri item) result.add(key(item, user));
        } catch (Throwable unavailable) {
            // 没有 mUris 视为没有可委派的 URI。
        }
        return result;
    }

    /** 规范化 userId 前缀；跨用户 URI 抛异常后被上层拒绝。 */
    private static String key(Uri uri, int user) {
        if (uri == null || !"content".equals(uri.getScheme()) || uri.getEncodedAuthority() == null)
            throw new SecurityException("not a content uri");
        String authority = uri.getEncodedAuthority();
        int at = authority.indexOf('@');
        if (at >= 0) {
            int embedded = Integer.parseInt(authority.substring(0, at));
            if (embedded != user) throw new SecurityException("cross-user uri");
            authority = authority.substring(at + 1);
        }
        return user + "|" + uri.buildUpon().encodedAuthority(authority).build();
    }

    /** 带 60 秒超时、显式释放与调用方死亡回收的租约。 */
    private static final class Lease extends Binder implements IBinder.DeathRecipient {
        private final Object handler;
        private final IBinder owner;
        private final Handler main = new Handler(Looper.getMainLooper());
        private boolean released;

        Lease(Object handler, IBinder owner) {
            this.handler = handler;
            this.owner = owner;
            try {
                owner.linkToDeath(this, 0);
            } catch (android.os.RemoteException dead) {
                release();
                return;
            }
            main.postDelayed(this::release, LEASE_MS);
        }

        IBinder binder() { return this; }

        @Override public void binderDied() { release(); }

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code != MiStepDropPermissionContract.RELEASE) return false;
            release();
            return true;
        }

        synchronized void release() {
            if (released) return;
            released = true;
            main.removeCallbacksAndMessages(null);
            try {
                owner.unlinkToDeath(this, 0);
            } catch (RuntimeException ignored) {
                // 调用方已死亡时无需解绑。
            }
            try {
                XposedHelpers.callMethod(handler, "release");
            } catch (Throwable unavailable) {
                Log.w(TAG, "drop lease release failed");
            }
        }
    }
}
