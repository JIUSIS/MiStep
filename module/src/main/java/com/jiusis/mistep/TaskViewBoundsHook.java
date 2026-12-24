package com.jiusis.mistep;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * TaskViewTransitions 逻辑边界补丁的入口识别。
 *
 * R8 会把 setTaskBounds 拆成 {@code lambda$setTaskBounds$N} 合成方法，或整体搬进
 * {@code TaskViewTransitions$$ExternalSyntheticLambda*} 合成类；合并后的合成类字段常被擦成
 * Object。本类只按结构与运行时类型匹配：不依赖合成编号、{@code $r8$classId} 或
 * {@code f$0/f$1/f$2} 字段名，使不同机型/版本的 R8 编号变化不再让整套副任务边界守卫失效。
 */
final class TaskViewBoundsHook {
    /** 合成类的探测上限：R8 按需递增编号，正常 ROM 远小于该值。 */
    private static final int SYNTHETIC_PROBE_LIMIT = 64;
    /** 参与三元组枚举的字段上限，避免异常类导致组合爆炸。 */
    private static final int ROLE_FIELD_LIMIT = 32;

    private TaskViewBoundsHook() {}

    /** 名称含 setTaskBounds 且参数恰为 (controller, Rect) 的方法，兼容任意 $N 编号。 */
    static List<Method> splitBoundsMethods(Class<?> transitions, Class<?> controller, Class<?> rect) {
        List<Method> found = new ArrayList<>();
        for (Method method : transitions.getDeclaredMethods()) {
            // 带原名的方法已按名字钩住，这里只补充 R8 拆分后的名字。
            if (method.getName().equals("setTaskBounds")) continue;
            if (!method.getName().contains("setTaskBounds")) continue;
            Class<?>[] types = method.getParameterTypes();
            if (types.length == 2 && types[0] == controller && types[1] == rect) found.add(method);
        }
        return found;
    }

    /** 同包合成的 Runnable/Consumer：字段能组成 (transitions, controller, Rect) 三元组。 */
    static List<Class<?>> syntheticTypes(Class<?> transitions, ClassLoader loader,
            Class<?> controller, Class<?> rect) {
        List<Class<?>> found = new ArrayList<>();
        String prefix = transitions.getName() + "$$ExternalSyntheticLambda";
        for (int index = 0; index < SYNTHETIC_PROBE_LIMIT; index++) {
            Class<?> type;
            try {
                type = Class.forName(prefix + index, false, loader);
            } catch (ClassNotFoundException | LinkageError absent) {
                continue;
            }
            if (!roleCandidates(type, transitions, controller, rect).isEmpty()) found.add(type);
        }
        return found;
    }

    /** 合成类的可执行入口：run()（Runnable）或 accept(T)（Consumer）。 */
    static List<Method> entryPoints(Class<?> type) {
        List<Method> found = new ArrayList<>();
        for (Method method : type.getDeclaredMethods()) {
            String name = method.getName();
            if ((name.equals("run") && method.getParameterCount() == 0)
                    || (name.equals("accept") && method.getParameterCount() == 1)) found.add(method);
        }
        return found;
    }

    /** 按类型查找字段（含父类），忽略字段名；优先精确类型。 */
    static Field field(Class<?> type, Class<?> expected) {
        if (type == null || expected == null) return null;
        for (Class<?> current = type; current != null && current != Object.class;
                current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (field.getType() != expected) continue;
                field.setAccessible(true);
                return field;
            }
        }
        return null;
    }

    /** 字段类型是否可承载目标对象：精确类型、Object（R8 合并擦除）或父类型。 */
    static boolean holds(Class<?> fieldType, Class<?> expected) {
        return fieldType == expected || fieldType == Object.class
                || fieldType.isAssignableFrom(expected);
    }

    /** 枚举所有 (transitions, controller, Rect) 字段三元组，供运行时逐一验证。 */
    static List<Field[]> roleCandidates(Class<?> type, Class<?> transitions,
            Class<?> controller, Class<?> rect) {
        List<Field[]> found = new ArrayList<>();
        if (type == null) return found;
        List<Field> fields = new ArrayList<>();
        for (Class<?> current = type; current != null && current != Object.class;
                current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields())
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers()) && fields.size() < ROLE_FIELD_LIMIT)
                    fields.add(field);
        }
        for (Field owner : fields) {
            if (!holds(owner.getType(), transitions)) continue;
            for (Field target : fields) {
                if (target == owner || !holds(target.getType(), controller)) continue;
                for (Field area : fields) {
                    if (area == owner || area == target || !holds(area.getType(), rect)) continue;
                    owner.setAccessible(true);
                    target.setAccessible(true);
                    area.setAccessible(true);
                    found.add(new Field[]{owner, target, area});
                }
            }
        }
        return found;
    }

    /**
     * 按字段类型改写合成对象的 Rect。
     * 只有对象属于当前 TaskViewTransitions、控制器由本宿主拥有、且该字段当前确实持有 Rect
     * 时才写入；合并 Lambda 里被擦成 Object 的其它角色字段绝不被覆盖。
     */
    static boolean rewrite(Object lambda, Class<?> transitions, Class<?> controller, Class<?> rect,
            Object expectedTransitions, Function<Object, Object> bounds) {
        if (lambda == null || expectedTransitions == null) return false;
        for (Field[] roles : roleCandidates(lambda.getClass(), transitions, controller, rect)) {
            try {
                if (roles[0].get(lambda) != expectedTransitions) continue;
                Object controllerValue = roles[1].get(lambda);
                if (controllerValue == null || !controller.isInstance(controllerValue)) continue;
                Object currentRect = roles[2].get(lambda);
                if (!rect.isInstance(currentRect)) continue;
                Object next = bounds.apply(controllerValue);
                if (next == null || !rect.isInstance(next)) continue;
                roles[2].set(lambda, next);
                return true;
            } catch (IllegalAccessException | RuntimeException unavailable) {
                return false;
            }
        }
        return false;
    }
}
