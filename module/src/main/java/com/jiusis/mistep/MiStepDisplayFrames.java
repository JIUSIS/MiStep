package com.jiusis.mistep;

import java.lang.reflect.Constructor;
import java.util.function.Supplier;
import de.robv.android.xposed.XposedHelpers;

final class MiStepDisplayFrames {
    private static final String WM_CUTOUT = "com.android.server.wm.utils.WmDisplayCutout";

    private MiStepDisplayFrames() {}

    static Object create(ClassLoader loader, Object info, Object cutout, Object corners,
            Object privacy, Supplier<Object> shape) {
        Class<?> frames = XposedHelpers.findClass("com.android.server.wm.DisplayFrames", loader);
        Object insets = XposedHelpers.newInstance(
                XposedHelpers.findClass("android.view.InsetsState", loader));
        for (Constructor<?> constructor : frames.getDeclaredConstructors()) {
            Class<?>[] parameters = constructor.getParameterTypes();
            if (parameters.length != 6 || parameters[0] != int.class
                    || !parameters[1].isInstance(insets) || !parameters[2].isInstance(info)
                    || !parameters[3].getName().equals(WM_CUTOUT)
                    || !parameters[4].isInstance(corners) || !parameters[5].isInstance(privacy))
                continue;
            // Android 13 的窗口管理器按显示 ID 和包装后的切口初始化，没有 DisplayShape。
            int width = XposedHelpers.getIntField(info, "logicalWidth");
            int height = XposedHelpers.getIntField(info, "logicalHeight");
            Object wrappedCutout = XposedHelpers.callStaticMethod(
                    parameters[3], "computeSafeInsets", cutout, width, height);
            try {
                constructor.setAccessible(true);
                return constructor.newInstance(XposedHelpers.getIntField(info, "displayId"),
                        insets, info, wrappedCutout, corners, privacy);
            } catch (ReflectiveOperationException error) {
                throw new IllegalStateException("Legacy DisplayFrames constructor failed", error);
            }
        }
        return XposedHelpers.newInstance(frames, insets, info, cutout, corners, privacy, shape.get());
    }
}
