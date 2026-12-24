package com.jiusis.mistep;

/** Immutable user choices. Invalid stored values retain the existing workspace behavior. */
final class WorkspaceOptions {
    static final int GROW_IN_PLACE = 0, FIXED_MAIN = 1;
    static final int STATUS_BAR_INWARD = 0, BOTTOM_CENTER_OUTWARD = 1;
    /** 桌面图标默认点击行为：直接展开/收起 MiStep 工作区，或进入 MiStep 设置页。 */
    static final int LAUNCHER_OPEN_WORKSPACE = 0, LAUNCHER_OPEN_SETTINGS = 1;
    static final int CONTROL_CENTER = 0, WIFI = 1, MOBILE_DATA = 2, BLUETOOTH = 3,
            VPN = 4, DEVICE_NAME = 5, PAYMENT = 6, SCANNER = 7, TRANSIT = 8,
            VOLUME = 9, BRIGHTNESS = 10, EXIT = 11, SYSTEM_SETTINGS = 12,
            CLIPBOARD = 13, MAIN_LEFT = 14, MAIN_RIGHT = 15, TORCH = 16,
            SCREENSHOT = 17, SCREEN_RECORD = 18, DND = 19, ROTATION_LOCK = 20;
    static final int[] CONTROL_IDS = {CONTROL_CENTER, WIFI, MOBILE_DATA, BLUETOOTH, VPN,
            DEVICE_NAME, PAYMENT, SCANNER, TRANSIT, DND, ROTATION_LOCK, VOLUME, BRIGHTNESS};
    static final int[] HEADER_IDS = {EXIT, SYSTEM_SETTINGS, CLIPBOARD, MAIN_LEFT,
            MAIN_RIGHT, TORCH, SCREENSHOT, SCREEN_RECORD};
    static final boolean DEFAULT_CROSS_APP_DRAG = true;
    static final boolean DEFAULT_SHOW_SETTINGS_ENTRY = true;
    /** 快捷栏点击是否优先把新应用放进副格；默认关闭，沿用原主屏启动逻辑。 */
    static final boolean DEFAULT_QUICK_APP_OPEN_IN_SIDE = false;
    private static final int KNOWN_BUTTONS = (1 << 21) - 1;
    static final WorkspaceOptions DEFAULT = new WorkspaceOptions(0, GROW_IN_PLACE, STATUS_BAR_INWARD);
    final int hiddenButtons, swapMode, entryGesture, launcherAction;
    final boolean keepOnLock, scrollSideTasks, crossAppDrag, showSettingsEntry, quickAppOpenInSide;

    WorkspaceOptions(int hiddenButtons, int swapMode) {
        this(hiddenButtons, swapMode, STATUS_BAR_INWARD);
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture) {
        this(hiddenButtons, swapMode, entryGesture, false);
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture, boolean keepOnLock) {
        this(hiddenButtons, swapMode, entryGesture, keepOnLock, false);
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture, boolean keepOnLock,
            boolean scrollSideTasks) {
        this(hiddenButtons, swapMode, entryGesture, keepOnLock, scrollSideTasks, DEFAULT_CROSS_APP_DRAG);
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture, boolean keepOnLock,
            boolean scrollSideTasks, boolean crossAppDrag) {
        this(hiddenButtons, swapMode, entryGesture, keepOnLock, scrollSideTasks, crossAppDrag,
                LAUNCHER_OPEN_WORKSPACE, DEFAULT_SHOW_SETTINGS_ENTRY);
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture, boolean keepOnLock,
            boolean scrollSideTasks, boolean crossAppDrag, int launcherAction,
            boolean showSettingsEntry) {
        this(hiddenButtons, swapMode, entryGesture, keepOnLock, scrollSideTasks, crossAppDrag,
                launcherAction, showSettingsEntry, DEFAULT_QUICK_APP_OPEN_IN_SIDE);
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture, boolean keepOnLock,
            boolean scrollSideTasks, boolean crossAppDrag, int launcherAction,
            boolean showSettingsEntry, boolean quickAppOpenInSide) {
        this.hiddenButtons = hiddenButtons & KNOWN_BUTTONS;
        this.swapMode = swapMode == FIXED_MAIN ? FIXED_MAIN : GROW_IN_PLACE;
        this.entryGesture = entryGesture == BOTTOM_CENTER_OUTWARD
                ? BOTTOM_CENTER_OUTWARD : STATUS_BAR_INWARD;
        this.keepOnLock = keepOnLock;
        this.scrollSideTasks = scrollSideTasks;
        this.crossAppDrag = crossAppDrag;
        this.launcherAction = launcherAction == LAUNCHER_OPEN_SETTINGS
                ? LAUNCHER_OPEN_SETTINGS : LAUNCHER_OPEN_WORKSPACE;
        this.showSettingsEntry = showSettingsEntry;
        this.quickAppOpenInSide = quickAppOpenInSide;
    }

