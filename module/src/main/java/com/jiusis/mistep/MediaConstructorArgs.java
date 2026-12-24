package com.jiusis.mistep;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * 原生音乐控件构造参数的动态定位。
 *
 * OS2／OS3／OS4 的原生构造函数参数个数与顺序各不相同（已知有 13、18、23 三种），
 * 这里一律按参数类型与字段特征匹配，不再写死参数个数和下标。
 */
final class MediaConstructorArgs {
    private MediaConstructorArgs() {}

    /** 参数对象类型简单名等于 name（或全名等于 name）的下标；未找到返回 -1。 */
    static int indexOfClass(Object[] args, String simpleName) {
        if (args == null || simpleName == null) return -1;
        for (int i = 0; i < args.length; i++) {
            Class<?> type = args[i] == null ? null : args[i].getClass();
            if (type == null) continue;
            if (simpleName.equals(type.getSimpleName()) || simpleName.equals(type.getName())) return i;
        }
        return -1;
    }

    /** 同上，但允许实现类在已知名字后追加后缀（如 MediaViewControllerImpl）。 */
    static int indexOfClassLike(Object[] args, String simpleName) {
        if (args == null || simpleName == null) return -1;
        for (int i = 0; i < args.length; i++) {
            Class<?> type = args[i] == null ? null : args[i].getClass();
            if (type == null) continue;
            String simple = type.getSimpleName();
            if (simple.equals(simpleName) || simple.startsWith(simpleName)) return i;
        }
        return -1;
    }

    /** 参数类型是否为 Kotlin CoroutineScope：接口方法表里有 getCoroutineContext()。 */
    static boolean isCoroutineScope(Class<?> type) {
        if (type == null || type.isPrimitive() || type.isArray()) return false;
        try {
            for (Method method : type.getMethods())
                if (method.getName().equals("getCoroutineContext") && method.getParameterCount() == 0)
                    return true;
        } catch (LinkageError | RuntimeException unavailable) {
            return false;
        }
        return false;
    }

    /**
     * 协程作用域参数的下标；未找到返回 -1。
     * 只有一个候选时直接使用；出现多个候选时只接受与 uiScope 依赖对象相邻的那个，
     * 两侧都有候选则视为歧义并放弃，避免误选无关的协程作用域。
     */
    static int indexOfCoroutineScope(Object[] args, int uiScopeIndex) {
        if (args == null) return -1;
        java.util.List<Integer> found = new java.util.ArrayList<>();
        for (int i = 0; i < args.length; i++)
            if (args[i] != null && isCoroutineScope(args[i].getClass())) found.add(i);
        if (found.isEmpty()) return -1;
        if (found.size() == 1) return found.get(0);
        if (uiScopeIndex < 0) return -1;
        int selected = -1;
        for (int index : found) {
            if (Math.abs(index - uiScopeIndex) != 1) continue;
            if (selected >= 0) return -1;
            selected = index;
        }
        return selected;
    }

    /** 参数对象（含父类）存在指定实例字段的下标；未找到返回 -1。 */
    static int indexOfField(Object[] args, String fieldName) {
        if (args == null || fieldName == null) return -1;
        for (int i = 0; i < args.length; i++)
            if (args[i] != null && field(args[i].getClass(), fieldName) != null) return i;
        return -1;
    }

    /** 含 uiScope 字段的依赖对象下标（OS4 用它持有协程作用域）。 */
    static int indexOfUiScope(Object[] args) {
        return indexOfField(args, "uiScope");
    }

    /** 按字段名查找字段（含父类），非静态实例字段才返回。 */
    static Field field(Class<?> type, String name) {
        if (type == null || name == null) return null;
        for (Class<?> current = type; current != null && current != Object.class;
                current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (!field.getName().equals(name) || Modifier.isStatic(field.getModifiers())) continue;
                field.setAccessible(true);
                return field;
            }
        }
        return null;
    }

    /**
     * 按构造函数的实际参数类型表，从共享实例的同类型字段自动映射实参。
     * 参数最多的可完整映射构造函数优先；无法完整映射时返回 null，由调用方走显式兜底。
     */
    static Object[] mapConstructorArgs(Class<?> type, Object shared) {
        if (type == null || shared == null) return null;
        Constructor<?> selected = null;
        Object[] selectedArgs = null;
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            Object[] mapped = map(constructor, shared);
            if (mapped == null) continue;
            if (selected == null || mapped.length > selectedArgs.length) {
                selected = constructor;
                selectedArgs = mapped;
            }
        }
        return selected == null ? null : selectedArgs;
    }

    private static Object[] map(Constructor<?> constructor, Object shared) {
        Class<?>[] types = constructor.getParameterTypes();
        Object[] mapped = new Object[types.length];
        for (int i = 0; i < types.length; i++) {
            Object value = valueOf(shared, types[i]);
            if (value == null) return null;
            mapped[i] = value;
        }
        return mapped;
    }

    /** 共享实例上同类型字段的值；同类型有多个字段时优先取名称与类型名一致的那个。 */
    private static Object valueOf(Object shared, Class<?> expected) {
        Field fallback = null;
        String preferred = decapitalize(expected.getSimpleName());
        for (Class<?> current = shared.getClass(); current != null && current != Object.class;
                current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType() != expected) continue;
                if (field.getName().equals(preferred)) return read(field, shared);
                if (fallback == null) fallback = field;
            }
        }
        return fallback == null ? null : read(fallback, shared);
    }

    private static Object read(Field field, Object shared) {
        try {
            field.setAccessible(true);
            return field.get(shared);
        } catch (IllegalAccessException | RuntimeException unavailable) {
            return null;
        }
    }

    private static String decapitalize(String name) {
        if (name == null || name.isEmpty()) return "";
        return Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }
}
