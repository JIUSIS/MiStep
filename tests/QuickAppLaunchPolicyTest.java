package com.jiusis.mistep;

/** 快捷栏"优先副窗"路由纯逻辑：全分支覆盖。 */
public final class QuickAppLaunchPolicyTest {
    private static int checks;

    private static void check(boolean value, String name) {
        checks++;
        if (!value) throw new AssertionError(name);
    }

    private static QuickAppLaunchPolicy.Action decide(boolean preferSide, boolean blocked,
            boolean sideMatch, QuickAppLaunchPolicy.MainState state, boolean sameAsMain,
            boolean emptyAvailable) {
        return QuickAppLaunchPolicy.decide(preferSide, blocked, sideMatch, state, sameAsMain,
                emptyAvailable);
    }

    public static void main(String[] args) {
        QuickAppLaunchPolicy.Action BLOCKED = QuickAppLaunchPolicy.Action.BLOCKED;
        QuickAppLaunchPolicy.Action PROMOTE = QuickAppLaunchPolicy.Action.PROMOTE_SIDE;
        QuickAppLaunchPolicy.Action MAIN = QuickAppLaunchPolicy.Action.LAUNCH_MAIN;
        QuickAppLaunchPolicy.Action NOTICE = QuickAppLaunchPolicy.Action.NOTICE_ALREADY_MAIN;
        QuickAppLaunchPolicy.Action SIDE = QuickAppLaunchPolicy.Action.LAUNCH_SIDE;
        QuickAppLaunchPolicy.Action FALLBACK = QuickAppLaunchPolicy.Action.FALLBACK_MAIN;
        QuickAppLaunchPolicy.MainState PRESENT = QuickAppLaunchPolicy.MainState.PRESENT;
        QuickAppLaunchPolicy.MainState EMPTY = QuickAppLaunchPolicy.MainState.EMPTY;
        QuickAppLaunchPolicy.MainState UNKNOWN = QuickAppLaunchPolicy.MainState.UNKNOWN;

        // 1) 门禁优先于一切（scene 非 ACTIVE / promotion / transferBusy / mainSideAnimating / quickLaunchRouting）。
        for (boolean prefer : new boolean[]{false, true})
            for (boolean sideMatch : new boolean[]{false, true})
                for (QuickAppLaunchPolicy.MainState state : QuickAppLaunchPolicy.MainState.values())
                    for (boolean same : new boolean[]{false, true})
                        for (boolean empty : new boolean[]{false, true})
                            check(decide(prefer, true, sideMatch, state, same, empty) == BLOCKED,
                                    "blocked guard must win over every other branch");

        // 2) 点击的已在副格 → 升主/互换（开关两种状态一致，原逻辑保留）。
        for (boolean prefer : new boolean[]{false, true})
            for (QuickAppLaunchPolicy.MainState state : QuickAppLaunchPolicy.MainState.values())
                check(decide(prefer, false, true, state, false, false) == PROMOTE,
                        "existing side task always promotes/swaps");

        // 3) 开关关闭 → 100% 原主屏逻辑，与主屏状态、同包、空位无关。
        for (QuickAppLaunchPolicy.MainState state : QuickAppLaunchPolicy.MainState.values())
            for (boolean same : new boolean[]{false, true})
                for (boolean empty : new boolean[]{false, true})
                    check(decide(false, false, false, state, same, empty) == MAIN,
                            "disabled switch keeps the original main launch logic");

        // 4) 开关开启但主屏是桌面（无应用）→ 主屏。
        check(decide(true, false, false, EMPTY, false, true) == MAIN, "desktop main opens in main");
        check(decide(true, false, false, EMPTY, true, true) == MAIN, "no main app ignores same-app hint");

        // 5) findMainTask 瞬态异常（UNKNOWN）→ 安全回退主屏，绝不停在副格路由。
        check(decide(true, false, false, UNKNOWN, false, true) == MAIN, "probe failure falls back to main");
        check(decide(true, false, false, UNKNOWN, true, false) == MAIN, "probe failure ignores same-app hint");

        // 6) 主屏已有应用 + 同包 → 提示不搬空主区（即使有空副格）。
        for (boolean empty : new boolean[]{false, true})
            check(decide(true, false, false, PRESENT, true, empty) == NOTICE,
                    "same package as main shows the unified notice");

        // 7) 主屏已有应用 + 不同包 + 有空副格 → 落空副格（固定格/无限小窗最终都归到这里）。
        check(decide(true, false, false, PRESENT, false, true) == SIDE,
                "main occupied with empty side slot launches into the side slot");

        // 8) 主屏已有应用 + 固定格全满 → 回退主屏。
        check(decide(true, false, false, PRESENT, false, false) == FALLBACK,
                "no empty side slot falls back to main");

        // 9) 副格可用的六个条件：任一不满足都不可用。
        check(QuickAppLaunchPolicy.sideSlotUsable(false, false, false, false, false, true),
                "clean empty slot is usable");
        check(!QuickAppLaunchPolicy.sideSlotUsable(true, false, false, false, false, true),
                "occupied slot is not usable");
        check(!QuickAppLaunchPolicy.sideSlotUsable(false, true, false, false, false, true),
                "parked slot is not usable");
        check(!QuickAppLaunchPolicy.sideSlotUsable(false, false, true, false, false, true),
                "launching slot is not usable");
        check(!QuickAppLaunchPolicy.sideSlotUsable(false, false, false, true, false, true),
                "promoting slot is not usable");
        check(!QuickAppLaunchPolicy.sideSlotUsable(false, false, false, false, true, true),
                "frozen slot is not usable");
        check(!QuickAppLaunchPolicy.sideSlotUsable(false, false, false, false, false, false),
                "slot without a view is not usable");

        // beta54：无限小窗滚动目标行与 sideSurfaceReady（含固定 3 格修复）
        check(QuickAppLaunchPolicy.targetScrollRow(0, 3, 3, 5) == 1, "下方空槽平滑上滑一行");
        check(QuickAppLaunchPolicy.targetScrollRow(0, 5, 3, 5) == 3, "下方空槽目标被 maxOffset clamp");
        check(QuickAppLaunchPolicy.targetScrollRow(2, 0, 3, 5) == 0, "上方空槽平滑下滑");
        check(QuickAppLaunchPolicy.targetScrollRow(2, 1, 3, 5) == 1, "上方紧邻空槽下滑一行");
        check(QuickAppLaunchPolicy.targetScrollRow(0, 2, 3, 5) == 0, "已可见保持 currentRow");
        check(QuickAppLaunchPolicy.targetScrollRow(1, 2, 3, 5) == 1, "已可见保持 currentRow（非 0）");
        check(QuickAppLaunchPolicy.targetScrollRow(5, 3, 3, 5) == 3, "上方空槽 target clamp 到 max");
        check(QuickAppLaunchPolicy.targetScrollRow(5, 20, 3, 5) == 5, "下方 target 不超过 maxOffset");
        check(QuickAppLaunchPolicy.targetScrollRow(0, 3, 3, 0) == 0, "maxOffset=0 时 clamp 到 0");
        check(QuickAppLaunchPolicy.targetScrollRow(-2, 0, 3, 4) == 0, "负数 current clamp");
        check(QuickAppLaunchPolicy.targetScrollRow(0, -4, 3, 4) == 0, "负数 target clamp");
        check(QuickAppLaunchPolicy.targetScrollRow(3, 10, 4, 8) == 7, "visibleCount=4 上滑 target-visible+1");
        for (int current=0; current<=8; current++)
            for (int target=-2; target<=12; target++)
                for (int visible : new int[]{3,4})
                    for (int max=0; max<=8; max++) {
                        int out=QuickAppLaunchPolicy.targetScrollRow(current,target,visible,max);
                        check(out>=0 && out<=max, "targetScrollRow must clamp within [0,max]");
                        if (target>=current && target<current+visible)
                            check(out==Math.min(max,current), "visible target must keep current row");
                    }
        check(QuickAppLaunchPolicy.sideSurfaceReady(-1,false,true,true), "固定格 sideRow<0：presentsSlot&&created 即就绪");
        check(!QuickAppLaunchPolicy.sideSurfaceReady(-1,true,false,true), "固定格未 present 不可用");
        check(!QuickAppLaunchPolicy.sideSurfaceReady(-1,true,true,false), "固定格没 surface 不可用");
        check(QuickAppLaunchPolicy.sideSurfaceReady(2,true,false,true), "无限小窗 sideRow>=0：sideShown&&created 即就绪（不要求 presentsSlot 缓存）");
        check(!QuickAppLaunchPolicy.sideSurfaceReady(2,false,true,true), "无限小窗未 shown 不可用");
        check(!QuickAppLaunchPolicy.sideSurfaceReady(2,true,true,false), "无限小窗没 surface 不可用");
        for (int row : new int[]{-1,0,4}) for (boolean shown : new boolean[]{false,true})
            for (boolean presents : new boolean[]{false,true}) for (boolean created : new boolean[]{false,true}) {
                boolean expected = created && (row >= 0 ? shown : presents);
                check(QuickAppLaunchPolicy.sideSurfaceReady(row,shown,presents,created)==expected, "sideSurfaceReady exact");
            }

        System.out.println("QuickAppLaunchPolicy checks=" + checks + " passed");
    }
}
