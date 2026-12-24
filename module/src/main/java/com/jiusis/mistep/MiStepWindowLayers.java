package com.jiusis.mistep;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.view.Display;
import android.view.WindowManager;

/**
 * 2017（SystemUI 对话框层）窗口上下文与类型回退。
 * HyperOS 4 下 2038 层受权限与层级限制，提拖窗与内容面板优先用 2017。
 */
final class MiStepWindowLayers {
    static final int SYSTEM_UI_DIALOG = 2017;
    static final int APPLICATION_OVERLAY = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;

    private MiStepWindowLayers() {}

    /** 尽力创建 2017 层窗口上下文；失败时退回宿主上下文。 */
    static Context context(Context host) {
        try {
            Display display = defaultDisplay(host);
            if (display != null)
                return host.createDisplayContext(display).createWindowContext(SYSTEM_UI_DIALOG, null);
        } catch (RuntimeException | LinkageError unavailable) {
            android.util.Log.w("MiStepDrag", "window context 2017 unavailable");
        }
        return host;
    }

    /** SystemUI 里多数 Context 不是显示 Context，只能从 DisplayManager 取默认屏幕。 */
    private static Display defaultDisplay(Context host) {
        try {
            DisplayManager manager = (DisplayManager) host.getSystemService(Context.DISPLAY_SERVICE);
            if (manager != null) {
                Display display = manager.getDisplay(Display.DEFAULT_DISPLAY);
                if (display != null) return display;
            }
        } catch (RuntimeException | LinkageError unavailable) {
            // 继续尝试显示上下文自带的屏幕。
        }
        try {
            return host.getDisplay();
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    /** 分享栏浮层：可接收拖拽落点，但不抢焦点，也不能设置 NOT_TOUCHABLE。 */
    static int dragLayerFlags() {
        return WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
    }

    /** 提拖窗/框选页起拖后：完全放透，让落点落到下层窗口。 */
    static int passthroughFlags() {
        return WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
    }

    /** 从任意上下文取 WindowManager；2038 回退必须用宿主上下文的实例。 */
    static WindowManager windowManager(Context context) {
        return (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
    }
}
