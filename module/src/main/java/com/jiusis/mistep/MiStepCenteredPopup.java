package com.jiusis.mistep;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Common physical-screen placement and appearance for workspace selection panels. */
final class MiStepCenteredPopup {
    private MiStepCenteredPopup() {}

    static Dialog create(Context base, String windowTitle) {
        Context context = new ContextThemeWrapper(MiStepWindowLayers.context(base),
                HyperOsStyle.dark(base) ? android.R.style.Theme_Material_Dialog_NoActionBar
                        : android.R.style.Theme_Material_Light_Dialog_NoActionBar);
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);
        configure(dialog, windowTitle);
        return dialog;
    }

    static void configure(Dialog dialog, String title) {
        Window window = dialog.getWindow();
        window.setType(MiStepWindowLayers.SYSTEM_UI_DIALOG);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        WindowManager.LayoutParams params = window.getAttributes();
        params.setTitle(title);
        params.gravity = Gravity.CENTER;
        params.x = 0;
        params.y = 0;
        params.dimAmount = .28f;
        params.setFitInsetsTypes(0);
        HostWindowPolicy.configure(params);
        window.setAttributes(params);
    }

    static LinearLayout panel(Context context) {
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(context, 18);
        panel.setPadding(padding, padding, padding, padding);
        panel.setBackground(HyperOsStyle.glassSheet(context, 28));
        panel.setClipToOutline(true);
        return panel;
    }

    static TextView title(Context context, String text) {
        TextView label = new TextView(context);
        label.setText(text);
        label.setTextSize(20);
        label.setTextColor(HyperOsStyle.textPrimary(context));
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setGravity(Gravity.CENTER_VERTICAL);
        label.setMaxLines(2);
        return label;
    }

    static int width(Context context, int maximumDp) {
        return Math.max(1, Math.min(dp(context, maximumDp),
                screen(context).width() - dp(context, 32)));
    }

    static int height(Context context, int maximumDp) {
        return Math.max(1, Math.min(dp(context, maximumDp),
                Math.min(Math.round(screen(context).height() * .78f),
                        screen(context).height() - dp(context, 48))));
    }

    private static Rect screen(Context context) {
        try {
            WindowManager manager = MiStepWindowLayers.windowManager(context);
            if (manager != null) return manager.getMaximumWindowMetrics().getBounds();
        } catch (RuntimeException unavailable) {}
        android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        return new Rect(0, 0, metrics.widthPixels, metrics.heightPixels);
    }

    static void show(Dialog dialog, int width, int height) {
        dialog.show();
        dialog.getWindow().setLayout(width, height);
    }

    static void animateOpen(View panel) {
        panel.setAlpha(0f);
        panel.setScaleX(.96f);
        panel.setScaleY(.96f);
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start();
    }

    private static int dp(Context context, float value) {
        return HyperOsStyle.dp(context, value);
    }
}
