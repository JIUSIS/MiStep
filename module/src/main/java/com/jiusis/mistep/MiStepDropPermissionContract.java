package com.jiusis.mistep;

import android.content.ClipData;
import android.net.Uri;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.view.DragEvent;
import java.util.ArrayList;
import java.util.List;
import de.robv.android.xposed.XposedHelpers;

/**
 * SystemUI 侧契约：把本次 DROP 的读权限临时委派给模块进程，
 * 拿到一个可释放的租约 Binder（代理页读完成即 release）。
 */
final class MiStepDropPermissionContract {
    /** 私有事务码：绕开系统自带的 take/release。 */
    static final int DELEGATE = IBinder.FIRST_CALL_TRANSACTION + 101;
    static final int RELEASE = IBinder.FIRST_CALL_TRANSACTION;
    static final String DESCRIPTOR = "com.jiusis.mistep.DropPermission";
    private static final int MAX_URIS = 128;
    /** system_server 用它 linkToDeath：SystemUI 进程死亡时立即回收租约。 */
    private static final Binder OWNER = new Binder();

    private MiStepDropPermissionContract() {}

    /** 只收 content:// URI，其它类型不需要读权限。 */
    static List<Uri> uris(ClipData data) {
        List<Uri> result = new ArrayList<>();
        if (data == null) return result;
        for (int i = 0; i < data.getItemCount() && result.size() < MAX_URIS; i++) {
            Uri uri = data.getItemAt(i).getUri();
            if (uri != null && "content".equals(uri.getScheme()) && !result.contains(uri))
                result.add(uri);
        }
        return result;
    }

    /** 从真实 DragEvent 取出内部权限对象并发起委派；失败返回 null。 */
    static IBinder delegate(DragEvent event, ClipData clip) {
        if (event == null || clip == null || uris(clip).isEmpty()) return null;
        Object permissions = null;
        try {
            permissions = XposedHelpers.callMethod(event, "getDragAndDropPermissions");
        } catch (RuntimeException unavailable) {
            // 旧字段回退
        }
        if (permissions == null) {
            try {
                permissions = XposedHelpers.getObjectField(event, "mDragAndDropPermissions");
            } catch (RuntimeException unavailable) {
                android.util.Log.i("MiStepDrag", "drop delegate: no permissions field");
                return null;
            }
        }
        if (permissions != null && !(permissions instanceof android.os.IInterface)) {
            try {
                Object inner = XposedHelpers.getObjectField(permissions, "mDragAndDropPermissions");
                if (inner instanceof android.os.IInterface) permissions = inner;
            } catch (RuntimeException unavailable) {
                // 保持原值让下方判空记录
            }
        }
        if (!(permissions instanceof android.os.IInterface binder)) {
            android.util.Log.i("MiStepDrag", "drop delegate: permissions not binder");
            return null;
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeTypedObject(clip, 0);
            data.writeStrongBinder(OWNER);
            if (!binder.asBinder().transact(DELEGATE, data, reply, 0)) {
                android.util.Log.i("MiStepDrag", "drop delegate: transact returned false");
                return null;
            }
            reply.readException();
            return reply.readStrongBinder();
        } catch (RuntimeException | android.os.RemoteException unavailable) {
            android.util.Log.i("MiStepDrag", "drop delegate failed: "
                    + unavailable.getClass().getSimpleName());
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** 读完/失败都要释放；空租约安全忽略。 */
    static void release(IBinder lease) {
        if (lease == null) return;
        Parcel data = Parcel.obtain();
        try {
            lease.transact(RELEASE, data, null, IBinder.FLAG_ONEWAY);
        } catch (RuntimeException | android.os.RemoteException ignored) {
            // 租约可能已被超时释放。
        } finally {
            data.recycle();
        }
    }
}
