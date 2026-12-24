package com.jiusis.mistep;

public final class CapsuleContentTest {
    private static int checks;

    private static void near(float actual, float expected) {
        checks++;
        if (Math.abs(actual - expected) > .002f) throw new AssertionError(actual + " != " + expected);
    }

    public static void main(String[] ignored) {
        near(CapsuleContent.center(27, -17, 4), 33.5f);
        near(CapsuleContent.center(27, 3, 18), 16.5f);
        near(CapsuleContent.inset(96, 28, 14, 4, 0), 4);
        near(CapsuleContent.inset(96, 28, 14, 4, 6), 6);
        near(CapsuleContent.inset(96, 28, 14, 4, 8), 8);
        near(CapsuleContent.inset(96, 28, 14, 4, 12), 14);
        near(CapsuleContent.inset(96, 44, 12, 5, 9), 5);
        near(CapsuleContent.inset(4, 28, 14, 6, 4), 2);
        near(CapsuleContent.fitCenter(12, 5, 36, 9), 14);
        near(CapsuleContent.fitCenter(36 - 12, 0, 31, 9), 22);
        near(CapsuleContent.fitCenter(20, 0, 6, 8), 3);
        near(CapsuleContent.boundedShift(6, -1, 5, 0, 20, 2), 2);
        near(CapsuleContent.boundedShift(6, 1, 11, 2, 20, 2), 1);
        near(CapsuleContent.boundedShift(6, 0, 18, 2, 14, 2), 0);
        near(CapsuleContent.gap(2, 4), 6);
        near(CapsuleContent.gap(2, 20), 6.8f);
        near(CapsuleContent.gap(2, 60), 16);
        for (int height = 4; height < 200; height++) {
            float radius = height * .5f;
            float last = 0f;
            for (int band = 0; band <= height; band++) {
                float inset = CapsuleContent.inset(height * 3f, height, radius, 3, band * .5f);
                if (inset < last || inset > radius) throw new AssertionError("arc inset must grow");
                last = inset;
                float expected = CapsuleContent.inset(height * 9f, height, radius, 3, band * .5f);
                near(inset, expected);
            }
        }
        System.out.println("Capsule content checks=" + checks + " passed");
    }
}
