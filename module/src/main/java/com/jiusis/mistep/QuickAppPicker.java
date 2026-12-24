package com.jiusis.mistep;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import java.text.Collator;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/** A wallpaper-glass shortcut editor using the same palette and material as MiStep. */
final class QuickAppPicker {
    private static final int WINDOW_TYPE = 2017; // Native SystemUI dialog layer, above StatusBar.
    private static final int BLUE = 0xff347ff4;
    private Dialog dialog;
    private View content;

    void close() {
        Dialog old = dialog;
        dialog = null;
        if (content != null) content.animate().cancel();
        content = null;
        if (old != null) try { old.dismiss(); } catch (RuntimeException ignored) {}
    }

    void show(Context base, List<QuickApp> available, Runnable changed) {
        if (dialog != null || available.isEmpty()) return;
        final int user = QuickAppPins.user();
        final LinkedHashSet<String> chosen;
        try { chosen = new LinkedHashSet<>(QuickAppPins.read(base, user)); }
        catch (Throwable unavailable) {
            Toast.makeText(base, "无法读取快捷应用配置", Toast.LENGTH_SHORT).show();
            return;
        }
        Dialog next = MiStepCenteredPopup.create(base, "MiStepQuickAppPicker");
        Context context = next.getContext();
        LinearLayout panel = MiStepCenteredPopup.panel(context);
        panel.setFocusableInTouchMode(true);
        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(MiStepCenteredPopup.title(context, "自定义快捷应用"),
                new LinearLayout.LayoutParams(0, -2, 1));
        MiStepIconButton close = new MiStepIconButton(context, MiStepIconButton.CLOSE, "关闭，不保存");
        close.setContentDescription("关闭，不保存");
        close.setBackground(HyperOsStyle.glassButton(context, 20, false));
        close.setOnClickListener(view -> next.dismiss());
        header.addView(close, new LinearLayout.LayoutParams(dp(context, 40), dp(context, 40)));
        panel.addView(header, new LinearLayout.LayoutParams(-1, -2));

        SearchField searchBox = new SearchField(context);
        searchBox.setBackground(HyperOsStyle.glassPill(context, 16));
        EditText search = searchBox.input;
        LinearLayout.LayoutParams searchBounds = new LinearLayout.LayoutParams(-1, dp(context, 46));
        searchBounds.topMargin = dp(context, 12);
        panel.addView(searchBox, searchBounds);
        LinearLayout listHeader = new LinearLayout(context);
        listHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView allTitle = label(context, "全部应用", 12, true);
        allTitle.setTextColor(HyperOsStyle.textSecondary(context));
        listHeader.addView(allTitle, new LinearLayout.LayoutParams(0, -1, 1));
        TextView summary = label(context, "", 12, true);
        summary.setTextColor(BLUE);
        listHeader.addView(summary);
        Runnable count = () -> summary.setText("已选 " + chosen.size() + " 个");
        count.run();
        LinearLayout.LayoutParams listHeaderBounds = new LinearLayout.LayoutParams(-1, dp(context, 38));
        listHeaderBounds.topMargin = dp(context, 6);
        panel.addView(listHeader, listHeaderBounds);

        List<QuickApp> all = new ArrayList<>(available);
        Collator names = Collator.getInstance(Locale.getDefault());
        all.sort((a, b) -> names.compare(a.label, b.label));
        List<QuickApp> rows = new ArrayList<>(all);
        BaseAdapter adapter = new BaseAdapter() {
            public int getCount() { return rows.size(); }
            public Object getItem(int position) { return rows.get(position); }
            public long getItemId(int position) { return position; }
            public View getView(int position, View recycled, ViewGroup parent) {
                AppRow row = recycled instanceof AppRow ? (AppRow) recycled : new AppRow(context);
                QuickApp app = rows.get(position);
                row.bind(app, new ArrayList<>(chosen).indexOf(app.component.flattenToString()) + 1);
                return row;
            }
        };
        FrameLayout listArea = new FrameLayout(context);
        ListView list = new ListView(context);
        list.setAdapter(adapter);
        list.setDivider(new ColorDrawable(Color.TRANSPARENT));
        list.setDividerHeight(dp(context, 5));
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, dp(context, 5));
        listArea.addView(list, new FrameLayout.LayoutParams(-1, -1));
        TextView empty = label(context, "没有找到应用", 14, false);
        empty.setGravity(Gravity.CENTER);
        empty.setTextColor(HyperOsStyle.textSecondary(context));
        listArea.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        list.setEmptyView(empty);
        panel.addView(listArea, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setOnItemClickListener((parent, row, position, id) -> {
            String key = rows.get(position).component.flattenToString();
            if (!chosen.remove(key)) chosen.add(key);
            adapter.notifyDataSetChanged();
            count.run();
        });
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int before, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String query = s.toString().trim().toLowerCase(Locale.ROOT);
                rows.clear();
                for (QuickApp app : all) if (app.label.toLowerCase(Locale.ROOT).contains(query)
                        || app.component.getPackageName().toLowerCase(Locale.ROOT).contains(query)) rows.add(app);
                adapter.notifyDataSetChanged();
                list.setSelection(0);
            }
            public void afterTextChanged(Editable text) {}
        });

        LinearLayout footer = new LinearLayout(context);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        TextView cancel = actionLabel(context, "取消", 15, true, 18);
        cancel.setBackground(HyperOsStyle.glassButton(context, 18, false));
        cancel.setOnClickListener(view -> next.dismiss());
        footer.addView(cancel, new LinearLayout.LayoutParams(0, -1, 1));
        TextView done = actionLabel(context, "完成", 15, true, 18);
        done.setTextColor(Color.WHITE);
        done.setBackground(button(context, BLUE, 18));
        LinearLayout.LayoutParams doneBounds = new LinearLayout.LayoutParams(0, -1, 1.5f);
        doneBounds.leftMargin = dp(context, 10);
        footer.addView(done, doneBounds);
        LinearLayout.LayoutParams footerBounds = new LinearLayout.LayoutParams(-1, dp(context, 46));
        footerBounds.topMargin = dp(context, 14);
        panel.addView(footer, footerBounds);
        done.setOnClickListener(view -> {
            if (!QuickAppPins.save(base, user, chosen)) {
                Toast.makeText(base, "保存失败，请重新打开后再试", Toast.LENGTH_SHORT).show();
                return;
            }
            next.dismiss();
            changed.run();
        });
        next.setContentView(panel);
        Window window = next.getWindow();
        if (window == null) return;
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        next.setOnDismissListener(ignored -> {
            if (dialog == next) { dialog = null; content = null; }
            panel.animate().cancel();
        });
        try {
            MiStepCenteredPopup.show(next, MiStepCenteredPopup.width(context, 420),
                    MiStepCenteredPopup.height(context, 620));
            dialog = next;
            content = panel;
            MiStepCenteredPopup.animateOpen(panel);
        } catch (Throwable unavailable) {
            try { next.dismiss(); } catch (RuntimeException ignored) {}
            close();
            Toast.makeText(base, "暂时无法打开应用选择框", Toast.LENGTH_SHORT).show();
            android.util.Log.w("MiStepProbe", "quick app picker unavailable", unavailable);
        }
    }

    private static TextView label(Context context, String text, int size, boolean medium) {
        TextView view = new TextView(context);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return configureLabel(view, text, size, medium);
    }

    private static TextView actionLabel(Context context, String text, int size, boolean medium, float radius) {
        return configureLabel(new CapsuleLabel(context, radius, 4f), text, size, medium);
    }

    private static TextView configureLabel(TextView view, String text, int size, boolean medium) {
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(HyperOsStyle.textPrimary(view.getContext()));
        if (medium) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }
    private static Drawable button(Context context, int color, int radius) {
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(color);
        fill.setCornerRadius(dp(context, radius));
        return new RippleDrawable(ColorStateList.valueOf(0x22777777), fill, null);
    }
    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static final class AppRow extends LinearLayout {
        private final ImageView icon;
        private final TextView name;
        private final SelectionMark mark;
        private boolean checked;
        AppRow(Context context) {
            super(context);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp(context, 60));
            setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8));
            icon = new ImageView(context);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(icon, new LinearLayout.LayoutParams(dp(context, 36), dp(context, 36)));
            name = label(context, "", 15, true);
            name.setMaxLines(2);
            LinearLayout.LayoutParams labelBounds = new LinearLayout.LayoutParams(0, -2, 1);
            labelBounds.leftMargin = dp(context, 14);
            labelBounds.rightMargin = dp(context, 10);
            addView(name, labelBounds);
            mark = new SelectionMark(context);
            mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(mark, new LinearLayout.LayoutParams(dp(context, 25), dp(context, 25)));
            setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        }
        void bind(QuickApp app, int order) {
            checked = order > 0;
            Drawable.ConstantState state = app.icon == null ? null : app.icon.getConstantState();
            icon.setImageDrawable(state == null ? app.icon : state.newDrawable().mutate());
            name.setText(app.label);
            mark.setOrder(order);
            setBackground(button(getContext(), checked ? 0x18347ff4
                    : HyperOsStyle.dark(getContext()) ? 0x16777777 : 0x12777777, 17));
            setContentDescription(app.label + (checked ? "，已固定，第" + order + "位" : "，未固定"));
        }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.CheckBox");
            info.setCheckable(true);
            info.setChecked(checked);
        }
    }
    private static final class SelectionMark extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Rect textInk = new android.graphics.Rect();
        private final Typeface typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        private String orderText;
        private int order;
        void setOrder(int next) {
            if (order == next) return;
            order = next;
            orderText = next > 0 ? Integer.toString(next) : null;
            invalidate();
        }
        SelectionMark(Context context) { super(context); }
        @Override protected void onDraw(Canvas canvas) {
            float center = getWidth() / 2f;
            float radius = center - dp(getContext(), 1.5f);
            paint.setStyle(order > 0 ? Paint.Style.FILL : Paint.Style.STROKE);
            paint.setStrokeWidth(dp(getContext(), 1.4f));
            paint.setColor(order > 0 ? BLUE : HyperOsStyle.textSecondary(getContext()));
            canvas.drawCircle(center, getHeight() / 2f, radius, paint);
            if (order > 0) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.WHITE);
                paint.setTypeface(typeface);
                paint.setTextSize(12 * getResources().getDisplayMetrics().scaledDensity);
                CapsuleLabel.drawInk(canvas, orderText, center, getHeight() * .5f, paint, textInk);
            }
        }
    }
    private static final class SearchField extends FrameLayout {
        private final MiStepControlsIcon icon = new MiStepControlsIcon(MiStepControlsIcon.SEARCH);
        private final android.graphics.Rect referenceInk = new android.graphics.Rect();
        private final EditText input;
        private float iconOffset, iconSize;

        SearchField(Context context) {
            super(context);
            setWillNotDraw(false);
            input = new EditText(context);
            input.setSingleLine(true);
            input.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            input.setIncludeFontPadding(false);
            input.setTextSize(15);
            input.setTextColor(HyperOsStyle.textPrimary(context));
            input.setHintTextColor(HyperOsStyle.textSecondary(context));
            input.setBackground(null);
            input.setHint("搜索应用");
            input.setContentDescription("搜索快捷应用");
            input.setSelectAllOnFocus(true);
            addView(input, new FrameLayout.LayoutParams(-1, -1));
        }

        @Override protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w), height = MeasureSpec.getSize(h);
            Paint text = input.getPaint();
            CharSequence reference = input.getHint();
            text.getTextBounds(reference, 0, reference.length(), referenceInk);
            float density = getResources().getDisplayMetrics().density;
            iconSize = Math.min(height * .5f, 20f * density);
            float halfInk = icon.inkWidth(iconSize) * .5f;
            float band = Math.max(icon.inkHeight(iconSize), text.descent() - text.ascent()) * .5f;
            float inset = CapsuleContent.inset(width, height, 16f * density, 9f * density, band);
            float gap = CapsuleContent.gap(density, referenceInk.height());
            iconOffset = inset + halfInk;
            int start = (int) Math.ceil(iconOffset + halfInk + gap);
            int end = (int) Math.ceil(inset);
            input.setPaddingRelative(Math.min(start, width / 2), 0, Math.min(end, width / 4), 0);
            super.onMeasure(w, h);
        }

        @Override protected void onDraw(Canvas canvas) {
            boolean rtl = input.getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            float centerY = input.getBaseline() + (referenceInk.top + referenceInk.bottom) * .5f;
            float halfInk = icon.inkHeight(iconSize) * .5f;
            centerY = CapsuleContent.fitCenter(centerY, 0f, getHeight(), halfInk);
            icon.drawAt(canvas, rtl ? getWidth() - iconOffset : iconOffset, centerY,
                    iconSize, HyperOsStyle.textSecondary(getContext()), false);
        }
    }
}
