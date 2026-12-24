package com.jiusis.mistep;

import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RoundRectShape;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.net.Uri;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Settings use the installed system Settings resources and layout proportions. */
final class WorkspaceSettingsPage extends FrameLayout {
    private static final int HOME = 0, CONTROL = 1, HEADER = 2, SWAP = 3, LOGS = 4, GESTURE = 5,
            ABOUT = 6, DONATE = 7, DONOR_THANKS = 8, SHARE_ACTIONS = 9, LAUNCHER_ACTION = 10;
    private static final long DONOR_REFRESH_MS = 30_000;
    private static final int BLUE = HyperOsStyle.CONTROL_ACCENT;
    private final SettingsActivity activity;
    private final boolean dark;
    private final int primary, secondary, surface;
    private final int[] scrollPositions = new int[LAUNCHER_ACTION + 1];
    private final SharedPreferences aboutPreferences;
    private final DonorFeed donorFeed;
    private final ExecutorService donorWorker = Executors.newSingleThreadExecutor();
    private final Runnable donorRefresh = this::refreshDonorNames;
    private LinearLayout donorRows;
    private int donorColumns;
    private TextView donorStatus;
    private List<String> donorNames;
    private boolean started, donorRefreshing, donorRefreshFailed;
    private int donationMethod;
    private boolean donationTemporarilyHidden;
    private Dialog donationDialog;
    private final RuntimeLogController runtimeLogs;
    private TextView logStatus, logPreview, captureLogs, discardLogs;
    private final RadioButton[] choices = new RadioButton[2];
    private final boolean[] nativeChoices = new boolean[2];
    private final android.database.ContentObserver gestureObserver =
            new android.database.ContentObserver(new android.os.Handler(android.os.Looper.getMainLooper())) {
        @Override public void onChange(boolean selfChange) {
            if (screen == HOME || screen == GESTURE) show(screen, false);
        }
    };
    private int screen;
    private ScrollView scroll;
    private LinearLayout content;

    WorkspaceSettingsPage(SettingsActivity activity, Bundle state, RuntimeLogController runtimeLogs) {
        super(activity);
        this.activity = activity;
        this.runtimeLogs = runtimeLogs;
        aboutPreferences = activity.createDeviceProtectedStorageContext()
                .getSharedPreferences("about_settings", android.content.Context.MODE_PRIVATE);
        donorFeed = new DonorFeed(activity);
        donationMethod = state == null ? 0 : state.getInt("donation_method", 0);
        donationTemporarilyHidden = state != null && state.getBoolean("donation_temporary_hidden", false);
        dark = (getResources().getConfiguration().uiMode & 48) == 32;
        primary = activity.settingsColor("miuix_preference_primary_text_color_" + (dark ? "dark" : "light"),
                dark ? 0xfff4f5f8 : 0xff000000);
        secondary = activity.settingsColor("miuix_preference_secondary_text_color_" + (dark ? "dark" : "light"),
                dark ? 0xff999ca7 : 0xff999999);
        surface = dark ? 0xff1b1d23 : 0xffffffff;
        if (state != null) {
            int[] saved = state.getIntArray("settings_scroll");
            if (saved != null)
                System.arraycopy(saved, 0, scrollPositions, 0, Math.min(saved.length, scrollPositions.length));
        }
        int restored = state == null ? HOME : state.getInt("settings_page", HOME);
        show(restored >= HOME && restored <= LAUNCHER_ACTION ? restored : HOME, false);
    }

    void save(Bundle state) {
        scrollPositions[screen] = scroll.getScrollY();
        state.putInt("settings_page", screen);
        state.putIntArray("settings_scroll", scrollPositions);
        state.putInt("donation_method", donationMethod);
        state.putBoolean("donation_temporary_hidden", donationTemporarilyHidden);
    }

    void refreshLayout() {
        show(screen, false);
    }

    boolean goBack() {
        if (screen == HOME) return false;
        show(screen == DONATE || screen == DONOR_THANKS ? ABOUT : HOME, true);
        return true;
    }

