package com.jiusis.mistep;

import android.graphics.Rect;

/** 平板横屏 TOP 竖窗拖拽准入与直接投递目标。 */
public final class TabletTopDragTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        check(TabletTopDragPolicy.accepts(true, true, false, false, false, false, false, false,
                false, true, 6, true, true), "visible tablet TOP accepts drag");
        check(!TabletTopDragPolicy.accepts(false, true, false, false, false, false, false, false,
                false, true, 6, true, true), "phone portrait never exposes the tablet TOP target");
        check(!TabletTopDragPolicy.accepts(true, false, false, false, false, false, false, false,
                false, true, 6, true, true), "empty TOP rejects drag");
        check(!TabletTopDragPolicy.accepts(true, true, true, false, false, false, false, false,
                false, true, 6, true, true), "parked TOP rejects drag");
        check(!TabletTopDragPolicy.accepts(true, true, false, true, false, false, false, false,
                false, true, 6, true, true), "frozen TOP rejects drag");
        check(!TabletTopDragPolicy.accepts(true, true, false, false, true, false, false, false,
                false, true, 6, true, true), "carrier TOP rejects drag");
        check(!TabletTopDragPolicy.accepts(true, true, false, false, false, true, false, false,
                false, true, 6, true, true), "closing TOP rejects drag");
        check(!TabletTopDragPolicy.accepts(true, true, false, false, false, false, true, false,
                false, true, 6, true, true), "promoting TOP rejects drag");
        check(!TabletTopDragPolicy.accepts(true, true, false, false, false, false, false, true,
                false, true, 6, true, true), "launching TOP rejects drag");
        check(!TabletTopDragPolicy.accepts(true, true, false, false, false, false, false, false,
                true, true, 6, true, true), "native release pending rejects drag");
        check(!TabletTopDragPolicy.accepts(true, true, false, false, false, false, false, false,
                false, false, 6, true, true), "hidden TOP rejects drag");
        check(!TabletTopDragPolicy.accepts(true, true, false, false, false, false, false, false,
                false, true, 1, true, true), "fullscreen TOP rejects drag");
        check(!TabletTopDragPolicy.accepts(true, true, false, false, false, false, false, false,
                false, true, 6, false, true), "unbound controller rejects drag");
        check(!TabletTopDragPolicy.accepts(true, true, false, false, false, false, false, false,
                false, true, 6, true, false), "missing task token rejects drag");

        int[] rect = {1200, 400, 2000, 1200};
        check(TabletTopDragPolicy.contains(rect, 1200, 400), "TOP rect includes its top-left corner");
        check(TabletTopDragPolicy.contains(rect, 1999, 1199), "TOP rect includes its inner corner");
        check(!TabletTopDragPolicy.contains(rect, 2000, 800), "TOP rect excludes the right edge");
        check(!TabletTopDragPolicy.contains(rect, 1500, 1200), "TOP rect excludes the bottom edge");
        check(!TabletTopDragPolicy.contains(null, 1500, 800), "missing rect is never a hit");

        Rect bounds = new Rect(100, 200, 900, 1400);
        MiStepDragTarget direct = new MiStepDragTarget(null, 42, 10321, 7L, 3L, 0,
                new Rect(bounds.left, bounds.top, bounds.right, bounds.bottom),
                new Rect(bounds.left, bounds.top, bounds.right, bounds.bottom), false).direct(bounds);
        check(direct.direct(), "tablet TOP target is a direct target");
        check(!direct.settling(), "direct target skips hover promotion");
        check(!direct.main(), "direct target stays a side task");
        check(direct.windowMode() == 6, "direct target expects the freeform window mode");
        check(direct.contains(500, 700), "direct target contains its centre");
        check(!direct.contains(950, 700), "direct target rejects the outside point");
        check(Rect.class.isInstance(direct.visible()), "direct target keeps a real task rect");

        // 滑入 TOP → 移出到副格/空白 → 再次滑入 TOP 松手：始终不提前占用 promoted。
        Rect topRect = new Rect(1200, 400, 2000, 1200);
        MiStepDragTarget topTarget = new MiStepDragTarget(null, 7, 10321, 9L, 4L, 0,
                new Rect(topRect.left, topRect.top, topRect.right, topRect.bottom),
                new Rect(topRect.left, topRect.top, topRect.right, topRect.bottom), false).direct(topRect);
        Rect cellRect = new Rect(2100, 420, 2500, 900);
        MiStepDragTarget cellTarget = new MiStepDragTarget(null, 8, 10321, 9L, 5L, 0,
                new Rect(cellRect.left, cellRect.top, cellRect.right, cellRect.bottom),
                new Rect(cellRect.left, cellRect.top, cellRect.right, cellRect.bottom), false);
        check(!DragHoverPolicy.waitsForPromotion(topTarget), "TOP target never waits for a swap");
        check(DragHoverPolicy.waitsForPromotion(cellTarget), "side cell still waits for hover promotion");
        check(DragHoverPolicy.dropTarget(null, topTarget) == topTarget,
                "drop inside TOP resolves by the hit test");
        check(DragHoverPolicy.dropTarget(null, cellTarget) == cellTarget,
                "moving out to a side cell switches the drop target");
        check(DragHoverPolicy.dropTarget(null, null) == null,
                "moving out to a blank area clears the drop target");
        check(DragHoverPolicy.dropTarget(null, topTarget) == topTarget,
                "re-entering TOP still drops by the hit test");
        MiStepDragTarget promotedCell = cellTarget.promotingTo(bounds);
        check(DragHoverPolicy.dropTarget(promotedCell, topTarget) == promotedCell,
                "a completed swap still wins over the live hit test");

        System.out.println("TabletTopDrag: " + checks + " checks passed");
    }
}
