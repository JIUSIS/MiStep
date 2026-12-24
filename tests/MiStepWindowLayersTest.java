package com.jiusis.mistep;

import android.view.WindowManager;

/** 浮层窗口标志：分享栏必须可接收拖拽，提拖/框选窗起拖后必须放透。 */
public final class MiStepWindowLayersTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        int drag = MiStepWindowLayers.dragLayerFlags();
        check((drag & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0,
                "the share rail must stay touchable for drag drops");
        check((drag & WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0,
                "the share rail passes outside touches through");
        check((drag & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0,
                "the share rail never steals focus");

        int passthrough = MiStepWindowLayers.passthroughFlags();
        check((passthrough & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0,
                "the lift window is not touchable after the drag starts");
        check((passthrough & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0,
                "the lift window never takes focus");
        check(drag != passthrough, "the rail and the lift window use different flags");

        check(MiStepWindowLayers.SYSTEM_UI_DIALOG == 2017, "dialog layer stays 2017");
        check(MiStepWindowLayers.APPLICATION_OVERLAY
                == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, "overlay fallback stays 2038");

        System.out.println("MiStepWindowLayers: " + checks + " checks passed");
    }
}
