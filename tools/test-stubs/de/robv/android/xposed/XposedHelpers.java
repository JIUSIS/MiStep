package de.robv.android.xposed;

/** JVM-only test double (shadows xposed-api stub at runtime) used by DesktopLaunchBridgeAbortTest. */
public final class XposedHelpers {
    private XposedHelpers() {}

    public static Object callMethod(Object receiver, String name, Object... args) {
        if (receiver == null) throw new IllegalArgumentException("null receiver for " + name);
        int count = args == null ? 0 : args.length;
        for (java.lang.reflect.Method m : receiver.getClass().getMethods()) {
            if (!m.getName().equals(name) || m.getParameterCount() != count) continue;
            try {
                m.setAccessible(true);
                return m.invoke(receiver, args);
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw new RuntimeException(e.getCause());
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        }
        // fall back to non-public declared methods (fake classes are usually public)
        for (java.lang.reflect.Method m : receiver.getClass().getDeclaredMethods()) {
            if (!m.getName().equals(name) || m.getParameterCount() != count) continue;
            try {
                m.setAccessible(true);
                return m.invoke(receiver, args);
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw new RuntimeException(e.getCause());
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        }
        throw new RuntimeException("no method " + name + "/" + count + " on " + receiver.getClass());
    }
}
