"""Replay the production recorder button with a cold native custom tile."""

import os
from pathlib import Path
import subprocess
import sys


root = Path(__file__).resolve().parents[2]
source = (root / 'module/src/main/java/com/jiusis/mistep/MiStepSystemActions.java').read_text(
    encoding='utf-8-sig')
start = source.index('    static void toggleScreenRecord(')
end = source.index('    private static void clickTile(', start)
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
java = out / 'ScreenRecordTest.java'
java.write_text('''import java.lang.reflect.Proxy;
import java.util.*;

public final class ScreenRecordTest {
    private static final String OEM_RECORD_SPEC = "custom(com.miui.screenrecorder/.service.QuickService)";
    private static PendingRecord pendingRecord;
    private static final Map<String, Object> ownedTiles = new HashMap<>();
    private static final Queue<Runnable> queue = new ArrayDeque<>();
    private static final Map<Runnable, Long> delayed = new LinkedHashMap<>();
    private static final Context context = new Context();
    private static Tile hostTile;
    private static int problems, checks;
    private static final Main MAIN = new Main();

    static final class Build { static final class VERSION { static int SDK_INT; } }
    static final class Main {
        void post(Runnable runnable) { queue.add(runnable); }
        void postDelayed(Runnable runnable, long delay) { delayed.put(runnable, delay); }
        void removeCallbacks(Runnable runnable) { delayed.remove(runnable); }
    }
    static final class Context {
        static final String KEYGUARD_SERVICE = "keyguard";
        final KeyguardManager keyguard = new KeyguardManager();
        Object getSystemService(String key) { return keyguard; }
    }
    static final class KeyguardManager {
        boolean locked;
        boolean isKeyguardLocked() { return locked; }
    }
    static final class Toast {
        static final int LENGTH_SHORT = 0;
        static Toast makeText(Context ignored, String text, int duration) { return new Toast(); }
        void show() {}
    }
    public interface Callback { void onStateChanged(Object state); }
    record State(int value) {}
    static final class Tile {
        final List<String> calls = new ArrayList<>();
        final Object nativePanelListener = new Object();
        final Set<Object> listeners = new HashSet<>();
        Callback callback;
        int state = 1, deliveries;
        boolean pendingClick;
        void emitState(int value) {
            state = value;
            if (callback != null) callback.onStateChanged(new State(state));
        }
        void setListening(Object token, boolean listening) {
            if (listening) {
                calls.add("listen");
                listeners.add(token);
                if (pendingClick) {
                    deliveries++;
                    pendingClick = false;
                }
            } else {
                calls.add("release");
                listeners.remove(token);
            }
        }
    }
    static final class XposedHelpers {
        static Class<?> findClass(String name, ClassLoader loader) { return Callback.class; }
        static int getIntField(Object target, String name) {
            if (!"state".equals(name)) throw new AssertionError(name);
            return ((State) target).value();
        }
        static Object callMethod(Object target, String name, Object... arguments) {
            if (target == context && "createTile".equals(name)) return new Tile();
            Tile tile = (Tile) target;
            switch (name) {
                case "getState": return new State(tile.state);
                case "addCallback":
                    tile.callback = (Callback) arguments[0];
                    tile.emitState(tile.state);
                    return null;
                case "removeCallback":
                    if (tile.callback != arguments[0]) throw new AssertionError("wrong callback");
                    tile.callback = null;
                    return null;
                case "setListening":
                    tile.setListening(arguments[0], (boolean) arguments[1]);
                    return null;
                case "isDestroyed": return false;
                default: throw new AssertionError(name);
            }
        }
    }
    static Object requireHost() { return context; }
    static Object findTile(Object host, String name) {
        if (!OEM_RECORD_SPEC.equals(name)) throw new AssertionError(name);
        return hostTile;
    }
    static void clickAvailableTile(Object target) {
        Tile tile = (Tile) target;
        tile.calls.add("click");
        if (tile.listeners.isEmpty()) tile.pendingClick = true;
        else tile.deliveries++;
    }
    static void request(Context ignored, String key, String title, Runnable action) {
        if (!context.keyguard.locked) action.run();
    }
    static void logFailure(String action, Throwable error) { problems++; }
''' + source[start:end] + '''
    private static void flush() {
        while (!queue.isEmpty()) queue.remove().run();
    }
    private static void runDelayed(long time) {
        List<Runnable> due = delayed.entrySet().stream().filter(entry -> entry.getValue() == time)
                .map(Map.Entry::getKey).toList();
        for (Runnable runnable : due) {
            delayed.remove(runnable);
            runnable.run();
        }
    }
    private static Tile reset(int sdk) {
        pendingRecord = null;
        queue.clear();
        delayed.clear();
        ownedTiles.clear();
        Build.VERSION.SDK_INT = sdk;
        context.keyguard.locked = false;
        return hostTile = new Tile();
    }
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
    public static void main(String[] args) {
        Tile cold = reset(34);
        toggleScreenRecord(context);
        toggleScreenRecord(context);
        check(cold.calls.equals(List.of("listen")), "A14 cached state must only start listening");
        flush();
        check(cold.calls.equals(List.of("listen", "click")), "one click follows native listening");
        check(cold.deliveries == 1 && !cold.pendingClick, "actual recorder service receives the click");
        check(pendingRecord == null && cold.callback == null, "dispatch detaches its state callback");
        runDelayed(1000L);
        check(cold.listeners.isEmpty(), "temporary listener is released");

        Tile nativePanel = reset(34);
        nativePanel.listeners.add(nativePanel.nativePanelListener);
        toggleScreenRecord(context);
        flush();
        runDelayed(1000L);
        check(nativePanel.deliveries == 1, "an expanded stock panel still records once");
        check(nativePanel.listeners.equals(Set.of(nativePanel.nativePanelListener)),
                "release preserves the native panel listener");

        Tile waiting = reset(34);
        waiting.state = 0;
        toggleScreenRecord(context);
        flush();
        check(waiting.calls.equals(List.of("listen")), "unavailable state cannot dispatch");
        waiting.emitState(1);
        flush();
        check(waiting.deliveries == 1, "state update completes a cold request");

        Tile locked = reset(34);
        toggleScreenRecord(context);
        context.keyguard.locked = true;
        flush();
        runDelayed(1000L);
        check(locked.deliveries == 0 && locked.listeners.isEmpty(), "lock before dispatch cancels");

        Tile timedOut = reset(34);
        timedOut.state = 0;
        toggleScreenRecord(context);
        flush();
        runDelayed(2500L);
        runDelayed(1000L);
        timedOut.emitState(1);
        check(timedOut.deliveries == 0 && timedOut.listeners.isEmpty() && problems == 1,
                "timeout releases listening without leaving a queued recording");

        for (int sdk : new int[]{33, 35, 36, 37}) {
            Tile other = reset(sdk);
            other.listeners.add(other.nativePanelListener);
            toggleScreenRecord(context);
            if (sdk > 34) {
                check(other.calls.equals(List.of("click")) && other.deliveries == 1,
                        "native recorder path changed on SDK " + sdk);
            } else {
                check(other.calls.equals(List.of("listen")) && other.deliveries == 0,
                        "MIUI 14 recorder listener was not installed on SDK " + sdk);
                flush();
                check(other.calls.equals(List.of("listen", "click")) && other.deliveries == 1,
                        "MIUI 14 recorder click did not follow the native state callback on SDK " + sdk);
            }
        }
        System.out.println("Native recorder tile listening checks=" + checks + " passed");
    }
}
''', encoding='utf-8')

jdk = Path(os.environ['MISTEP_JAVA_BIN'])
subprocess.run([str(jdk / 'javac.exe'), '-encoding', 'UTF-8', '--release', '17',
                '-d', str(out), str(java)], check=True)
subprocess.run([str(jdk / 'java.exe'), '-cp', str(out), 'ScreenRecordTest'], check=True)
