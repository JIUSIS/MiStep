package com.jiusis.mistep;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;

/** The module app owns persistence. SystemUI receives only a read-only snapshot. */
final class WorkspaceSettingsStore {
    static final Uri URI = Uri.parse("content://com.jiusis.mistep.settings/options");
    static final String READ = "read", READ_SHARE_ACTIONS = "read_share_actions",
            HIDDEN = "hidden_buttons", SWAP = "swap_mode",
            ENTRY_GESTURE = "entry_gesture", KEEP_ON_LOCK = "keep_on_lock",
            SCROLL_SIDE_TASKS = "scroll_side_tasks", CROSS_APP_DRAG = "cross_app_drag",
            LAUNCHER_ACTION = "launcher_action", SHOW_SETTINGS_ENTRY = "show_settings_entry",
            QUICK_APP_OPEN_IN_SIDE = "quick_app_open_in_side";
    private WorkspaceSettingsStore() {}

    private static SharedPreferences preferences(Context context) {
        return context.createDeviceProtectedStorageContext()
                .getSharedPreferences("workspace_settings", Context.MODE_PRIVATE);
    }

    static WorkspaceOptions read(Context context) {
        SharedPreferences preferences = preferences(context);
        return new WorkspaceOptions(preferences.getInt(HIDDEN, 0), preferences.getInt(SWAP, 0),
                preferences.getInt(ENTRY_GESTURE, WorkspaceOptions.STATUS_BAR_INWARD),
                preferences.getBoolean(KEEP_ON_LOCK, false),
                preferences.getBoolean(SCROLL_SIDE_TASKS, false),
                preferences.getBoolean(CROSS_APP_DRAG, WorkspaceOptions.DEFAULT_CROSS_APP_DRAG),
                preferences.getInt(LAUNCHER_ACTION, WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE),
                preferences.getBoolean(SHOW_SETTINGS_ENTRY, WorkspaceOptions.DEFAULT_SHOW_SETTINGS_ENTRY),
                preferences.getBoolean(QUICK_APP_OPEN_IN_SIDE,
                        WorkspaceOptions.DEFAULT_QUICK_APP_OPEN_IN_SIDE));
    }

    static boolean write(Context context, WorkspaceOptions options) {
        if (options.entryGesture != read(context).entryGesture
                && !EntryGesturePolicy.canSelect(options.entryGesture,
                        EntryGestureSettings.lineHidden(context))) return false;
        boolean saved = preferences(context).edit().putInt(HIDDEN, options.hiddenButtons)
                .putInt(SWAP, options.swapMode).putInt(ENTRY_GESTURE, options.entryGesture)
                .putBoolean(KEEP_ON_LOCK, options.keepOnLock)
                .putBoolean(SCROLL_SIDE_TASKS, options.scrollSideTasks)
                .putBoolean(CROSS_APP_DRAG, options.crossAppDrag)
                .putInt(LAUNCHER_ACTION, options.launcherAction)
                .putBoolean(SHOW_SETTINGS_ENTRY, options.showSettingsEntry)
                .putBoolean(QUICK_APP_OPEN_IN_SIDE, options.quickAppOpenInSide).commit();
        if (saved) context.getContentResolver().notifyChange(URI, null);
        return saved;
    }

    static Bundle bundle(WorkspaceOptions options) {
        Bundle result = new Bundle();
        result.putInt(HIDDEN, options.hiddenButtons); result.putInt(SWAP, options.swapMode);
        result.putInt(ENTRY_GESTURE, options.entryGesture);
        result.putBoolean(KEEP_ON_LOCK, options.keepOnLock);
        result.putBoolean(SCROLL_SIDE_TASKS, options.scrollSideTasks);
        result.putBoolean(CROSS_APP_DRAG, options.crossAppDrag);
        result.putInt(LAUNCHER_ACTION, options.launcherAction);
        result.putBoolean(SHOW_SETTINGS_ENTRY, options.showSettingsEntry);
        result.putBoolean(QUICK_APP_OPEN_IN_SIDE, options.quickAppOpenInSide);
        return result;
    }

    static WorkspaceOptions decode(Bundle bundle) {
        if (bundle == null) throw new IllegalArgumentException("Settings provider returned no snapshot");
        return new WorkspaceOptions(bundle.getInt(HIDDEN, 0), bundle.getInt(SWAP, 0),
                bundle.getInt(ENTRY_GESTURE, WorkspaceOptions.STATUS_BAR_INWARD),
                bundle.getBoolean(KEEP_ON_LOCK, false), bundle.getBoolean(SCROLL_SIDE_TASKS, false),
                bundle.getBoolean(CROSS_APP_DRAG, WorkspaceOptions.DEFAULT_CROSS_APP_DRAG),
                bundle.getInt(LAUNCHER_ACTION, WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE),
                bundle.getBoolean(SHOW_SETTINGS_ENTRY, WorkspaceOptions.DEFAULT_SHOW_SETTINGS_ENTRY),
                bundle.getBoolean(QUICK_APP_OPEN_IN_SIDE,
                        WorkspaceOptions.DEFAULT_QUICK_APP_OPEN_IN_SIDE));
    }
}
