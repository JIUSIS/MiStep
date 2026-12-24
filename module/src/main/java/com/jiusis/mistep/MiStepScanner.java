package com.jiusis.mistep;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherApps;
import android.content.pm.ShortcutInfo;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Process;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

/**
 * Provider selection attached to the control-center page.
 */
final class MiStepScanner {
    private static final String[] PACKAGES = {"com.tencent.mm", "com.eg.android.AlipayGphone"};
    private static final String[] NAMES = {"微信", "支付宝"};
    private static Choice chooser;

    private static final class Choice {
        final FrameLayout layer;
        final LinearLayout card;
        final MiStepTopBar host;
        final TextView title;
        final TextView[] captions;
        final CodeGlyph glyph;
        final MiStepIconButton close;
        boolean closing, finished;
        Choice(FrameLayout layer, LinearLayout card, MiStepTopBar host,
                TextView title, TextView[] captions, CodeGlyph glyph, MiStepIconButton close) {
            this.layer = layer; this.card = card; this.host = host;
            this.title = title; this.captions = captions; this.glyph = glyph; this.close = close;
        }
        void refreshAppearance() {
            Context context = card.getContext();
            boolean dark = ControlCenterPalette.darkBackground(context);
            int primary = ControlCenterPalette.menuInk(dark, false, HyperOsStyle.textPrimary(context));
            int secondary = ControlCenterPalette.menuInk(dark, true, HyperOsStyle.textSecondary(context));
            title.setTextColor(primary);
            close.setTint(primary);
            for (TextView caption : captions) caption.setTextColor(secondary);
            glyph.invalidate();
            card.invalidate();
        }
        void dismiss(Runnable action, boolean animate) {
            if (finished || (closing && animate)) return;
            closing = true;
            card.animate().withEndAction(null).cancel();
            if (animate && card.isAttachedToWindow()) {
                card.animate().alpha(0f).scaleX(.94f).scaleY(.94f).setDuration(140)
                        .setInterpolator(new android.view.animation.AccelerateInterpolator())
                        .withEndAction(() -> finish(action)).start();
            } else finish(action);
        }
        void finish(Runnable action) {
            if (finished) return;
            finished = true;
            card.animate().withEndAction(null).cancel();
            if (chooser == this) {
                chooser = null;
            }
            if (layer.getParent() instanceof ViewGroup parent) parent.removeView(layer);
            if (action != null) action.run();
        }
    }

    static void choose(Context context, View anchor, IntConsumer selected) {
        choose(context, anchor, "扫一扫", selected);
    }

    static void choose(Context context, View anchor, String title, IntConsumer selected) {
        if (chooser != null) { close(); return; }
        for (View view = anchor; view != null;) {
            if (view instanceof MiStepTopBar) {
                ((MiStepTopBar) view).scannerBubble(anchor, title, selected); return;
            }
            ViewParent parent = view.getParent();
            view = parent instanceof View ? (View) parent : null;
        }
        message(context, "请从一步功能区打开扫一扫");
    }

    /** 码种：标题决定图标与彩标，启动逻辑仍走原有的包/快捷方式选择。 */
    private static int kind(String title) {
        if ("付款码".equals(title)) return WorkspaceOptions.PAYMENT;
        if ("乘车码".equals(title)) return WorkspaceOptions.TRANSIT;
        return WorkspaceOptions.SCANNER;
    }

    static void bubble(MiStepTopBar host, FrameLayout page, int controlsTop,
            int controlsBottom, String label, IntConsumer selected) {
        closeImmediately();
        if (!page.isShown() || page.getWidth() < 1 || page.getHeight() < 1) return;
        controlsTop = Math.max(0, Math.min(controlsTop, page.getHeight() - 1));
        controlsBottom = Math.max(controlsTop + 1, Math.min(controlsBottom, page.getHeight()));
        try {
            showBubble(host, page, controlsTop, controlsBottom, label, selected);
        } catch (RuntimeException unavailable) {
            closeImmediately();
            MiStepOs4Controls.failed("code picker", unavailable);
            message(host.getContext(), "暂时无法打开" + label);
        }
    }

