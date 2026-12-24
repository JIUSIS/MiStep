package com.jiusis.mistep;

import android.content.*;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.database.ContentObserver;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.media.AudioManager;
import android.net.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import de.robv.android.xposed.XposedHelpers;

/** Ten editable controls: left 2×2 island, two 3-key capsules, two vertical sliders. */
final class MiStepControlCenter extends FrameLayout {
    private static final String TILE_LAYOUT = "mistep_control_center_tiles";
    private static final String[] NETWORK_SPECS = {"wifi", "cell", "bt"};
    private final Context context;
    private final MiStepTopBar topBar;
    private final MiStepControlSurface.Backdrop backdrop;
    private final AudioManager audio;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final View[] cells = new View[ControlCenterTiles.COUNT];
    private final MiStepOs4Controls.Tile[] networkTiles = new MiStepOs4Controls.Tile[NETWORK_SPECS.length];
    private MiStepOs4Controls.Tile vpnTile, dndTile, rotationTile;
    private final View islandPlate, upperCapsule, lowerCapsule;
    private ControlCenterTiles.Action[] actions = ControlCenterTiles.decode(null);
    private final MiStepSystemActions.NativeBinding[] nativeBindings =
            new MiStepSystemActions.NativeBinding[ControlCenterTiles.COUNT];
    private android.app.Dialog tilePicker;
    private Runnable tileQueryRelease;
    private final FrameLayout firstPage;
    private final MiStepNativeMedia musicPage;
    private boolean combined;
    private final ControlCenterPages pages = new ControlCenterPages();
    private ValueAnimator pageAnimator;
    private VelocityTracker pageVelocity;
    private int page;
    private float pageOffset;
    private final ArrayList<Runnable> releases = new ArrayList<>();
    private final ArrayList<Rect> cutouts = new ArrayList<>();
    private final TextClock clock;
    private final TextView model;
    private WorkspaceOptions options = WorkspaceOptions.DEFAULT;
    private MiStepOs4Controls.Slider volume, brightness;
    private MiStepBrightness brightnessControl;
    private ConnectivityManager networks;
    private boolean listening, updating, volumeTracking, brightnessTracking;
    private boolean brightnessChanged, brightnessCommitPending, brightnessReadQueued, brightnessReadAgain;
    private int brightnessRevision;
    private final Runnable brightnessSettled = () -> {
        brightnessCommitPending = false;
        refreshBrightness();
    };
    private final Runnable observeVisibleControls = () -> {
        if (isAttachedToWindow() && isShown() && getWindowVisibility() == View.VISIBLE)
            startObservingControls();
    };
    private final BroadcastReceiver volumeReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) { refreshValues(); }
    };
    private final ContentObserver brightnessObserver = new ContentObserver(main) {
        public void onChange(boolean selfChange) { refreshBrightness(); }
    };
    private final DisplayManager.DisplayListener brightnessDisplayListener = new DisplayManager.DisplayListener() {
        public void onDisplayAdded(int id) {}
        public void onDisplayRemoved(int id) {}
        public void onDisplayChanged(int id) { if (id == Display.DEFAULT_DISPLAY) refreshBrightness(); }
    };
    private final ConnectivityManager.NetworkCallback vpnCallback = new ConnectivityManager.NetworkCallback() {
        public void onAvailable(Network n) { main.post(MiStepControlCenter.this::refreshVpn); }
        public void onLost(Network n) { main.post(MiStepControlCenter.this::refreshVpn); }
        public void onCapabilitiesChanged(Network n, NetworkCapabilities c) { main.post(MiStepControlCenter.this::refreshVpn); }
    };

    MiStepControlCenter(Context context, MiStepTopBar topBar,
            MiStepControlSurface.Backdrop backdrop) {
        super(context);
        this.context = context;
        this.topBar = topBar;
        this.backdrop = backdrop;
        // 竖屏平板顶栏可用宽度不足，单页并排会把控制中心与音乐卡片挤在一起；
        // 先按当前配置判一次，旋转后由 onConfigurationChanged 重新判定。
        android.content.res.Configuration configuration = context.getResources().getConfiguration();
        combined = ControlCenterGeometry.combined(DeviceProfile.isTablet(context),
                configuration.screenWidthDp, configuration.screenHeightDp);
        audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        setClipChildren(true);
        setClipToPadding(true);
        firstPage = new FrameLayout(context);
        firstPage.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        addView(firstPage, new FrameLayout.LayoutParams(-1, -1));
        musicPage = new MiStepNativeMedia(context);
        addView(musicPage, new FrameLayout.LayoutParams(-1, -1));
        musicPage.setVisibility(View.INVISIBLE);
        musicPage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if (combined) musicPage.setContentDescription("原生音乐控件");
        setContentDescription("控制中心第1页，左右滑动切换音乐控件");
        clock = new TextClock(context);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        configureTitle(clock, Gravity.LEFT, 25, 520);
        firstPage.addView(clock);
        model = new TextView(context);
        model.setText(deviceName());
        configureTitle(model, Gravity.RIGHT, 12, 460);
        model.setContentDescription("机型：" + model.getText());
        firstPage.addView(model);
        applyTitleStyle();
        islandPlate = plate(ControlCenterGeometry.ISLAND_RADIUS_DP);
        upperCapsule = plate(ControlCenterGeometry.CAPSULE_RADIUS_DP);
        lowerCapsule = plate(ControlCenterGeometry.CAPSULE_RADIUS_DP);
        volume = new MiStepOs4Controls.Slider(context, "音量", backdrop);
        volume.slider.setMax(audio == null ? 15 : audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        firstPage.addView(volume.root);
        volume.setWatcher(new MiStepOs4Controls.Slider.Watcher() {
            public void onProgress(int value, boolean fromUser) {
                if (fromUser && !updating && audio != null) try {
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0);
                } catch (Throwable e) { MiStepOs4Controls.failed("volume", e); }
            }
            public void onStart() { volumeTracking = true; }
            public void onStop() { volumeTracking = false; refreshValues(); }
        });
        try {
            brightnessControl = new MiStepBrightness(context);
            brightness = new MiStepOs4Controls.Slider(context, "亮度", backdrop);
            brightness.slider.setMax(brightnessControl.maxProgress());
            firstPage.addView(brightness.root);
            brightness.setWatcher(new MiStepOs4Controls.Slider.Watcher() {
                public void onProgress(int value, boolean fromUser) {
                    if (!fromUser) return;
                    brightnessChanged |= brightnessTracking;
                    setBrightness(value, brightnessTracking);
                }
                public void onStart() {
                    brightnessTracking = true;
                    brightnessChanged = false;
                    brightnessCommitPending = false;
                    main.removeCallbacks(brightnessSettled);
                    brightnessRevision++;
                }
                public void onStop() { finishBrightnessGesture(); }
            });
        } catch (Throwable e) {
            brightness = null;
            MiStepOs4Controls.failed("brightness slider", e);
        }
        loadTiles();
        refreshValues();
    }

    private void configureTitle(TextView title, int side, int maxSp, int weight) {
        title.setTextColor(HyperOsStyle.textPrimary(context));
        title.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, weight, false));
        title.setGravity(side | Gravity.CENTER_VERTICAL);
        title.setMaxLines(1);
        title.setIncludeFontPadding(false);
        title.setPadding(dp(3), 0, dp(3), 0);
        title.setAutoSizeTextTypeUniformWithConfiguration(7, maxSp, 1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
    }

    /** The clock keeps the accent ink; the model name only steps its opacity back. */
    private void applyTitleStyle() {
        clock.setLetterSpacing(ControlCenterTitleStyle.CLOCK_LETTER_SPACING);
        int primary = ControlCenterInk.primary(HyperOsStyle.textPrimary(context));
        clock.setTextColor(primary);
        model.setTextColor(ControlCenterTitleStyle.modelTint(primary));
        // 深色壁纸反白时加一层极轻阴影，避免杂乱树叶吃掉字形。
        if (ControlCenterInk.light()) {
            clock.setShadowLayer(dp(2), 0f, dp(.5f), 0x66000000);
            model.setShadowLayer(dp(2), 0f, dp(.5f), 0x66000000);
        } else {
            clock.setShadowLayer(0f, 0f, 0f, 0x00000000);
            model.setShadowLayer(0f, 0f, 0f, 0x00000000);
        }
    }

    /** 顶栏壁纸亮度变化后重新上色。 */
    void applyInk() {
        applyTitleStyle();
        for (View cell : cells) if (cell != null) cell.invalidate();
    }

    private ControlCenterTiles.Action[] readTiles(int user) {
        if (user < 0) return ControlCenterTiles.decode(null);
        return ControlCenterTiles.decode((String) XposedHelpers.callStaticMethod(Settings.Secure.class,
                "getStringForUser", context.getContentResolver(), TILE_LAYOUT, user));
    }

    private void loadTiles() {
        try { actions = readTiles(QuickAppPins.user()); }
        catch (Throwable error) { MiStepOs4Controls.failed("read control tiles", error); }
        for (int i = 0; i < NETWORK_SPECS.length; i++) networkTiles[i] = createTile(WorkspaceOptions.WIFI + i);
        vpnTile = createTile(WorkspaceOptions.VPN);
        dndTile = createTile(WorkspaceOptions.DND);
        rotationTile = createTile(WorkspaceOptions.ROTATION_LOCK);
        layoutTiles();
    }

    /** 方岛 / 胶囊底板：四颗方键与两条三键胶囊各自共用一块圆角玻璃。 */
    private View plate(float radiusDp) {
        View view = new View(context);
        MiStepControlSurface material = new MiStepControlSurface(view, backdrop);
        material.setRadiusPx(HyperOsStyle.dp(context, radiusDp));
        material.setTone(MiStepControlSurface.Tone.NEUTRAL);
        view.setBackground(material);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        firstPage.addView(view);
        return view;
    }

    private void layoutTiles() {
        MiStepScanner.closeImmediately();
        closeNativeBindings();
        // Unparent all views before reattaching, including the tiles that keep system state.
        for (View cell : cells) if (cell != null) {
            firstPage.removeView(cell);
        }
        for (int slot = 0; slot < cells.length; slot++) {
            ControlCenterTiles.Action choice = actions[slot];
            int action = choice.builtin();
            View cell = choice.isNative()
                    ? new MiStepOs4Controls.Tile(context, ControlCenterTiles.EMPTY,
                            choice.spec(), backdrop, true)
                    : switch (action) {
                case WorkspaceOptions.WIFI, WorkspaceOptions.MOBILE_DATA, WorkspaceOptions.BLUETOOTH ->
                        networkTiles[action - WorkspaceOptions.WIFI];
                case WorkspaceOptions.VPN -> vpnTile;
                case WorkspaceOptions.DND -> dndTile;
                case WorkspaceOptions.ROTATION_LOCK -> rotationTile;
                default -> createTile(action);
            };
            final int index = slot;
            cell.setOnClickListener(v -> activateTile(index, v));
            cell.setOnLongClickListener(v -> { chooseTile(index); return true; });
            cells[slot] = cell;
            firstPage.addView(cell);
        }
        applyOptions(options);
        syncNativeBindings();
    }

    private void syncNativeBindings() {
        if (!listening) return;
        if (isShown() && (combined || page == 0)) bindNativeTiles();
        else closeNativeBindings();
    }

    private void bindNativeTiles() {
        for (int slot = 0; slot < cells.length; slot++) {
            ControlCenterTiles.Action choice = actions[slot];
            if (!choice.isNative() || nativeBindings[slot] != null) continue;
            MiStepOs4Controls.Tile cell = (MiStepOs4Controls.Tile) cells[slot];
            nativeBindings[slot] = new MiStepSystemActions.NativeBinding(context,
                    choice.spec(), cell::setNativeState);
        }
    }

    private void closeNativeBindings() {
        for (int slot = 0; slot < nativeBindings.length; slot++) {
            if (nativeBindings[slot] != null) nativeBindings[slot].close();
            nativeBindings[slot] = null;
        }
    }

    private MiStepOs4Controls.Tile createTile(int action) {
        String label = action == ControlCenterTiles.EMPTY ? "添加" : WorkspaceOptions.label(action);
        if (action == WorkspaceOptions.MOBILE_DATA) label = "数据";
        return new MiStepOs4Controls.Tile(context, action, label, backdrop);
    }

    void onWallpaperBackdropChanged() {
        if (volume != null) volume.root.invalidate();
        if (brightness != null) brightness.root.invalidate();
        for (View plate : new View[]{islandPlate, upperCapsule, lowerCapsule}) plate.invalidate();
        for (View cell : cells) if (cell != null) cell.invalidate();
    }

    private void activateTile(int slot, View anchor) {
        if (actions[slot].isNative()) {
            if (nativeBindings[slot] != null) nativeBindings[slot].click();
            return;
        }
        int action = actions[slot].builtin();
        switch (action) {
            case ControlCenterTiles.EMPTY -> chooseTile(slot);
            case WorkspaceOptions.WIFI, WorkspaceOptions.MOBILE_DATA, WorkspaceOptions.BLUETOOTH ->
                    MiStepSystemActions.toggleQuickSetting(context, NETWORK_SPECS[action - WorkspaceOptions.WIFI]);
            case WorkspaceOptions.VPN -> MiStepSystemActions.openVpn(context);
            case WorkspaceOptions.DND -> MiStepSystemActions.toggleDnd(context);
            case WorkspaceOptions.ROTATION_LOCK -> MiStepSystemActions.toggleQuickSetting(context, "rotation");
            case WorkspaceOptions.PAYMENT -> MiStepSystemActions.openCode(context, anchor, MiStepCodes.PAYMENT);
            case WorkspaceOptions.SCANNER -> MiStepSystemActions.openScanner(context, anchor);
            case WorkspaceOptions.TRANSIT -> MiStepSystemActions.openCode(context, anchor, MiStepCodes.TRANSIT);
            default -> topBar.runControlAction(action);
        }
    }

    private record TileOption(ControlCenterTiles.Action action, String label, boolean needsSystemAdd) {}

    private void chooseTile(int slot) {
        if (tilePicker != null || !topBar.canCustomizeControls()) return;
        int user = QuickAppPins.user();
        if (user < 0) return;
        try {
            android.app.Dialog picker = MiStepCenteredPopup.create(context, "MiStepTilePicker");
            Context layer = picker.getContext();
            LinearLayout panel = MiStepCenteredPopup.panel(layer);
            LinearLayout header = new LinearLayout(layer);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.addView(MiStepCenteredPopup.title(layer, "选择功能"),
                    new LinearLayout.LayoutParams(0, -2, 1));
            MiStepIconButton close = new MiStepIconButton(layer, MiStepIconButton.CLOSE, "关闭");
            close.setOnClickListener(v -> picker.dismiss());
            header.addView(close, new LinearLayout.LayoutParams(dp(40), dp(40)));
            panel.addView(header, new LinearLayout.LayoutParams(-1, -2));
            EditText search = new EditText(layer);
            search.setSingleLine(true);
            search.setTextSize(15);
            search.setHint("搜索功能");
            search.setPadding(dp(12), 0, dp(12), 0);
            search.setBackground(HyperOsStyle.glassPill(layer, 16));
            LinearLayout.LayoutParams searchBounds = new LinearLayout.LayoutParams(-1, dp(46));
            searchBounds.topMargin = dp(12);
            panel.addView(search, searchBounds);
            ListView list = new ListView(layer);
            list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
            list.setDivider(null);
            panel.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
            List<TileOption> all = new ArrayList<>();
            List<TileOption> rows = new ArrayList<>();
            for (int action : ControlCenterTiles.choices()) {
                all.add(new TileOption(ControlCenterTiles.Action.local(action),
                        action == ControlCenterTiles.EMPTY ? "留空" : WorkspaceOptions.label(action), false));
            }
            ArrayAdapter<String> adapter = new ArrayAdapter<>(layer,
                    android.R.layout.simple_list_item_single_choice, new ArrayList<>());
            list.setAdapter(adapter);
            Runnable refresh = () -> {
                String query = search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
                rows.clear();
                adapter.clear();
                for (TileOption item : all) {
                    if (!item.label().toLowerCase(java.util.Locale.ROOT).contains(query)) continue;
                    rows.add(item);
                    adapter.add(item.label());
                }
                list.clearChoices();
                for (int index = 0; index < rows.size(); index++)
                    if (rows.get(index).action().equals(actions[slot])) list.setItemChecked(index, true);
                adapter.notifyDataSetChanged();
            };
            refresh.run();
            search.addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    refresh.run();
                    list.setSelection(0);
                }
                public void afterTextChanged(android.text.Editable editable) {}
            });
            list.setOnItemClickListener((parent, view, index, id) -> {
                if (index >= rows.size()) return;
                TileOption option = rows.get(index);
                if (option.needsSystemAdd()) {
                    picker.dismiss();
                    MiStepSystemActions.showNativeControlCenter(context);
                } else if (saveTile(user, slot, option.action())) picker.dismiss();
                else Toast.makeText(context, "无法保存，请重试", Toast.LENGTH_SHORT).show();
            });
            picker.setContentView(panel);
            picker.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            panel.setFocusableInTouchMode(true);
            panel.requestFocus();
            picker.setOnDismissListener(d -> {
                if (tilePicker == picker) {
                    tilePicker = null;
                    if (tileQueryRelease != null) tileQueryRelease.run();
                    tileQueryRelease = null;
                }
            });
            topBar.closeQuickAppPicker();
            MiStepScanner.closeImmediately();
            MiStepClipboard.get(context).close();
            tilePicker = picker;
            MiStepCenteredPopup.show(picker, MiStepCenteredPopup.width(layer, 420),
                    MiStepCenteredPopup.height(layer, 620));
            MiStepCenteredPopup.animateOpen(panel);
            tileQueryRelease = MiStepSystemActions.queryNativeChoices(context, choices -> {
                if (tilePicker != picker || user != QuickAppPins.user()) return;
                for (MiStepSystemActions.NativeChoice choice : choices) {
                    all.add(new TileOption(ControlCenterTiles.Action.nativeTile(choice.spec()),
                            choice.label() + (choice.needsSystemAdd() ? " · 去系统添加" : " · 澎湃"),
                            choice.needsSystemAdd()));
                }
                refresh.run();
            });
        } catch (RuntimeException unavailable) {
            closeTilePicker();
            MiStepOs4Controls.failed("control tile picker", unavailable);
            Toast.makeText(context, "暂时无法打开功能选择", Toast.LENGTH_SHORT).show();
        }
    }

    private boolean saveTile(int user, int slot, ControlCenterTiles.Action action) {
        if (user != QuickAppPins.user() || !topBar.canCustomizeControls()) return false;
        try {
            ControlCenterTiles.Action[] next = ControlCenterTiles.assign(readTiles(user), slot, action);
            if (!Boolean.TRUE.equals(XposedHelpers.callStaticMethod(Settings.Secure.class,
                    "putStringForUser", context.getContentResolver(), TILE_LAYOUT,
                    ControlCenterTiles.encode(next), user))) return false;
            actions = next;
            layoutTiles();
            return true;
        } catch (Throwable error) {
            MiStepOs4Controls.failed("save control tiles", error);
            return false;
        }
    }

    void closeTilePicker() {
        android.app.Dialog picker = tilePicker;
        tilePicker = null;
        if (tileQueryRelease != null) tileQueryRelease.run();
        tileQueryRelease = null;
        if (picker != null) picker.dismiss();
    }

    void applyOptions(WorkspaceOptions options) {
        if (this.options.hiddenButtons != options.hiddenButtons)
            MiStepScanner.closeImmediately();
        this.options = options;
        setVisibility(options.visible(WorkspaceOptions.CONTROL_CENTER) ? View.VISIBLE : View.GONE);
        for (int slot = 0; slot < cells.length; slot++) {
            cells[slot].setVisibility(ControlCenterTiles.visible(actions[slot], options)
                    ? View.VISIBLE : View.INVISIBLE);
        }
        model.setVisibility(options.visible(WorkspaceOptions.DEVICE_NAME) ? View.VISIBLE : View.INVISIBLE);
        volume.root.setVisibility(options.visible(WorkspaceOptions.VOLUME) ? View.VISIBLE : View.INVISIBLE);
        if (brightness != null)
            brightness.root.setVisibility(options.visible(WorkspaceOptions.BRIGHTNESS) ? View.VISIBLE : View.INVISIBLE);
    }

    boolean showCodeMenu(View anchor, String title, java.util.function.IntConsumer selected) {
        for (int slot = 0; slot < cells.length; slot++)
            if (cells[slot] == anchor && anchor.isShown() && !actions[slot].isNative()
                    && ControlCenterTiles.isCode(actions[slot].builtin())) {
                MiStepScanner.bubble(topBar, firstPage, islandPlate.getTop(),
                        islandPlate.getBottom(), title, selected);
                return true;
            }
        return false;
    }

    void setCutouts(List<Rect> bounds, int originX, int originY) {
        ArrayList<Rect> next = new ArrayList<>();
        for (Rect rect : bounds) { Rect local = new Rect(rect); local.offset(-originX, -originY); next.add(local); }
        if (cutouts.equals(next)) return;
        cutouts.clear();
        cutouts.addAll(next);
        requestLayout();
    }
    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec), height = MeasureSpec.getSize(heightSpec);
        int panelGap = combined ? Math.min(dp(12), Math.max(0, width - 2)) : 0;
        int controlsWidth = combined ? Math.max(1, (width - panelGap) / 2) : width;
        FrameLayout.LayoutParams controls = (FrameLayout.LayoutParams) firstPage.getLayoutParams();
        controls.width = controlsWidth;
        FrameLayout.LayoutParams music = (FrameLayout.LayoutParams) musicPage.getLayoutParams();
        music.width = combined ? Math.max(1, width - controlsWidth - panelGap) : width;
        music.leftMargin = combined ? controlsWidth + panelGap : 0;
        int cutoutBottom = 0;
        for (Rect hole : cutouts) if (hole.left < controlsWidth && hole.right > 0 && hole.bottom > 0)
            cutoutBottom = Math.max(cutoutBottom, hole.bottom);
        ControlCenterGeometry g = new ControlCenterGeometry(controlsWidth, height,
                getResources().getDisplayMetrics().density, cutoutBottom);
        int titleWidth = Math.max(1, controlsWidth / 2);
        sizeTitle(clock, 0, titleWidth, g.titleHeight, true);
        sizeTitle(model, titleWidth, Math.max(1, controlsWidth - titleWidth), g.titleHeight, false);
        size(islandPlate, g.islandPlateLeft(), g.islandPlateTop(),
                g.islandPlateWidth(), g.islandPlateHeight());
        size(upperCapsule, g.capsuleLeft, g.capsulePlateTop(0), g.capsuleWidth,
                g.capsulePlateHeight(0));
        size(lowerCapsule, g.capsuleLeft, g.capsulePlateTop(1), g.capsuleWidth,
                g.capsulePlateHeight(1));
        for (int slot = 0; slot < cells.length; slot++)
            size(cells[slot], g.tileLeft(slot), g.tileTop(slot), g.tileWidth(slot), g.tileHeight(slot));
        if (brightness != null)
            size(brightness.root, g.sliderLeft(0), g.sliderTop, g.sliderWidth(0), g.sliderHeight);
        size(volume.root, g.sliderLeft(1), g.sliderTop, g.sliderWidth(1), g.sliderHeight);
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override protected void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        android.app.Dialog picker = tilePicker;
        if (picker != null) post(() -> {
            if (tilePicker == picker) closeTilePicker();
        });
        MiStepScanner.closeAfterConfiguration();
        applyTitleStyle();
        volume.refreshAppearance();
        if (brightness != null) brightness.refreshAppearance();
        // 旋转后按新的可用方向重新判定合并模式，避免竖屏平板沿用横屏并排。
        boolean next = ControlCenterGeometry.combined(DeviceProfile.isTablet(context),
                configuration.screenWidthDp, configuration.screenHeightDp);
        if (next == combined) return;
        combined = next;
        requestLayout();
        renderPages();
        finishPage();
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        cancelPageAnimation();
        pageOffset = page * pageSpan();
        renderPages();
    }

    private void renderPages() {
        firstPage.setTranslationX(combined ? 0f : -pageOffset);
        musicPage.setTranslationX(combined ? 0f : pageSpan() - pageOffset);
    }

    private float pageSpan() {
        return ControlCenterPages.span(getWidth(), dp(12));
    }

    private void cancelPageAnimation() {
        ValueAnimator old = pageAnimator;
        pageAnimator = null;
        if (old != null) old.cancel();
    }

    private void finishPage() {
        firstPage.setVisibility(combined || page == 0 ? View.VISIBLE : View.INVISIBLE);
        musicPage.setVisibility(combined || page == 1 ? View.VISIBLE : View.INVISIBLE);
        firstPage.setImportantForAccessibility(combined || page == 0 ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        musicPage.setImportantForAccessibility(combined || page == 1 ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        musicPage.setActive(isShown() && (combined || page == 1));
        syncNativeBindings();
        setContentDescription(combined ? "控制中心与音乐控件"
                : page == 0 ? "控制中心第1页，左右滑动切换音乐控件" : "原生音乐第2页，左右滑动返回控制中心");
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (musicPage != null) finishPage();
    }

    private void settlePage(int target) {
        if (target != 0) MiStepScanner.closeImmediately();
        cancelPageAnimation();
        page = Math.max(0, Math.min(1, target));
        firstPage.setVisibility(View.VISIBLE);
        musicPage.setVisibility(View.VISIBLE);
        if (page == 1) musicPage.setActive(true);
        ValueAnimator next = ValueAnimator.ofFloat(pageOffset, page * pageSpan());
        pageAnimator = next;
        next.setDuration(200);
        next.setInterpolator(new DecelerateInterpolator());
        next.addUpdateListener(value -> { pageOffset = (float) value.getAnimatedValue(); renderPages(); });
        next.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (pageAnimator != animation) return;
                pageAnimator = null;
                finishPage();
            }
        });
        next.start();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (combined) return super.dispatchTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            cancelPageAnimation();
            pageOffset = page * pageSpan();
            renderPages(); finishPage();
            pages.begin(event.getX(), event.getY(), page, getWidth(), dp(12), ViewConfiguration.get(context).getScaledTouchSlop(),
                    page == 1 ? musicPage.ownsHorizontalGesture(event.getX(), event.getY())
                            : ownsSliderGesture(event.getX(), event.getY()));
            if (pageVelocity != null) pageVelocity.recycle();
            pageVelocity = VelocityTracker.obtain();
        }
        if (pageVelocity != null) pageVelocity.addMovement(event);
        try { return super.dispatchTouchEvent(event); }
        finally {
            if ((event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL)
                    && pageVelocity != null) { pageVelocity.recycle(); pageVelocity = null; }
        }
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (combined) return false;
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            if (event.getPointerCount() > 1 && !pages.dragging) pages.blocked = true;
            pages.move(event.getX(), event.getY());
            return pages.dragging;
        }
        return false;
    }

    @Override public void requestDisallowInterceptTouchEvent(boolean disallow) {
        if (combined) { super.requestDisallowInterceptTouchEvent(disallow); return; }
        if (!disallow || pages.blocked || pages.vertical) super.requestDisallowInterceptTouchEvent(disallow);
    }

    private boolean ownsSliderGesture(float x, float y) {
        return volume.owns(x, y) || brightness != null && brightness.owns(x, y);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (combined) return super.onTouchEvent(event);
        if (event.getPointerCount() > 1 && pages.dragging) {
            pages.dragging = false; pages.blocked = true;
            settlePage(page);
            return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            boolean wasVisible = musicPage.getVisibility() == View.VISIBLE;
            pageOffset = pages.move(event.getX(), event.getY());
            if (pages.dragging) {
                firstPage.setVisibility(View.VISIBLE); musicPage.setVisibility(View.VISIBLE);
                if (!wasVisible) musicPage.setActive(true);
                renderPages();
            }
        } else if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            if (pages.dragging) {
                float speed = 0;
                if (pageVelocity != null) { pageVelocity.computeCurrentVelocity(1000); speed = pageVelocity.getXVelocity(); }
                settlePage(pages.finish(event.getX(), speed, dp(600), event.getActionMasked() == MotionEvent.ACTION_CANCEL));
            }
        }
        return true;
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setScrollable(!combined);
        if (combined) return;
        if(page<1)info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        if(page>0)info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
    }

    @Override public boolean performAccessibilityAction(int action, Bundle args) {
        if (combined) return super.performAccessibilityAction(action, args);
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD && page < 1) { settlePage(page+1); return true; }
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD && page > 0) { settlePage(page-1); return true; }
        return super.performAccessibilityAction(action, args);
    }
    private void sizeTitle(View view, int left, int width, int height, boolean keepLeft) {
        int right = left + width;
        for (Rect hole : cutouts) {
            if (hole.top >= height || hole.bottom <= 0 || hole.left >= right || hole.right <= left)
                continue;
            if (keepLeft) right = Math.max(left, hole.left - dp(3));
            else left = Math.min(right, hole.right + dp(3));
        }
        size(view, left, 0, right - left, height);
    }

    private void size(View view, int x, int y, int width, int height) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) view.getLayoutParams();
        lp.width = width;
        lp.height = height;
        lp.leftMargin = x;
        lp.topMargin = y;
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        finishPage();
        if (Build.VERSION.SDK_INT != 33) startObservingControls();
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (Build.VERSION.SDK_INT != 33) return;
        // Legacy TaskViews stay attached when the workspace is hidden.
        main.removeCallbacks(observeVisibleControls);
        if (visible) {
            if (!listening) main.post(observeVisibleControls);
        } else stopObservingControls();
    }

    private void startObservingControls() {
        if (listening) return;
        listening = true;
        syncNativeBindings();
        for (int i = 0; i < NETWORK_SPECS.length; i++) {
            MiStepOs4Controls.Tile cell = networkTiles[i];
            releases.add(MiStepSystemActions.observeQuickSetting(NETWORK_SPECS[i], state -> {
                if (listening) cell.setControlState(state);
            }));
        }
        releases.add(MiStepSystemActions.observeDnd(context, state -> {
            if (listening) dndTile.setControlState(state);
        }));
        releases.add(MiStepSystemActions.observeQuickSetting("rotation", state -> {
            if (listening) rotationTile.setControlState(state);
        }));
        try {
            context.registerReceiver(volumeReceiver, new IntentFilter("android.media.VOLUME_CHANGED_ACTION"), Context.RECEIVER_EXPORTED);
            releases.add(() -> context.unregisterReceiver(volumeReceiver));
        } catch (Throwable e) { MiStepOs4Controls.failed("volume observer", e); }
        try {
            ContentResolver settings = context.getContentResolver();
            releases.add(() -> settings.unregisterContentObserver(brightnessObserver));
            for (String setting : new String[]{Settings.System.SCREEN_BRIGHTNESS,
                    Settings.System.SCREEN_BRIGHTNESS_MODE, "screen_brightness_float",
                    "screen_auto_brightness_adj"})
                settings.registerContentObserver(Settings.System.getUriFor(setting), false, brightnessObserver);
        } catch (Throwable e) { MiStepOs4Controls.failed("brightness observer", e); }
        try {
            DisplayManager displays = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            // API36 separates public display events from private brightness events.
            java.lang.reflect.Field privateBrightness = XposedHelpers.findFieldIfExists(
                    DisplayManager.class, "PRIVATE_EVENT_TYPE_DISPLAY_BRIGHTNESS");
            if (privateBrightness != null)
                XposedHelpers.callMethod(displays, "registerDisplayListener", brightnessDisplayListener,
                        main, 0L, privateBrightness.getLong(null));
            else XposedHelpers.callMethod(displays, "registerDisplayListener", brightnessDisplayListener, main, 32L);
            releases.add(() -> displays.unregisterDisplayListener(brightnessDisplayListener));
        } catch (Throwable e) { MiStepOs4Controls.failed("brightness display observer", e); }
        try {
            networks = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            networks.registerNetworkCallback(new NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .addTransportType(NetworkCapabilities.TRANSPORT_VPN).build(), vpnCallback, main);
            releases.add(() -> networks.unregisterNetworkCallback(vpnCallback));
        } catch (Throwable e) { MiStepOs4Controls.failed("vpn observer", e); }
        refreshVpn(); refreshValues();
        if (Build.VERSION.SDK_INT != 33)
            de.robv.android.xposed.XposedBridge.log("[Mi Step] OS4 top controls attached model=" + deviceName()
                    + " volume=" + (volume == null ? "none" : volume.slider.getClass().getName())
                    + " brightness=" + (brightness == null ? "none" : brightness.slider.getClass().getName()));
    }
    @Override protected void onDetachedFromWindow() {
        closeTilePicker();
        cancelPageAnimation();
        if (pageVelocity != null) { pageVelocity.recycle(); pageVelocity = null; }
        pageOffset = page * pageSpan();
        musicPage.setActive(false);
        main.removeCallbacks(observeVisibleControls);
        stopObservingControls();
        super.onDetachedFromWindow();
    }

    private void stopObservingControls() {
        if (!listening) return;
        listening = false;
        closeNativeBindings();
        for (Runnable release : releases) try { release.run(); } catch (Throwable e) { MiStepOs4Controls.failed("release", e); }
        releases.clear();
        if (brightnessTracking) finishBrightnessGesture();
        volumeTracking = brightnessCommitPending = false;
        brightnessRevision++;
        main.removeCallbacks(brightnessSettled);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) { refreshValues(); refreshVpn(); }
    }
    private void refreshVpn() {
        if (!listening) return;
        boolean active = false;
        try {
            if (networks != null) for (Network network : networks.getAllNetworks()) {
                NetworkCapabilities capabilities = networks.getNetworkCapabilities(network);
                if (capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) { active = true; break; }
            }
            vpnTile.setControlState(active ? 2 : 1);
        } catch (Throwable e) { MiStepOs4Controls.failed("vpn state", e); }
    }

    private void refreshValues() {
        updating = true;
        try {
            if (volume != null && audio != null && !volumeTracking) {
                int value = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
                volume.slider.setProgress(value);
                volume.showValue();
            }
        } catch (Throwable e) { MiStepOs4Controls.failed("refresh", e); }
        finally { updating = false; }
        refreshBrightness();
    }

    private void refreshBrightness() {
        if (!listening || brightness == null || brightnessTracking || brightnessCommitPending) return;
        if (brightnessReadQueued) {
            brightnessReadAgain = true;
            return;
        }
        int revision = brightnessRevision;
        brightnessReadQueued = true;
        brightnessReadAgain = false;
        MiStepBrightness.execute(() -> {
            int progress = -1;
            try { progress = brightnessControl.progress(); }
            catch (Throwable error) { MiStepOs4Controls.failed("read brightness", error); }
            int result = progress;
            main.post(() -> {
                brightnessReadQueued = false;
                if (revision == brightnessRevision && listening && result >= 0) {
                    brightness.slider.setProgress(result);
                    brightness.showValue();
                }
                if (brightnessReadAgain || revision != brightnessRevision) refreshBrightness();
            });
        });
    }

    private void finishBrightnessGesture() {
        brightnessTracking = false;
        if (brightnessChanged) setBrightness(brightness.slider.getProgress(), false);
        else refreshBrightness();
        brightnessChanged = false;
    }

    private void setBrightness(int value, boolean tracking) {
        int revision = ++brightnessRevision;
        if (!tracking) {
            brightnessCommitPending = true;
            main.removeCallbacks(brightnessSettled);
        }
        MiStepBrightness.execute(() -> {
            try { brightnessControl.write(value, tracking); }
            catch (Throwable error) { MiStepOs4Controls.failed("write brightness", error); }
            if (!tracking) main.post(() -> {
                if (!listening || revision != brightnessRevision) return;
                // A display event can arrive before the service applies the final value.
                main.postDelayed(brightnessSettled, 180);
            });
        });
    }
    private String deviceName() {
        try {
            Class<?> properties = Class.forName("android.os.SystemProperties");
            for (String property : new String[]{"ro.product.marketname", "ro.product.vendor.marketname", "ro.product.system.marketname"}) {
                String name = (String) XposedHelpers.callStaticMethod(properties, "get", property, "");
                if (name != null && !name.trim().isEmpty()) return name.trim();
            }
        } catch (Throwable ignored) {}
        return Build.MODEL;
    }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
