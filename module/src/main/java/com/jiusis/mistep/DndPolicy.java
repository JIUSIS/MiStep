package com.jiusis.mistep;

/**
 * 勿扰（zen mode）的纯逻辑：`0` 就是关闭，非 `0` 都算开启；
 * 目标值在 `0 ↔ 1` 之间翻转，磁贴状态与系统值一一对应。
 */
final class DndPolicy {
    private DndPolicy() {}

    static final int OFF = 0, ON = 1;

    /** 点按后的目标 zen_mode：关态进重要中断，开态回关闭。 */
    static int next(int current) { return current == OFF ? ON : OFF; }

    /** 磁贴状态：0 暂不可用、1 已关闭、2 已开启。 */
    static int state(int current) { return current == OFF ? 1 : 2; }
}
