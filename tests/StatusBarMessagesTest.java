package com.jiusis.mistep;

/** CommandQueue 消息常量解析：常态、漂移与完全缺失三种机型形态。 */
public final class StatusBarMessagesTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    static final class LegacyQueue {
        static final int MSG_SET_WINDOW_STATE = 12 << 16;
        static final int MSG_TOP_APP_WINDOW_CHANGED = 37 << 16;
        static final int MSG_SHOW_TRANSIENT = 48 << 16;
        static final int MSG_ABORT_TRANSIENT = 49 << 16;
    }

    /** OTA 后编号漂移的形态。 */
    static final class DriftedQueue {
        static final int MSG_SET_WINDOW_STATE = 13 << 16;
        static final int MSG_TOP_APP_WINDOW_CHANGED = 40 << 16;
        static final int MSG_SHOW_TRANSIENT = 52 << 16;
        static final int MSG_ABORT_TRANSIENT = 53 << 16;
    }

    /** 只有部分常量：缺失项必须回退默认值。 */
    static final class PartialQueue {
        static final int MSG_SET_WINDOW_STATE = 12 << 16;
        static final String MSG_TOP_APP_WINDOW_CHANGED = "not an int";
    }

    public static void main(String[] args) {
        StatusBarMessages.Values legacy = StatusBarMessages.resolve(LegacyQueue.class);
        check(legacy.complete, "legacy constants resolved from the ROM class");
        check(legacy.setWindowState == 12 << 16, "legacy window state");
        check(legacy.topAppWindowChanged == 37 << 16, "legacy top app window");
        check(legacy.showTransient == 48 << 16 && legacy.abortTransient == 49 << 16, "legacy transients");

        StatusBarMessages.Values drifted = StatusBarMessages.resolve(DriftedQueue.class);
        check(drifted.complete, "drifted constants resolved");
        check(drifted.setWindowState == 13 << 16, "drifted window state follows the ROM");
        check(drifted.topAppWindowChanged == 40 << 16, "drifted top app window follows the ROM");
        check(drifted.showTransient == 52 << 16 && drifted.abortTransient == 53 << 16,
                "drifted transients follow the ROM");

        StatusBarMessages.Values partial = StatusBarMessages.resolve(PartialQueue.class);
        check(!partial.complete, "partial constant set is reported");
        check(partial.setWindowState == 12 << 16, "present constant used");
        check(partial.topAppWindowChanged == StatusBarMessages.TOP_APP_WINDOW_CHANGED_DEFAULT,
                "wrong field type falls back");
        check(partial.showTransient == StatusBarMessages.SHOW_TRANSIENT_DEFAULT
                && partial.abortTransient == StatusBarMessages.ABORT_TRANSIENT_DEFAULT,
                "missing constants fall back");

        StatusBarMessages.Values absent = StatusBarMessages.resolve(null);
        check(!absent.complete, "absent class reported");
        check(absent.setWindowState == 786432, "default keeps the historic value");

        check(StatusBarMessages.resolve(PartialQueue.class, "MSG_SHOW_TRANSIENT", 7) == 7,
                "direct fallback used when the field is absent");

        System.out.println("StatusBarMessages: " + checks + " checks passed");
    }
}
