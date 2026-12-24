package com.jiusis.mistep;

import android.graphics.Rect;
import android.os.IBinder;

/** The original task and both its rendered and usable bounds. */
record MiStepDragTarget(IBinder task, int taskId, int user, long scene, long binding,
        int rotation, Rect rendered, Rect visible, boolean main, Rect other, boolean settling,
        boolean direct) {
    MiStepDragTarget(IBinder task, int taskId, int user, long scene, long binding,
            int rotation, Rect rendered, Rect visible, boolean main) {
        this(task, taskId, user, scene, binding, rotation, rendered, visible, main, null, false, false);
    }

    MiStepDragTarget(IBinder task, int taskId, int user, long scene, long binding,
            int rotation, Rect rendered, Rect visible, boolean main, Rect other, boolean settling) {
        this(task, taskId, user, scene, binding, rotation, rendered, visible, main, other, settling, false);
    }

    boolean contains(float x, float y) {
        return in(visible, x, y) || other != null && in(other, x, y);
    }

    boolean inRenderedArea(float x, float y) {
        return in(visible, x, y);
    }

    boolean inOriginalCell(float x, float y) {
        Rect cell = settling ? visible : main ? other : null;
        return cell != null && in(cell, x, y);
    }

    private static boolean in(Rect rect, float x, float y) {
        return x >= rect.left && x < rect.right && y >= rect.top && y < rect.bottom;
    }

    MiStepDragTarget promotingTo(Rect bounds) {
        return new MiStepDragTarget(task, taskId, user, scene, binding, rotation,
                rendered, visible, false, bounds, true, false);
    }

    MiStepDragTarget inMain(Rect bounds) {
        return new MiStepDragTarget(task, taskId, user, scene, binding, rotation,
                bounds, bounds, true, main ? other : visible, false, false);
    }

    /** 已完整可见、无需交换即可投递的目标（平板横屏 TOP 竖窗）。 */
    MiStepDragTarget direct(Rect bounds) {
        return new MiStepDragTarget(task, taskId, user, scene, binding, rotation,
                bounds, bounds, false, null, false, true);
    }

    boolean acceptsMode(int mode) { return mode == windowMode() || settling && mode == 1; }

    int windowMode() { return main ? 1 : 6; }
}
