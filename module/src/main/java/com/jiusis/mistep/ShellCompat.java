package com.jiusis.mistep;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Consumer;
import de.robv.android.xposed.XposedHelpers;

/** Shell operations across inspected ROMs, retaining the existing organizer. */
final class ShellCompat {
    static volatile Object rootTaskDisplayArea;
    private static final IdentityHashMap<Object, Object[]> suspendedTaskViews = new IdentityHashMap<>();

    private ShellCompat() {}

    static Class<?> findPreferredClass(ClassLoader loader, String preferred, String fallback) {
        try { return Class.forName(preferred, false, loader); }
        catch (ClassNotFoundException moved) {
            try { return Class.forName(fallback, false, loader); }
            catch (ClassNotFoundException absent) { throw new IllegalStateException(fallback, absent); }
        }
    }

    static Class<?> transitionUtil(ClassLoader loader) {
        return findPreferredClass(loader, "com.android.wm.shell.shared.TransitionUtil",
                "com.android.wm.shell.util.TransitionUtil");
    }

    static Class<?> taskViewClass(ClassLoader loader) {
        return findPreferredClass(loader, "com.android.wm.shell.taskview.TaskView",
                "com.android.wm.shell.TaskView");
    }

    static Class<?> taskViewListenerClass(ClassLoader loader) {
        return findPreferredClass(loader, "com.android.wm.shell.taskview.TaskView$Listener",
                "com.android.wm.shell.TaskView$Listener");
    }

    static boolean isLegacyTaskViewMode(ClassLoader loader) {
        try {
            Class<?> view = taskViewClass(loader);
            Class.forName("com.android.wm.shell.common.SyncTransactionQueue", false, loader);
            Class.forName("com.android.wm.shell.ShellTaskOrganizer", false, loader);
            Class.forName("com.android.wm.shell.RootTaskDisplayAreaOrganizer", false, loader);
            return isLegacyTaskView(view) && !shellTransitionsEnabled(loader);
        } catch (Throwable unavailable) {
            return false;
        }
    }

    static boolean usesShellTransitions(Object taskViewTransitions) {
        if (taskViewTransitions == null) return false;
        Object shell = taskViewTransitions;
        Object nested = fieldIfPresent(taskViewTransitions, "mTransitions");
        if (nested != null) shell = nested;
        try {
            java.lang.reflect.Field enabled = shell.getClass().getDeclaredField("ENABLE_SHELL_TRANSITIONS");
            enabled.setAccessible(true);
            return enabled.getBoolean(null);
        } catch (NoSuchFieldException ignored) {
            try {
                Class<?> type = Class.forName(
                        "com.android.wm.shell.transition.Transitions", false,
                        shell.getClass().getClassLoader());
                java.lang.reflect.Field enabled = type.getDeclaredField("ENABLE_SHELL_TRANSITIONS");
                enabled.setAccessible(true);
                return enabled.getBoolean(null);
            } catch (Throwable ignoredAgain) {
                return hasMethod(shell.getClass(), "startTransition", 3)
                        || hasField(shell.getClass(), "mPendingTransitions")
                        || hasField(shell.getClass(), "mTracks");
            }
        } catch (IllegalAccessException unavailable) {
            return false;
        }
    }

    private static boolean shellTransitionsEnabled(ClassLoader loader) {
        try {
            Class<?> transitions = Class.forName(
                    "com.android.wm.shell.transition.Transitions", false, loader);
            java.lang.reflect.Field enabled = transitions.getDeclaredField("ENABLE_SHELL_TRANSITIONS");
            enabled.setAccessible(true);
            return enabled.getBoolean(null);
        } catch (Throwable unavailable) {
            return false;
        }
    }

    static String transitionWorkspaceBlocker(ClassLoader loader) {
        try {
            Class<?> taskView = taskViewClass(loader);
            Class.forName("com.android.wm.shell.ShellTaskOrganizer", false, loader);
            Class.forName("com.android.wm.shell.RootTaskDisplayAreaOrganizer", false, loader);
            if (isLegacyTaskView(taskView)) {
                // Android 13 MIUI 走真实 Legacy TaskView 路径（需关闭 Shell Transitions 并依赖 SyncTransactionQueue）；
                // 现代 HyperOS 路径不耦合 SyncTransactionQueue。
                Class.forName("com.android.wm.shell.common.SyncTransactionQueue", false, loader);
                return shellTransitionsEnabled(loader)
                        ? "legacy TaskView requires Shell Transitions disabled" : null;
            }
            try {
                Class<?> wct = Class.forName("android.window.WindowContainerTransaction", false, loader);
                if (!hasMethod(wct, "setForceTranslucent", 2)
                        || !hasMethod(wct, "setAlwaysOnTop", 2))
                    return "WCT cannot preserve both task roles";
            } catch (Throwable unavailable) {
                return "WCT cannot preserve both task roles";
            }
            return null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return "missing TaskView/ShellTaskOrganizer/RootTaskDisplayAreaOrganizer";
        }
    }

    static boolean isLegacyTaskView(Object view) {
        return view != null && isLegacyTaskView(view.getClass());
    }

    static boolean isLegacyTaskView(Class<?> type) {
        for (Class<?> c = type; c != null; c = c.getSuperclass())
            if ("com.android.wm.shell.TaskView".equals(c.getName())) return true;
        return false;
    }

