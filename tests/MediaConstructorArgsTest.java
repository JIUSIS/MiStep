package com.jiusis.mistep;

/**
 * 原生音乐控件构造参数的动态定位：不同参数个数/顺序的模拟类。
 */
public final class MediaConstructorArgsTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    interface FakeScope {
        Object getCoroutineContext();
    }

    static final class FakeScopeImpl implements FakeScope {
        @Override public Object getCoroutineContext() { return "context"; }
    }

    /** 实现类可能带后缀，按已知名字前缀匹配。 */
    static final class SeekBarViewModelImpl { }

    static final class SeekBarViewModel {
        final Object bgExecutor = "bg";
        final Object falsingManager = "falsing";
    }

    static final class FakeUiScopeHolder {
        Object uiScope;
    }

    static final class FakeUnrelated { }

    static final class Context { }
    static final class ConfigurationController { }
    static final class MediaHostStatesManager { }
    static final class Logger { }
    static final class Executor { }
    static final class MediaFlags { }
    static final class GlobalSettings { }

    /** OS2 共享实例：字段类型与真机一致，字段名未必与构造函数参数同名。 */
    static final class SharedView {
        final Context context = new Context();
        final ConfigurationController configurationController = new ConfigurationController();
        final MediaHostStatesManager mediaHostStatesManager = new MediaHostStatesManager();
        final Logger logger = new Logger();
        final SeekBarViewModel seekBarViewModel = new SeekBarViewModel();
        final Executor mainExecutor = new Executor();
        final MediaFlags mediaFlags = new MediaFlags();
        final GlobalSettings globalSettings = new GlobalSettings();
    }

    /** 重建目标的构造函数：参数顺序与字段名不同，只能按类型表映射。 */
    static final class RecreatedView {
        final Object[] received;

        RecreatedView(Context context, ConfigurationController configurationController,
                MediaHostStatesManager mediaHostStatesManager, Logger logger,
                SeekBarViewModel seekBarViewModel, Executor mainExecutor, MediaFlags mediaFlags,
                GlobalSettings globalSettings) {
            received = new Object[]{context, configurationController, mediaHostStatesManager, logger,
                    seekBarViewModel, mainExecutor, mediaFlags, globalSettings};
        }
    }

    public static void main(String[] args) {
        Object[] os3 = {"first", "second", new SeekBarViewModel(), "third"};
        check(MediaConstructorArgs.indexOfClass(os3, "SeekBarViewModel") == 2, "OS3 seek model by class name");
        check(MediaConstructorArgs.indexOfCoroutineScope(os3, -1) == -1, "OS3 has no own scope");

        Object[] os4 = new Object[18];
        for (int i = 0; i < os4.length; i++) os4[i] = new FakeUnrelated();
        os4[11] = new FakeUiScopeHolder();
        os4[14] = new FakeScopeImpl();
        os4[6] = new SeekBarViewModel();
        check(MediaConstructorArgs.indexOfClass(os4, "SeekBarViewModel") == 6, "seek model found at any index");
        check(MediaConstructorArgs.indexOfCoroutineScope(os4, 11) == 14, "scope matched by getCoroutineContext");
        check(MediaConstructorArgs.indexOfUiScope(os4) == 11, "uiScope holder matched by field existence");

        // 实现类可能带后缀：按已知名字前缀匹配。
        Object[] suffixed = {"first", new SeekBarViewModelImpl()};
        check(MediaConstructorArgs.indexOfClassLike(suffixed, "SeekBarViewModel") == 1,
                "suffixed implementation matched by known name");

        // 多个协程作用域候选：只接受与 uiScope 相邻的那个，两岸都有候选则放弃。
        Object[] bothSides = {new FakeScopeImpl(), new FakeUiScopeHolder(), new FakeScopeImpl()};
        check(MediaConstructorArgs.indexOfCoroutineScope(bothSides, 1) == -1,
                "ambiguous scopes on both sides are refused");
        Object[] oneAdjacent = {new FakeScopeImpl(), new FakeUiScopeHolder(), new FakeUnrelated(),
                new FakeScopeImpl()};
        check(MediaConstructorArgs.indexOfCoroutineScope(oneAdjacent, 1) == 0,
                "only the scope next to the uiScope holder is selected");

        Object[] reordered = {new FakeUiScopeHolder(), new FakeScopeImpl(), new SeekBarViewModel()};
        check(MediaConstructorArgs.indexOfClass(reordered, "SeekBarViewModel") == 2, "reordered seek model");
        check(MediaConstructorArgs.indexOfCoroutineScope(reordered, 0) == 1, "reordered scope");
        check(MediaConstructorArgs.indexOfUiScope(reordered) == 0, "reordered uiScope");
        check(MediaConstructorArgs.indexOfClass(null, "SeekBarViewModel") == -1, "null args safe");
        check(MediaConstructorArgs.indexOfCoroutineScope(null, -1) == -1, "null scope lookup safe");

        SharedView shared = new SharedView();
        Object[] mapped = MediaConstructorArgs.mapConstructorArgs(RecreatedView.class, shared);
        check(mapped != null && mapped.length == 8, "constructor args mapped by type table");
        check(mapped[0] == shared.context, "context mapped");
        check(mapped[1] == shared.configurationController, "configuration controller mapped");
        check(mapped[2] == shared.mediaHostStatesManager, "host states manager mapped");
        check(mapped[3] == shared.logger, "logger mapped");
        check(mapped[4] == shared.seekBarViewModel, "seek model mapped");
        check(mapped[5] == shared.mainExecutor, "executor mapped by type");
        check(mapped[6] == shared.mediaFlags, "media flags mapped");
        check(mapped[7] == shared.globalSettings, "global settings mapped");

        RecreatedView view = new RecreatedView((Context) mapped[0],
                (ConfigurationController) mapped[1], (MediaHostStatesManager) mapped[2],
                (Logger) mapped[3], (SeekBarViewModel) mapped[4], (Executor) mapped[5],
                (MediaFlags) mapped[6], (GlobalSettings) mapped[7]);
        check(view.received[2] == shared.mediaHostStatesManager, "mapped instance keeps constructor order");

        Object[] seek = mapped.clone();
        int seekIndex = MediaConstructorArgs.indexOfClass(seek, "SeekBarViewModel");
        int managerIndex = MediaConstructorArgs.indexOfClass(seek, "MediaHostStatesManager");
        check(seekIndex == 4 && managerIndex == 2, "mapped seek/manager positions located for override");

        // OS3 形态（有 SeekBarViewModel、无 uiScope/作用域）必须能被识别出来单独处理。
        Object[] os3Only = new Object[]{"a", "b", new SeekBarViewModel()};
        check(MediaConstructorArgs.indexOfUiScope(os3Only) == -1, "OS3 has no uiScope holder");
        check(MediaConstructorArgs.indexOfCoroutineScope(os3Only, -1) == -1, "OS3 has no coroutine scope");
        check(MediaConstructorArgs.indexOfClassLike(os3Only, "SeekBarViewModel") == 2,
                "OS3 seek model still isolated on its own");

        System.out.println("MediaConstructorArgs: " + checks + " checks passed");
    }
}
