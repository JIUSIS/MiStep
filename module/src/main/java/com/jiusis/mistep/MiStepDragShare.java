package com.jiusis.mistep;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.UserHandle;
import android.view.DragAndDropPermissions;
import android.view.DragEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import de.robv.android.xposed.XposedHelpers;

/** Converts a real DROP to Android's package-scoped read-only share contract. */
final class MiStepDragShare {
    private static final int MAX_ITEMS = 128;
    private static final int MAX_TEXT = 100_000;

    private MiStepDragShare() {}

    static Intent intent(ClipData data) {
        if (data == null || !MiStepContentDrag.supported(data.getDescription())
                || data.getItemCount() < 1 || data.getItemCount() > MAX_ITEMS) return null;
        StringBuilder text = new StringBuilder();
        ArrayList<Uri> streams = new ArrayList<>();
        for (int i = 0; i < data.getItemCount(); i++) {
            ClipData.Item item = data.getItemAt(i);
            Uri uri = item.getUri();
            if (item.getIntent() != null || uri != null
                    && (!"content".equals(uri.getScheme()) || uri.getAuthority() == null)) return null;
            if (uri != null) streams.add(uri);
            CharSequence itemText = item.getText();
            if (itemText != null && itemText.length() > 0) {
                if (text.length() != 0) text.append('\n');
                if (itemText.length() > MAX_TEXT - text.length()) return null;
                text.append(itemText);
            } else if (uri == null) return null;
        }

        boolean multiple = streams.size() > 1;
        Intent result = new Intent(multiple ? Intent.ACTION_SEND_MULTIPLE : Intent.ACTION_SEND)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (text.length() != 0) result.putExtra(Intent.EXTRA_TEXT, text.toString());
        if (streams.isEmpty()) return result.setType("text/plain");
        String mime = streamType(data.getDescription());
        ClipData streamData = new ClipData("Mi Step", new String[]{mime}, new ClipData.Item(streams.get(0)));
        for (int i = 1; i < streams.size(); i++) streamData.addItem(new ClipData.Item(streams.get(i)));
        result.setClipData(streamData);
        if (multiple) result.putParcelableArrayListExtra(Intent.EXTRA_STREAM, streams);
        else result.putExtra(Intent.EXTRA_STREAM, streams.get(0));
        return result.setType(mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    /** 收集拖拽中的 content:// URI（按顺序去重），供内置动作使用。 */
    static List<Uri> streams(ClipData data) {
        List<Uri> result = new ArrayList<>();
        if (data == null) return result;
        for (int i = 0; i < data.getItemCount(); i++) {
            Uri uri = data.getItemAt(i).getUri();
            if (uri != null && "content".equals(uri.getScheme()) && !result.contains(uri)) result.add(uri);
        }
        return result;
    }

    static String streamType(ClipDescription description) {
        String result = null;
        for (int i = 0; i < description.getMimeTypeCount(); i++) {
            String mime = description.getMimeType(i);
            if ("text/uri-list".equals(mime) || "text/plain".equals(mime)) continue;
            result = result == null ? mime : commonMime(result, mime);
        }
        return result == null ? "application/octet-stream" : result;
    }

    static List<ResolveInfo> shareActivities(PackageManager pm, Intent intent) {
        var entries = new LinkedHashMap<ComponentName, ResolveInfo>();
        for (int flags : new int[]{PackageManager.MATCH_DEFAULT_ONLY, 0}) {
            for (ResolveInfo route : pm.queryIntentActivities(intent, flags)) {
                ComponentName component = component(route);
                if (component != null) entries.putIfAbsent(component, route);
            }
        }
        return List.copyOf(entries.values());
    }

    static List<ResolveInfo> shareActivitiesAsUser(PackageManager pm, Intent intent, int userId) {
        if (userId <= 0) return shareActivities(pm, intent);
        var entries = new LinkedHashMap<ComponentName, ResolveInfo>();
        for (int flags : new int[]{PackageManager.MATCH_DEFAULT_ONLY, 0}) {
            try {
                @SuppressWarnings("unchecked")
                List<ResolveInfo> routes = (List<ResolveInfo>) XposedHelpers.callMethod(
                        pm, "queryIntentActivitiesAsUser", intent, flags, userId);
                if (routes == null) continue;
                for (ResolveInfo route : routes) {
                    ComponentName component = component(route);
                    if (component != null) entries.putIfAbsent(component, route);
                }
            } catch (Throwable unavailable) {
                return shareActivities(pm, intent);
            }
        }
        return entries.isEmpty() ? shareActivities(pm, intent) : List.copyOf(entries.values());
    }

    static ComponentName component(ResolveInfo route) {
        var activity = route.activityInfo;
        return activity != null && activity.exported && activity.enabled && activity.applicationInfo.enabled
                ? new ComponentName(activity.packageName, activity.name) : null;
    }

    static boolean launch(Context context, Intent intent, ComponentName target) {
        return launchAsUser(context, intent, target, 0);
    }

    static boolean launchAsUser(Context context, Intent intent, ComponentName target, int userId) {
        Intent targeted = new Intent(intent).setComponent(target);
        try {
            if (userId > 0) {
                UserHandle handle = (UserHandle) XposedHelpers.callStaticMethod(
                        UserHandle.class, "of", userId);
                XposedHelpers.callMethod(context, "startActivityAsUser", targeted, handle);
            } else {
                context.startActivity(targeted);
            }
            return true;
        } catch (Throwable unavailable) {
            android.util.Log.w("MiStepDrag", "Share activity unavailable: "
                    + unavailable.getClass().getSimpleName());
            return false;
        }
    }

    static String commonMime(String first, String next) {
        int slash = first.indexOf('/');
        if (slash < 1) return "*/*";
        if (first.equals(next)) return first;
        String major = first.substring(0, slash + 1);
        return next.startsWith(major) ? major + "*" : "*/*";
    }

    static DragAndDropPermissions take(DragEvent event) {
        // Overlay windows have no Activity token. Use the permission of this actual DROP.
        DragAndDropPermissions grant = (DragAndDropPermissions) XposedHelpers.callStaticMethod(
                DragAndDropPermissions.class, "obtain", event);
        return grant != null && Boolean.TRUE.equals(XposedHelpers.callMethod(grant, "takeTransient"))
                ? grant : null;
    }

    static void release(DragAndDropPermissions grant) {
        if (grant == null) return;
        try {
            grant.release();
        } catch (RuntimeException unavailable) {
            android.util.Log.w("MiStepDrag", "DROP permission release unavailable");
        }
    }
}