    private static void showBubble(MiStepTopBar host, FrameLayout page, int controlsTop,
            int controlsBottom, String label, IntConsumer selected) {
        Context context = page.getContext();
        FrameLayout layer = new FrameLayout(context);
        layer.setOnClickListener(v -> close());
        layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int kind = kind(label);
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(context, 12), dp(context, 4), dp(context, 12), dp(context, 4));
        MiStepControlSurface surface = new MiStepControlSurface(card, host.controlBackdrop());
        surface.setTone(MiStepControlSurface.Tone.MENU);
        surface.setRadiusPx(dp(context, 20));
        card.setBackground(surface);
        card.setClickable(true);
        card.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        card.setContentDescription(label + "方式");

        // 顶行：码种小图标 + 标题 + 关闭。
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBaselineAligned(false);
        header.setMinimumHeight(dp(context, 32));
        CodeGlyph glyph = new CodeGlyph(context, kind);
        header.addView(glyph, new LinearLayout.LayoutParams(dp(context, 24), dp(context, 24)));
        TextView title = MiStepCenteredPopup.title(context, label);
        title.setTextSize(15);
        title.setSingleLine();
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleBounds = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        titleBounds.setMarginStart(Math.round(CapsuleContent.gap(
                context.getResources().getDisplayMetrics().density,
                title.getPaint().descent() - title.getPaint().ascent())));
        header.addView(title, titleBounds);
        MiStepIconButton close = new MiStepIconButton(context, MiStepIconButton.CLOSE, "收起" + label, true);
        header.addView(close, new LinearLayout.LayoutParams(dp(context, 36), dp(context, 34)));
        card.addView(header, new LinearLayout.LayoutParams(-1, -2));

