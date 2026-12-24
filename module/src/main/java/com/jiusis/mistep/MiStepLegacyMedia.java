package com.jiusis.mistep;

import android.view.View;
import android.view.ViewGroup;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** Native panel before OS3, with independent models and host dimensions. */
final class MiStepLegacyMedia {
    private static final String MEDIA = "com.android.systemui.media.";
    private static final String UI = MEDIA + "controls.ui.";
    private static final String PANEL = "com.android.systemui.statusbar.notification.mediacontrol.MiuiMediaControlPanel";
    private static final String MIUI_SCROLL =
            "com.android.systemui.statusbar.notification.mediacontrol.MiuiMediaCarouselScrollHandler";
    private static final ThreadLocal<Boolean> creating = new ThreadLocal<>();
    private static final Set<Object> owned = Collections.newSetFromMap(new IdentityHashMap<>());
    private static volatile Object[] arguments;
    private static Class<?> panelType, playerData;
    private static boolean oldMediaPackage;
    private static volatile int viewIndex = -1, seekIndex = -1, carouselIndex = -1;

    static void install(ClassLoader loader, Runnable changed) {
        panelType = XposedHelpers.findClass(PANEL, loader);
        playerData = resolveUiClass(loader, "controller", "MediaPlayerData");
        oldMediaPackage = playerData.getName().equals(MEDIA + "MediaPlayerData");
        Class<?> carousel = resolveUiClass(loader, "controller", "MediaCarouselController");
        Class<?> scroll = resolveScrollClass(loader);
        XposedBridge.hookAllConstructors(panelType, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (p.hasThrowable() || Boolean.TRUE.equals(creating.get())) return;
                // 参数个数与顺序随 ROM/OTA 变化，按类型定位媒体视图、进度模型与轮播控制器。
                int view = MediaConstructorArgs.indexOfClassLike(p.args, "MediaViewController");
                int seek = MediaConstructorArgs.indexOfClassLike(p.args, "SeekBarViewModel");
                int carousel = MediaConstructorArgs.indexOfField(p.args, "mediaCarouselScrollHandler");
                if (view < 0 || seek < 0 || carousel < 0) return;
                viewIndex = view;
                seekIndex = seek;
                carouselIndex = carousel;
                arguments = p.args.clone();
            }
        });
        XC_MethodHook update = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (!p.hasThrowable() && !owned.contains(p.thisObject)) changed.run();
            }
        };
        XposedBridge.hookAllMethods(panelType, "bindPlayer", update);
        for (String method : new String[] { "addMediaPlayer", "removeMediaPlayer" })
            XposedBridge.hookAllMethods(playerData, method, update);
        if (XposedBridge.hookAllMethods(carousel, "updatePlayers", update).isEmpty())
            XposedBridge.hookAllMethods(carousel, "access$updatePlayers", update);
        if (scroll != null) XposedBridge.hookAllMethods(scroll, "updatePlayerVisibilities", update);
    }

    static Class<?> resolveScrollClass(ClassLoader loader) {
        // MIUI 14 与 OS1 把轮播监听器放在 statusbar 包，不能用 media 包名硬查。
        String[] candidates = {
                UI + "view.MediaCarouselScrollHandler",
                UI + "MediaCarouselScrollHandler",
                MEDIA + "MediaCarouselScrollHandler",
                MIUI_SCROLL
        };
        for (String name : candidates) {
            Class<?> type = XposedHelpers.findClassIfExists(name, loader);
            if (type != null && ShellCompat.hasMethod(type, "updatePlayerVisibilities", 0))
                return type;
        }
        return null;
    }

    static Class<?> resolveUiClass(ClassLoader loader, String subpackage, String name) {
        // OS2 拆分 controller/view，OS1 Android 14 保留 ui，Android 13 直接放在 media。
        Class<?> type = XposedHelpers.findClassIfExists(UI + subpackage + "." + name, loader);
        if (type == null) type = XposedHelpers.findClassIfExists(UI + name, loader);
        return type == null ? XposedHelpers.findClass(MEDIA + name, loader) : type;
    }

    static boolean usesOldMediaPackage() {
        return oldMediaPackage;
    }

    static Object[] selected() {
        Object[] args = arguments;
        if (args == null || carouselIndex < 0 || carouselIndex >= args.length) return null;
        Object handler = XposedHelpers.getObjectField(args[carouselIndex], "mediaCarouselScrollHandler");
        int index = XposedHelpers.getIntField(handler, "visibleMediaIndex");
        if (oldMediaPackage) return selectVisibleChild(handler, index);
        Object visible = XposedHelpers.getStaticObjectField(playerData, "visibleMediaPlayers");
        Object players = XposedHelpers.getStaticObjectField(playerData, "mediaPlayers");
        if (!(visible instanceof Map) || !(players instanceof Map)) return null;
        ArrayList<?> order = new ArrayList<>(((Map<?, ?>) visible).values());
        if (index < 0 || index >= order.size()) return null;
        Object key = order.get(index);
        Object original = ((Map<?, ?>) players).get(key);
        if (original == null || !panelType.isInstance(original) || owned.contains(original)) return null;
        Object data = XposedHelpers.getObjectField(original, "mMediaData");
        Object name = XposedHelpers.getObjectField(key, "key");
        return data == null || !(name instanceof String) ? null : new Object[] { data, name };
    }

    private static Object[] selectVisibleChild(Object handler, int index) {
        // 原生按子 View 顺序更新可见性。播放状态变化时，排序表可以先于子 View 更新。
        ViewGroup content = (ViewGroup) XposedHelpers.getObjectField(handler, "mediaContent");
        if (content == null || index < 0 || index >= content.getChildCount()) return null;
        View visible = content.getChildAt(index);
        if (visible == null) return null;
        Object dataByKey = XposedHelpers.getStaticObjectField(playerData, "mediaData");
        Object panelBySortKey = XposedHelpers.getStaticObjectField(playerData, "mediaPlayers");
        if (!(dataByKey instanceof Map<?, ?> mediaData) || !(panelBySortKey instanceof Map<?, ?> players))
            return null;
        Object[] selected = null;
        for (Map.Entry<?, ?> entry : mediaData.entrySet()) {
            if (!(entry.getKey() instanceof String key) || entry.getValue() == null) continue;
            Object panel = players.get(entry.getValue());
            if (!panelType.isInstance(panel) || owned.contains(panel)) continue;
            Object holder = XposedHelpers.getObjectField(panel, "mMediaViewHolder");
            if (holder == null || XposedHelpers.getObjectField(holder, "player") != visible) continue;
            Object data = XposedHelpers.getObjectField(panel, "mMediaData");
            if (data == null || selected != null) return null;
            selected = new Object[] { data, key };
        }
        return selected;
    }

    static Object create() {
        Object[] source = arguments;
        if (source == null || viewIndex < 0 || seekIndex < 0 || viewIndex >= source.length
                || seekIndex >= source.length)
            throw new IllegalStateException("Legacy native media factory not ready");
        Object[] args = source.clone();
        Object sharedSeek = args[seekIndex], sharedView = args[viewIndex];
        Object executor = XposedHelpers.getObjectField(sharedSeek, "bgExecutor");
        Object seek = oldMediaPackage ? XposedHelpers.newInstance(sharedSeek.getClass(), executor)
                : XposedHelpers.newInstance(sharedSeek.getClass(), executor,
                        XposedHelpers.getObjectField(sharedSeek, "falsingManager"));
        ClassLoader loader = sharedView.getClass().getClassLoader();
        Object manager = XposedHelpers.newInstance(resolveUiClass(loader, "controller", "MediaHostStatesManager"));
        Object view = null;
        boolean completed = false;
        try {
            view = createViewController(sharedView, manager, seek);
            Class<?> callback = XposedHelpers.findClass("kotlin.jvm.functions.Function0", loader);
            Object unit = XposedHelpers.getStaticObjectField(XposedHelpers.findClass("kotlin.Unit", loader), "INSTANCE");
            XposedHelpers.setObjectField(view, "sizeChangedListener", Proxy.newProxyInstance(loader,
                    new Class<?>[] {callback}, (proxy, method, values) -> {
                        if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                        if ("equals".equals(method.getName())) return values != null && values[0] == proxy;
                        if ("toString".equals(method.getName())) return "MiStepMediaSize";
                        return unit;
                    }));
            args[viewIndex] = view;
            args[seekIndex] = seek;
            creating.set(true);
            Object panel = XposedHelpers.newInstance(panelType, args);
            owned.add(panel);
            completed = true;
            return panel;
        } finally {
            creating.remove();
            if (!completed && view != null) destroyView(view);
        }
    }

    /**
     * 重建独立的 MediaViewController：先按构造函数参数类型表从共享实例自动映射字段，
     * 映射不完整时退回已知的 OS2 字段顺序，保证两种 ROM 都能构造。
     */
    private static Object createViewController(Object shared, Object manager, Object seek) {
        if (oldMediaPackage) {
            // Android 13 的进度模型由 panel 持有，视图控制器只需要独立的尺寸状态。
            return XposedHelpers.newInstance(shared.getClass(),
                    XposedHelpers.getObjectField(shared, "context"),
                    XposedHelpers.getObjectField(shared, "configurationController"), manager,
                    XposedHelpers.getObjectField(shared, "logger"));
        }
        Object[] mapped = MediaConstructorArgs.mapConstructorArgs(shared.getClass(), shared);
        if (mapped != null) {
            int mappedManager = MediaConstructorArgs.indexOfClass(mapped, "MediaHostStatesManager");
            int mappedSeek = MediaConstructorArgs.indexOfClass(mapped, "SeekBarViewModel");
            if (mappedManager >= 0 && (mappedSeek >= 0 || compactView(shared))) {
                mapped[mappedManager] = manager;
                if (mappedSeek >= 0) mapped[mappedSeek] = seek;
                return XposedHelpers.newInstance(shared.getClass(), mapped);
            }
        }
        return XposedHelpers.newInstance(shared.getClass(),
                XposedHelpers.getObjectField(shared, "context"),
                XposedHelpers.getObjectField(shared, "configurationController"), manager,
                XposedHelpers.getObjectField(shared, "logger"), seek,
                XposedHelpers.getObjectField(shared, "mainExecutor"),
                XposedHelpers.getObjectField(shared, "mediaFlags"),
                XposedHelpers.getObjectField(shared, "globalSettings"));
    }

    private static boolean compactView(Object view) {
        return ShellCompat.hasMethod(view.getClass(), "setCurrentState",
                float.class, int.class, int.class, boolean.class);
    }

    @SuppressWarnings("unchecked")
    static void measure(Object panel, int width) {
        if (!owned.contains(panel)) throw new IllegalStateException("Unowned media panel");
        Object view = XposedHelpers.getObjectField(panel, "mMediaViewController");
        ClassLoader loader = view.getClass().getClassLoader();
        Object manager = XposedHelpers.getObjectField(view, "mediaHostStatesManager");
        Map<Object, Object> states = (Map<Object, Object>) XposedHelpers.getObjectField(manager, "mediaHostStates");
        Object state = states.get(0);
        if (state == null) {
            state = XposedHelpers.newInstance(resolveUiClass(loader, "view", "MediaHost$MediaHostStateHolder"));
            XposedHelpers.callMethod(state, "setExpansion", 1f);
            XposedHelpers.setBooleanField(state, "visible", true);
            if (!oldMediaPackage) XposedHelpers.setFloatField(state, "squishFraction", 1f);
            states.put(0, state);
        }
        Object input = XposedHelpers.newInstance(XposedHelpers.findClass(
                "com.android.systemui.util.animation.MeasurementInput", loader),
                View.MeasureSpec.makeMeasureSpec(Math.max(1, width), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        if (oldMediaPackage) {
            XposedHelpers.callMethod(state, "setMeasurementInput", input);
            XposedHelpers.callMethod(manager, "updateCarouselDimensions", 0, state);
            XposedHelpers.callMethod(view, "setCurrentState", 0, 0, 1f, true);
        } else if (compactView(view)) {
            // OS1 将测量输入直接存到 holder，并单独更新轮播尺寸。
            XposedHelpers.setObjectField(state, "measurementInput", input);
            XposedHelpers.callMethod(manager, "updateCarouselDimensions", 0, state);
            XposedHelpers.callMethod(view, "setCurrentState", 1f, 0, 0, true);
        } else {
            XposedHelpers.callMethod(state, "setMeasurementInput", input);
            XposedHelpers.callMethod(view, "setCurrentState", 0, 0, 1f, true, false);
        }
    }

    static void release(Object panel) {
        if (panel == null || !owned.remove(panel)) return;
        Object view = XposedHelpers.getObjectField(panel, "mMediaViewController");
        if (!compactView(view)) {
            XposedHelpers.callMethod(panel, "onDestroy");
            return;
        }
        // OS1 将销毁内联到轮播移除方法中。这里只移除独立卡片的观察者。
        try {
            Object seek = XposedHelpers.getObjectField(panel, "mSeekBarViewModel");
            Object observer = XposedHelpers.getObjectField(panel, "mSeekBarObserver");
            if (observer != null)
                XposedHelpers.callMethod(XposedHelpers.getObjectField(seek, "_progress"), "removeObserver", observer);
            Class<?> cleanup = XposedHelpers.findClass(seek.getClass().getName() + "$onDestroy$1",
                    seek.getClass().getClassLoader());
            ((java.util.concurrent.Executor) XposedHelpers.getObjectField(seek, "bgExecutor"))
                    .execute((Runnable) XposedHelpers.newInstance(cleanup, seek, 0));
        } finally {
            try {
                destroyView(view);
            } finally {
                releaseTransferView(panel);
            }
        }
    }

    private static void destroyView(Object view) {
        if (!compactView(view)) {
            XposedHelpers.callMethod(view, "onDestroy");
            return;
        }
        Object manager = XposedHelpers.getObjectField(view, "mediaHostStatesManager");
        ((Set<?>) XposedHelpers.getObjectField(manager, "controllers")).remove(view);
        XposedHelpers.callMethod(XposedHelpers.getObjectField(view, "configurationController"),
                "removeCallback", XposedHelpers.getObjectField(view, "configurationListener"));
    }

    private static void releaseTransferView(Object panel) {
        Object holder = XposedHelpers.getObjectField(panel, "mMediaViewHolder");
        if (holder == null) return;
        Object transfer = XposedHelpers.getObjectField(panel, "mMediaTransferManager");
        var views = (java.util.List<?>) XposedHelpers.getObjectField(transfer, "mViews");
        if (!views.remove(XposedHelpers.getObjectField(holder, "seamlessIcon")) || !views.isEmpty()) return;
        // 只有移除本卡片且没有其它消费者时，才按原生轮播的规则注销共享回调。
        ClassLoader loader = panel.getClass().getClassLoader();
        Class<?> dependency = XposedHelpers.findClass("com.android.systemui.Dependency", loader);
        Object bluetooth = XposedHelpers.callStaticMethod(dependency, "get", XposedHelpers.findClass(
                "com.android.settingslib.bluetooth.LocalBluetoothManager", loader));
        Object eventManager = XposedHelpers.getObjectField(bluetooth, "mEventManager");
        ((java.util.List<?>) XposedHelpers.getObjectField(eventManager, "mCallbacks")).remove(transfer);
        Object miPlay = XposedHelpers.callStaticMethod(dependency, "get", XposedHelpers.findClass(
                "com.android.systemui.controlcenter.phone.controls.MiPlayPluginManager", loader));
        Object plugin = XposedHelpers.getObjectField(miPlay, "mMiPlayPlugin");
        if (plugin != null) {
            ((java.util.Collection<?>) XposedHelpers.getObjectField(miPlay, "mCastingCallbacks")).remove(transfer);
            XposedHelpers.callMethod(plugin, "unregisterCastingCallback", transfer);
        }
        Object local = XposedHelpers.getObjectField(transfer, "mLocalMediaManager");
        ((java.util.List<?>) XposedHelpers.getObjectField(local, "mCallbacks"))
                .remove(XposedHelpers.getObjectField(transfer, "mMediaDeviceCallback"));
        XposedHelpers.callMethod(XposedHelpers.getObjectField(transfer, "mMediaRouter"),
                "removeCallback", XposedHelpers.getObjectField(transfer, "mMediaCallback"));
    }

    static void measurePlaceholder(View root, int width) {
        try {
            android.content.Context context = root.getContext();
            ClassLoader loader = context.getClassLoader();
            Object constraints = XposedHelpers.newInstance(XposedHelpers.findClass(
                    "androidx.constraintlayout.widget.ConstraintSet", loader));
            int xml = context.getResources().getIdentifier("media_session_expanded", "xml", "com.android.systemui");
            if (xml == 0) throw new IllegalStateException("Legacy media constraints unavailable");
            ShellCompat.loadConstraints(constraints, context, xml);
            configurePlaceholderVisibility(root, constraints);
            Object input = XposedHelpers.newInstance(XposedHelpers.findClass(
                    "com.android.systemui.util.animation.MeasurementInput", loader),
                    View.MeasureSpec.makeMeasureSpec(Math.max(1, width), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            Object state = XposedHelpers.newInstance(XposedHelpers.findClass(
                    "com.android.systemui.util.animation.TransitionViewState", loader));
            // 第一次显示及宽度不变的重测均须进入原生约束测量，不能沿用旧的空状态。
            root.forceLayout();
            applyPlaceholderState(root, input, constraints, state);
        } catch (Throwable failure) {
            // MIUI 14 某些固件的 ConstraintSet/TransitionLayout 状态机不完整：直接按宽度
            // 测量已 inflate 的原生骨架，保住完整空态；只有这一步也失败才由调用方退回纯文字。
            MiStepOs4Controls.failed("native music legacy placeholder measure fallback", failure);
            root.forceLayout();
            root.measure(View.MeasureSpec.makeMeasureSpec(Math.max(1, width), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        }
    }

    private static void configurePlaceholderVisibility(View root, Object constraints) {
        boolean hasSetter = ShellCompat.hasMethod(constraints.getClass(),
                "setVisibility", int.class, int.class);
        for (String name : new String[] {"header_title", "header_artist", "media_progress_bar",
                "media_elapsed_time", "media_total_time", "action0", "action1", "action2", "action3"}) {
            int id = root.getResources().getIdentifier(name, "id", "com.android.systemui");
            if (id != 0) setPlaceholderVisibility(constraints, hasSetter, id, View.VISIBLE);
        }
        // 旧原生菜单以 merge 加载。正常隐藏由媒体控制器完成，空卡没有绑定控制器。
        for (String name : new String[] {"remove_text", "settings", "dismiss", "cancel"}) {
            int id = root.getResources().getIdentifier(name, "id", "com.android.systemui");
            View child = id == 0 ? null : root.findViewById(id);
            if (child == null) continue;
            child.setVisibility(View.GONE);
            setPlaceholderVisibility(constraints, hasSetter, id, View.GONE);
        }
        int backgroundId = root.getResources().getIdentifier("media_bg", "id", "com.android.systemui");
        View background = backgroundId == 0 ? null : root.findViewById(backgroundId);
        // 部分固件在背景的 onDraw 读取全局媒体面板。首个会话前面板为空，会中断整张空卡的绘制。
        if (background != null && XposedHelpers.findClassIfExists(
                "com.modcollection.mediaartview.MediaArtViewController",
                root.getClass().getClassLoader()) != null) {
            background.setVisibility(View.GONE);
            setPlaceholderVisibility(constraints, hasSetter, backgroundId, View.GONE);
        }
    }

    private static void setPlaceholderVisibility(Object constraints, boolean hasSetter, int id, int visibility) {
        if (hasSetter) {
            XposedHelpers.callMethod(constraints, "setVisibility", id, visibility);
            return;
        }
        // 澎湃 OS 1 裁掉了 setter，原生测量仍读取同一个 PropertySet。
        Object constraint = XposedHelpers.callMethod(constraints, "get", id);
        Object propertySet = XposedHelpers.getObjectField(constraint, "propertySet");
        XposedHelpers.setIntField(propertySet, "visibility", visibility);
    }

    static void preparePlaceholderProgress(Object holder, Object progress) {
        if (progress == null) return;
        Class<?> type = progress.getClass();
        String name = type.getName();
        if (!name.equals(UI + "SquigglyProgress") && !name.equals(MEDIA + "SquigglyProgress")) return;
        if (hasPositiveWaveLength(progress)) return;
        // 空卡不绑定媒体会话。先走原生 observer 构造器初始化波形，但不订阅进度。
        Class<?> holderType = holder.getClass();
        Class<?> observer = XposedHelpers.findClass(holderType.getPackage().getName()
                + ".SeekBarObserver", holderType.getClassLoader());
        XposedHelpers.newInstance(observer, holder);
        if (!hasPositiveWaveLength(progress))
            throw new IllegalStateException("Legacy media wave length unavailable");
    }

    private static boolean hasPositiveWaveLength(Object progress) {
        float length = XposedHelpers.getFloatField(progress, "waveLength");
        return Float.isFinite(length) && length > 0f;
    }

    private static void applyPlaceholderState(Object root, Object input, Object constraints, Object state) {
        Object measured = XposedHelpers.callMethod(root, "calculateViewState", input, constraints, state);
        if (measured == null) measured = state;
        XposedHelpers.callMethod(root, "setMeasureState", measured);
        XposedHelpers.callMethod(root, "setState", measured);
    }

    private MiStepLegacyMedia() {}
}
