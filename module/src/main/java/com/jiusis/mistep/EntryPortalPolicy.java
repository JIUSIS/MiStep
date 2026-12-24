package com.jiusis.mistep;

/**
 * 桌面图标、系统设置注入与状态栏磁贴的纯逻辑策略，零 Android 依赖以便 JVM 直接回归。
 */
final class EntryPortalPolicy {
    static final String ACTION_APP_TOGGLE = "com.jiusis.mistep.APP_TOGGLE";
    static final String CONTROL_PERMISSION = "com.jiusis.mistep.permission.CONTROL_WORKSPACE";
    static final String EXTRA_FROM_TILE = "from_tile";
    static final String EXTRA_FROM_LAUNCHER = "from_launcher";
    static final String EXTRA_LAUNCH_ACTION = "com.jiusis.mistep.EXTRA_LAUNCH_ACTION";
    static final String ACTION_LAUNCH_WORKSPACE = "com.jiusis.mistep.action.LAUNCH_WORKSPACE";
    static final String ACTION_LAUNCH_SETTINGS = "com.jiusis.mistep.action.LAUNCH_SETTINGS";
    static final String VALUE_WORKSPACE = "workspace";
    static final String VALUE_SETTINGS = "settings";
    static final String LAUNCHER_ALIAS_CLASS = "com.jiusis.mistep.LauncherEntry";
    static final String TILE_SERVICE_CLASS = "com.jiusis.mistep.MiStepTileService";

    /** 状态栏磁贴收起控制中心后再触发工作区切换的延时（毫秒）。 */
    static final long TILE_COLLAPSE_DELAY_MS = 240L;
    /** 透明中转页关闭并将焦点交回桌面/前序应用后再触发工作区切换的延时（毫秒）。 */
    static final long LAUNCHER_CLOSE_DELAY_MS = 90L;
    /** 容忍轻微系统时钟回拨/超前，同时拒绝明显无效的未来租约时间戳。 */
    static final long MAX_CLOCK_SKEW_MS = 60_000L;

    /** 与 PackageManager.COMPONENT_ENABLED_STATE_* 保持一致。 */
    static final int COMPONENT_STATE_DEFAULT = 0;
    static final int COMPONENT_STATE_ENABLED = 1;

    private EntryPortalPolicy() {}

    static int normalizeLauncherAction(int action) {
        return action == WorkspaceOptions.LAUNCHER_OPEN_SETTINGS
                ? WorkspaceOptions.LAUNCHER_OPEN_SETTINGS
                : WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE;
    }

    /**
     * 解析桌面图标或长按快捷方式的目标行为：显式快捷方式优先于设置中的默认点击行为。
     */
    static int resolveLaunchTarget(int configuredAction, String intentAction, String explicitExtra) {
        if (ACTION_LAUNCH_SETTINGS.equals(intentAction) || VALUE_SETTINGS.equals(explicitExtra)) {
            return WorkspaceOptions.LAUNCHER_OPEN_SETTINGS;
        }
        if (ACTION_LAUNCH_WORKSPACE.equals(intentAction) || VALUE_WORKSPACE.equals(explicitExtra)) {
            return WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE;
        }
        return normalizeLauncherAction(configuredAction);
    }

    /**
     * 系统设置首页是否注入 Mi Step 行：读取失败时保守保持默认显示，避免用户失去入口。
     */
    static boolean shouldShowSettingsEntry(boolean storedPreference, boolean readSucceeded) {
        return !readSucceeded || storedPreference;
    }

    /**
     * 计算应用侧发起工作区切换时在 SystemUI 侧的延迟，避让控制中心收起或中转页退出动画。
     */
    static long toggleDelayMs(boolean fromTile, boolean fromLauncher) {
        if (fromTile) return TILE_COLLAPSE_DELAY_MS;
        if (fromLauncher) return LAUNCHER_CLOSE_DELAY_MS;
        return 0L;
    }

    /**
     * 根据 Settings.Global["mistep_zoom"] 的带租约载荷判断当前工作区是否处于开启态。
     */
    static boolean isZoomStateActive(String encodedZoom, long nowMs) {
        if (encodedZoom == null) return false;
        int separator = encodedZoom.indexOf('|');
        if (separator < 1) return false;
        long modified;
        try {
            modified = Long.parseLong(encodedZoom.substring(0, separator).trim());
        } catch (NumberFormatException invalid) {
            return false;
        }
        if (modified <= 0L) return false;
        if (nowMs - modified > ZoomCommand.ACTIVE_TIMEOUT_MS) return false;
        if (modified > nowMs + MAX_CLOCK_SKEW_MS) return false;
        return ZoomCommand.isZoomed(encodedZoom.substring(separator + 1));
    }

    /**
     * 桌面图标 alias 在 Manifest 中默认 enabled=true，因此 DEFAULT 与 ENABLED 均视为已开启。
     */
    static boolean isComponentStateEnabled(int componentEnabledState) {
        return componentEnabledState == COMPONENT_STATE_DEFAULT
                || componentEnabledState == COMPONENT_STATE_ENABLED;
    }
}