    private void show(int next, boolean animate) {
        if (next == DONATE && donationHidden()) next = ABOUT;
        boolean enteringDonorPage = next == DONOR_THANKS && screen != DONOR_THANKS;
        if (next != DONOR_THANKS) {
            removeCallbacks(donorRefresh);
            donorRows = null;
            donorStatus = null;
        }
        if (scroll != null) scrollPositions[screen] = scroll.getScrollY();
        screen = next;
        runtimeLogs.setVisible(next == LOGS);
        removeAllViews();
        scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        FrameLayout centered = new FrameLayout(activity);
        content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(4), dp(20), dp(32));
        int width = getResources().getDisplayMetrics().widthPixels;
        centered.addView(content, new FrameLayout.LayoutParams(width > dp(680) ? dp(680) : -1,
                -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        scroll.addView(centered, new ScrollView.LayoutParams(-1, -1));
        addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        String title = next == CONTROL ? "控制中心按钮" : next == HEADER ? "标题栏按钮"
                : next == SWAP ? "主副交换逻辑" : next == LOGS ? "运行日志"
                : next == GESTURE ? "唤出手势" : next == SHARE_ACTIONS ? "分享栏动作"
                : next == LAUNCHER_ACTION ? "点击桌面图标"
                : next == ABOUT ? "关于 MiStep"
                : next == DONATE ? "支持 MiStep" : next == DONOR_THANKS ? "捐赠致谢" : "Mi Step";
        activity.setPageTitle(title);
        if (next == HOME) home();
        else if (next == LOGS) logs();
        else if (next == SWAP) swap();
        else if (next == GESTURE) gesture();
        else if (next == SHARE_ACTIONS) shareActions();
        else if (next == LAUNCHER_ACTION) launcherAction();
        else if (next == ABOUT) about();
        else if (next == DONATE) donate();
        else if (next == DONOR_THANKS) donorThanks();
        else buttons(next == CONTROL ? WorkspaceOptions.CONTROL_IDS : WorkspaceOptions.HEADER_IDS);
        int restoreY = scrollPositions[next];
        scroll.post(() -> scroll.scrollTo(0, restoreY));
        if (enteringDonorPage) refreshDonorNames();
        if (animate && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            content.setAlpha(0f);
            content.animate().alpha(1f).setDuration(160).start();
        }
    }

    private void home() {
        WorkspaceOptions options = WorkspaceSettingsStore.read(activity);
        section("界面");
        LinearLayout appearance = card();
        menu(appearance, "控制中心按钮", options.visible(WorkspaceOptions.CONTROL_CENTER)
                ? visibleCount(options, WorkspaceOptions.CONTROL_IDS, 1) + " 项已显示" : "已隐藏", () -> show(CONTROL, true));
        divider(appearance);
        menu(appearance, "标题栏按钮", visibleCount(options, WorkspaceOptions.HEADER_IDS, 0)
                + " 项已显示", () -> show(HEADER, true));
        add(appearance, 0, 12);
        // 入口分组：桌面图标开关与点击行为、系统设置首页注入开关，以及状态栏磁贴说明。
        section("入口");
        LinearLayout entry = card();
        boolean launcherEnabled = LauncherIconState.isEnabled(activity);
        LinearLayout iconRow = row();
        TextView iconLabel = text("桌面图标", 17, primary);
        iconLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        iconRow.addView(iconLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch launcherIcon = settingsSwitch("桌面图标", launcherEnabled);
        iconRow.addView(launcherIcon, new LinearLayout.LayoutParams(-2, -2));
        launcherIcon.setOnCheckedChangeListener((button, checked) -> {
            if (LauncherIconState.isEnabled(activity) == checked) return;
            if (!LauncherIconState.setEnabled(activity, checked)) {
                button.setChecked(!checked);
                Toast.makeText(activity, "未能更新桌面图标，请重试", Toast.LENGTH_SHORT).show();
                return;
            }
            show(HOME, false);
        });
        iconRow.setOnClickListener(v -> launcherIcon.toggle());
        entry.addView(iconRow);
        divider(entry);
        LinearLayout tapRow = menu(entry, "点击桌面图标",
                WorkspaceOptions.launcherActionLabel(options.launcherAction), () -> {
                    if (!LauncherIconState.isEnabled(activity)) {
                        Toast.makeText(activity, "请先开启桌面图标", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    show(LAUNCHER_ACTION, true);
                });
        tapRow.setAlpha(launcherEnabled ? 1f : .45f);
        divider(entry);
        LinearLayout settingsEntryRow = row();
        TextView settingsEntryLabel = text("系统设置首页注入", 17, primary);
        settingsEntryLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        settingsEntryRow.addView(settingsEntryLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch settingsEntrySwitch = settingsSwitch("系统设置首页注入", options.showSettingsEntry);
        settingsEntryRow.addView(settingsEntrySwitch, new LinearLayout.LayoutParams(-2, -2));
        settingsEntrySwitch.setOnCheckedChangeListener((button, checked) -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (current.showSettingsEntry == checked) return;
            if (!persist(current.withShowSettingsEntry(checked))) button.setChecked(!checked);
        });
        settingsEntryRow.setOnClickListener(v -> settingsEntrySwitch.toggle());
        entry.addView(settingsEntryRow);
        TextView entryHint = text("关闭系统设置首页注入后，重新进入系统设置生效。"
                + "可在控制中心添加「Mi Step」状态栏磁贴：单击切换工作区，长按打开设置；"
                + "若隐藏全部入口，仍可通过长按磁贴、顶栏设置或 LSPosed 管理器进入。", 13, secondary);
        entryHint.setPadding(dp(16), dp(2), dp(16), dp(10));
        entry.addView(entryHint);
        add(entry, 0, 12);
        section("交互");
        LinearLayout interaction = card();
        menu(interaction, "主副交换逻辑", WorkspaceOptions.modeLabel(options.swapMode), () -> show(SWAP, true));
        divider(interaction);
        menu(interaction, "唤出手势", gestureLabel(EntryGesturePolicy.effectiveMode(
                        options.entryGesture, EntryGestureSettings.lineHidden(activity))),
                () -> show(GESTURE, true));
        divider(interaction);
        LinearLayout lockRow = row();
        TextView lockLabel = text("锁屏时保留 MiStep", 17, primary);
        lockLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        lockRow.addView(lockLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch keepOnLock = settingsSwitch("锁屏时保留 MiStep", options.keepOnLock);
        lockRow.addView(keepOnLock, new LinearLayout.LayoutParams(-2, -2));
        keepOnLock.setOnCheckedChangeListener((button, checked) -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (current.keepOnLock == checked) return;
            if (!persist(current.withKeepOnLock(checked))) button.setChecked(!checked);
        });
        lockRow.setOnClickListener(v -> keepOnLock.toggle());
        interaction.addView(lockRow);
        divider(interaction);
        LinearLayout sideRow = row();
        TextView sideLabel = text("无限小窗", 17, primary);
        sideLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        sideRow.addView(sideLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch scrollSideTasks = settingsSwitch("无限小窗", options.scrollSideTasks);
        sideRow.addView(scrollSideTasks, new LinearLayout.LayoutParams(-2, -2));
        scrollSideTasks.setOnCheckedChangeListener((button, checked) -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (current.scrollSideTasks == checked) return;
            if (!persist(current.withScrollSideTasks(checked))) button.setChecked(!checked);
        });
        sideRow.setOnClickListener(v -> scrollSideTasks.toggle());
        interaction.addView(sideRow);
        divider(interaction);
        LinearLayout quickSideRow = row();
        TextView quickSideLabel = text("快捷栏优先在副窗打开", 17, primary);
        quickSideLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        quickSideRow.addView(quickSideLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch quickAppOpenInSide = settingsSwitch("快捷栏优先在副窗打开", options.quickAppOpenInSide);
        quickSideRow.addView(quickAppOpenInSide, new LinearLayout.LayoutParams(-2, -2));
        quickAppOpenInSide.setOnCheckedChangeListener((button, checked) -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (current.quickAppOpenInSide == checked) return;
            if (!persist(current.withQuickAppOpenInSide(checked))) button.setChecked(!checked);
        });
        quickSideRow.setOnClickListener(v -> quickAppOpenInSide.toggle());
        interaction.addView(quickSideRow);
        TextView quickSideHint = text("主屏无应用时在主屏打开，主屏已有应用时自动打开到空副格；固定三格已满时自动回退主屏",
                13, secondary);
        quickSideHint.setPadding(dp(16), dp(2), dp(16), dp(6));
        interaction.addView(quickSideHint);
        divider(interaction);
        LinearLayout dragRow = row();
        TextView dragLabel = text("跨应用拖拽", 17, primary);
        dragLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        dragRow.addView(dragLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch crossAppDrag = settingsSwitch("跨应用拖拽", options.crossAppDrag);
        dragRow.addView(crossAppDrag, new LinearLayout.LayoutParams(-2, -2));
        crossAppDrag.setOnCheckedChangeListener((button, checked) -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (current.crossAppDrag == checked) return;
            if (!persist(current.withCrossAppDrag(checked))) button.setChecked(!checked);
        });
        dragRow.setOnClickListener(v -> crossAppDrag.toggle());
        interaction.addView(dragRow);
        // 作用域说明：应用内单指提拖依赖目标应用被勾选进 MiStep 作用域。
        TextView dragHint = text("支持双指大爆炸、跨应用拖放与内容面板。"
                + "如需在微信、QQ 等应用内单指长按文字/图片直接提拖，"
                + "请在 LSPosed 作用域中勾选对应应用并重启该应用。", 13, secondary);
        dragHint.setPadding(dp(16), dp(2), dp(16), dp(6));
        interaction.addView(dragHint);
        divider(interaction);
        menu(interaction, "分享栏动作管理", "内置动作开关与顺序", () -> show(SHARE_ACTIONS, true));
        add(interaction, 0, 12);
        section("诊断");
        LinearLayout diagnostics = card();
        menu(diagnostics, "运行日志", "一键抓取最近日志包", () -> show(LOGS, true));
        add(diagnostics, 0, 0);
        LinearLayout about = card();
        menu(about, "关于 MiStep", "项目与作者", () -> show(ABOUT, true));
        add(about, 12, 0);
    }

    private void about() {
        ImageView icon = new ImageView(activity);
        icon.setImageDrawable(activity.getApplicationInfo().loadIcon(activity.getPackageManager()));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(dp(76), dp(76));
        iconSize.gravity = Gravity.CENTER_HORIZONTAL;
        iconSize.topMargin = dp(16); iconSize.bottomMargin = dp(14);
        content.addView(icon, iconSize);
        TextView name = text("MiStep", 28, primary);
        name.setTypeface(Typeface.create("sans-serif-medium", 0));
        name.setGravity(Gravity.CENTER);
        name.setAccessibilityHeading(true);
        add(name, 0, 6);
        String version = "";
        try { version = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName; }
        catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
        TextView versionLabel = text(version, 13, secondary);
        versionLabel.setGravity(Gravity.CENTER);
        add(versionLabel, 0, 22);
        TextView intro = text("让多任务，自在一步。", 19, primary);
        intro.setGravity(Gravity.CENTER);
        add(intro, 0, 10);
        TextView description = text("灵感来自锤子「一步」，为小米带来主区域与多个真实副任务协同的工作区，让应用之间的切换更从容。", 14, secondary);
        description.setGravity(Gravity.CENTER);
        description.setPadding(dp(12), 0, dp(12), 0);
        description.setLineSpacing(dp(5), 1f);
        add(description, 0, 22);
        LinearLayout project = card();
        menu(project, "项目仓库", "GitHub · JIUSIS / MiStep",
                () -> openLink("https://github.com/JIUSIS/MiStep"));
        add(project, 0, 12);
        section("作者 · 君九思 JIUSI");
        LinearLayout author = card();
        menu(author, "酷安", "作者主页", () -> openLink("https://www.coolapk.com/u/652464"));
        divider(author);
        menu(author, "哔哩哔哩", "君九思JIUSI", () -> openLink("https://b23.tv/0jlB8Vb"));
        divider(author);
        menu(author, "抖音", "作者动态",
                () -> openLink("https://www.iesdouyin.com/share/user/MS4wLjABAAAAwO_VlPNVbWRMdL5IKWyZmlYsgQWp1F7242NaGaChouEgyhgSH3A1vufR90CNWshx?u_code=4af0205jm7b6&did=MS4wLjABAAAAcPUqe1yfW2XQDXt_6aKgTqt-iCG5oBjpQ1-IXRV42TiF3OQp2aRnEMkkL9D98zEJ&iid=MS4wLjABAAAABcarNUFlFQX1acVALzLVSpihiFYInZAz1hvCeN41hTtxk8oCmzazMurlvhbTkIfi&with_sec_did=1&sec_uid=MS4wLjABAAAAwO_VlPNVbWRMdL5IKWyZmlYsgQWp1F7242NaGaChouEgyhgSH3A1vufR90CNWshx&from_ssr=1&from_aid=1128&timestamp=1794330190"));
        add(author, 0, 12);
        boolean showDonation = !donationHidden();
        LinearLayout support = card();
        if (showDonation) {
            LinearLayout entry = menu(support, "捐赠", "赛博乞讨", () -> show(DONATE, true));
            entry.setOnLongClickListener(v -> {
                showDonationDialog(false);
                return true;
            });
            divider(support);
        }
        menu(support, "捐赠致谢", "感谢支持 MiStep 的朋友", () -> show(DONOR_THANKS, true));
        add(support, 0, 10);
        if (showDonation) {
            TextView hint = text("纯为爱发电 · 长按捐赠入口可关闭", 12, secondary);
            hint.setGravity(Gravity.CENTER);
            add(hint, 0, 0);
        }
    }

    private void donorThanks() {
        section("排名不分先后");
        donorRows = card();
        int width = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
        donorColumns = donorColumnCount(Math.min(width, dp(680)), content);
        content.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left == oldRight - oldLeft) return;
            // Rebuild after layout so the new rows receive their own measure pass.
            view.post(() -> {
                if (view != content || donorRows == null) return;
                int columns = donorColumnCount(view.getWidth(), view);
                if (columns != donorColumns) {
                    donorColumns = columns;
                    renderDonorNames();
                }
            });
        });
        add(donorRows, 0, 10);
        donorStatus = text("", 13, secondary);
        donorStatus.setGravity(Gravity.CENTER);
        donorStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(donorStatus, 0, 0);
        renderDonorNames();
    }

    private int donorColumnCount(int width, View parent) {
        int cellWidth = Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 104, getResources().getDisplayMetrics()));
        int available = width - parent.getPaddingLeft() - parent.getPaddingRight();
        return Math.max(1, Math.min(4, available / Math.max(1, cellWidth)));
    }

    private void renderDonorNames() {
        if (donorRows == null) return;
        donorRows.removeAllViews();
        boolean hasNames = donorNames != null && !donorNames.isEmpty();
        donorRows.setVisibility(hasNames ? VISIBLE : GONE);
        if (hasNames) {
            for (int first = 0; first < donorNames.size(); first += donorColumns) {
                if (donorRows.getChildCount() > 0) divider(donorRows);
                LinearLayout row = new LinearLayout(activity);
                row.setBaselineAligned(false);
                row.setWeightSum(donorColumns);
                int end = Math.min(first + donorColumns, donorNames.size());
                for (int index = first; index < end; index++) {
                    TextView label = text(donorNames.get(index), 17, primary);
                    label.setMinHeight(dp(44));
                    label.setGravity(Gravity.CENTER);
                    label.setPadding(dp(8), dp(8), dp(8), dp(8));
                    row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
                }
                donorRows.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
        }
        String status = donorRefreshFailed ? (donorNames == null ? "暂时无法加载名单" : "暂时无法更新，已显示上次名单")
                : hasNames ? "" : donorNames == null && donorFeed.isConfigured() ? "正在加载名单…" : "暂无公开名单";
        donorStatus.setText(status);
        donorStatus.setVisibility(status.isEmpty() ? GONE : VISIBLE);
    }

    void setStarted(boolean started) {
        this.started = started;
        if (started) refreshDonorNames();
        else removeCallbacks(donorRefresh);
    }

    private void refreshDonorNames() {
        if (!started || screen != DONOR_THANKS || donorRefreshing || !donorFeed.isConfigured()) return;
        removeCallbacks(donorRefresh);
        donorRefreshing = true;
        boolean loadCache = donorNames == null;
        donorWorker.execute(() -> {
            List<String> cached = loadCache ? donorFeed.cachedNames() : null;
            if (cached != null) {
                activity.runOnUiThread(() -> {
                    donorNames = cached;
                    if (started) renderDonorNames();
                });
            }
            try {
                List<String> updated = donorFeed.refreshNames();
                activity.runOnUiThread(() -> finishDonorRefresh(updated));
            } catch (java.io.IOException | org.json.JSONException unavailable) {
                activity.runOnUiThread(() -> finishDonorRefresh(null));
            }
        });
    }

    private void finishDonorRefresh(List<String> updated) {
        donorRefreshing = false;
        boolean changed = donorRefreshFailed != (updated == null);
        donorRefreshFailed = updated == null;
        if (updated != null && !updated.equals(donorNames)) {
            donorNames = updated;
            changed = true;
        }
        if (started && screen == DONOR_THANKS) {
            if (changed) renderDonorNames();
            postDelayed(donorRefresh, DONOR_REFRESH_MS);
        }
    }

    void closeDialogs() {
        if (donationDialog != null) {
            donationDialog.dismiss();
            donationDialog = null;
        }
    }

    void close() {
        setStarted(false);
        donorWorker.shutdownNow();
        closeDialogs();
    }

    private void showDonationDialog(boolean permanent) {
        closeDialogs();
        Dialog dialog = new Dialog(activity);
        donationDialog = dialog;
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = card();
        panel.setPadding(dp(8), dp(22), dp(8), dp(8));
        TextView title = text(permanent ? "永久关闭捐赠入口？" : "关闭捐赠入口", 20, primary);
        title.setTypeface(Typeface.create("sans-serif-medium", 0));
        title.setGravity(Gravity.CENTER);
        title.setPadding(dp(16), 0, dp(16), dp(18));
        title.setAccessibilityHeading(true);
        panel.addView(title, new LinearLayout.LayoutParams(-1, -2));
        if (permanent) {
            TextView message = text("确认后将不再显示捐赠入口，且无法在设置中恢复。", 14, secondary);
            message.setGravity(Gravity.CENTER);
            message.setLineSpacing(dp(5), 1f);
            message.setPadding(dp(18), 0, dp(18), dp(22));
            panel.addView(message, new LinearLayout.LayoutParams(-1, -2));
        } else {
            menu(panel, "临时关闭", "本次隐藏，重新打开设置后恢复", () -> {
                dialog.dismiss();
                donationTemporarilyHidden = true;
                show(ABOUT, false);
                Toast.makeText(activity, "本次已隐藏，重新打开设置后恢复", Toast.LENGTH_SHORT).show();
            });
            divider(panel);
            menu(panel, "永久关闭", "关闭后无法在设置中恢复", () -> {
                dialog.dismiss();
                showDonationDialog(true);
            });
        }
        LinearLayout actions = new LinearLayout(activity);
        actions.setPadding(dp(8), dp(permanent ? 0 : 12), dp(8), dp(8));
        TextView cancel = dialogAction("取消", false, dialog::dismiss);
        actions.addView(cancel, new LinearLayout.LayoutParams(0, -2, 1));
        if (permanent) {
            TextView confirm = dialogAction("永久关闭", true, () -> {
                if (closeDonationPermanently()) {
                    dialog.dismiss();
                    show(ABOUT, false);
                    Toast.makeText(activity, "捐赠入口已永久关闭", Toast.LENGTH_SHORT).show();
                }
            });
            LinearLayout.LayoutParams confirmSize = new LinearLayout.LayoutParams(0, -2, 1);
            confirmSize.leftMargin = dp(12);
            actions.addView(confirm, confirmSize);
        }
        panel.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        dialog.setContentView(panel);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(0));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.32f);
        window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        dialog.show();
        window.setLayout(Math.min(getResources().getDisplayMetrics().widthPixels - dp(32), dp(560)), -2);
        WindowManager.LayoutParams placement = window.getAttributes();
        placement.y = dp(16);
        window.setAttributes(placement);
    }

    private TextView dialogAction(String label, boolean destructive, Runnable action) {
        TextView button = text(label, 16, destructive ? 0xffffffff : primary);
        button.setGravity(Gravity.CENTER);
        button.setTypeface(Typeface.create("sans-serif-medium", 0));
        button.setMinHeight(dp(48));
        button.setPadding(dp(12), dp(14), dp(12), dp(14));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(dark ? 0x20ffffff : 0x14000000),
                shape(destructive ? 0xffd74742 : dark ? 0xff2a2d34 : 0xfff0f1f3, 12), null));
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private void donate() {
        TextView title = text("给 MiStep 添一点口粮", 23, primary);
        title.setTypeface(Typeface.create("sans-serif-medium", 0));
        title.setGravity(Gravity.CENTER);
        title.setAccessibilityHeading(true);
        add(title, 22, 14);
        TextView note = text("MiStep 纯为爱发电。\n如果你觉得它做得不错，欢迎给作者添一点口粮。\n支持完全自愿，感谢每一份心意。", 14, secondary);
        note.setGravity(Gravity.CENTER);
        note.setLineSpacing(dp(6), 1f);
        add(note, 0, 24);

        LinearLayout methods = new LinearLayout(activity);
        methods.setPadding(dp(4), dp(4), dp(4), dp(4));
        methods.setBackground(shape(dark ? 0xff292c32 : 0xffe7e9ed, 8));
        TextView[] tabs = new TextView[2];
        FrameLayout qrFrame = new FrameLayout(activity);
        qrFrame.setBackground(shape(0xffffffff, 8));
        qrFrame.setPadding(dp(4), dp(4), dp(4), dp(4));
        ImageView qr = new ImageView(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = MeasureSpec.getSize(widthSpec);
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY));
            }
        };
        qr.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qrFrame.addView(qr, new FrameLayout.LayoutParams(-1, -2));
        Runnable select = () -> {
            int selected = donationMethod == 1 ? 1 : 0;
            for (int i = 0; i < tabs.length; i++) {
                tabs[i].setSelected(i == selected);
                tabs[i].setTextColor(i == selected ? (i == 0 ? 0xff078047 : 0xff1677ff) : secondary);
                tabs[i].setBackground(i == selected ? shape(0xffffffff, 6) : null);
            }
            String resource = selected == 0 ? "donate_wechat" : "donate_alipay";
            int id = getResources().getIdentifier(resource, "drawable", activity.getPackageName());
            qr.setImageResource(id);
            qr.setContentDescription(selected == 0 ? "微信收款二维码" : "支付宝收款二维码");
        };
        for (int i = 0; i < tabs.length; i++) {
            final int method = i;
            TextView tab = text(i == 0 ? "微信" : "支付宝", 16, primary);
            tab.setGravity(Gravity.CENTER);
            tab.setTypeface(Typeface.create("sans-serif-medium", 0));
            tab.setMinHeight(dp(44));
            tab.setPadding(dp(8), dp(10), dp(8), dp(10));
            tab.setOnClickListener(v -> { donationMethod = method; select.run(); });
            tabs[i] = tab;
            methods.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
        }
        add(methods, 0, 16);
        add(qrFrame, 0, 18);
        TextView thanks = text("谢谢你的喜欢与支持", 13, secondary);
        thanks.setGravity(Gravity.CENTER);
        add(thanks, 0, 0);
        select.run();
    }

    private boolean donationHidden() {
        return donationTemporarilyHidden || aboutPreferences.getBoolean("donation_permanently_closed", false);
    }

    private boolean closeDonationPermanently() {
        if (aboutPreferences.edit().putBoolean("donation_permanently_closed", true).commit()) return true;
        Toast.makeText(activity, "未能保存，请重试", Toast.LENGTH_SHORT).show();
        return false;
    }

    private void openLink(String url) {
        try { activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addCategory(Intent.CATEGORY_BROWSABLE)); }
        catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(activity, "未找到可打开链接的应用", Toast.LENGTH_SHORT).show();
        }
    }

    private void logs() {
        TextView note = text("抓取米步及相关系统组件的近期日志与窗口状态。需要 Root 权限。日志包保存在本机，分享前请检查内容。", 13, secondary);
        note.setPadding(dp(16), 0, dp(16), 0);
        add(note, 0, 18);
        LinearLayout description = card();
        android.widget.EditText input = new android.widget.EditText(activity);
        input.setTextSize(14); input.setTextColor(primary); input.setHintTextColor(secondary);
        input.setHint("问题现象、发生时间与复现步骤（选填）");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(2); input.setMaxLines(5);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4000)});
        input.setBackgroundColor(0x00000000); input.setPadding(dp(16), dp(12), dp(16), dp(12));
        input.setText(runtimeLogs.description());
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { runtimeLogs.description(s.toString()); }
            public void afterTextChanged(android.text.Editable text) {}
        });
        description.addView(input, new LinearLayout.LayoutParams(-1, -2)); add(description, 0, 18);
        captureLogs = action("一键抓取日志包", true, runtimeLogs::runAction);
        captureLogs.setMinimumHeight(dp(50));
        add(captureLogs, 0, 18);
        discardLogs = action("丢弃这次抓取", false, runtimeLogs::discard);
        add(discardLogs, 0, 8);
        logStatus = text("", 13, secondary);
        logStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        logStatus.setPadding(dp(16), 0, dp(16), 0);
        add(logStatus, 0, 12);
        LinearLayout preview = card();
        logPreview = text("", 11, primary);
        logPreview.setTypeface(Typeface.MONOSPACE);
        logPreview.setTextIsSelectable(true);
        logPreview.setPadding(dp(16), dp(16), dp(16), dp(16));
        preview.addView(logPreview, new LinearLayout.LayoutParams(-1, -2));
        add(preview, 0, 0);
        // 进入页面只显示上次结果或说明，不触发任何 Root 采集。
        updateLogs();
    }

    private TextView action(String label, boolean selected, Runnable run) {
        TextView button = new CapsuleLabel(activity, 18f, 6f);
        button.setText(label);
        button.setTextSize(16);
        button.setTextColor(selected ? 0xffffffff : primary);
        button.setSingleLine(false);
        button.setTypeface(Typeface.create("sans-serif-medium", 0));
        button.setBackground(HyperOsStyle.controlButton(activity, selected, 18));
        button.setFocusable(true);
        button.setOnClickListener(v -> run.run());
        return button;
    }

    void updateLogs() {
        if (screen != LOGS || logStatus == null) return;
        logStatus.setText(runtimeLogs.status());
        logPreview.setText(runtimeLogs.preview());
        boolean busy = runtimeLogs.busy();
        captureLogs.setText(runtimeLogs.actionLabel());
        captureLogs.setEnabled(!busy);
        captureLogs.setAlpha(busy ? .45f : 1f);
        discardLogs.setVisibility(runtimeLogs.hasPending() ? VISIBLE : GONE);
        discardLogs.setEnabled(!busy);
        discardLogs.setAlpha(busy ? .45f : 1f);
    }

    private int visibleCount(WorkspaceOptions options, int[] ids, int from) {
        int count = 0;
        for (int i = from; i < ids.length; i++) if (options.visible(ids[i])) count++;
        return count;
    }

    private void buttons(int[] ids) {
        WorkspaceOptions options = WorkspaceSettingsStore.read(activity);
        LinearLayout group = card();
        for (int i = 0; i < ids.length; i++) {
            int id = ids[i];
            if (group.getChildCount() > 0) divider(group);
            LinearLayout row = row();
            TextView label = text(WorkspaceOptions.label(id), 17, primary);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            Switch toggle = settingsSwitch(WorkspaceOptions.label(id), options.visible(id));
            row.addView(toggle, new LinearLayout.LayoutParams(-2, -2));
            toggle.setOnCheckedChangeListener((button, checked) -> {
                WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
                if (current.visible(id) == checked) return;
                if (!persist(current.withVisible(id, checked))) button.setChecked(!checked);
            });
            row.setOnClickListener(v -> toggle.toggle());
            group.addView(row);
            // Keep the panel visibility switch in its own group.
            if (id == WorkspaceOptions.CONTROL_CENTER) {
                add(group, 0, 4);
                section("显示的按钮与信息");
                group = card();
            }
        }
        add(group, 0, 0);
    }

    private Switch settingsSwitch(String label, boolean checked) {
        Switch toggle = new Switch(activity);
        toggle.setShowText(false);
        toggle.setText("");
        toggle.setContentDescription(label);
        toggle.setSwitchMinWidth(activity.settingsDimension("miuix_appcompat_sliding_button_width", 49));
        toggle.setSplitTrack(false);
        int thumbSize = activity.settingsDimension("miuix_appcompat_sliding_button_slider_size", 20);
        int frameHeight = activity.settingsDimension("miuix_appcompat_sliding_button_height", 28);
        toggle.setThumbDrawable(new Drawable() {
            private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
            { knob.setColor(0xffffffff); }
            @Override public void draw(Canvas canvas) {
                Rect bounds = getBounds();
                canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(),
                        Math.min(bounds.width(), bounds.height()) / 2f, knob);
            }
            @Override public int getIntrinsicWidth() { return thumbSize; }
            @Override public int getIntrinsicHeight() { return frameHeight; }
            @Override public void setAlpha(int alpha) { knob.setAlpha(alpha); invalidateSelf(); }
            @Override public void setColorFilter(ColorFilter filter) { knob.setColorFilter(filter); invalidateSelf(); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        });
        StateListDrawable track = new StateListDrawable();
        Drawable on = switchTrack(activity.settingsColor("miuix_appcompat_sliding_button_bar_on_"
                + (dark ? "dark" : "light"), BLUE));
        Drawable off = switchTrack(activity.settingsColor(dark
                ? "miuix_appcompat_sliding_button_bar_off_dark"
                : "miuix_appcompat_sliding_button_bar_off_normal_color_light",
                dark ? 0xff42454e : 0xffdedfe5));
        track.addState(new int[]{android.R.attr.state_checked}, on);
        track.addState(new int[]{}, off);
        toggle.setTrackDrawable(track);
        toggle.setThumbTintList(null); toggle.setTrackTintList(null);
        toggle.setChecked(checked);
        return toggle;
    }

    private Drawable switchTrack(int color) {
        int inset = activity.settingsDimension("miuix_appcompat_sliding_button_slider_horizontal_padding", 4);
        float radius = dp(14);
        ShapeDrawable track = new ShapeDrawable(new RoundRectShape(new float[] {
                radius, radius, radius, radius, radius, radius, radius, radius}, null, null));
        track.getPaint().setColor(color);
        track.setPadding(inset, 0, inset, 0);
        track.setIntrinsicWidth(activity.settingsDimension("miuix_appcompat_sliding_button_width", 49));
        track.setIntrinsicHeight(activity.settingsDimension("miuix_appcompat_sliding_button_height", 28));
        return track;
    }

    private void swap() {
        int selected = WorkspaceSettingsStore.read(activity).swapMode;
        for (int mode = 0; mode < choices.length; mode++) {
            final int choice = mode;
            LinearLayout group = card();
            LinearLayout row = row();
            LinearLayout labels = new LinearLayout(activity);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.addView(text(WorkspaceOptions.modeLabel(mode), 18, primary));
            TextView description = text(mode == WorkspaceOptions.FIXED_MAIN
                    ? "主区域保持在当前一侧，只交换应用" : "副任务在原侧放大，主区域随之换边", 13, secondary);
            LinearLayout.LayoutParams detail = new LinearLayout.LayoutParams(-1, -2);
            detail.topMargin = dp(6); labels.addView(description, detail);
            row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
            RadioButton radio = new RadioButton(activity);
            Drawable indicator = activity.settingsDrawable("miuix_appcompat_btn_radio_" + (dark ? "dark" : "light"));
            nativeChoices[mode] = indicator != null;
            if (indicator != null) {
                radio.setButtonDrawable(indicator);
                radio.setButtonTintList(null);
            } else {
                radio.setButtonTintList(ColorStateList.valueOf(mode == selected ? BLUE : secondary));
            }
            radio.setChecked(mode == selected);
            radio.setContentDescription(WorkspaceOptions.modeLabel(mode));
            choices[mode] = radio;
            row.addView(radio, new LinearLayout.LayoutParams(-2, -2));
            group.addView(row);
            ModeDiagram diagram = new ModeDiagram(mode);
            LinearLayout.LayoutParams preview = new LinearLayout.LayoutParams(-1, dp(104));
            preview.setMargins(dp(18), 0, dp(18), dp(16));
            group.addView(diagram, preview);
            Runnable select = () -> {
                if (!persist(WorkspaceSettingsStore.read(activity).withSwapMode(choice))) return;
                for (int i = 0; i < choices.length; i++) {
                    choices[i].setChecked(i == choice);
                    if (!nativeChoices[i])
                        choices[i].setButtonTintList(ColorStateList.valueOf(i == choice ? BLUE : secondary));
                }
            };
            group.setOnClickListener(v -> select.run());
            row.setOnClickListener(v -> select.run());
            radio.setOnClickListener(v -> select.run());
            add(group, 0, 14);
        }
        TextView note = text("从下一次主副交换开始生效", 13, secondary);
        note.setPadding(dp(16), dp(2), dp(16), 0);
        add(note, 0, 0);
    }

    private String gestureLabel(int mode) {
        return mode == WorkspaceOptions.BOTTOM_CENTER_OUTWARD ? "底部向外滑" : "状态栏向内滑";
    }

    private void gesture() {
        WorkspaceOptions options = WorkspaceSettingsStore.read(activity);
        boolean lineHidden = EntryGestureSettings.lineHidden(activity);
        int selected = EntryGesturePolicy.effectiveMode(options.entryGesture, lineHidden);
        section("唤出手势");
        LinearLayout group = card();
        entryGestureOption(group, WorkspaceOptions.STATUS_BAR_INWARD,
                "状态栏向内滑", "从状态栏左侧或右侧向屏幕中间滑动", selected, true);
        divider(group);
        String detail = lineHidden ? "从屏幕底部任意位置向左或向右滑动"
                : "需先关闭澎湃小白条（手势提示线）";
        entryGestureOption(group, WorkspaceOptions.BOTTOM_CENTER_OUTWARD,
                "底部向外滑", detail, selected, lineHidden);
        add(group, 0, 0);
    }

    private void entryGestureOption(LinearLayout group, int mode, String label, String detail,
            int selectedMode, boolean enabled) {
        LinearLayout row = row();
        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(label, 17, primary);
        TextView description = text(detail, 13, secondary);
        LinearLayout.LayoutParams descriptionParams = new LinearLayout.LayoutParams(-1, -2);
        descriptionParams.topMargin = dp(5);
        labels.addView(title);
        labels.addView(description, descriptionParams);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        RadioButton radio = new RadioButton(activity);
        radio.setChecked(selectedMode == mode);
        radio.setEnabled(enabled);
        radio.setContentDescription(label + "，" + detail);
        Drawable indicator = activity.settingsDrawable(
                "miuix_appcompat_btn_radio_" + (dark ? "dark" : "light"));
        if (indicator != null) {
            radio.setButtonDrawable(indicator);
            radio.setButtonTintList(null);
        } else {
            radio.setButtonTintList(ColorStateList.valueOf(selectedMode == mode ? BLUE : secondary));
        }
        row.addView(radio, new LinearLayout.LayoutParams(-2, -2));
        row.setEnabled(enabled);
        row.setAlpha(enabled ? 1f : .45f);
        Runnable select = () -> {
            if (!EntryGesturePolicy.canSelect(mode, EntryGestureSettings.lineHidden(activity))) {
                Toast.makeText(activity, "请先关闭澎湃的手势提示线", Toast.LENGTH_SHORT).show();
                show(GESTURE, false);
                return;
            }
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (!persist(current.withEntryGesture(mode))) {
                show(GESTURE, false);
                return;
            }
            show(GESTURE, false);
        };
        row.setOnClickListener(v -> select.run());
        if (enabled) radio.setOnClickListener(v -> select.run());
        group.addView(row);
    }

    /** 桌面图标点击行为单选子页：与唤出手势子页保持同款卡片与单选样式。 */
    private void launcherAction() {
        int selected = WorkspaceSettingsStore.read(activity).launcherAction;
        section("点击桌面图标行为");
        LinearLayout group = card();
        launcherActionOption(group, WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE,
                "直接进入 MiStep", "点击桌面图标直接展开或收起 MiStep 工作区", selected);
        divider(group);
        launcherActionOption(group, WorkspaceOptions.LAUNCHER_OPEN_SETTINGS,
                "进入 MiStep 设置", "点击桌面图标直接打开本设置页", selected);
        add(group, 0, 10);
        TextView note = text("长按桌面图标可直接选择「进入 Mi Step」或「Mi Step 设置」。", 13, secondary);
        note.setPadding(dp(16), dp(2), dp(16), 0);
        add(note, 0, 0);
    }

    private void launcherActionOption(LinearLayout group, int action, String label, String detail,
            int selectedAction) {
        LinearLayout row = row();
        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(label, 17, primary);
        TextView description = text(detail, 13, secondary);
        LinearLayout.LayoutParams descriptionParams = new LinearLayout.LayoutParams(-1, -2);
        descriptionParams.topMargin = dp(5);
        labels.addView(title);
        labels.addView(description, descriptionParams);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        RadioButton radio = new RadioButton(activity);
        radio.setChecked(selectedAction == action);
        radio.setContentDescription(label + "，" + detail);
        Drawable indicator = activity.settingsDrawable(
                "miuix_appcompat_btn_radio_" + (dark ? "dark" : "light"));
        if (indicator != null) {
            radio.setButtonDrawable(indicator);
            radio.setButtonTintList(null);
        } else {
            radio.setButtonTintList(ColorStateList.valueOf(selectedAction == action ? BLUE : secondary));
        }
        row.addView(radio, new LinearLayout.LayoutParams(-2, -2));
        Runnable select = () -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (!persist(current.withLauncherAction(action))) {
                show(LAUNCHER_ACTION, false);
                return;
            }
            show(LAUNCHER_ACTION, false);
        };
        row.setOnClickListener(v -> select.run());
        radio.setOnClickListener(v -> select.run());
        group.addView(row);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        try {
            activity.getContentResolver().registerContentObserver(
                    android.provider.Settings.Global.getUriFor(EntryGestureSettings.HIDE_GESTURE_LINE),
                    false, gestureObserver);
        } catch (RuntimeException unavailable) { /* Selection and runtime still check live state. */ }
    }

    @Override protected void onDetachedFromWindow() {
        activity.getContentResolver().unregisterContentObserver(gestureObserver);
        super.onDetachedFromWindow();
    }

    private boolean persist(WorkspaceOptions options) {
        if (WorkspaceSettingsStore.write(activity, options)) return true;
        Toast.makeText(activity, "未能保存，请重试", Toast.LENGTH_SHORT).show();
        return false;
    }

    private LinearLayout card() {
        LinearLayout group = new LinearLayout(activity);
        group.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable material = new GradientDrawable();
        material.setColor(surface);
        material.setCornerRadius(activity.settingsDimension("miuix_theme_radius_common", 16));
        group.setBackground(material);
        group.setClipToOutline(true);
        return group;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(activity.settingsDimension("miuix_preference_item_min_height", 56));
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(dark ? 0x18ffffff : 0x0b000000),
                null, shape(0xffffffff, 0)));
        return row;
    }

    /** 分享栏内置动作：开关即时生效，顺序决定拖拽时的展示次序。 */
    private void shareActions() {
        TextView note = text("拖拽时分享栏先显示这里启用的内置动作，再显示已安装应用。"
                + "已发现的应用按最近使用排序；暂存动作只在本机保存，不上传任何内容。", 13, secondary);
        note.setPadding(dp(16), 0, dp(16), 0);
        add(note, 0, 18);
        LinearLayout group = card();
        java.util.List<MiStepShareActions.Id> order = MiStepShareActionSettings.order(activity);
        for (int i = 0; i < order.size(); i++) {
            MiStepShareActions.Id id = order.get(i);
            if (i > 0) divider(group);
            LinearLayout row = row();
            LinearLayout labels = new LinearLayout(activity);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.addView(text(MiStepShareActions.label(id), 17, primary));
            TextView detail = text(shareActionDetail(id), 13, secondary);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(3);
            labels.addView(detail, lp);
            row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
            TextView up = text("上移", 13, secondary);
            up.setPadding(dp(8), dp(6), dp(8), dp(6));
            final int index = i;
            up.setAlpha(index == 0 ? .4f : 1f);
            up.setOnClickListener(v -> {
                if (MiStepShareActionSettings.move(activity, id, -1)) show(SHARE_ACTIONS, false);
            });
            row.addView(up);
            TextView down = text("下移", 13, secondary);
            down.setPadding(dp(8), dp(6), dp(8), dp(6));
            down.setAlpha(index == order.size() - 1 ? .4f : 1f);
            down.setOnClickListener(v -> {
                if (MiStepShareActionSettings.move(activity, id, 1)) show(SHARE_ACTIONS, false);
            });
            row.addView(down);
            Switch toggle = settingsSwitch(MiStepShareActions.label(id),
                    MiStepShareActionSettings.isEnabled(activity, id));
            toggle.setOnCheckedChangeListener((button, checked) -> {
                MiStepShareActionSettings.setEnabled(activity, id, checked);
            });
            row.addView(toggle, new LinearLayout.LayoutParams(-2, -2));
            row.setOnClickListener(v -> toggle.toggle());
            group.addView(row);
        }
        add(group, 0, 10);
    }

    private String shareActionDetail(MiStepShareActions.Id id) {
        return switch (id) {
            case RECOGNIZE -> "图片：分享栏第一格，落点直接识字";
            case SHELF -> "所有类型：收入内容面板暂存架";
            case SEARCH -> "纯文本：系统搜索，无匹配时用默认浏览器";
            case TRANSLATE -> "纯文本：系统翻译，无匹配时用默认浏览器";
            case MAP -> "纯文本：用地图应用按地址查询";
            case EDIT_IMAGE -> "单张图片：用本机图片编辑器打开";
        };
    }

    private LinearLayout menu(LinearLayout group, String title, String summary, Runnable action) {
        LinearLayout row = row();
        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(title, 17, primary));
        TextView detail = text(summary, 14, secondary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(3); labels.addView(detail, lp);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        View arrow = new View(activity);
        arrow.setBackground(new Chevron());
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(arrow, new LinearLayout.LayoutParams(dp(22), dp(22)));
        row.setOnClickListener(v -> action.run());
        group.addView(row);
        return row;
    }

    private void divider(LinearLayout group) {
        View divider = new View(activity);
        divider.setBackgroundColor(dark ? 0x08ffffff : 0x04000000);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(.5f));
        lp.leftMargin = lp.rightMargin = dp(20);
        group.addView(divider, lp);
    }

    private void section(String title) {
        TextView section = text(title, 13, secondary);
        section.setPadding(dp(16), dp(8), dp(16), 0);
        section.setAccessibilityHeading(true);
        add(section, 0, 8);
    }

    private TextView text(String value, int size, int color) {
        TextView text = new TextView(activity);
        text.setText(value); text.setTextSize(size); text.setTextColor(color);
        text.setIncludeFontPadding(false);
        text.setLineSpacing(dp(2), 1f);
        return text;
    }

    private void add(View view, int top, int bottom) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(top); lp.bottomMargin = dp(bottom);
        content.addView(view, lp);
    }

    private GradientDrawable shape(int color, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color); shape.setCornerRadius(dp(radius));
        return shape;
    }

    private int dp(float value) { return Math.max(value > 0 ? 1 : 0, Math.round(value * getResources().getDisplayMetrics().density)); }

    private final class Chevron extends Drawable {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        @Override public void draw(Canvas canvas) {
            paint.setColor(secondary); paint.setStrokeWidth(dp(1.6f)); paint.setStrokeCap(Paint.Cap.ROUND);
            float x = getBounds().exactCenterX(), y = getBounds().exactCenterY();
            canvas.drawLine(x - dp(2), y - dp(4), x + dp(2), y, paint);
            canvas.drawLine(x + dp(2), y, x - dp(2), y + dp(4), paint);
        }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private final class ModeDiagram extends View {
        final int mode;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        ModeDiagram(int mode) { super(activity); this.mode = mode; setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float scale = Math.min(getWidth() / 280f, getHeight() / 104f);
            canvas.save(); canvas.translate((getWidth() - 280 * scale) / 2, (getHeight() - 104 * scale) / 2);
            canvas.scale(scale, scale);
            scene(canvas, 0, false, false);
            paint.setColor(secondary); paint.setStrokeWidth(1.7f); paint.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawLine(128, 52, 150, 52, paint);
            canvas.drawLine(145, 47, 150, 52, paint); canvas.drawLine(145, 57, 150, 52, paint);
            scene(canvas, 170, mode == WorkspaceOptions.GROW_IN_PLACE, true);
            canvas.restore();
        }
        void scene(Canvas canvas, float x, boolean right, boolean after) {
            fill(canvas, x, 5, 110, 94, dark ? 0xff272a33 : 0xffeef1f8, 12);
            fill(canvas, x + 8, 13, 94, 10, dark ? 0xff333742 : 0xffe0e5ef, 4);
            float mainX = x + (right ? 38 : 8), sideX = x + (right ? 8 : 80);
            fill(canvas, mainX, 30, 64, 61, dark ? 0xff244b80 : 0xffdceaff, 7);
            label(canvas, after ? "B" : "A", mainX + 32, 64, BLUE);
            for (int i = 0; i < 3; i++) {
                fill(canvas, sideX, 30 + i * 22, 22, 17, i == 0
                        ? dark ? 0xff49405e : 0xffe8e0f6 : dark ? 0xff373b46 : 0xffdfe3ec, 4);
                if (i == 0) label(canvas, after ? "A" : "B", sideX + 11, 43, dark ? 0xffb9a5df : 0xff8b71bb);
            }
        }
        void fill(Canvas canvas, float x, float y, float w, float h, int color, float radius) {
            paint.setColor(color); canvas.drawRoundRect(new RectF(x, y, x + w, y + h), radius, radius, paint);
        }
        void label(Canvas canvas, String text, float x, float y, int color) {
            paint.setColor(color); paint.setTypeface(Typeface.create("sans-serif-medium", 0));
            paint.setTextSize(12); paint.setTextAlign(Paint.Align.CENTER); canvas.drawText(text, x, y, paint);
        }
    }
}
