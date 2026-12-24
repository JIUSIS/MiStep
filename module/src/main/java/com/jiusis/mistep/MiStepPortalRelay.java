package com.jiusis.mistep;

import android.content.Context;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

/** Keeps OEM Bundles in their own process. Only normalized content crosses this protocol. */
final class MiStepPortalRelay {
    static final String REGISTER = "portal_register";
    static final String STATUS = "portal_status";
    static final String OFFER = "portal_offer";
    static final String STORE = "portal_image";
    static final String DISCARD = "portal_discard";
    static final String APP_WORDS = "portal_app_words";
    static final String DESCRIPTOR = "com.jiusis.mistep.IPortalSource";
    static final int READ_STATE = IBinder.FIRST_CALL_TRANSACTION;
    static final int STAGE_CONTENT = READ_STATE + 1;
    static final int STAGE_APP_WORDS = READ_STATE + 2;

    private MiStepPortalRelay() {}

    static Bundle call(Context context, String method, Bundle request) {
        try {
            return context.getContentResolver().call(MiStepDragImageProvider.ROOT, method, null, request);
        } catch (RuntimeException unavailable) {
            android.util.Log.w("MiStepDrag", "portal call failed method=" + method + " err="
                    + unavailable.getClass().getSimpleName() + ": " + unavailable.getMessage());
            return null;
        }
    }

    /** 把匿名 ResultReceiver 子类转成标准 android.os.ResultReceiver，避免跨进程反序列化抛 BadParcelableException。 */
    static android.os.ResultReceiver ipcReceiver(android.os.ResultReceiver local) {
        if (local == null) return null;
        Parcel parcel = Parcel.obtain();
        try {
            local.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return android.os.ResultReceiver.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
    }

    static Bundle forward(IBinder endpoint, int operation, Bundle request) {
        if (endpoint == null) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeTypedObject(request, 0);
            if (!endpoint.transact(operation, data, reply, 0)) return null;
            reply.readException();
            return reply.readTypedObject(Bundle.CREATOR);
        } catch (RemoteException | RuntimeException unavailable) {
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    static Bundle accepted() {
        Bundle reply = new Bundle();
        reply.putBoolean("accepted", true);
        return reply;
    }

    static boolean isAccepted(Bundle reply) {
        return reply != null && reply.getBoolean("accepted");
    }
}