    private static boolean hasField(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                c.getDeclaredField(name);
                return true;
            } catch (NoSuchFieldException ignored) { }
        }
        return false;
    }

    private static Object fieldIfPresent(Object receiver, String name) {
        if (receiver == null) return null;
        for (Class<?> c = receiver.getClass(); c != null; c = c.getSuperclass()) {
            try {
                java.lang.reflect.Field field = c.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(receiver);
            } catch (NoSuchFieldException ignored) {
            } catch (ReflectiveOperationException unavailable) {
                return null;
            }
        }
        return null;
    }

    static boolean hasMethod(Class<?> type, String name, int count) {
        for (Class<?> c = type; c != null; c = c.getSuperclass())
            for (Method method : c.getDeclaredMethods())
                if (method.getName().equals(name) && method.getParameterCount() == count) return true;
        return false;
    }

    static boolean hasMethod(Class<?> type, String name, Class<?>... parameters) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try { c.getDeclaredMethod(name, parameters); return true; }
            catch (NoSuchMethodException absent) { }
        }
        return false;
    }

    static String registerTransitionObserver(Object shell, Class<?> observerType,
            Object observer, boolean allowObserverList) {
        if (!observerType.isInstance(observer)) throw new IllegalArgumentException("Invalid transition observer");
        if (!allowObserverList || method(shell, "registerObserver", new Object[]{observer}) != null) {
            XposedHelpers.callMethod(shell, "registerObserver", observer);
            return "registerObserver";
        }
        // SDK 34 的旧版 Shell 把登记方法裁掉了，原生仍在同一 Shell 线程维护此列表。
        Object field = XposedHelpers.getObjectField(shell, "mObservers");
        if (!(field instanceof ArrayList<?>))
            throw new IllegalStateException("Native transition observer list unavailable");
        @SuppressWarnings("unchecked")
        ArrayList<Object> observers = (ArrayList<Object>) field;
        boolean registered = false;
        for (Object existing : observers) {
            if (!observerType.isInstance(existing))
                throw new IllegalStateException("Unknown native transition observer type");
            registered |= existing == observer;
        }
        if (!registered) observers.add(observer);
        return "mObservers";
    }

    static void loadConstraints(Object set, Object context, int xml) {
        Object[] args = {context, xml};
        Method load = method(set, "load", args);
        if (load == null) {
            args = new Object[]{xml, context};
            load = method(set, "load", args);
        }
        if (load == null) throw new IllegalStateException("Native constraint loader unavailable");
        invoke(load, set, args);
    }

    private static Class<?> boxed(Class<?> type) {
        if (type == int.class) return Integer.class;
        if (type == boolean.class) return Boolean.class;
        if (type == float.class) return Float.class;
        if (type == long.class) return Long.class;
        return type;
    }

    private static Method method(Object receiver, String name, Object[] args) {
        for (Class<?> c = receiver.getClass(); c != null; c = c.getSuperclass()) {
            for (Method candidate : c.getDeclaredMethods()) {
                if (!candidate.getName().equals(name) || candidate.getParameterCount() != args.length) continue;
                Class<?>[] types = candidate.getParameterTypes();
                boolean matches = true;
                for (int i = 0; i < types.length; i++)
                    if (args[i] == null ? types[i].isPrimitive() : !boxed(types[i]).isInstance(args[i])) matches = false;
                if (matches) { candidate.setAccessible(true); return candidate; }
            }
        }
        return null;
    }

    private static Object invoke(Method method, Object receiver, Object[] args) {
        try {
            return method.invoke(receiver, args);
        } catch (InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new IllegalStateException(method.getName(), cause);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException(method.getName(), error);
        }
    }

    static void finishTransition(Object callback, Object wct) {
        Object[] args = {wct};
        Method finish = method(callback, "onTransitionFinished", args);
        if (finish == null) {
            // 澎湃 OS 1 的回调还有一个可空的 WCT 回调参数。
            args = new Object[]{wct, null};
            finish = method(callback, "onTransitionFinished", args);
        }
        if (finish == null) throw new IllegalStateException("Native transition finish callback unavailable");
        invoke(finish, callback, args);
    }

    static Object captionInsetsOwner(Object controller) {
        try {
            return XposedHelpers.getObjectField(controller, "mCaptionInsetsOwner");
        } catch (NoSuchFieldError absent) {
            // 澎湃 OS 1 的 TaskView 不发布此标题栏 Insets，交回任务时无需撤销。
            return null;
        }
    }

    static void removeTaskViewCaptionInsets(Object wct, Object token, Object controller, int captionType) {
        Object owner = captionInsetsOwner(controller);
        if (owner != null) XposedHelpers.callMethod(wct, "removeInsetsSource", token, owner, 0, captionType);
    }

    /** 回滚把任务送回 TaskView 时，对称补回该 TaskView 原有的 captionBar Insets source。 */
    static boolean addTaskViewCaptionInsets(Object wct, Object token, Object controller, int captionType) {
        try {
            Object owner = captionInsetsOwner(controller);
            if (owner == null) return false;
            Object frame = XposedHelpers.getObjectField(controller, "mCaptionInsets");
            if (frame == null || !"android.graphics.Rect".equals(frame.getClass().getName())) return false;
            int height = ((Number) XposedHelpers.callMethod(frame, "height")).intValue();
            if (height <= 0) return false;
            Class<?> insetsType = Class.forName("android.graphics.Insets", false,
                    wct.getClass().getClassLoader());
            Object insets = insetsType.getMethod("of", int.class, int.class, int.class, int.class)
                    .invoke(null, 0, height, 0, 0);
            XposedHelpers.callMethod(wct, "addInsetsSource", token, owner, 0, captionType,
                    insets, null, 20);
            return true;
        } catch (Throwable unavailable) { return false; }
    }

    static Object rootArea(Object organizer) {
        try { return XposedHelpers.getObjectField(organizer, "mRootTaskDisplayAreaOrganizer"); }
        catch (NoSuchFieldError absent) {
            Object captured = rootTaskDisplayArea;
            if (captured == null) throw new IllegalStateException("Native root task display area not captured", absent);
            return captured;
        }
    }

    static Object call(Object receiver, String name, Object... args) {
        Method nativeMethod = method(receiver, name, args);
        if (nativeMethod != null) {
            Object result = invoke(nativeMethod, receiver, args);
            if (!name.equals("prepareOpenAnimation") || nativeMethod.getReturnType() != void.class) return result;
            Object controller = args[0], task = args[4];
            if (!XposedHelpers.getObjectField(task, "token").equals(XposedHelpers.getObjectField(controller, "mTaskToken"))
                    || !Boolean.TRUE.equals(XposedHelpers.getObjectField(controller, "mSurfaceCreated"))
                    || XposedHelpers.getObjectField(controller, "mTaskInfo") != task)
                throw new IllegalStateException("Native void prepareOpenAnimation did not bind the live task");
            return true;
        }
        switch (name) {
            case "isIdle": {
                // Newer Shell keeps pending/track lists. MIUI 14 only exposes
                // mActiveTransitions and the idle queue.
                for (String field : new String[]{"mPendingTransitions", "mReadyDuringSync"}) {
                    Object value = fieldIfPresent(receiver, field);
                    if (value instanceof Collection<?> && !((Collection<?>) value).isEmpty()) return false;
                    if (value != null && !(value instanceof Collection<?>)) {
                        try {
                            if (((Number) XposedHelpers.callMethod(value, "size")).intValue() > 0) return false;
                        } catch (Throwable ignored) { }
                    }
                }
                Object tracks = fieldIfPresent(receiver, "mTracks");
                if (tracks instanceof Collection<?>) {
                    for (Object track : (Collection<?>) tracks) {
                        Object activeTrack = fieldIfPresent(track, "mActiveTransition");
                        if (activeTrack != null) return false;
                        Object readyTrack = fieldIfPresent(track, "mReadyTransitions");
                        if (readyTrack instanceof Collection<?> && !((Collection<?>) readyTrack).isEmpty())
                            return false;
                    }
                }
                Object active = fieldIfPresent(receiver, "mActiveTransitions");
                if (active instanceof Collection<?> && !((Collection<?>) active).isEmpty()) return false;
                if (active != null && !(active instanceof Collection<?>)) {
                    try {
                        if (((Number) XposedHelpers.callMethod(active, "size")).intValue() > 0) return false;
                    } catch (Throwable ignored) { }
                }
                Object inFlight = fieldIfPresent(receiver, "mInFlight");
                if (inFlight != null) return false;
                return true;
            }
            case "runOnIdle": {
                Runnable action = (Runnable) args[0];
                if (Boolean.TRUE.equals(call(receiver, "isIdle"))) action.run();
                else {
                    @SuppressWarnings("unchecked")
                    List<Runnable> queue = (List<Runnable>) XposedHelpers.getObjectField(receiver, "mRunWhenIdleQueue");
                    queue.add(action);
                }
                return null;
            }
            case "getDisplayAreaInfo":
                return XposedHelpers.callMethod(XposedHelpers.getObjectField(receiver, "mDisplayAreasInfo"), "get", args[0]);
            case "unregisterTaskView": {
                Object views = XposedHelpers.getObjectField(receiver, "mTaskViews");
                if (views instanceof List<?>) {
                    @SuppressWarnings("unchecked")
                    List<Object> list = (List<Object>) views;
                    Object controller = args[0];
                    if (!list.contains(controller))
                        throw new IllegalStateException("Native task view is not registered");
                    synchronized (suspendedTaskViews) {
                        if (suspendedTaskViews.containsKey(controller))
                            throw new IllegalStateException("Native task view is already suspended");
                        suspendedTaskViews.put(controller, new Object[]{receiver, controller});
                        list.remove(controller);
                    }
                    return null;
                }
                Object state = XposedHelpers.callMethod(views, "get", args[0]);
                if (state == null) throw new IllegalStateException("Native task view is not registered");
                synchronized (suspendedTaskViews) {
                    if (suspendedTaskViews.containsKey(args[0]))
                        throw new IllegalStateException("Native task view is already suspended");
                    suspendedTaskViews.put(args[0], new Object[]{receiver, state});
                    XposedHelpers.callMethod(views, "remove", args[0]);
                }
                return null;
            }
            case "registerTaskView": {
                Object views = XposedHelpers.getObjectField(receiver, "mTaskViews");
                if (views instanceof List<?>) {
                    @SuppressWarnings("unchecked")
                    List<Object> list = (List<Object>) views;
                    Object controller = args[0];
                    synchronized (suspendedTaskViews) {
                        Object[] saved = suspendedTaskViews.get(controller);
                        if (saved == null) {
                            if (!list.contains(controller))
                                throw new IllegalStateException("Native task view state is unavailable");
                        } else {
                            if (saved[0] != receiver)
                                throw new IllegalStateException("Native task view registration changed");
                            if (!list.contains(controller)) list.add(controller);
                            suspendedTaskViews.remove(controller);
                        }
                    }
                    return null;
                }
                synchronized (suspendedTaskViews) {
                    Object[] saved = suspendedTaskViews.get(args[0]);
                    Object existing = XposedHelpers.callMethod(views, "get", args[0]);
                    if (saved == null) {
                        if (existing == null) throw new IllegalStateException("Native task view state is unavailable");
                    } else {
                        if (saved[0] != receiver || (existing != null && existing != saved[1]))
                            throw new IllegalStateException("Native task view registration changed");
                        XposedHelpers.callMethod(views, "put", args[0], saved[1]);
                        suspendedTaskViews.remove(args[0]);
                    }
                }
                return null;
            }
            case "prepareOpenAnimation":
                return isLegacyTaskView(args[0])
                        ? prepareLegacyTaskViewForMiui(args)
                        : prepareLegacyTaskView(receiver, args);
            case "getPendingInfo":
                // OS2 exposes the pending task as a field, without the newer getter.
                return fieldIfPresent(receiver, "mPendingInfo");
            case "startRootTask": {
                if (isLegacyTaskView(args[0])) return startLegacyTaskView(args);
                // AOSP14/OS2 predates prepareOpenAnimation. It registers a
                // pending task without binding it. A CHANGE only reparents an
                // already bound task, so prepare its live binding first.
                if (!hasMethod(receiver.getClass(), "prepareOpenAnimation", 7)) {
                    Object tx;
                    try { tx = construct(Class.forName("android.view.SurfaceControl$Transaction", false,
                            receiver.getClass().getClassLoader())); }
                    catch (ClassNotFoundException error) { throw new IllegalStateException(error); }
                    try {
                        if (!Boolean.TRUE.equals(call(receiver, "prepareOpenAnimation", args[0], true,
                                tx, null, args[1], args[2], args[3])))
                            throw new IllegalStateException("Native destination surface unavailable");
                        XposedHelpers.callMethod(tx, "apply");
                        enqueueTransition(receiver, args[3], args[0], 6);
                    } finally { XposedHelpers.callMethod(tx, "close"); }
                    return null;
                }
                // The OS4 helper is absent in OS3. Keep its native prepare/open
                // and CHANGE transition sequence with a locally owned transaction.
                Object tx;
                try { tx = construct(Class.forName("android.view.SurfaceControl$Transaction", false,
                        receiver.getClass().getClassLoader())); }
                catch (ClassNotFoundException error) { throw new IllegalStateException(error); }
                try {
                    call(receiver, "prepareOpenAnimation", args[0], true, tx, null, args[1], args[2], args[3]);
                    call(receiver, "updateVisibilityState", args[0], true);
                    XposedHelpers.callMethod(tx, "apply");
                    XposedHelpers.callMethod(XposedHelpers.getObjectField(receiver, "mTransitions"),
                            "startTransition", 6, args[3], null);
                    return null;
                } finally { XposedHelpers.callMethod(tx, "close"); }
            }
            case "updateVisibilityState": {
                Object states = XposedHelpers.getObjectField(receiver, "mTaskViews");
                if (states instanceof List<?>) return null;
                Object state = XposedHelpers.callMethod(states, "get", args[0]);
                if (state != null) XposedHelpers.setBooleanField(state, "mVisible", (Boolean) args[1]);
                return null;
            }
            case "reapplyMagnificationSpec": {
                // OS3's no-argument replay writes exactly this spec to its pending
                // transaction. Replay into the caller's finish transaction instead.
                Object spec = XposedHelpers.getObjectField(receiver, "mMagnificationSpec");
                if (spec != null) XposedHelpers.callMethod(receiver, "applyMagnificationSpec", args[0], spec);
                return null;
            }
            case "getDisplayAreaLeash":
                return XposedHelpers.callMethod(XposedHelpers.getObjectField(receiver, "mLeashes"), "get", args[0]);
            case "addListenerForTaskId":
                addListener(receiver, args[0], (Integer) args[1]); return null;
            case "removeListener":
                removeListener(receiver, args[0]); return null;
            case "updateTaskListenerIfNeeded":
                return transfer(args[0], args[1], args[2], args[3]);
            case "lambda$moveTaskViewToFullscreen$5":
                if (isLegacyTaskView(args[1])) {
                    handoffLegacyTaskView(receiver, args[0], args[1]);
                    return null;
                }
                enqueueTransition(receiver, args[0], args[1], 6);
                try {
                    Object task = XposedHelpers.getObjectField(args[1], "mTaskInfo");
                    if (task != null) XposedHelpers.callMethod(args[1], "notifyTaskRemovalStarted", task);
                } catch (Throwable ignored) { }
                return null;
            default: throw new IllegalStateException("Unsupported native Shell operation: " + name);
        }
    }

    static Object taskLeash(Object organizer, int taskId) {
        Method getter = method(organizer, "getTaskLeash", new Object[]{taskId});
        if (getter != null) return invoke(getter, organizer, new Object[]{taskId});
        synchronized (XposedHelpers.getObjectField(organizer, "mLock")) {
            Object appeared = XposedHelpers.callMethod(XposedHelpers.getObjectField(organizer, "mTasks"), "get", taskId);
            return appeared == null ? null : XposedHelpers.callMethod(appeared, "getLeash");
        }
    }

    private static Object taskViewSurface(Object controller) {
        Method getter = method(controller, "getSurfaceControl", new Object[0]);
        if (getter != null) return invoke(getter, controller, new Object[0]);
        return fieldIfPresent(controller, "mSurfaceControl");
    }

    private static Object surfaceTransaction(ClassLoader loader) {
        try {
            return construct(Class.forName("android.view.SurfaceControl$Transaction", false, loader));
        } catch (ClassNotFoundException error) {
            throw new IllegalStateException("SurfaceControl.Transaction unavailable", error);
        }
    }

    private static Object taskInfoBounds(Object info) {
        try {
            Object bounds = XposedHelpers.callMethod(info, "getBounds");
            if (bounds != null) return bounds;
        } catch (Throwable ignored) { }
        try {
            Object bounds = XposedHelpers.getObjectField(info, "bounds");
            if (bounds != null) return bounds;
        } catch (Throwable ignored) { }
        return emptyRect();
    }

    private static Object emptyRect() {
        try {
            return Class.forName("android.graphics.Rect").getDeclaredConstructor().newInstance();
        } catch (Throwable unavailable) {
            return null;
        }
    }

    static void runLegacyInSync(Object controller, Consumer<Object> onTransaction) {
        Object queue = XposedHelpers.getObjectField(controller, "mSyncQueue");
        ClassLoader loader = queue.getClass().getClassLoader();
        try {
            Class<?> type = Class.forName(
                    "com.android.wm.shell.common.SyncTransactionQueue$TransactionRunnable", false, loader);
            Object callback = Proxy.newProxyInstance(loader, new Class<?>[]{type}, (proxy, method, args) -> {
                if ("runWithTransaction".equals(method.getName())) onTransaction.accept(args[0]);
                return null;
            });
            XposedHelpers.callMethod(queue, "runInSync", callback);
        } catch (ClassNotFoundException error) {
            throw new IllegalStateException("MIUI SyncTransactionQueue callback unavailable", error);
        }
    }

    private static void queueLegacyWct(Object controller, Object wct, Consumer<Object> onTransaction) {
        Object queue = fieldIfPresent(controller, "mSyncQueue");
        if (queue != null) {
            try {
                ClassLoader loader = queue.getClass().getClassLoader();
                Class<?> runnableType = Class.forName(
                        "com.android.wm.shell.common.SyncTransactionQueue$TransactionRunnable",
                        false, loader);
                Object callback = Proxy.newProxyInstance(loader, new Class<?>[]{runnableType},
                        (proxy, method, args) -> {
                            if ("runWithTransaction".equals(method.getName()) && args != null && args.length > 0)
                                onTransaction.accept(args[0]);
                            return null;
                        });
                Method submit = method(queue, "queue", new Object[]{wct});
                Method register = method(queue, "runInSync", new Object[]{callback});
                if (submit == null || register == null)
                    throw new IllegalStateException("MIUI SyncTransactionQueue methods unavailable");
                invoke(submit, queue, new Object[]{wct});
                invoke(register, queue, new Object[]{callback});
                return;
            } catch (ClassNotFoundException error) {
                throw new IllegalStateException("MIUI SyncTransactionQueue callback unavailable", error);
            }
        }
        try {
            Object organizer = construct(Class.forName("android.window.WindowOrganizer",
                    false, controller.getClass().getClassLoader()));
            XposedHelpers.callMethod(organizer, "applyTransaction", wct);
            Object tx = surfaceTransaction(controller.getClass().getClassLoader());
            try {
                onTransaction.accept(tx);
                XposedHelpers.callMethod(tx, "apply");
            } finally {
                XposedHelpers.callMethod(tx, "close");
            }
        } catch (ClassNotFoundException error) {
            throw new IllegalStateException("WindowOrganizer unavailable", error);
        }
    }

    private static void applyLegacyTaskSurface(Object controller, Object leash, Object parent,
            Object bounds, boolean side, Object tx) {
        if (leash == null || parent == null) return;
        if (!Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))
                || !Boolean.TRUE.equals(XposedHelpers.callMethod(parent, "isValid"))) return;
        XposedHelpers.callMethod(tx, "reparent", leash, parent);
        XposedHelpers.callMethod(tx, "setMatrix", leash, 1f, 0f, 0f, 1f);
        XposedHelpers.callMethod(tx, "setPosition", leash, 0f, 0f);
        XposedHelpers.callMethod(tx, "setWindowCrop", leash, side ? bounds : null);
        XposedHelpers.callMethod(tx, "show", leash);
    }

    private static Object startLegacyTaskView(Object[] args) {
        Object controller = args[0];
        Object task = args[1];
        Object canonical = args[2];
        Object wct = args[3];
        Object organizer = XposedHelpers.getObjectField(controller, "mTaskOrganizer");
        Object taskIdValue = fieldIfPresent(task, "taskId");
        if (!(taskIdValue instanceof Number))
            throw new IllegalStateException("Legacy TaskView taskId unavailable");
        int taskId = ((Number) taskIdValue).intValue();
        synchronized (XposedHelpers.getObjectField(organizer, "mLock")) {
            Object current = XposedHelpers.getObjectField(controller, "mTaskToken");
            if (current != null && !current.equals(XposedHelpers.getObjectField(task, "token")))
                throw new IllegalStateException("Legacy TaskView is already occupied");
            if (current == null) call(organizer, "addListenerForTaskId", controller, taskId);
        }
        Object leash = fieldIfPresent(controller, "mTaskLeash");
        if (leash == null) leash = canonical;
        final Object liveLeash = leash;
        Object parent = taskViewSurface(controller);
        Object bounds = taskInfoBounds(task);
        queueLegacyWct(controller, wct, tx -> applyLegacyTaskSurface(
                controller, liveLeash, parent, bounds, true, tx));
        return null;
    }

    private static boolean prepareLegacyTaskViewForMiui(Object[] args) {
        Object controller = args[0], task = args[4], canonical = args[5];
        Object token = XposedHelpers.getObjectField(task, "token");
        Object organizer = XposedHelpers.getObjectField(controller, "mTaskOrganizer");
        Object current = fieldIfPresent(controller, "mTaskToken");
        if (current != null && !current.equals(token))
            throw new IllegalStateException("Legacy TaskView is occupied by another task");
        if (current == null)
            call(organizer, "addListenerForTaskId",
                    controller, ((Number) fieldIfPresent(task, "taskId")).intValue());
        Object leash = fieldIfPresent(controller, "mTaskLeash");
        if (leash == null) leash = canonical;
        Object parent = taskViewSurface(controller);
        if (parent != null && args.length > 2 && args[2] != null) {
            XposedHelpers.callMethod(args[2], "reparent", leash, parent);
            XposedHelpers.callMethod(args[2], "setPosition", leash, 0f, 0f);
            XposedHelpers.callMethod(args[2], "show", leash);
        }
        return Boolean.TRUE.equals(fieldIfPresent(controller, "mSurfaceCreated"));
    }

    private static void handoffLegacyTaskView(Object taskViews, Object wct, Object controller) {
        Object organizer = XposedHelpers.getObjectField(controller, "mTaskOrganizer");
        Object task = fieldIfPresent(controller, "mTaskInfo");
        Object leash = fieldIfPresent(controller, "mTaskLeash");
        if (task == null || leash == null) throw new IllegalStateException("Legacy TaskView has no live task");
        Object root = rootArea(organizer);
        Object parent = call(root, "getDisplayAreaLeash", 0);
        call(taskViews, "unregisterTaskView", controller);
        try {
            call(organizer, "removeListener", controller);
            final Object liveLeash = leash;
            queueLegacyWct(controller, wct, tx -> applyLegacyTaskSurface(
                    controller, liveLeash, parent, emptyRect(), false, tx));
        } finally {
            call(taskViews, "registerTaskView", controller);
        }
    }

    private static void setField(Object receiver, String name, Object value) {
        for (Class<?> c = receiver.getClass(); c != null; c = c.getSuperclass()) {
            try {
                java.lang.reflect.Field field = c.getDeclaredField(name);
                field.setAccessible(true); field.set(receiver, value); return;
            } catch (NoSuchFieldException absent) { }
            catch (ReflectiveOperationException error) { throw new IllegalStateException(name, error); }
        }
        throw new IllegalStateException("Native field unavailable: " + name);
    }

    /** OS2 inlines this binding in TaskViewTransitions.startAnimation. Shell main only. */
    private static boolean prepareLegacyTaskView(Object views, Object[] args) {
        Object controller = args[0], task = args[4], canonical = args[5], wct = args[6];
        Object token = XposedHelpers.getObjectField(task, "token");
        Object oldToken = XposedHelpers.getObjectField(controller, "mTaskToken");
        if (oldToken != null && !oldToken.equals(token))
            throw new IllegalStateException("Refuse to overwrite an occupied native task view");
        Object state = XposedHelpers.callMethod(XposedHelpers.getObjectField(views, "mTaskViews"), "get", controller);
        if (state == null) throw new IllegalStateException("Native task view state is unavailable");
        boolean visible = Boolean.TRUE.equals(XposedHelpers.getObjectField(controller, "mSurfaceCreated"));
        Object base = XposedHelpers.getObjectField(controller, "mTaskViewBase");
        Object bounds = visible ? XposedHelpers.callMethod(base, "getCurrentBoundsOnScreen") : null;
        Object leash = XposedHelpers.getObjectField(controller, "mTaskLeash");
        if (leash == null || leash == canonical || !Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))
                || !XposedHelpers.callMethod(leash, "getLayerId").equals(XposedHelpers.callMethod(canonical, "getLayerId")))
            leash = construct(canonical.getClass(), canonical, "MiStepOs2TaskView");
        setField(controller, "mPendingInfo", null);
        setField(controller, "mTaskInfo", task);
        setField(controller, "mTaskToken", token);
        setField(controller, "mTaskLeash", leash);
        XposedHelpers.setBooleanField(state, "mVisible", visible);
        if (visible) {
            Object parent = XposedHelpers.getObjectField(controller, "mSurfaceControl");
            XposedHelpers.callMethod(args[2], "reparent", leash, parent);
            XposedHelpers.callMethod(args[2], "show", leash);
            if (args[3] != null) {
                XposedHelpers.callMethod(args[3], "reparent", leash, parent);
                XposedHelpers.callMethod(args[3], "setPosition", leash, 0f, 0f);
                XposedHelpers.callMethod(args[3], "setWindowCrop", leash,
                        XposedHelpers.callMethod(bounds, "width"), XposedHelpers.callMethod(bounds, "height"));
            }
            XposedHelpers.callMethod(XposedHelpers.getObjectField(state, "mBounds"), "set", bounds);
            XposedHelpers.callMethod(wct, "setBounds", token, bounds);
            if (hasMethod(controller.getClass(), "applyCaptionInsetsIfNeeded", 0))
                XposedHelpers.callMethod(controller, "applyCaptionInsetsIfNeeded");
        } else XposedHelpers.callMethod(wct, "setHidden", token, true);
        boolean fresh = Boolean.TRUE.equals(args[1]);
        if (fresh) call(XposedHelpers.getObjectField(controller, "mTaskOrganizer"),
                "setInterceptBackPressedOnTaskRoot", token, true);
        Object description = XposedHelpers.getObjectField(task, "taskDescription");
        if (description != null) XposedHelpers.callMethod(base, "setResizeBgColor", args[2],
                XposedHelpers.callMethod(description, "getBackgroundColor"));
        Object listener = XposedHelpers.getObjectField(controller, "mListener");
        if (listener != null) {
            Object id = XposedHelpers.getObjectField(task, "taskId");
            Object activity = XposedHelpers.getObjectField(task, "baseActivity");
            ((java.util.concurrent.Executor) XposedHelpers.getObjectField(controller, "mListenerExecutor")).execute(() -> {
                if (fresh) notifyTaskViewListener(listener, "onTaskCreated",
                        new Object[]{id, activity}, id);
                if (!fresh || !visible) notifyTaskViewListener(listener, "onTaskVisibilityChanged",
                        new Object[]{id, visible}, visible);
            });
        }
        return visible;
    }

    static void notifyTaskViewListener(Object listener, String name, Object[] full, Object... compact) {
        // OS1 的 R8 精简了回调签名。先匹配完整方法，避免把回调自身异常当成缺方法。
        Method callback = method(listener, name, full);
        if (callback != null) invoke(callback, listener, full);
        else XposedHelpers.callMethod(listener, name, compact);
    }

    static Object taskViewController(Object taskView) {
        Method getter = method(taskView, "getController", new Object[0]);
        if (getter != null) return invoke(getter, taskView, new Object[0]);
        // Android 13 的 TaskView 自身就是系统 organizer 的 TaskListener。
        if (isLegacyTaskView(taskView.getClass())) return taskView;
        // AOSP14/OS2 keeps this as a package-private field with no getter.
        return XposedHelpers.getObjectField(taskView, "mTaskViewTaskController");
    }

    static void retireTaskViewForHandoff(Object controller, Object task) {
        Object token = XposedHelpers.getObjectField(controller, "mTaskToken");
        if (token == null || !token.equals(XposedHelpers.getObjectField(task, "token"))) return;

        if (isLegacyTaskView(controller.getClass())) {
            // MIUI 14 has no prepareCloseAnimation. Its TaskView is the
            // organizer listener itself and onTaskVanished is the native
            // binding reset used during a real-surface handoff.
            if (method(controller, "prepareCloseAnimation", new Object[0]) != null)
                call(controller, "prepareCloseAnimation");
            else if (method(controller, "onTaskVanished", new Object[]{task}) != null)
                call(controller, "onTaskVanished", task);
            return;
        }
        Method notify = method(controller, "handleAndNotifyTaskRemoval", new Object[]{task});
        Method reset = method(controller, "resetTaskInfo", new Object[0]);
        if (notify != null && reset != null) {
            // OS2 的 TaskViewTransitions 会在转场持有真实任务层期间解除旧绑定。
            invoke(notify, controller, new Object[]{XposedHelpers.getObjectField(controller, "mTaskInfo")});
            invoke(reset, controller, new Object[0]);
            return;
        }
        if (reset != null && hasCompactRemovalListener(controller.getClass())) {
            // OS1 的 onTaskVanished 会立即摘下任务层。沿用它的原生关闭转场来解除绑定。
            Object listener = XposedHelpers.getObjectField(controller, "mListener");
            if (listener != null) {
                Object id = XposedHelpers.getObjectField(task, "taskId");
                ((java.util.concurrent.Executor) XposedHelpers.getObjectField(controller, "mListenerExecutor"))
                        .execute(() -> notifyTaskViewListener(listener, "onTaskRemovalStarted", new Object[]{id}));
            }
            call(XposedHelpers.getObjectField(controller, "mTaskOrganizer"),
                    "setInterceptBackPressedOnTaskRoot", token, false);
            invoke(reset, controller, new Object[0]);
            return;
        }
        XposedHelpers.callMethod(controller, "onTaskVanished", task);
    }

    private static boolean hasCompactRemovalListener(Class<?> controller) {
        try {
            Class<?> listener = controller.getDeclaredField("mListener").getType();
            return hasMethod(listener, "onTaskRemovalStarted", 0)
                    && !hasMethod(listener, "onTaskRemovalStarted", 1);
        } catch (NoSuchFieldException absent) { return false; }
    }

    /** Canonical initial state for TaskView listeners predating onTaskInfoChanged. */
    static Object currentTaskInfo(Object controller, int taskId) {
        Object organizer = XposedHelpers.getObjectField(controller, "mTaskOrganizer");
        synchronized (XposedHelpers.getObjectField(organizer, "mLock")) {
            Object tasks = XposedHelpers.getObjectField(organizer, "mTasks");
            Object appeared = XposedHelpers.callMethod(tasks, "get", taskId);
            if (appeared == null) return null;
            Object info = XposedHelpers.callMethod(appeared, "getTaskInfo");
            Object token = XposedHelpers.getObjectField(controller, "mTaskToken");
            return info != null && token != null
                    && Integer.valueOf(taskId).equals(XposedHelpers.getObjectField(info, "taskId"))
                    && token.equals(XposedHelpers.getObjectField(info, "token")) ? info : null;
        }
    }

    private static boolean transfer(Object task, Object leash, Object oldOwner, Object newOwner) {
        if (oldOwner == newOwner) return false;
        if (oldOwner != null) XposedHelpers.callMethod(oldOwner, "onTaskVanished", task);
        if (newOwner != null) XposedHelpers.callMethod(newOwner, "onTaskAppeared", task, leash);
        return true;
    }

    private static void addListener(Object organizer, Object listener, int id) {
        if (id < 0) throw new IllegalArgumentException("Only exact task identities may be adopted");
        synchronized (XposedHelpers.getObjectField(organizer, "mLock")) {
            Object listeners = XposedHelpers.getObjectField(organizer, "mTaskListeners");
            if (XposedHelpers.callMethod(listeners, "get", id) != null)
                throw new IllegalArgumentException("Task already has an explicit listener: " + id);
            Object appeared = XposedHelpers.callMethod(XposedHelpers.getObjectField(organizer, "mTasks"), "get", id);
            if (appeared == null) throw new IllegalArgumentException("Task disappeared: " + id);
            Object task = XposedHelpers.callMethod(appeared, "getTaskInfo");
            Object old = XposedHelpers.callMethod(organizer, "getTaskListener", task, false);
            XposedHelpers.callMethod(listeners, "put", id, listener);
            transfer(task, XposedHelpers.callMethod(appeared, "getLeash"), old, listener);
        }
    }

    private static void removeListener(Object organizer, Object listener) {
        synchronized (XposedHelpers.getObjectField(organizer, "mLock")) {
            Object listeners = XposedHelpers.getObjectField(organizer, "mTaskListeners");
            Object tasks = XposedHelpers.getObjectField(organizer, "mTasks");
            List<Object> associated = new ArrayList<>();
            for (int i = (Integer) XposedHelpers.callMethod(tasks, "size") - 1; i >= 0; i--) {
                Object appeared = XposedHelpers.callMethod(tasks, "valueAt", i);
                Object task = XposedHelpers.callMethod(appeared, "getTaskInfo");
                if (XposedHelpers.callMethod(organizer, "getTaskListener", task, false) == listener) associated.add(appeared);
            }
            // Validate the whole set before changing any registration.
            for (int i = (Integer) XposedHelpers.callMethod(listeners, "size") - 1; i >= 0; i--)
                if (XposedHelpers.callMethod(listeners, "valueAt", i) == listener
                        && (Integer) XposedHelpers.callMethod(listeners, "keyAt", i) < 0)
                    throw new IllegalStateException("Refuse to remove a global task listener");
            boolean removed = false;
            for (int i = (Integer) XposedHelpers.callMethod(listeners, "size") - 1; i >= 0; i--) {
                if (XposedHelpers.callMethod(listeners, "valueAt", i) != listener) continue;
                int key = (Integer) XposedHelpers.callMethod(listeners, "keyAt", i);
                if (key < 0) throw new IllegalStateException("Refuse to remove a global task listener");
                XposedHelpers.callMethod(listeners, "removeAt", i); removed = true;
            }
            if (!removed) return;
            for (Object appeared : associated) {
                Object task = XposedHelpers.callMethod(appeared, "getTaskInfo");
                Object next = XposedHelpers.callMethod(organizer, "getTaskListener", task, false);
                transfer(task, XposedHelpers.callMethod(appeared, "getLeash"), null, next);
            }
        }
    }

    static Object transaction(Object organizer, Object transaction, String name, Object token, Object value) {
        if (hasMethod(transaction.getClass(), name, 2)) return call(transaction, name, token, value);
        // MIUI 14's WCT omits these optional role/metrics operations. The
        // system-server lease policy supplies visibility ordering for the
        // exact MiStep side tasks, while the remaining WCT operations proceed.
        if (name.equals("setForceTranslucent")
                || name.equals("setAlwaysOnTop")
                || name.equals("setDensityDpi")) return transaction;
        if (name.equals("setInterceptBackPressedOnTaskRoot")) {
            call(organizer, name, token, value); return transaction;
        }
        // Android 15/OS2 has no per-task launch-adjacent flag. Its fullscreen
        // inverse already restores ordinary bounds/focus, so a false reset is
        // safely a no-op when the method is absent.
        if (name.equals("setDisableLaunchAdjacent") && Boolean.FALSE.equals(value)) return transaction;
        // OS2 likewise has no per-task recents-trimmable bit; fullscreen
        // restoration already owns the task lifecycle in this generation.
        if (name.equals("setTaskTrimmableFromRecents")) return transaction;
        // OS3 has no persistent per-task PIP-disable/exclude flags. A false reset on a
        // task proven to be an ordinary non-bubble root therefore needs no inverse.
        if (Boolean.FALSE.equals(value)
                && (name.equals("setDisablePip") || name.equals("setTaskForceExcludedFromRecents"))) return transaction;
        throw new IllegalStateException("Unsupported WindowContainerTransaction operation: " + name);
    }

    static void setTaskViewVisible(Object transitions, Object controller, boolean visible) {
        Method nativeMethod = method(transitions, "setTaskViewVisible", new Object[]{controller, visible});
        if (nativeMethod != null) {
            invoke(nativeMethod, transitions, new Object[]{controller, visible});
            return;
        }
        if (isLegacyTaskView(controller)) return;
        try { call(transitions, "updateVisibilityState", controller, visible); }
        catch (Throwable ignored) { }
    }


    static Object construct(Class<?> type, Object... args) {
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            Class<?>[] types = constructor.getParameterTypes();
            if (types.length != args.length) continue;
            boolean matches = true;
            for (int i = 0; i < types.length; i++)
                if (args[i] == null ? types[i].isPrimitive() : !boxed(types[i]).isInstance(args[i])) matches = false;
            if (!matches) continue;
            try { constructor.setAccessible(true); return constructor.newInstance(args); }
            catch (InvocationTargetException error) { throw new IllegalStateException(type.getName(), error.getCause()); }
            catch (ReflectiveOperationException error) { throw new IllegalStateException(type.getName(), error); }
        }
        throw new IllegalStateException("Native constructor unavailable: " + type.getName());
    }

    static void applySynchronized(Object taskViews, Object controller, Object wct,
            java.util.function.Consumer<Object> onReady) throws ClassNotFoundException {
        Object transitions = XposedHelpers.getObjectField(taskViews, "mTransitions");
        Object executor = XposedHelpers.getObjectField(transitions, "mMainExecutor");
        Object pool;
        try {
            pool = XposedHelpers.getObjectField(transitions, "mTransactionPool");
        } catch (NoSuchFieldError absent) {
            Object taskViewQueue = XposedHelpers.getObjectField(controller, "mSyncQueue");
            pool = XposedHelpers.getObjectField(taskViewQueue, "mTransactionPool");
        }
        ClassLoader loader = transitions.getClass().getClassLoader();
        String queueName = "com.android.wm.shell.common.SyncTransactionQueue";
        Object queue = construct(Class.forName(queueName, false, loader), pool, executor);
        Class<?> runnableType = Class.forName(queueName + "$TransactionRunnable", false, loader);
        Object callback = java.lang.reflect.Proxy.newProxyInstance(loader, new Class<?>[]{runnableType},
                (proxy, operation, args) -> {
                    if ("runWithTransaction".equals(operation.getName())) onReady.accept(args[0]);
                    return null;
                });
        Method submit = method(queue, "queue", new Object[]{wct});
        Method register = method(queue, "runInSync", new Object[]{callback});
        if (submit == null || register == null)
            throw new IllegalStateException("Native window draw sync unavailable");
        // This queue holds only this WCT. The same Shell executor delivers its callback.
        invoke(submit, queue, new Object[]{wct});
        invoke(register, queue, new Object[]{callback});
    }

    static void createTaskView(Object factory, Object context, java.util.concurrent.Executor callback,
            java.util.function.Consumer<Object> consumer) {
        Method nativeMethod = method(factory, "create", new Object[]{context, callback, consumer});
        if (nativeMethod != null) { invoke(nativeMethod, factory, new Object[]{context, callback, consumer}); return; }
        // MIUI 14 exposes no TaskViewTaskController. Reuse the factory's
        // existing organizer, Shell transitions object and sync queue.
        Object owner = XposedHelpers.getObjectField(factory, "this$0");
        java.util.concurrent.Executor shell = (java.util.concurrent.Executor) XposedHelpers.getObjectField(owner, "mShellExecutor");
        shell.execute(() -> {
            try {
                ClassLoader loader = factory.getClass().getClassLoader();
                Object transitions;
                Class<?> viewType = taskViewClass(loader);
                Object view;
                Object organizer = fieldIfPresent(owner, "mTaskOrganizer");
                Object syncQueue = fieldIfPresent(owner, "mSyncQueue");
                try {
                    transitions = XposedHelpers.getObjectField(owner, "mTaskViewController");
                } catch (NoSuchFieldError legacy) {
                    transitions = fieldIfPresent(owner, "mTaskViewTransitions");
                    if (transitions == null) transitions = fieldIfPresent(owner, "mTransitions");
                }
                try {
                    Class<?> controllerType = Class.forName(
                            "com.android.wm.shell.taskview.TaskViewTaskController", false, loader);
                    Object controller = construct(controllerType, context, organizer, transitions, syncQueue);
                    try {
                        view = construct(viewType, context, controller);
                    } catch (IllegalStateException newer) {
                        view = construct(viewType, context, transitions, controller);
                    }
                } catch (ClassNotFoundException legacy) {
                    view = construct(viewType, context, organizer, transitions, syncQueue);
                }
                final Object created = view;
                callback.execute(() -> consumer.accept(created));
            } catch (RuntimeException error) {
                throw new IllegalStateException("Native task view unavailable", error);
            }
        });
    }

    private static void enqueueTransition(Object taskViews, Object wct, Object controller, int type) {
        try {
            Class<?> pendingType = Class.forName(taskViews.getClass().getName() + "$PendingTransition", false,
                    taskViews.getClass().getClassLoader());
            Constructor<?> constructor = null;
            for (Constructor<?> candidate : pendingType.getDeclaredConstructors())
                if (candidate.getParameterCount() == 4) constructor = candidate;
            if (constructor == null) throw new IllegalStateException("Native pending transition constructor missing");
            constructor.setAccessible(true);
            Object pending = constructor.newInstance(type, wct, controller, null);
            @SuppressWarnings("unchecked") List<Object> queue = (List<Object>) XposedHelpers.getObjectField(taskViews, "mPending");
            queue.add(pending);
            XposedHelpers.callMethod(taskViews, "startNextTransition");
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Native fullscreen transition unavailable", error);
        }
    }
}