        // 下排：三颗品牌方圆键 + 正下方小字标签。
        LinearLayout keys = new LinearLayout(context);
        keys.setOrientation(LinearLayout.HORIZONTAL);
        keys.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        keys.setBaselineAligned(false);
        int edge = Math.min(dp(context, 4), page.getWidth() / 8);
        int panelWidth = Math.min(dp(context, 234), page.getWidth() - 2 * edge);
        int controlsHeight = controlsBottom - controlsTop;
        int keySize = Math.max(1, Math.min(dp(context, 43), Math.min(
                (panelWidth - dp(context, 32)) / 3, controlsHeight - dp(context, 65))));
        TextView[] captions = new TextView[3];
        for (int which : new int[]{1, 0, 2}) {
            boolean available = which == 2 || installed(context, PACKAGES[which]);
            String provider = which == 2 ? (kind == WorkspaceOptions.SCANNER ? "系统扫" : "钱包")
                    : NAMES[which];
            LinearLayout column = new LinearLayout(context);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setGravity(Gravity.CENTER_HORIZONTAL);
            BrandKey key = new BrandKey(context, which, provider, available,
                    kind == WorkspaceOptions.SCANNER);
            key.setOnClickListener(v -> {
                Choice current = chooser;
                if (current == null || current.layer != layer || current.closing) return;
                if (!available) { message(context, "请先安装" + NAMES[which]); return; }
                current.dismiss(() -> selected.accept(which), true);
            });
            column.addView(key, new LinearLayout.LayoutParams(keySize, keySize));
            TextView caption = new CapsuleLabel(context, 0f, 1f);
            caption.setText(provider);
            caption.setGravity(Gravity.CENTER);
            caption.setSingleLine();
            caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
            caption.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11f);
            captions[which] = caption;
            LinearLayout.LayoutParams captionBounds = new LinearLayout.LayoutParams(-1, -2);
            captionBounds.topMargin = dp(context, 3);
            column.addView(caption, captionBounds);
            keys.addView(column, new LinearLayout.LayoutParams(0, -2, 1));
        }
        LinearLayout.LayoutParams keyBounds = new LinearLayout.LayoutParams(-1, -2);
        keyBounds.topMargin = dp(context, 2);
        card.addView(keys, keyBounds);

        card.measure(View.MeasureSpec.makeMeasureSpec(panelWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(controlsHeight, View.MeasureSpec.AT_MOST));
        int cardHeight = card.getMeasuredHeight();
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(panelWidth, cardHeight);
        position.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        position.topMargin = ControlCenterGeometry.codeMenuTop(controlsTop, controlsBottom, cardHeight);
        layer.addView(card, position);
        Choice next = new Choice(layer, card, host, title, captions, glyph, close);
        chooser = next;
        close.setOnClickListener(v -> next.dismiss(null, true));
        next.refreshAppearance();
        page.addView(layer, new FrameLayout.LayoutParams(-1, -1));
        MiStepCenteredPopup.animateOpen(card);
    }

    static void close() { if (chooser != null) chooser.dismiss(null, true); }
    static void closeImmediately() { if (chooser != null) chooser.dismiss(null, false); }

    static void closeAfterConfiguration() {
        Choice current = chooser;
        if (current != null) current.host.post(() -> {
            if (chooser == current) current.dismiss(null, false);
        });
    }

    static void refreshAppearance(MiStepTopBar host) {
        if (chooser != null && chooser.host == host) chooser.refreshAppearance();
    }

    /** 浮卡顶行的小码种图标，用同一套 24 单位轮廓符号。 */
    private static final class CodeGlyph extends View {
        private final MiStepControlsIcon icon;
        private final int kind;

        CodeGlyph(Context context, int kind) {
            super(context);
            this.kind = kind;
            icon = new MiStepControlsIcon(kind == WorkspaceOptions.PAYMENT ? MiStepControlsIcon.PAYMENT
                    : kind == WorkspaceOptions.TRANSIT ? MiStepControlsIcon.TRANSIT : MiStepControlsIcon.SCAN);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            int color = ControlCenterPalette.code(kind, ControlCenterPalette.darkBackground(getContext()));
            icon.drawCentered(canvas, getWidth(), getHeight(),
                    Math.min(getWidth(), getHeight()), color, false);
        }
    }

    /** 纯平单色品牌方圆键：支付宝蓝「支」、微信绿双气泡、钱包深灰。 */
    private static final class BrandKey extends View {
        private final int provider;
        private final boolean system;
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF plate = new android.graphics.RectF();
        private final Rect brandInk = new Rect();
        private final MiStepControlsIcon systemIcon = new MiStepControlsIcon(MiStepControlsIcon.SCAN);
        private final int color;
        private final boolean available;

        BrandKey(Context context, int provider, String name, boolean available, boolean system) {
            super(context);
            this.provider = provider;
            this.system = system;
            this.available = available;
            this.color = switch (provider) {
                case 1 -> 0xff236ed0;
                case 0 -> 0xff188752;
                default -> HyperOsStyle.dark(context) ? 0xff616d84 : 0xff56657c;
            };
            setContentDescription(name + (available ? "" : "，未安装"));
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            setClickable(true);
            setFocusable(true);
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            float radius = Math.min(getWidth(), getHeight()) * .32f;
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColor(color);
            paint.setAlpha(available ? 255 : 130);
            plate.set(0, 0, getWidth(), getHeight());
            canvas.drawRoundRect(plate, radius, radius, paint);
            if (system) {
                systemIcon.drawCentered(canvas, getWidth(), getHeight(),
                        Math.min(getWidth(), getHeight()) * .62f, 0xffffffff, false);
                return;
            }
            int save = canvas.save();
            float size = Math.min(getWidth(), getHeight()) * .6f;
            canvas.translate((getWidth() - size) / 2f, (getHeight() - size) / 2f);
            canvas.scale(size / 24f, size / 24f);
            paint.setColor(0xffffffff);
            paint.setStyle(android.graphics.Paint.Style.FILL);
            if (provider == 1) {
                paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                paint.setTextSize(22);
                CapsuleLabel.drawInk(canvas, "支", 12, 12, paint, brandInk);
            } else if (provider == 0) {
                canvas.drawOval(1, 3, 16, 15, paint);
                canvas.drawOval(9, 10, 23, 21, paint);
                android.graphics.Path tails = new android.graphics.Path();
                tails.moveTo(4, 12); tails.lineTo(3, 17); tails.lineTo(9, 14);
                tails.moveTo(17, 19); tails.lineTo(21, 23); tails.lineTo(20, 17);
                canvas.drawPath(tails, paint);
                paint.setColor(color);
                for (float[] point : new float[][]{{6, 8}, {11, 8}, {13, 14.5f}, {18, 14.5f}})
                    canvas.drawCircle(point[0], point[1], 1, paint);
            } else {
                paint.setStyle(android.graphics.Paint.Style.STROKE);
                paint.setStrokeWidth(1.8f);
                android.graphics.Path wallet = new android.graphics.Path();
                wallet.addRoundRect(2, 5, 22, 20, 3, 3, android.graphics.Path.Direction.CW);
                canvas.drawPath(wallet, paint);
                canvas.drawLine(3, 9, 21, 9, paint);
                canvas.drawLine(16, 12, 22, 12, paint);
                canvas.drawLine(16, 16, 22, 16, paint);
                canvas.drawLine(16, 12, 16, 16, paint);
            }
            canvas.restoreToCount(save);
        }
    }

    private static int dp(Context context, float value) { return Math.round(HyperOsStyle.dp(context, value)); }

    static void launch(Context context, int selection) {
        if (selection < 0 || selection >= PACKAGES.length) return;
        String pkg = PACKAGES[selection];
        if (!installed(context, pkg)) { message(context, "请先安装" + NAMES[selection]); return; }
        if (shortcut(context, pkg)) return;
        Intent intent;
        if (selection == 0) {
            intent = new Intent(Intent.ACTION_MAIN).setComponent(new ComponentName(pkg,
                    "com.tencent.mm.ui.LauncherUI"));
            intent.putExtra("LauncherUI.From.Scaner.Shortcut", true);
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        } else {
            intent = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("alipays://platformapi/startapp?appId=10000007")).setPackage(pkg);
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (intent.resolveActivity(context.getPackageManager()) == null) {
            message(context, NAMES[selection] + "扫一扫暂不可用"); return;
        }
        try { context.startActivity(intent); }
        catch (RuntimeException error) { message(context, "无法打开" + NAMES[selection] + "扫一扫"); }
    }

    private static boolean installed(Context context, String pkg) {
        try {
            ApplicationInfo info = context.getPackageManager().getApplicationInfo(pkg, 0);
            return info.enabled;
        } catch (android.content.pm.PackageManager.NameNotFoundException missing) { return false; }
    }

    private static boolean shortcut(Context context, String pkg) {
        try {
            LauncherApps launcher = context.getSystemService(LauncherApps.class);
            if (launcher == null || !launcher.hasShortcutHostPermission()) return false;
            List<ShortcutInfo> shortcuts = launcher.getShortcuts(new LauncherApps.ShortcutQuery()
                    .setPackage(pkg).setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
                            | LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                            | LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED), Process.myUserHandle());
            if (shortcuts == null) return false;
            for (ShortcutInfo info : shortcuts) {
                if (!info.isEnabled() || !pkg.equals(info.getPackage()) || !scannerLabel(info)) continue;
                launcher.startShortcut(pkg, info.getId(), null, null, info.getUserHandle());
                return true;
            }
        } catch (RuntimeException unavailable) { /* Use the package-scoped app entry below. */ }
        return false;
    }

    private static boolean scannerLabel(ShortcutInfo info) {
        String label = String.valueOf(info.getShortLabel()).toLowerCase(Locale.ROOT);
        return label.contains("扫一扫") || label.equals("scan") || label.equals("scan qr code")
                || label.equals("scan qr") || label.equals("scan qr-code");
    }

    private static void message(Context context, String text) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
    }
}