    boolean visible(int button) {
        if (button < 0 || button > ROTATION_LOCK) throw new IllegalArgumentException("Unknown button");
        return (hiddenButtons & (1 << button)) == 0;
    }

    WorkspaceOptions withVisible(int button, boolean visible) {
        visible(button);
        return new WorkspaceOptions(visible ? hiddenButtons & ~(1 << button)
                : hiddenButtons | (1 << button), swapMode, entryGesture, keepOnLock, scrollSideTasks,
                crossAppDrag, launcherAction, showSettingsEntry, quickAppOpenInSide);
    }

    WorkspaceOptions withSwapMode(int mode) {
        return new WorkspaceOptions(hiddenButtons, mode, entryGesture, keepOnLock, scrollSideTasks,
                crossAppDrag, launcherAction, showSettingsEntry, quickAppOpenInSide);
    }
    WorkspaceOptions withEntryGesture(int mode) {
        return new WorkspaceOptions(hiddenButtons, swapMode, mode, keepOnLock, scrollSideTasks,
                crossAppDrag, launcherAction, showSettingsEntry, quickAppOpenInSide);
    }
    WorkspaceOptions withKeepOnLock(boolean keep) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture, keep, scrollSideTasks,
                crossAppDrag, launcherAction, showSettingsEntry, quickAppOpenInSide);
    }
    WorkspaceOptions withScrollSideTasks(boolean enabled) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture, keepOnLock, enabled,
                crossAppDrag, launcherAction, showSettingsEntry, quickAppOpenInSide);
    }
    WorkspaceOptions withCrossAppDrag(boolean enabled) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture, keepOnLock, scrollSideTasks,
                enabled, launcherAction, showSettingsEntry, quickAppOpenInSide);
    }
    WorkspaceOptions withLauncherAction(int action) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture, keepOnLock, scrollSideTasks,
                crossAppDrag, action, showSettingsEntry, quickAppOpenInSide);
    }
    WorkspaceOptions withShowSettingsEntry(boolean show) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture, keepOnLock, scrollSideTasks,
                crossAppDrag, launcherAction, show, quickAppOpenInSide);
    }
    WorkspaceOptions withQuickAppOpenInSide(boolean enabled) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture, keepOnLock, scrollSideTasks,
                crossAppDrag, launcherAction, showSettingsEntry, enabled);
    }

    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof WorkspaceOptions)) return false;
        WorkspaceOptions that = (WorkspaceOptions) other;
        return hiddenButtons == that.hiddenButtons && swapMode == that.swapMode
                && entryGesture == that.entryGesture && keepOnLock == that.keepOnLock
                && scrollSideTasks == that.scrollSideTasks && crossAppDrag == that.crossAppDrag
                && launcherAction == that.launcherAction
                && showSettingsEntry == that.showSettingsEntry
                && quickAppOpenInSide == that.quickAppOpenInSide;
    }

    @Override public int hashCode() {
        int h = hiddenButtons;
        h = 31 * h + swapMode;
        h = 31 * h + entryGesture;
        h = 31 * h + (keepOnLock ? 1 : 0);
        h = 31 * h + (scrollSideTasks ? 1 : 0);
        h = 31 * h + (crossAppDrag ? 1 : 0);
        h = 31 * h + launcherAction;
        h = 31 * h + (showSettingsEntry ? 1 : 0);
        return 31 * h + (quickAppOpenInSide ? 1 : 0);
    }

    boolean mainOnRightAfterSwap(boolean currentRight) {
        return swapMode == FIXED_MAIN ? currentRight : !currentRight;
    }

    static String modeLabel(int mode) { return mode == FIXED_MAIN ? "固定主区域" : "原地放大"; }

    static String launcherActionLabel(int action) {
        return action == LAUNCHER_OPEN_SETTINGS ? "进入 MiStep 设置" : "直接进入 MiStep";
    }

    static String label(int button) {
        switch (button) {
            case CONTROL_CENTER: return "显示控制中心";
            case WIFI: return "Wi-Fi";
            case MOBILE_DATA: return "移动数据";
            case BLUETOOTH: return "蓝牙";
            case VPN: return "VPN";
            case DEVICE_NAME: return "机型信息";
            case PAYMENT: return "付款码";
            case SCANNER: return "扫一扫";
            case TRANSIT: return "乘车码";
            case VOLUME: return "音量";
            case BRIGHTNESS: return "亮度";
            case EXIT: return "退出";
            case SYSTEM_SETTINGS: return "系统设置";
            case CLIPBOARD: return "剪贴板";
            case MAIN_LEFT: return "主屏移到左边";
            case MAIN_RIGHT: return "主屏移到右边";
            case TORCH: return "手电筒";
            case SCREENSHOT: return "截图";
            case SCREEN_RECORD: return "录屏";
            case DND: return "勿扰模式";
            case ROTATION_LOCK: return "方向锁定";
            default: throw new IllegalArgumentException("Unknown button");
        }
    }
}
