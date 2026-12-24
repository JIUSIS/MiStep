package com.jiusis.mistep;

import android.view.View;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.UserHandle;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** User initiated actions through the loaded SystemUI quick settings implementation. */
final class MiStepSystemActions {
    private static final String HOST =
            "com.android.systemui.qs.pipeline.domain.adapter.MiuiQSHostAdapter";
    /** OS2/3 没有 `dnd` 快捷开关，勿扰改由 system_server 侧的 NotificationManager 执行。 */
    static final String DND_ACTION = "com.jiusis.mistep.SET_DND";
    private static final String FLASHLIGHT =
            "com.android.systemui.controlcenter.policy.MiuiFlashlightControllerImpl";
    private static final String FLASHLIGHT_MIUI14 =
            "com.android.systemui.statusbar.policy.MiuiFlashlightControllerImpl";
    private static final String OEM_RECORD_SPEC =
            "custom(com.miui.screenrecorder/.service.QuickService)";
    private static final String QS_PLUGIN = "miui.systemui.plugin";
    private static final String TILE_SERVICE_PERMISSION = "android.permission.BIND_QUICK_SETTINGS_TILE";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, Object> ownedTiles = new HashMap<>();
    private static final Map<String, Long> lastRequests = new HashMap<>();
    private static volatile WeakReference<Object> host = new WeakReference<>(null);
    private static volatile WeakReference<Object> flashlight = new WeakReference<>(null);
    private static boolean installed;
    private static boolean receiverRegistered;
    private static int logsRemaining = 6;
    private static PendingRecord pendingRecord;

