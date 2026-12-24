package com.jiusis.mistep;

import android.view.View;
import android.view.Window;
import android.view.WindowManager;

/** 起拖后让 2017 弹窗隐形放透，拖完恢复或关闭。 */
final class MiStepDragPopup {
    private MiStepDragPopup() {}

    /** 隐形 + 不接收触摸，落点才能穿到下面的副任务与分享栏。 */
    static void hide(Window window) {
        if (window == null) return;
        View decor = window.getDecorView();
        if (decor != null) decor.setAlpha(0f);
        try {
            WindowManager.LayoutParams attrs = window.getAttributes();
            attrs.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            attrs.alpha = 0f;
            window.setAttributes(attrs);
        } catch (RuntimeException ignored) {
            // 窗口已销毁时无需恢复。
        }
    }

    /** 拖拽未成功投递：恢复原样供用户重拖。 */
    static void restore(Window window) {
        if (window == null) return;
        View decor = window.getDecorView();
        if (decor != null) decor.setAlpha(1f);
        try {
            WindowManager.LayoutParams attrs = window.getAttributes();
            attrs.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            attrs.alpha = 1f;
            window.setAttributes(attrs);
        } catch (RuntimeException ignored) {
            // 窗口已销毁时无需恢复。
        }
    }
}
