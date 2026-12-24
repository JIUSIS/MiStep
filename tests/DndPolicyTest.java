package com.jiusis.mistep;

public final class DndPolicyTest {
    private static int checks;
    private static void check(boolean value, String why) {
        checks++;
        if (!value) throw new AssertionError(why + " (check " + checks + ")");
    }

    public static void main(String[] args) {
        // zen_mode: 0 = 关闭，1 = 重要中断（勿扰开）。目标值只在 0 ↔ 1 之间翻转。
        check(DndPolicy.next(0) == 1, "switching on from off asks for important interruptions");
        check(DndPolicy.next(1) == 0, "switching off from on restores zen_mode 0");
        check(DndPolicy.next(2) == 0 && DndPolicy.next(3) == 0,
                "any non-zero zen mode turns back off, never further on");
        check(DndPolicy.next(DndPolicy.OFF) == DndPolicy.ON
                        && DndPolicy.next(DndPolicy.ON) == DndPolicy.OFF,
                "the toggle is a strict two-state flip");

        check(DndPolicy.state(0) == 1, "zen_mode 0 paints the tile off");
        check(DndPolicy.state(1) == 2 && DndPolicy.state(2) == 2 && DndPolicy.state(3) == 2,
                "any non-zero zen mode paints the tile on");
        for (int zen = 0; zen <= 3; zen++)
            check(DndPolicy.state(DndPolicy.next(zen)) != DndPolicy.state(zen),
                    "the tile state follows the flip for zen_mode " + zen);
        check(DndPolicy.OFF == 0 && DndPolicy.ON == 1, "the two states match Settings.Global zen_mode");
        System.out.println("DndPolicy " + checks + " checks passed");
    }
}
