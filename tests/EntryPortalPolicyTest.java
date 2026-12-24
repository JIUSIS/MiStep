package com.jiusis.mistep;

/** 桌面图标行为解析、设置首页注入开关、状态栏磁贴缩放租约与延时策略单测。 */
public final class EntryPortalPolicyTest {
    private static int checks;

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        // 默认配置校验：桌面图标默认直接进入 MiStep，系统设置首页注入默认开启。
        WorkspaceOptions defaults = WorkspaceOptions.DEFAULT;
        check(defaults.launcherAction == WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE,
                "default launcher action must open workspace");
        check(defaults.showSettingsEntry, "default settings homepage entry must stay enabled");
        check("直接进入 MiStep".equals(WorkspaceOptions.launcherActionLabel(WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE)),
                "workspace launcher action label mismatch");
        check("进入 MiStep 设置".equals(WorkspaceOptions.launcherActionLabel(WorkspaceOptions.LAUNCHER_OPEN_SETTINGS)),
                "settings launcher action label mismatch");
        check("直接进入 MiStep".equals(WorkspaceOptions.launcherActionLabel(99)),
                "unknown launcher action label must fall back to workspace");

        // 不可变构造与字段保留。
        WorkspaceOptions custom = defaults
                .withLauncherAction(WorkspaceOptions.LAUNCHER_OPEN_SETTINGS)
                .withShowSettingsEntry(false)
                .withVisible(WorkspaceOptions.WIFI, false)
                .withSwapMode(WorkspaceOptions.FIXED_MAIN)
                .withEntryGesture(WorkspaceOptions.BOTTOM_CENTER_OUTWARD)
                .withKeepOnLock(true)
                .withScrollSideTasks(true)
                .withCrossAppDrag(false);
        check(custom.launcherAction == WorkspaceOptions.LAUNCHER_OPEN_SETTINGS, "launcherAction lost");
        check(!custom.showSettingsEntry, "showSettingsEntry lost");
        check(!custom.visible(WorkspaceOptions.WIFI), "hidden button lost");
        check(custom.swapMode == WorkspaceOptions.FIXED_MAIN, "swapMode lost");
        check(custom.entryGesture == WorkspaceOptions.BOTTOM_CENTER_OUTWARD, "entryGesture lost");
        check(custom.keepOnLock && custom.scrollSideTasks && !custom.crossAppDrag, "boolean flags lost");

        // 非法值归一化。
        check(new WorkspaceOptions(0, 0, 0, false, false, true, -7, true).launcherAction
                == WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE, "negative launcherAction must normalize");
        check(new WorkspaceOptions(0, 0, 0, false, false, true, 42, false).launcherAction
                == WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE, "unknown launcherAction must normalize");
        check(!new WorkspaceOptions(0, 0, 0, false, false, true, 1, false).showSettingsEntry,
                "explicit false showSettingsEntry must persist");

        // 点击桌面图标与长按快捷方式优先级。
        check(EntryPortalPolicy.resolveLaunchTarget(WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE, null, null)
                == WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE, "default click opens workspace");
        check(EntryPortalPolicy.resolveLaunchTarget(WorkspaceOptions.LAUNCHER_OPEN_SETTINGS, null, null)
                == WorkspaceOptions.LAUNCHER_OPEN_SETTINGS, "configured click opens settings");
        check(EntryPortalPolicy.resolveLaunchTarget(WorkspaceOptions.LAUNCHER_OPEN_SETTINGS,
                EntryPortalPolicy.ACTION_LAUNCH_WORKSPACE, null) == WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE,
                "workspace shortcut overrides settings preference");
        check(EntryPortalPolicy.resolveLaunchTarget(WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE,
                EntryPortalPolicy.ACTION_LAUNCH_SETTINGS, null) == WorkspaceOptions.LAUNCHER_OPEN_SETTINGS,
                "settings shortcut overrides workspace preference");
        check(EntryPortalPolicy.resolveLaunchTarget(WorkspaceOptions.LAUNCHER_OPEN_SETTINGS,
                null, EntryPortalPolicy.VALUE_WORKSPACE) == WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE,
                "explicit workspace extra overrides preference");
        check(EntryPortalPolicy.resolveLaunchTarget(WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE,
                null, EntryPortalPolicy.VALUE_SETTINGS) == WorkspaceOptions.LAUNCHER_OPEN_SETTINGS,
                "explicit settings extra overrides preference");
        check(EntryPortalPolicy.resolveLaunchTarget(999, "android.intent.action.MAIN", "invalid")
                == WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE, "invalid action/extra falls back safely");

