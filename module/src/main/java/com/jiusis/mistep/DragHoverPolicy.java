package com.jiusis.mistep;

/** 悬停交换与松手投递的目标判定（纯逻辑，便于离线验证状态转换）。 */
final class DragHoverPolicy {
    private DragHoverPolicy() {}

    /**
     * 是否需要悬停后交换到主区。
     * 已完整可见的直投目标（平板横屏 TOP 竖窗）只跳过悬停计时器，绝不提前占用投递目标。
     */
    static boolean waitsForPromotion(MiStepDragTarget target) {
        return target != null && !target.direct();
    }

    /** 松手投递目标：已交换用交换结果，否则按松手位置现查。 */
    static MiStepDragTarget dropTarget(MiStepDragTarget promoted, MiStepDragTarget hit) {
        return promoted != null ? promoted : hit;
    }
}
