package com.jiusis.mistep;

import java.util.HashSet;
import java.util.Set;

/**
 * 十格功能编排，顺序即界面顺序：
 * {@code 0..3} 左侧 2×2 方岛、{@code 4..6} 中上三码胶囊、{@code 7..9} 中下胶囊。
 * 旧版八格持久化数据自动迁移到十格。
 */
final class ControlCenterTiles {
    static final int EMPTY = -1;
    static final int COUNT = 10;
    /** 旧版八格：0..3 网络开关，4..6 三码，7 添加。 */
    static final int LEGACY_COUNT = 8;
    static final int ISLAND_START = 0, ISLAND_COUNT = 4;
    static final int UPPER_START = 4, LOWER_START = 7, ROW_COUNT = 3;

    private static final int[] DEFAULT = {WorkspaceOptions.WIFI, WorkspaceOptions.MOBILE_DATA,
            WorkspaceOptions.BLUETOOTH, WorkspaceOptions.VPN,
            WorkspaceOptions.PAYMENT, WorkspaceOptions.SCANNER, WorkspaceOptions.TRANSIT,
            WorkspaceOptions.DND, WorkspaceOptions.ROTATION_LOCK, EMPTY};
    private static final int[] CHOICES = {WorkspaceOptions.WIFI, WorkspaceOptions.MOBILE_DATA,
            WorkspaceOptions.BLUETOOTH, WorkspaceOptions.VPN, WorkspaceOptions.PAYMENT,
            WorkspaceOptions.SCANNER, WorkspaceOptions.TRANSIT, WorkspaceOptions.DND,
            WorkspaceOptions.ROTATION_LOCK, WorkspaceOptions.TORCH,
            WorkspaceOptions.SCREENSHOT, WorkspaceOptions.SCREEN_RECORD, WorkspaceOptions.CLIPBOARD,
            EMPTY};

    private ControlCenterTiles() {}

    record Action(int builtin, String spec) {
        Action {
            if (spec == null ? !assignable(builtin) : builtin != EMPTY || !validNativeSpec(spec))
                throw new IllegalArgumentException("Unknown control action");
        }

        static Action local(int action) { return new Action(action, null); }
        static Action nativeTile(String spec) { return new Action(EMPTY, spec); }
        boolean isNative() { return spec != null; }
        boolean empty() { return spec == null && builtin == EMPTY; }
    }

    static int[] choices() { return CHOICES.clone(); }

    static boolean validNativeSpec(String spec) {
        if (spec == null || spec.isEmpty() || spec.length() > 512
                || spec.equals("edit") || spec.equals("default")) return false;
        return spec.matches("[A-Za-z0-9_.-]+")
                || spec.matches("custom\\([A-Za-z0-9_.]+/[A-Za-z0-9_.$]+\\)");
    }

    private static Action[] defaults() {
        Action[] actions = new Action[COUNT];
        for (int slot = 0; slot < COUNT; slot++) actions[slot] = Action.local(DEFAULT[slot]);
        return actions;
    }

    static Action[] decode(String stored) {
        if (stored == null) return defaults();
        String[] values = stored.split(",", -1);
        if (values.length == LEGACY_COUNT) return migrate(values);
        if (values.length != COUNT) return defaults();
        Action[] layout = new Action[COUNT];
        Set<Action> seen = new HashSet<>();
        for (int slot = 0; slot < COUNT; slot++) {
            try {
                Action action = values[slot].startsWith("qs:")
                        ? Action.nativeTile(values[slot].substring(3))
                        : Action.local(Integer.parseInt(values[slot]));
                if (!action.empty() && !seen.add(action)) return defaults();
                layout[slot] = action;
            } catch (IllegalArgumentException badValue) {
                return defaults();
            }
        }
        return layout;
    }

    /** 旧八格 → 十格：前七格原位，第八格挪到中下第三格，勿扰／方向锁定占中下前两格。 */
    private static Action[] migrate(String[] values) {
        Action[] layout = new Action[COUNT];
        Set<Action> seen = new HashSet<>();
        try {
            for (int slot = 0; slot < 7; slot++) {
                Action action = Action.local(Integer.parseInt(values[slot]));
                if (!action.empty() && !seen.add(action)) return defaults();
                layout[slot] = action;
            }
            Action dnd = Action.local(WorkspaceOptions.DND);
            Action rotation = Action.local(WorkspaceOptions.ROTATION_LOCK);
            layout[LOWER_START] = seen.add(dnd) ? dnd : Action.local(EMPTY);
            layout[LOWER_START + 1] = seen.add(rotation) ? rotation : Action.local(EMPTY);
            Action legacy = Action.local(Integer.parseInt(values[7]));
            layout[LOWER_START + 2] = seen.add(legacy) ? legacy : Action.local(EMPTY);
        } catch (IllegalArgumentException badValue) {
            return defaults();
        }
        return layout;
    }

    static String encode(Action[] layout) {
        StringBuilder value = new StringBuilder();
        for (Action action : layout) {
            if (value.length() > 0) value.append(',');
            if (action.isNative()) value.append("qs:").append(action.spec());
            else value.append(action.builtin());
        }
        return value.toString();
    }

    static Action[] assign(Action[] layout, int slot, Action action) {
        Action[] next = layout.clone();
        if (!action.empty()) for (int i = 0; i < COUNT; i++) {
            if (!next[i].equals(action)) continue;
            next[i] = next[slot];
            break;
        }
        next[slot] = action;
        return next;
    }

    static boolean isCode(int action) {
        return action == WorkspaceOptions.PAYMENT || action == WorkspaceOptions.SCANNER
                || action == WorkspaceOptions.TRANSIT;
    }

    static boolean visible(int action, WorkspaceOptions options) {
        if (action == EMPTY) return true;
        // Control Center copies of toolbar actions are independently configurable.
        for (int headerAction : WorkspaceOptions.HEADER_IDS) if (headerAction == action) return true;
        return options.visible(action);
    }

    static boolean visible(Action action, WorkspaceOptions options) {
        return action.isNative() || visible(action.builtin(), options);
    }

    static boolean isIsland(int slot) { return slot >= ISLAND_START && slot < ISLAND_START + ISLAND_COUNT; }

    /** 该格所在的三键组起点；方岛没有三码组，回落到中上三码胶囊。 */
    static int menuStart(Action[] layout, int anchor) {
        return anchor >= LOWER_START && anchor < LOWER_START + ROW_COUNT ? LOWER_START : UPPER_START;
    }

    private static boolean assignable(int action) {
        for (int choice : CHOICES) if (choice == action) return true;
        return false;
    }
}