        // 系统设置首页注入策略（读取失败保守显示）。
        check(EntryPortalPolicy.shouldShowSettingsEntry(true, true), "enabled pref shows entry");
        check(!EntryPortalPolicy.shouldShowSettingsEntry(false, true), "disabled pref hides entry");
        check(EntryPortalPolicy.shouldShowSettingsEntry(false, false), "read failure fails open");
        check(EntryPortalPolicy.shouldShowSettingsEntry(true, false), "read failure keeps default");

        // 桌面图标组件启用状态映射。
        check(EntryPortalPolicy.isComponentStateEnabled(0), "DEFAULT state is enabled");
        check(EntryPortalPolicy.isComponentStateEnabled(1), "ENABLED state is enabled");
        check(!EntryPortalPolicy.isComponentStateEnabled(2), "DISABLED state is disabled");
        check(!EntryPortalPolicy.isComponentStateEnabled(3), "DISABLED_USER state is disabled");
        check(!EntryPortalPolicy.isComponentStateEnabled(4), "DISABLED_UNTIL_USED state is disabled");

        // 切换延时策略。
        check(EntryPortalPolicy.toggleDelayMs(true, false) == EntryPortalPolicy.TILE_COLLAPSE_DELAY_MS,
                "tile toggle needs panel collapse delay");
        check(EntryPortalPolicy.toggleDelayMs(true, true) == EntryPortalPolicy.TILE_COLLAPSE_DELAY_MS,
                "tile flag takes precedence for collapse delay");
        check(EntryPortalPolicy.toggleDelayMs(false, true) == EntryPortalPolicy.LAUNCHER_CLOSE_DELAY_MS,
                "launcher toggle needs short close delay");
        check(EntryPortalPolicy.toggleDelayMs(false, false) == 0L, "direct toggle uses zero delay");

        // 状态栏磁贴读取 mistep_zoom 租约状态校验。
        long now = 1_765_000_000_000L;
        check(EntryPortalPolicy.isZoomStateActive(now + "|0.7471545 622 0", now),
                "fresh zoomed command is active");
        check(EntryPortalPolicy.isZoomStateActive((now - 5_000L) + "|anim 0.7471545 622 0 282 at=100", now),
                "fresh enter anim command is active");
        check(!EntryPortalPolicy.isZoomStateActive(now + "|1 0 0", now),
                "identity command is inactive");
        check(!EntryPortalPolicy.isZoomStateActive(now + "|anim 1 0 0 282 at=100", now),
                "exit anim command is inactive");
        check(!EntryPortalPolicy.isZoomStateActive((now - ZoomCommand.ACTIVE_TIMEOUT_MS - 1L) + "|0.747 622 0", now),
                "expired lease must be inactive");
        check(EntryPortalPolicy.isZoomStateActive((now - ZoomCommand.ACTIVE_TIMEOUT_MS) + "|0.747 622 0", now),
                "exact lease boundary stays active");
        check(!EntryPortalPolicy.isZoomStateActive((now + EntryPortalPolicy.MAX_CLOCK_SKEW_MS + 1L) + "|0.747 622 0", now),
                "far-future lease must be rejected");
        check(!EntryPortalPolicy.isZoomStateActive("0.747 622 0", now),
                "unleased raw zoom string must be rejected");
        check(!EntryPortalPolicy.isZoomStateActive(null, now), "null zoom string is inactive");
        check(!EntryPortalPolicy.isZoomStateActive("", now), "empty zoom string is inactive");
        check(!EntryPortalPolicy.isZoomStateActive("bad|0.747 622 0", now), "non-numeric timestamp is inactive");
        check(!EntryPortalPolicy.isZoomStateActive("0|0.747 622 0", now), "zero timestamp is inactive");
        check(!EntryPortalPolicy.isZoomStateActive(now + "|not-a-number", now), "malformed command is inactive");

        System.out.println("EntryPortalPolicy checks=" + checks + " passed");
    }
}
