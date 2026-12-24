package com.jiusis.mistep;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/**
 * SystemUI CommandQueue 的消息常量解析。
 * 常量编号在 Android 14–17 与各家 OTA 之间可能漂移，改为运行时反射读取；
 * 读取失败时退回已知默认值，避免入口手势准入静默失效。
 */
final class StatusBarMessages {
    /** Android 14–17 的已知默认值（what 的高 16 位）。 */
    static final int SET_WINDOW_STATE_DEFAULT = 12 << 16;
    static final int TOP_APP_WINDOW_CHANGED_DEFAULT = 37 << 16;
    static final int SHOW_TRANSIENT_DEFAULT = 48 << 16;
    static final int ABORT_TRANSIENT_DEFAULT = 49 << 16;

    private static final String[] NAMES = {"MSG_SET_WINDOW_STATE", "MSG_TOP_APP_WINDOW_CHANGED",
            "MSG_SHOW_TRANSIENT", "MSG_ABORT_TRANSIENT"};
    private static final int[] DEFAULTS = {SET_WINDOW_STATE_DEFAULT, TOP_APP_WINDOW_CHANGED_DEFAULT,
            SHOW_TRANSIENT_DEFAULT, ABORT_TRANSIENT_DEFAULT};

    private StatusBarMessages() {}

    /** 一组已解析的消息常量；complete 表示四个字段都在运行时对象里读到。 */
    static final class Values {
        final int setWindowState, topAppWindowChanged, showTransient, abortTransient;
        final boolean complete;

        Values(int setWindowState, int topAppWindowChanged, int showTransient, int abortTransient,
                boolean complete) {
            this.setWindowState = setWindowState;
            this.topAppWindowChanged = topAppWindowChanged;
            this.showTransient = showTransient;
            this.abortTransient = abortTransient;
            this.complete = complete;
        }
    }

    /** 读取 CommandQueue 的 int 静态常量，缺失或类型不符时返回默认值。 */
    static int resolve(Class<?> queue, String name, int fallback) {
        if (queue == null || name == null) return fallback;
        try {
            Field field = queue.getDeclaredField(name);
            field.setAccessible(true);
            if (field.getType() != int.class || !Modifier.isStatic(field.getModifiers())) return fallback;
            return field.getInt(null);
        } catch (NoSuchFieldException | IllegalAccessException | RuntimeException unavailable) {
            return fallback;
        }
    }

    /** 解析入口手势需要的四条消息常量。 */
    static Values resolve(Class<?> queue) {
        int[] values = new int[NAMES.length];
        boolean complete = queue != null;
        for (int i = 0; i < NAMES.length; i++) {
            values[i] = resolve(queue, NAMES[i], DEFAULTS[i]);
            if (!hasConstant(queue, NAMES[i])) complete = false;
        }
        return new Values(values[0], values[1], values[2], values[3], complete);
    }

    private static boolean hasConstant(Class<?> queue, String name) {
        if (queue == null) return false;
        try {
            queue.getDeclaredField(name);
            return true;
        } catch (NoSuchFieldException | RuntimeException absent) {
            return false;
        }
    }
}
