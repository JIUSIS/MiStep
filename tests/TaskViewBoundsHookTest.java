package com.jiusis.mistep;

import android.graphics.Rect;

import java.util.List;

/**
 * R8 合成入口识别的离线验证：不同 lambda 编号、合并类（$r8$classId）与缺字段形态。
 */
public final class TaskViewBoundsHookTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    static final class FakeTransitions {
        void setTaskBounds(FakeController controller, Rect rect) { }
        void lambda$setTaskBounds$17(FakeController controller, Rect rect) { }
        void lambda$setTaskBounds$6(FakeController controller, Rect rect) { }
        void otherName(FakeController controller, Rect rect) { }
        void lambda$updateSurface$3(FakeController controller) { }
    }

    static final class FakeController { }

    static final class FakeTransitions$$ExternalSyntheticLambda0 implements Runnable {
        FakeTransitions f$0;
        FakeController f$1;
        Rect f$2;

        FakeTransitions$$ExternalSyntheticLambda0(FakeTransitions owner, FakeController controller, Rect area) {
            f$0 = owner;
            f$1 = controller;
            f$2 = area;
        }

        @Override public void run() { }
    }

    /** R8 合并后的形态：多一个 $r8$classId，同一 run 里按编号分派。 */
    static final class FakeTransitions$$ExternalSyntheticLambda3 implements Runnable {
        int $r8$classId;
        FakeTransitions owner;
        FakeController controller;
        Rect area;

        FakeTransitions$$ExternalSyntheticLambda3(int id, FakeTransitions owner, FakeController controller, Rect area) {
            $r8$classId = id;
            this.owner = owner;
            this.controller = controller;
            this.area = area;
        }

        @Override public void run() { }
    }

    /** 缺 Rect 字段的合成类：必须被排除。 */
    static final class FakeTransitions$$ExternalSyntheticLambda1 implements Runnable {
        FakeTransitions owner;
        FakeController controller;

        @Override public void run() { }
    }

    /** 合并 Lambda 里混入非 Rect 的角色字段：识别阶段可命中，覆写阶段必须拒绝。 */
    static final class FakeTransitions$$ExternalSyntheticLambda4 implements Runnable {
        Object f$0;
        Object f$1;
        Object f$2;

        FakeTransitions$$ExternalSyntheticLambda4(Object owner, Object controller, Object area) {
            f$0 = owner;
            f$1 = controller;
            f$2 = area;
        }

        @Override public void run() { }
    }

    /** R8 合并后字段被擦成 Object、且顺序不固定：只能按运行时类型识别。 */
    static final class FakeTransitions$$ExternalSyntheticLambda2 implements Runnable {
        Object f$2;
        Object f$0;
        Object f$1;

        FakeTransitions$$ExternalSyntheticLambda2(Object area, Object owner, Object controller) {
            f$2 = area;
            f$0 = owner;
            f$1 = controller;
        }

        @Override public void run() { }
    }

    public static void main(String[] args) {
        List<java.lang.reflect.Method> split =
                TaskViewBoundsHook.splitBoundsMethods(FakeTransitions.class, FakeController.class, Rect.class);
        check(split.size() == 2, "two split setTaskBounds methods found");
        for (java.lang.reflect.Method method : split)
            check(!method.getName().equals("setTaskBounds"), "direct method stays with its own hook");

        List<Class<?>> synthetics = TaskViewBoundsHook.syntheticTypes(
                FakeTransitions.class, TaskViewBoundsHookTest.class.getClassLoader(),
                FakeController.class, Rect.class);
        check(synthetics.size() == 4, "only synthetic classes holding all three roles are accepted");
        check(synthetics.contains(FakeTransitions$$ExternalSyntheticLambda0.class), "lambda 0 discovered");
        check(synthetics.contains(FakeTransitions$$ExternalSyntheticLambda3.class), "merged lambda 3 discovered");
        check(synthetics.contains(FakeTransitions$$ExternalSyntheticLambda2.class),
                "Object-erased merged lambda discovered by runtime roles");
        check(synthetics.contains(FakeTransitions$$ExternalSyntheticLambda4.class),
                "erased role fields are candidates until the runtime value is checked");
        check(!synthetics.contains(FakeTransitions$$ExternalSyntheticLambda1.class), "class without Rect rejected");

        List<java.lang.reflect.Method> entries = TaskViewBoundsHook.entryPoints(
                FakeTransitions$$ExternalSyntheticLambda0.class);
        check(entries.size() == 1 && entries.get(0).getName().equals("run"), "runnable entry point");

        FakeTransitions transitions = new FakeTransitions();
        Rect original = new Rect(0, 0, 100, 200);
        FakeTransitions$$ExternalSyntheticLambda0 lambda =
                new FakeTransitions$$ExternalSyntheticLambda0(transitions, new FakeController(), original);
        Rect replacement = new Rect(5, 6, 7, 8);
        check(TaskViewBoundsHook.rewrite(lambda, FakeTransitions.class, FakeController.class, Rect.class,
                transitions, controller -> replacement), "owned controller rewritten");
        check(lambda.f$2 == replacement, "rect field replaced by type");
        check(!TaskViewBoundsHook.rewrite(lambda, FakeTransitions.class, FakeController.class, Rect.class,
                new FakeTransitions(), controller -> new Rect(9, 9, 9, 9)), "foreign transitions ignored");
        check(lambda.f$2 == replacement, "foreign transitions keep native rect");
        check(!TaskViewBoundsHook.rewrite(lambda, FakeTransitions.class, FakeController.class, Rect.class,
                transitions, controller -> null), "unknown controller leaves rect untouched");

        Rect merged = new Rect(0, 0, 10, 20);
        FakeTransitions$$ExternalSyntheticLambda3 combined =
                new FakeTransitions$$ExternalSyntheticLambda3(7, transitions, new FakeController(), merged);
        check(TaskViewBoundsHook.rewrite(combined, FakeTransitions.class, FakeController.class, Rect.class,
                transitions, controller -> replacement), "merged lambda ignored $r8$classId");
        check(combined.area == replacement, "merged lambda rect rewritten");

        Rect erased = new Rect(0, 0, 30, 40);
        FakeTransitions$$ExternalSyntheticLambda2 objectFields =
                new FakeTransitions$$ExternalSyntheticLambda2(erased, transitions, new FakeController());
        check(!TaskViewBoundsHook.rewrite(objectFields, FakeTransitions.class, FakeController.class, Rect.class,
                new FakeTransitions(), controller -> replacement), "foreign owner rejected on Object fields");
        check(objectFields.f$2 == erased, "foreign owner keeps the native rect");
        check(TaskViewBoundsHook.rewrite(objectFields, FakeTransitions.class, FakeController.class, Rect.class,
                transitions, controller -> replacement), "Object-typed fields resolved at runtime");
        check(objectFields.f$2 == replacement, "Object-typed rect field replaced by role");

        // 合并 Lambda 的第三个角色字段当前不是 Rect：必须原样保留，绝不覆盖。
        Object notARect = "not-a-rect";
        FakeTransitions$$ExternalSyntheticLambda4 notRectLambda = new FakeTransitions$$ExternalSyntheticLambda4(
                transitions, new FakeController(), notARect);
        check(!TaskViewBoundsHook.rewrite(notRectLambda, FakeTransitions.class, FakeController.class, Rect.class,
                transitions, controller -> replacement), "non-Rect role field is never rewritten");
        check(notRectLambda.f$2 == notARect, "non-Rect role field keeps its value");

        // 角色字段当前为 null：同样不覆写。
        FakeTransitions$$ExternalSyntheticLambda4 nullRectLambda = new FakeTransitions$$ExternalSyntheticLambda4(
                transitions, new FakeController(), null);
        check(!TaskViewBoundsHook.rewrite(nullRectLambda, FakeTransitions.class, FakeController.class, Rect.class,
                transitions, controller -> replacement), "null role field is never rewritten");
        check(nullRectLambda.f$2 == null, "null role field keeps null");

        System.out.println("TaskViewBoundsHook: " + checks + " checks passed");
    }
}
