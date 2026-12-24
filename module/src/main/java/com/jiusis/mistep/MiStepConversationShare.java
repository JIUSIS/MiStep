package com.jiusis.mistep;

import android.content.ClipDescription;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import de.robv.android.xposed.XposedHelpers;

/**
 * 微信/QQ 联系人会话直达：system_server 侧读 ShortcutManager 已发布的分享快捷方式，
 * SystemUI 侧通过模块 Provider 受控中继取回，仅返回 activity / shortcutId / 标签。
 */
final class MiStepConversationShare {
    static final int QUERY = IBinder.FIRST_CALL_TRANSACTION + 201;
    static final String DESCRIPTOR = "com.jiusis.mistep.Conversations";
    private static final int MAX_TARGETS = 32;
    private static final String TAG = "MiStepDrag";

    record Target(ComponentName activity, String shortcutId, String label) {}

    private MiStepConversationShare() {}

    /** SystemUI 侧：向模块 Provider 查询当前拖拽可用的联系人会话。 */
    static List<Target> load(Context context, ClipDescription description, int count) {
        List<Target> result = new ArrayList<>();
        if (context == null || description == null) return result;
        try {
            Bundle request = new Bundle();
            request.putParcelable("types", description);
            request.putInt("count", count);
            Bundle reply = context.getContentResolver().call(
                    MiStepDragImageProvider.ROOT, "conversation_list", null, request);
            ArrayList<Bundle> rows = reply == null ? null
                    : reply.getParcelableArrayList("rows", Bundle.class);
            if (rows == null) return result;
            for (Bundle row : rows) {
                ComponentName activity = ComponentName.unflattenFromString(
                        row.getString("activity", ""));
                if (activity == null) continue;
                result.add(new Target(activity, row.getString("id", ""),
                        row.getString("label", "会话")));
            }
        } catch (RuntimeException unavailable) {
            // 没有已发布快捷方式时保持普通分享入口不变。
        }
        return result;
    }

    /** system_server 侧：注册一个受控端点给模块 Provider。 */
    static IBinder endpoint(Context context) {
        Binder binder = new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                if (code != QUERY) return false;
                try {
                    // 只有模块进程可以驱动这次查询，且查询期间使用系统身份。
                    int moduleUid;
                    try {
                        moduleUid = context.getPackageManager()
                                .getApplicationInfo("com.jiusis.mistep", 0).uid;
                    } catch (PackageManager.NameNotFoundException missing) {
                        return false;
                    }
                    if (Binder.getCallingUid() != moduleUid) return false;
                    data.enforceInterface(DESCRIPTOR);
                    ClipDescription types = data.readTypedObject(ClipDescription.CREATOR);
                    int count = data.readInt();
                    long identity = Binder.clearCallingIdentity();
                    Bundle result;
                    try {
                        result = query(context, types, count);
                    } finally {
                        Binder.restoreCallingIdentity(identity);
                    }
                    reply.writeNoException();
                    reply.writeTypedObject(result, 0);
                    return true;
                } catch (RuntimeException unavailable) {
                    Log.w(TAG, "conversation query failed");
                    return false;
                }
            }
        };
        return binder;
    }

    /** 只读已发布且导出的分享快捷方式，按 MIME 校验支持性。 */
    static Bundle query(Context context, ClipDescription types, int count) {
        Bundle reply = new Bundle();
        LinkedHashMap<String, Bundle> rows = new LinkedHashMap<>();
        try {
            List<String> queries = new ArrayList<>();
            queries.add("*/*");
            if (types != null) for (int index = 0; index < types.getMimeTypeCount(); index++) {
                String mime = types.getMimeType(index);
                if (mime != null && !queries.contains(mime)) queries.add(mime);
            }
            ShortcutManager manager = context.getSystemService(ShortcutManager.class);
            if (manager == null) {
                reply.putParcelableArrayList("rows", new ArrayList<>());
                return reply;
            }
            for (String mime : queries) {
                IntentFilter filter = new IntentFilter(Intent.ACTION_SEND);
                try {
                    filter.addDataType(mime);
                } catch (IntentFilter.MalformedMimeTypeException malformed) {
                    continue;
                }
                Object found = XposedHelpers.callMethod(manager, "getShareTargets", filter);
                if (!(found instanceof List<?> candidates)) continue;
                for (Object candidate : candidates) {
                    ShortcutInfo shortcut = (ShortcutInfo)
                            XposedHelpers.callMethod(candidate, "getShortcutInfo");
                    ComponentName activity = (ComponentName)
                            XposedHelpers.callMethod(candidate, "getTargetComponent");
                    if (activity == null || shortcut == null || !shortcut.isEnabled()
                            || !android.os.Process.myUserHandle().equals(shortcut.getUserHandle())
                            || !activity.getPackageName().equals(shortcut.getPackage())
                            || shortcut.getId() == null || shortcut.getId().length() > 256)
                        continue;
                    if (!exported(context, activity)) continue;
                    String key = activity.flattenToString() + "#" + shortcut.getId();
                    Bundle row = rows.get(key);
                    if (row == null) {
                        if (rows.size() >= MAX_TARGETS) continue;
                        row = new Bundle();
                        row.putString("id", shortcut.getId());
                        row.putString("activity", activity.flattenToString());
                        CharSequence label = shortcut.getShortLabel();
                        String app = applicationLabel(context, activity.getPackageName());
                        String contact = label == null ? "会话"
                                : label.toString().substring(0, Math.min(128, label.length()));
                        row.putString("label", app + " · " + contact);
                        rows.put(key, row);
                    }
                    boolean supports = "*/*".equals(mime) || supports(context, activity, mime, count);
                    row.putBoolean("enabled", row.getBoolean("enabled") || supports);
                }
            }
        } catch (Throwable unavailable) {
            rows.clear();
        }
        // 只保留当前 MIME 真正能接的应用入口。
        rows.entrySet().removeIf(entry -> !entry.getValue().getBoolean("enabled", false));
        reply.putParcelableArrayList("rows", new ArrayList<>(rows.values()));
        return reply;
    }

    private static boolean exported(Context context, ComponentName activity) {
        try {
            return context.getPackageManager().getActivityInfo(activity, 0).exported;
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

    private static boolean supports(Context context, ComponentName activity, String mime, int count) {
        try {
            Intent intent = new Intent(count > 1 ? Intent.ACTION_SEND_MULTIPLE : Intent.ACTION_SEND)
                    .setType(mime).setComponent(activity);
            return !context.getPackageManager().queryIntentActivities(intent, 0).isEmpty();
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static String applicationLabel(Context context, String packageName) {
        try {
            PackageManager manager = context.getPackageManager();
            return String.valueOf(manager.getApplicationLabel(
                    manager.getApplicationInfo(packageName, 0)));
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return packageName;
        }
    }
}
