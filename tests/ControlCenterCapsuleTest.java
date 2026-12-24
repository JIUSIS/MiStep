package com.jiusis.mistep;

public final class ControlCenterCapsuleTest {
    private static int checks;
    private static void check(boolean value) { checks++; if (!value) throw new AssertionError("check " + checks); }

    public static void main(String[] args) {
        // 28dp of painted height gives the reference 14dp corner.
        int reference = Math.round(ControlCenterCapsule.REFERENCE_HEIGHT_DP * 3f);
        check(ControlCenterCapsule.radius(reference) == reference / 2f);
        check(ControlCenterCapsule.radius(reference) / 3f == 14f);
        check(ControlCenterCapsule.radius(0) == 0f);
        check(ControlCenterCapsule.REFERENCE_HEIGHT_DP == 28f);
        check(ControlCenterCapsule.REFERENCE_WIDTH_DP == 96f);

        // The toolbar row floats the capsule by at most 1dp on each side.
        int header = Math.round(28f * 3f);
        float inset = ControlCenterCapsule.verticalInset(header, 3f);
        check(inset > 0f && inset <= 3f);
        float capsuleHeight = header - 2 * inset;
        check(capsuleHeight > header * .8f && capsuleHeight < header);
        check(Math.abs(ControlCenterCapsule.radius(capsuleHeight) / 3f - 13f) < .5f);
        check(ControlCenterCapsule.verticalInset(4, 3f) <= 4f * .06f + 1e-4f);
        check(ControlCenterCapsule.verticalInset(0, 3f) == 0f);

        // The capsule spans the live title slot and never leaves the toolbar.
        int width = 1200;
        for (int titleInset : new int[]{0, 8, 152, 456, 600, 900}) {
            int left = ControlCenterCapsule.left(titleInset, width);
            int right = ControlCenterCapsule.right(titleInset, width);
            check(left >= 0 && right <= width && left <= right);
            check(left == width - right);
            if (titleInset <= width / 2) {
                check(left == titleInset);
                check(right == width - titleInset);
            } else {
                check(left == width / 2 && right == width / 2);
            }
        }
        // Nominal phone slot: 1200px at density 3 renders the 96dp reference pill.
        check(ControlCenterCapsule.right(456, width) - ControlCenterCapsule.left(456, width) == 288);
        check(ControlCenterCapsule.left(-40, width) == 0);
        check(ControlCenterCapsule.left(400, 0) == 0 && ControlCenterCapsule.right(400, 0) == 0);
        // 通栏玻璃：1200px/3x 下可见面 24～1176px，高 84px、圆角 42px。
        check(ControlCenterCapsule.barLeft(24) == 24);
        check(ControlCenterCapsule.barRight(24, 1200) == 1176);
        check(ControlCenterCapsule.barLeft(0) == 0);
        check(ControlCenterCapsule.barRight(24, 40) == 24 && ControlCenterCapsule.barRight(0, 40) == 40);
        check(ControlCenterCapsule.radius(84) == 42f);
        check(ControlCenterCapsule.titleSlot(1200, 24, 288) == 288);
        check(ControlCenterCapsule.titleSlot(100, 24, 288) == 52);
        check(ControlCenterCapsule.titleSlot(1200, 24, 0) == 1);
        System.out.println("ControlCenterCapsule " + checks + " checks passed");
    }
}
