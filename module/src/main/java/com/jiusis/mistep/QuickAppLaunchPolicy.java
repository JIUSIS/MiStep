package com.jiusis.mistep;

/**
 * 快捷栏点击路由的纯逻辑。
 * 开关关闭：沿用原主屏启动（原逻辑在 Host 内优先升已有副格任务，再由调用方走主屏）。
 * 开关开启：主屏空（桌面）或 Shell 查询失败 -> 主屏；主屏已有应用 -> 空副格；无空位 -> 回退主屏。
 */
final class QuickAppLaunchPolicy {
    private QuickAppLaunchPolicy() {}

    enum Action { BLOCKED, PROMOTE_SIDE, LAUNCH_MAIN, NOTICE_ALREADY_MAIN, LAUNCH_SIDE, FALLBACK_MAIN }

    /** 主屏状态：UNKNOWN 表示 Shell 查询失败，必须安全回退主屏启动。 */
    enum MainState { UNKNOWN, EMPTY, PRESENT }

    /**
     * 路由决策（无副作用）。
     *
     * @param preferSide 开关 quickAppOpenInSide
     * @param blocked    scene/promotion/transferBusy/mainSideAnimating/quickLaunchRouting 任一阻挡
     * @param sideMatch  点击的应用已存在于某个副格
     * @param mainState  Shell 查得的主屏状态
     * @param sameAsMain 点击的正是主屏同包应用
     * @param emptySideAvailable 存在可用空副格
     */
    static Action decide(boolean preferSide, boolean blocked, boolean sideMatch,
            MainState mainState, boolean sameAsMain, boolean emptySideAvailable) {
        if (blocked) return Action.BLOCKED;
        if (sideMatch) return Action.PROMOTE_SIDE;
        if (!preferSide) return Action.LAUNCH_MAIN;
        if (mainState != MainState.PRESENT) return Action.LAUNCH_MAIN; // 桌面或查询失败：安全主屏
        if (sameAsMain) return Action.NOTICE_ALREADY_MAIN;
        return emptySideAvailable ? Action.LAUNCH_SIDE : Action.FALLBACK_MAIN;
    }

    /** 副格是否可被选中：未占用、未保留、未启动中、未升主、未冻结、已有真实视图。 */
    static boolean sideSlotUsable(boolean occupied, boolean parked, boolean launching,
            boolean promoting, boolean frozen, boolean hasView) {
        return !occupied && !parked && !launching && !promoting && !frozen && hasView;
    }

    /**
     * beta54：无限小窗滚动目标行，使 targetSlotRow 进入 [currentRow, currentRow+visibleCount)。
     * 上方空槽 → 平滑下滑（offset 减小）；下方空槽 → 平滑上滑（offset 增大）；已可见保持（clamp 边界）。
     */
    static int targetScrollRow(int currentRow, int targetSlotRow, int visibleCount, int maxOffset) {
        int max = Math.max(0, maxOffset);
        int current = clampInt(currentRow, 0, max);
        if (targetSlotRow < currentRow) return clampInt(targetSlotRow, 0, max);
        if (targetSlotRow >= currentRow + visibleCount)
            return clampInt(targetSlotRow - visibleCount + 1, 0, max);
        return current;
    }

    /** beta54：副格表面是否可用。无限小窗（sideRow>=0）看 sideShown；固定 3 格（sideRow<0）看 presentsSlot。 */
    static boolean sideSurfaceReady(int sideRow, boolean sideShown, boolean presentsSlot,
            boolean surfaceCreated) {
        return surfaceCreated && (sideRow >= 0 ? sideShown : presentsSlot);
    }

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