    /** Call at package load, before SystemUI constructs its Dagger graph. */
    static synchronized void install(ClassLoader loader) {
        if (installed) return;
        installed = true;
        try {
            Class<?> type = hostType(loader);
            XposedBridge.hookAllConstructors(type, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!param.hasThrowable()) host = new WeakReference<>(param.thisObject);
                }
            });
        } catch (Throwable error) {
            logFailure("install", error);
        }
        try {
            // MIUI 14 的控制器仍在状态栏策略包，两代接口均由原生控制器执行。
            Class<?> type = XposedHelpers.findClassIfExists(FLASHLIGHT, loader);
            if (type == null) type = XposedHelpers.findClassIfExists(FLASHLIGHT_MIUI14, loader);
            if (type == null) return;
            XposedBridge.hookAllConstructors(type, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!param.hasThrowable()) flashlight = new WeakReference<>(param.thisObject);
                }
            });
        } catch (Throwable error) {
            logFailure("flashlight install", error);
        }
    }

    private static Class<?> hostType(ClassLoader loader) {
        for (String name : new String[] { HOST, "com.android.systemui.qs.QSHostAdapter",
                "com.android.systemui.qs.QSTileHost" }) {
            Class<?> type = XposedHelpers.findClassIfExists(name, loader);
            if (type == null) continue;
            try {
                if (Collection.class.isAssignableFrom(type.getMethod("getTiles").getReturnType())
                        && type.getMethod("createTile", String.class).getReturnType() != void.class)
                    return type;
            } catch (NoSuchMethodException ignored) {}
        }
        throw new IllegalStateException("OEM quick settings host unavailable");
    }

    /** Context registration belongs to SystemUIService.onCreate; install still runs early. */
    static void start(Context context, ClassLoader loader) {
        install(loader);
        if (context == null) return;
        MAIN.post(() -> {
            if (receiverRegistered) return;
            try {
                IntentFilter filter = new IntentFilter("android.intent.action.USER_SWITCHED");
                context.registerReceiver(new BroadcastReceiver() {
                    @Override public void onReceive(Context ignored, Intent intent) {
                        if (pendingRecord != null) pendingRecord.finish(false);
                        clearOwnedTiles();
                        lastRequests.clear();
                    }
                }, filter);
                receiverRegistered = true;
            } catch (Throwable error) {
                logFailure("user receiver", error);
            }
        });
    }

    static void toggleTorch(Context context) {
        request(context, "flashlight", "手电筒", MiStepSystemActions::toggleRealTorch);
    }

    private static void toggleRealTorch() {
        if (android.app.ActivityManager.isUserAMonkey()) return;
        Object controller = flashlight.get();
        if (controller == null) {
            // The existing tile is also a verified reference to the same OEM controller.
            // Do not use its mState: an unlistened tile can retain the value from boot.
            controller = XposedHelpers.getObjectField(requireTile("flashlight"), "mFlashlightController");
            if (controller == null) throw new IllegalStateException("flashlight controller unavailable");
            flashlight = new WeakReference<>(controller);
        }
        boolean enabled = Boolean.TRUE.equals(XposedHelpers.callMethod(controller, "isEnabled"));
        if (!enabled && !Boolean.TRUE.equals(XposedHelpers.callMethod(controller, "isAvailable"))) {
            throw new IllegalStateException("system reports flashlight unavailable");
        }
        // The OEM controller owns battery/temperature/camera policy and its serial executor.
        XposedHelpers.callMethod(controller, "setFlashlight", !enabled);
    }

    static void takeScreenshot(Context context) {
        request(context, "screenshot", "截图", () -> clickTile("screenshot"));
    }

    static void toggleQuickSetting(Context context, String spec) {
        String label = quickSettingLabel(spec);
        request(context, spec, label, () -> clickTile(spec));
    }

    record NativeChoice(String spec, String label, boolean needsSystemAdd) {}

    record NativeState(String label, int state, Drawable icon, boolean toggle) {}

    /** The ROM supplies its own list of stock shortcuts, including unpinned ones. */
    private static Set<String> stockSpecs(Context context, Object currentHost) {
        Set<String> specs = new LinkedHashSet<>();
        try {
            Object configured = XposedHelpers.callMethod(currentHost, "getStockTiles");
            if (configured instanceof String list) addStockSpecs(specs, list);
            if (!specs.isEmpty()) return specs;
        } catch (RuntimeException | LinkageError unavailable) {}
        Resources resources = context.getResources();
        String[] names = DeviceProfile.isTablet(context)
                ? new String[]{"miui_quick_settings_tiles_stock_pad",
                        "miui_quick_settings_tiles_stock", "quick_settings_tiles_stock"}
                : new String[]{"miui_quick_settings_tiles_stock", "quick_settings_tiles_stock"};
        for (String name : names) {
            int id = resources.getIdentifier(name, "string", "com.android.systemui");
            if (id == 0) continue;
            addStockSpecs(specs, resources.getString(id));
            if (!specs.isEmpty()) break;
        }
        return specs;
    }

    private static void addStockSpecs(Set<String> specs, String list) {
        for (String part : list.split(",")) {
            String spec = part.trim();
            if (ControlCenterTiles.validNativeSpec(spec) && !spec.startsWith("custom("))
                specs.add(spec);
        }
    }

    private static final class NativeLease {
        final Object tile;
        final boolean owned;

        NativeLease(Object tile, boolean owned) {
            this.tile = tile;
            this.owned = owned;
        }

        void close() {
            if (owned) try {
                XposedHelpers.callMethod(tile, "destroy");
            } catch (Throwable error) {
                logFailure("native tile release", error);
            }
        }
    }

    private static NativeLease openNativeTile(Context context, String spec) {
        if (!ControlCenterTiles.validNativeSpec(spec)) return null;
        Object currentHost = requireHost();
        Object tile = findTile(currentHost, spec);
        if (tile != null) return new NativeLease(tile, false);
        // Unpinned stock tiles come from the ROM's own catalogue. Custom services must
        // already have been added to the native control center by the current user.
        if (spec.startsWith("custom(") || !stockSpecs(context, currentHost).contains(spec)) return null;
        tile = XposedHelpers.callMethod(currentHost, "createTile", spec);
        return tile == null ? null : new NativeLease(tile, true);
    }

    private static String nativeLabel(Context context, Object tile, String spec) {
        Object label = XposedHelpers.callMethod(tile, "getTileLabel");
        if (label instanceof CharSequence text && !text.toString().isBlank()
                && !spec.contentEquals(text)) return text.toString();
        String resource = switch (spec) {
            case "scanner" -> "quick_settings_scanner_label";
            case "aitranslate" -> "quick_settings_aitranslate_label_new";
            case "freeformhang" -> "quick_settings_hang_label";
            case "aisubtitles" -> "quick_settings_aisubtitles_label";
            case "voicetrans" -> "quick_settings_voice_trans_label_new";
            case "dolbyatomssound" -> "dolby_atoms_sound_effect_label";
            case "gps" -> "quick_settings_location_label";
            case "taskmanager" -> "quick_settings_task_manager_lable";
            default -> null;
        };
        if (resource != null) {
            try {
                Resources plugin = context.getPackageManager().getResourcesForApplication(QS_PLUGIN);
                int id = plugin.getIdentifier(resource, "string", QS_PLUGIN);
                if (id != 0) return plugin.getString(id);
            } catch (PackageManager.NameNotFoundException | Resources.NotFoundException ignored) {}
            int id = context.getResources().getIdentifier(resource, "string", "com.android.systemui");
            if (id != 0) return context.getString(id);
        }
        Object state = XposedHelpers.callMethod(tile, "getState");
        if (state != null) {
            Object stateLabel = XposedHelpers.getObjectField(state, "label");
            if (stateLabel instanceof CharSequence text && !text.toString().isBlank())
                return text.toString();
        }
        return spec;
    }

    private static ComponentName tileComponent(String spec) {
        return spec.startsWith("custom(")
                ? ComponentName.unflattenFromString(spec.substring(7, spec.length() - 1)) : null;
    }

    /** Discover service labels without starting unadded tiles. */
    private static void addUnaddedChoices(Context context, int user, List<String> liveSpecs,
            List<NativeChoice> choices) {
        try {
            Context current = (Context) XposedHelpers.callMethod(context, "createContextAsUser",
                    XposedHelpers.callStaticMethod(UserHandle.class, "of", user), 0);
            PackageManager packages = current.getPackageManager();
            Set<ComponentName> live = new HashSet<>();
            for (String spec : liveSpecs) {
                ComponentName component = tileComponent(spec);
                if (component != null) live.add(component);
            }
            Intent intent = new Intent("android.service.quicksettings.action.QS_TILE");
            for (ResolveInfo match : packages.queryIntentServices(intent, PackageManager.GET_META_DATA)) {
                ServiceInfo service = match.serviceInfo;
                if (!canOfferService(context, service)) continue;
                ComponentName component = new ComponentName(service.packageName, service.name);
                if (!live.add(component)) continue;
                String spec = "custom(" + component.flattenToShortString() + ")";
                CharSequence label = service.loadLabel(packages);
                if (ControlCenterTiles.validNativeSpec(spec) && label != null
                        && !label.toString().isBlank())
                    choices.add(new NativeChoice(spec, label.toString(), true));
            }
        } catch (RuntimeException | LinkageError unavailable) {
            logFailure("native app shortcuts", unavailable);
        }
    }

    private static boolean canOfferService(Context context, ServiceInfo service) {
        if (service == null || !service.exported
                || !TILE_SERVICE_PERMISSION.equals(service.permission)
                || service.getIconResource() == 0) return false;
        String devices = service.metaData == null ? null
                : service.metaData.getString("com.android.device.restriction");
        if (devices != null && !devices.isBlank()) {
            boolean allowed = false;
            for (String device : devices.split(";")) {
                if (Build.DEVICE.equals(device.trim())) {
                    allowed = true;
                    break;
                }
            }
            if (!allowed) return false;
        }
        if ("com.google.android.gms.nearby.sharing.SharingTileService".equals(service.name)) {
            Class<?> rom = XposedHelpers.findClassIfExists("miui.os.Build", context.getClassLoader());
            if (rom != null) return XposedHelpers.getStaticBooleanField(rom, "IS_INTERNATIONAL_BUILD");
        }
        return true;
    }

    static void showNativeControlCenter(Context context) {
        request(context, "native-control-center", "系统控制中心", () -> {
            XposedHelpers.callMethod(context.getSystemService("statusbar"), "expandSettingsPanel",
                    new Object[] { null });
            Toast.makeText(context, "在「编辑与排序」中添加此功能", Toast.LENGTH_SHORT).show();
        });
    }

    /** Query at most a small batch per main-loop turn, releasing temporary stock tiles. */
    static Runnable queryNativeChoices(Context context, Consumer<List<NativeChoice>> complete) {
        int user = QuickAppPins.user();
        Set<String> specs = new LinkedHashSet<>();
        if (user < 0) {
            complete.accept(List.of());
            return () -> {};
        }
        try {
            Object currentHost = requireHost();
            Object result = XposedHelpers.callMethod(currentHost, "getTiles");
            if (result instanceof Collection<?> tiles) for (Object tile : tiles) {
                if (tile == null) continue;
                Object key = XposedHelpers.callMethod(tile, "getTileSpec");
                if (key instanceof String spec && ControlCenterTiles.validNativeSpec(spec))
                    specs.add(spec);
            }
            specs.addAll(stockSpecs(context, currentHost));
        } catch (Throwable error) {
            logFailure("native catalog", error);
        }
        List<String> pending = new ArrayList<>(specs);
        List<NativeChoice> choices = new ArrayList<>();
        boolean[] cancelled = {false};
        Runnable query = new Runnable() {
            private int index;

            @Override public void run() {
                if (cancelled[0] || QuickAppPins.user() != user) return;
                for (int end = Math.min(index + 3, pending.size()); index < end; index++) {
                    String spec = pending.get(index);
                    NativeLease lease = null;
                    try {
                        lease = openNativeTile(context, spec);
                        if (lease != null && Boolean.TRUE.equals(
                                XposedHelpers.callMethod(lease.tile, "isAvailable")))
                            choices.add(new NativeChoice(spec, nativeLabel(context, lease.tile, spec), false));
                    } catch (Throwable unavailable) {
                        logFailure("native catalog " + spec, unavailable);
                    } finally {
                        if (lease != null) lease.close();
                    }
                }
                if (index < pending.size()) {
                    MAIN.post(this);
                } else {
                    addUnaddedChoices(context, user, pending, choices);
                    complete.accept(List.copyOf(choices));
                }
            }
        };
        MAIN.post(query);
        return () -> {
            cancelled[0] = true;
            MAIN.removeCallbacks(query);
        };
    }

    /** Owns a stock tile only for the lifetime of a configured workspace button. */
    static final class NativeBinding {
        private final Context context;
        private final String spec;
        private final int user;
        private final Consumer<NativeState> changed;
        private final Object token = new Object();
        private NativeLease lease;
        private Object callback;
        private String label;
        private int state;
        private boolean released;

        NativeBinding(Context context, String spec, Consumer<NativeState> changed) {
            this.context = context;
            this.spec = spec;
            this.changed = changed;
            user = QuickAppPins.user();
            label = spec;
            MAIN.post(this::bind);
        }

        private void bind() {
            if (released || user < 0 || user != QuickAppPins.user()) return;
            try {
                lease = openNativeTile(context, spec);
                if (lease == null || !Boolean.TRUE.equals(
                        XposedHelpers.callMethod(lease.tile, "isAvailable"))) {
                    close();
                    changed.accept(new NativeState(label, 0, null, false));
                    return;
                }
                Object tile = lease.tile;
                label = nativeLabel(context, tile, spec);
                Class<?> type = XposedHelpers.findClass(
                        "com.android.systemui.plugins.qs.QSTile$Callback", tile.getClass().getClassLoader());
                callback = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                        (proxy, method, args) -> {
                            if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                            if ("equals".equals(method.getName())) return args != null && proxy == args[0];
                            if ("toString".equals(method.getName())) return "MiStepNativeShortcut";
                            if ("getCallbackType".equals(method.getName())) return 0;
                            if ("onStateChanged".equals(method.getName())) MAIN.post(this::update);
                            return null;
                        });
                XposedHelpers.callMethod(tile, "addCallback", callback);
                XposedHelpers.callMethod(tile, "setListening", token, true);
                XposedHelpers.callMethod(tile, "refreshState");
                update();
            } catch (Throwable error) {
                logFailure("native observe " + spec, error);
                close();
                changed.accept(new NativeState(label, 0, null, false));
            }
        }

        private void update() {
            if (released || lease == null || user != QuickAppPins.user()) return;
            try {
                Object value = XposedHelpers.callMethod(lease.tile, "getState");
                if (value == null) return;
                state = XposedHelpers.getIntField(value, "state");
                Object icon = XposedHelpers.getObjectField(value, "icon");
                if (icon == null) {
                    try {
                        Object supplier = XposedHelpers.getObjectField(value, "iconSupplier");
                        if (supplier instanceof java.util.function.Supplier<?> source)
                            icon = source.get();
                    } catch (Throwable unavailable) {}
                }
                Drawable drawable = null;
                if (icon != null) {
                    try {
                        Object result = XposedHelpers.callMethod(icon, "getDrawable", context);
                        if (result instanceof Drawable nativeIcon) drawable = nativeIcon;
                    } catch (Throwable unavailable) {}
                }
                boolean toggle = value.getClass().getSimpleName().endsWith("BooleanState");
                changed.accept(new NativeState(label, state, drawable, toggle));
            } catch (Throwable error) {
                logFailure("native state " + spec, error);
            }
        }

        void click() {
            request(context, spec, label, () -> {
                if (released || lease == null || user != QuickAppPins.user() || state == 0)
                    throw new IllegalStateException("Native shortcut unavailable");
                if (!lease.owned && findTile(requireHost(), spec) != lease.tile)
                    throw new IllegalStateException("Native shortcut changed");
                clickAvailableTile(lease.tile);
            });
        }

        void close() {
            if (released) return;
            released = true;
            if (lease == null) return;
            if (callback != null) {
                try { XposedHelpers.callMethod(lease.tile, "removeCallback", callback); }
                catch (Throwable error) { logFailure("native callback release", error); }
                try { XposedHelpers.callMethod(lease.tile, "setListening", token, false); }
                catch (Throwable error) { logFailure("native listener release", error); }
            }
            lease.close();
            lease = null;
            callback = null;
        }
    }

    /** Keep one listening token per visible control; the tile supplies actual controller state. */
    static Runnable observeQuickSetting(String spec, IntConsumer changed) {
        Object token = new Object();
        Object[] binding = new Object[2];
        boolean[] released = {false};
        MAIN.post(() -> {
            if (released[0]) return;
            try {
                Object tile = requireTile(spec);
                Class<?> type = XposedHelpers.findClass(
                        "com.android.systemui.plugins.qs.QSTile$Callback", tile.getClass().getClassLoader());
                Object callback = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                        (proxy, method, args) -> {
                            if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                            if ("equals".equals(method.getName())) return args != null && proxy == args[0];
                            if ("toString".equals(method.getName())) return "MiStepQuickSetting-" + spec;
                            if ("getCallbackType".equals(method.getName())) return 0;
                            if ("onStateChanged".equals(method.getName()) && args != null && args.length > 0) {
                                int value = XposedHelpers.getIntField(args[0], "state");
                                MAIN.post(() -> { if (!released[0]) changed.accept(value); });
                            }
                            return null;
                        });
                binding[0] = tile; binding[1] = callback;
                XposedHelpers.callMethod(tile, "addCallback", callback);
                XposedHelpers.callMethod(tile, "setListening", token, true);
                XposedHelpers.callMethod(tile, "refreshState");
            } catch (Throwable error) {
                logFailure("observe " + spec, error);
                if (!released[0]) changed.accept(0);
            }
        });
        return () -> {
            released[0] = true;
            MAIN.post(() -> {
                if (binding[0] == null) return;
                try { XposedHelpers.callMethod(binding[0], "removeCallback", binding[1]); }
                catch (Throwable error) { logFailure("tile callback release", error); }
                try { XposedHelpers.callMethod(binding[0], "setListening", token, false); }
                catch (Throwable error) { logFailure("tile listener release", error); }
            });
        };
    }

    private static String quickSettingLabel(String spec) {
        return switch (spec) {
            case "wifi" -> "Wi-Fi";
            case "bt" -> "蓝牙";
            case "cell" -> "数据";
            case "dnd" -> "勿扰模式";
            case "rotation" -> "方向锁定";
            default -> "该功能";
        };
    }

    /** SystemUI 侧：把勿扰点击转给 system_server 执行（OS2/3 没有 `dnd` 快捷开关）。 */
    static void toggleDnd(Context context) {
        request(context, "dnd", "勿扰模式", () -> context.sendBroadcast(
                new Intent(DND_ACTION).setPackage("android"),
                android.Manifest.permission.WRITE_SECURE_SETTINGS));
    }

    /**
     * system_server 侧：读 `Settings.Global.zen_mode`（不是 Secure），
     * 目标值 0/1 翻转后按实际签名调用 `setZenMode`：Android 15/17 是
     * `(int, Uri, String, boolean)`，旧版本是 `(int, Uri, String)`。
     */
    static void receiveDnd(Context context) {
        long token = android.os.Binder.clearCallingIdentity();
        try {
            int current = zenMode(context);
            int next = DndPolicy.next(current);
            Object service = XposedHelpers.callStaticMethod(
                    Class.forName("android.os.ServiceManager"), "getService", "notification");
            if (service == null) throw new IllegalStateException("notification service unavailable");
            if (invokeExact(service, "setZenMode", new Class<?>[]{int.class, android.net.Uri.class,
                    String.class, boolean.class}, next, null, "mistep", true)) return;
            if (invokeExact(service, "setZenMode", new Class<?>[]{int.class, android.net.Uri.class,
                    String.class}, next, null, "mistep")) return;
            Object manager = context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (invokeExact(manager, "setZenMode", new Class<?>[]{int.class, android.net.Uri.class,
                    String.class}, next, null, "mistep")) return;
            throw new IllegalStateException("setZenMode signature unavailable");
        } catch (Throwable error) {
            XposedBridge.log("[Mi Step] dnd apply failed: " + error);
        } finally {
            android.os.Binder.restoreCallingIdentity(token);
        }
    }

    static int zenMode(Context context) {
        try {
            return android.provider.Settings.Global.getInt(
                    context.getContentResolver(), "zen_mode", DndPolicy.OFF);
        } catch (Throwable unavailable) {
            return DndPolicy.OFF;
        }
    }

    /** 磁贴状态跟随 `Settings.Global.zen_mode`，点按后即时亮灭。 */
    static Runnable observeDnd(Context context, IntConsumer changed) {
        android.database.ContentObserver observer =
                new android.database.ContentObserver(MAIN) {
                    @Override public void onChange(boolean selfChange) {
                        changed.accept(DndPolicy.state(zenMode(context)));
                    }
                };
        try {
            context.getContentResolver().registerContentObserver(
                    android.provider.Settings.Global.getUriFor("zen_mode"), false, observer);
            changed.accept(DndPolicy.state(zenMode(context)));
            return () -> context.getContentResolver().unregisterContentObserver(observer);
        } catch (Throwable error) {
            logFailure("dnd observer", error);
            return () -> {};
        }
    }

    /** 按精确签名反射调用；找不到或调用失败都返回 false，由调用方回退到下一组签名。 */
    private static boolean invokeExact(Object target, String name, Class<?>[] types, Object... args) {
        if (target == null) return false;
        for (Class<?> type = target.getClass(); type != null && type != Object.class;
                type = type.getSuperclass()) {
            try {
                java.lang.reflect.Method method = type.getDeclaredMethod(name, types);
                method.setAccessible(true);
                method.invoke(target, args);
                return true;
            } catch (NoSuchMethodException missing) {
                // try the parent class or the next signature
            } catch (Throwable failed) {
                return false;
            }
        }
        return false;
    }

    static void openVpn(Context context) {        request(context, "vpn", "VPN", () -> {
            Intent intent = new Intent(android.provider.Settings.ACTION_VPN_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        });
    }

    static void openScanner(Context context) {
        openScanner(context, null);
    }

    static void openScanner(Context context, View anchor) {
        request(context, "scanner-choice", "扫一扫", () -> MiStepScanner.choose(context, anchor, selected -> {
            if (selected == 2) openSystemScanner(context);
            else request(context, "scanner-app", "扫一扫", () -> MiStepScanner.launch(context, selected));
        }));
    }

    static void openCode(Context context, View anchor, int kind) {
        String label = MiStepCodes.title(kind);
        request(context, "code-choice-" + kind, label,
                () -> MiStepScanner.choose(context, anchor, label,
                        provider -> request(context, "code-open-" + kind, label,
                                () -> MiStepCodes.launch(context, kind, provider))));
    }

    private static void openSystemScanner(Context context) {
        request(context, "scanner", "扫一扫", () -> {
            // Let the system's configured QR provider choose its native scan activity.
            try {
                Object tile = requireTile("scanner");
                if (Boolean.TRUE.equals(XposedHelpers.callMethod(tile, "isAvailable"))) {
                    clickAvailableTile(tile);
                    return;
                }
            } catch (Throwable ignored) {}
            Intent intent = new Intent("miui.intent.action.scanner");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (intent.resolveActivity(context.getPackageManager()) == null)
                intent = context.getPackageManager().getLaunchIntentForPackage("com.xiaomi.scanner");
            if (intent == null) throw new IllegalStateException("OS scanner provider unavailable");
            context.startActivity(intent);
        });
    }

    static void toggleScreenRecord(Context context) {
        request(context, "screenrecord", "录屏", () -> {
            Object currentHost = requireHost();
            Object oemTile = findTile(currentHost, OEM_RECORD_SPEC);
            // 澎湃 OS 1 的系统录屏磁贴有缓存状态，关闭控制中心后仍需先通过监听绑定服务。
            if (oemTile != null && Build.VERSION.SDK_INT > 34) {
                Object state = XposedHelpers.callMethod(oemTile, "getState");
                if (state != null && XposedHelpers.getIntField(state, "state") != 0) {
                    clickAvailableTile(oemTile);
                    return;
                }
            }
            if (pendingRecord != null) return;
            if (oemTile == null) oemTile = ownedTiles.get(OEM_RECORD_SPEC);
            if (oemTile == null) {
                oemTile = XposedHelpers.callMethod(currentHost, "createTile", OEM_RECORD_SPEC);
                if (oemTile == null) throw new IllegalStateException("OEM recording tile unavailable");
                ownedTiles.put(OEM_RECORD_SPEC, oemTile);
            }
            PendingRecord pending = new PendingRecord(context, oemTile);
            pendingRecord = pending;
            pending.begin();
        });
    }

    /** A custom tile needs one real listening update before its first click. No polling. */
    private static final class PendingRecord {
        final Context context;
        final Object tile;
        final Object token = new Object();
        final Runnable timeout = () -> {
            logFailure("record init timeout", new IllegalStateException());
            finish(true);
        };
        Object callback;
        boolean finished;

        PendingRecord(Context context, Object tile) {
            this.context = context;
            this.tile = tile;
        }

        void begin() {
            try {
                Class<?> callbackType = XposedHelpers.findClass(
                        "com.android.systemui.plugins.qs.QSTile$Callback", tile.getClass().getClassLoader());
                callback = Proxy.newProxyInstance(callbackType.getClassLoader(),
                        new Class<?>[] { callbackType }, (proxy, method, args) -> {
                            if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                            if ("equals".equals(method.getName())) return args != null && proxy == args[0];
                            if ("toString".equals(method.getName())) return "MiStepRecordingTileCallback";
                            if ("getCallbackType".equals(method.getName())) return 0;
                            if ("onStateChanged".equals(method.getName())) MAIN.post(this::dispatchIfReady);
                            return null;
                        });
                XposedHelpers.callMethod(tile, "addCallback", callback);
                XposedHelpers.callMethod(tile, "setListening", token, true);
                MAIN.postDelayed(timeout, 2500L);
            } catch (Throwable error) {
                logFailure("record init", error);
                finish(true);
            }
        }

        void dispatchIfReady() {
            if (finished || pendingRecord != this) return;
            try {
                Object state = XposedHelpers.callMethod(tile, "getState");
                if (state == null || XposedHelpers.getIntField(state, "state") == 0) return;
                KeyguardManager keyguard = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
                if (keyguard != null && keyguard.isKeyguardLocked()) {
                    finish(false);
                    return;
                }
                clickAvailableTile(tile);
                finish(false);
            } catch (Throwable error) {
                logFailure("record click", error);
                finish(true);
            }
        }

        void finish(boolean failed) {
            if (finished) return;
            finished = true;
            if (pendingRecord == this) pendingRecord = null;
            MAIN.removeCallbacks(timeout);
            if (callback != null) {
                try { XposedHelpers.callMethod(tile, "removeCallback", callback); }
                catch (Throwable error) { logFailure("record callback", error); }
            }
            // Preserve the system's onClick binder dispatch before releasing our own listener.
            MAIN.postDelayed(() -> {
                try {
                    if (!Boolean.TRUE.equals(XposedHelpers.callMethod(tile, "isDestroyed"))) {
                        XposedHelpers.callMethod(tile, "setListening", token, false);
                    }
                }
                catch (Throwable error) { logFailure("record listener", error); }
            }, 1000L);
            if (failed) Toast.makeText(context,
                    "录屏暂不可用，请从系统控制中心操作", Toast.LENGTH_SHORT).show();
        }
    }

    private static void clickTile(String spec) {
        clickAvailableTile(requireTile(spec));
    }

    private static Object requireTile(String spec) {
        Object currentHost = requireHost();
        Object tile = findTile(currentHost, spec);
        if (tile == null) {
            tile = ownedTiles.get(spec);
            if (tile != null && Boolean.TRUE.equals(XposedHelpers.callMethod(tile, "isDestroyed"))) {
                ownedTiles.remove(spec);
                tile = null;
            }
            if (tile == null) {
                tile = XposedHelpers.callMethod(currentHost, "createTile", spec);
                if (tile == null) throw new IllegalStateException("system tile unavailable: " + spec);
                ownedTiles.put(spec, tile);
            }
        }
        return tile;
    }

    private static void clickAvailableTile(Object tile) {
        if (!Boolean.TRUE.equals(XposedHelpers.callMethod(tile, "isAvailable"))) {
            throw new IllegalStateException("system reports action unavailable");
        }
        // Null is the same Expandable argument used by MiuiQSHostAdapter.clickTile.
        // QSTileImpl.click posts onto the tile handler and preserves admin/lock policies.
        XposedHelpers.callMethod(tile, "click", new Object[] { null });
    }

    private static Object requireHost() {
        Object currentHost = host.get();
        if (currentHost == null) throw new IllegalStateException("SystemUI host not captured");
        return currentHost;
    }

    private static Object findTile(Object currentHost, String spec) {
        Object result = XposedHelpers.callMethod(currentHost, "getTiles");
        if (!(result instanceof Collection<?>)) return null;
        for (Object tile : (Collection<?>) result) {
            if (tile != null && spec.equals(XposedHelpers.callMethod(tile, "getTileSpec"))) return tile;
        }
        return null;
    }

    private interface Action { void run() throws Throwable; }

    private static void request(Context context, String key, String label, Action action) {
        if (context == null) return;
        MAIN.post(() -> {
            long now = SystemClock.uptimeMillis();
            Long previous = lastRequests.get(key);
            if (previous != null && now - previous < 350L) return;
            lastRequests.put(key, now);
            try {
                KeyguardManager keyguard = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
                if (keyguard != null && keyguard.isKeyguardLocked()) {
                    Toast.makeText(context, "请先解锁再使用" + label, Toast.LENGTH_SHORT).show();
                    return;
                }
                action.run();
            } catch (Throwable error) {
                logFailure(key, error);
                Toast.makeText(context, label + "暂不可用，请从系统控制中心操作", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static void clearOwnedTiles() {
        for (Object tile : ownedTiles.values()) {
            try { XposedHelpers.callMethod(tile, "destroy"); }
            catch (Throwable error) { logFailure("destroy", error); }
        }
        ownedTiles.clear();
    }

    private static synchronized void logFailure(String action, Throwable error) {
        if (logsRemaining <= 0) return;
        logsRemaining--;
        XposedBridge.log("[Mi Step] system action " + action + " unavailable: "
                + error.getClass().getSimpleName());
    }
}
