package com.jiusis.mistep;

import de.robv.android.xposed.XposedHelpers;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

/** Preserve native always-on-top state only while an exact MIUI 14 side lease is active. */
final class MiStepLegacySideVisibility {
    private static final Map<Object, Boolean> original = new WeakHashMap<>();

    private MiStepLegacySideVisibility() {}

    static synchronized void reconcile(Object task, boolean side) {
        if (task == null) return;
        boolean current = Boolean.TRUE.equals(
                XposedHelpers.callMethod(task, "isAlwaysOnTopWhenVisible"));
        if (side) {
            if (!original.containsKey(task)) original.put(task, current);
            if (!current) XposedHelpers.callMethod(task, "setAlwaysOnTop", true);
            return;
        }
        if (!original.containsKey(task)) return;
        boolean restore = original.get(task);
        if (current != restore) XposedHelpers.callMethod(task, "setAlwaysOnTop", restore);
        original.remove(task);
    }

    static synchronized boolean isTracked(Object task) {
        return original.containsKey(task);
    }

    static synchronized ArrayList<Object> trackedTasks() {
        return new ArrayList<>(original.keySet());
    }
}
