package com.jiusis.mistep;

import android.graphics.Rect;
import android.os.IBinder;
import android.text.InputType;

public final class MiStepContentDropTest {
    private static int checks;

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private static class Os1DragState {
        boolean reportDropWindowLock(IBinder target, float x, float y) { return false; }
        boolean reportDropWindowLock(IBinder target, float x, double y) { return false; }
    }

    private static class ModernDragState {
        boolean reportDropWindowLock(IBinder target, float x, float y) { return false; }
        boolean reportDropWindowLockInner(IBinder target, float x, float y) { return false; }
        boolean reportDropWindowLockInner(IBinder target, float x, float y, float rawX, float rawY) { return false; }
    }

    public static void main(String[] args) {
        var old = MiStepContentDrop.dropMethods(Os1DragState.class);
        check(old.size() == 1 && old.get(0).getName().equals("reportDropWindowLock")
                && old.get(0).getParameterCount() == 3, "OS1 boolean drop method installed");
        var current = MiStepContentDrop.dropMethods(ModernDragState.class);
        check(current.size() == 2 && current.stream().allMatch(m -> m.getName().equals("reportDropWindowLockInner")),
                "prefer supported modern entry points without double-hooking the wrapper");
        check(MiStepContentDrop.supportedSignature(
                new Class<?>[]{IBinder.class, float.class, float.class}), "OS2/3 drop signature");
        check(MiStepContentDrop.supportedSignature(
                new Class<?>[]{IBinder.class, float.class, float.class, float.class, float.class}),
                "OS4 drop signature");
        check(!MiStepContentDrop.supportedSignature(
                new Class<?>[]{IBinder.class, float.class, float.class, float.class}), "unknown signature");
        check(!MiStepContentDrop.supportedSignature(
                new Class<?>[]{IBinder.class, double.class, float.class}), "wrong coordinate types");
        check(!MiStepContentDrop.supportedSignature(
                new Class<?>[]{Object.class, float.class, float.class}), "wrong token type");
        check(MiStepContentDrop.ownedAttachment("content", "com.jiusis.mistep.drag"),
                "staged attachment is eligible for a provider-owner share");
        check(!MiStepContentDrop.ownedAttachment("content", "media")
                && !MiStepContentDrop.ownedAttachment("content", "com.jiusis.mistep.drag.other"),
                "do not turn unrelated providers into owner-shares");
        check(!MiStepContentDrop.ownedAttachment("file", "com.jiusis.mistep.drag")
                && !MiStepContentDrop.ownedAttachment(null, null),
                "only direct content URIs are provider-owned attachments");
        MiStepDragTarget target = new MiStepDragTarget(null, 12, 0, 7L, 5L, 0,
                new Rect(820, 1010, 1070, 1410), new Rect(820, 1110, 1070, 1320), false);
        check(!target.contains(900, 1040) && !target.contains(900, 1320), "clipped rows cannot receive");
        check(target.contains(820, 1110) && target.contains(1069, 1319), "visible region uses pixel edges");
        check(!target.contains(Float.NaN, 1150) && !target.contains(900, Float.POSITIVE_INFINITY),
                "nonfinite drop does not hit");
        check(MiStepContentDrop.axis(945, 820, 250, 20, 1080) == 560f, "x in native task coordinates");
        check(MiStepContentDrop.axis(1110, 1010, 400, 30, 1200) == 330f,
                "viewport clipping must not change content scaling");
        Rect mainBounds = new Rect(0, 660, 810, 2400);
        MiStepDragTarget pending = target.promotingTo(mainBounds);
        check(pending.settling() && !pending.main() && pending.acceptsMode(6) && pending.acceptsMode(1),
                "a pending target may have either real WM role during exchange");
        check(pending.contains(200, 850) && pending.contains(900, 1150),
                "drop while exchanging can hit the old cell or predicted main bounds");
        check(!pending.contains(900, 1040) && !pending.contains(900, 1550),
                "deferred delivery still excludes clipped or unrelated cells");
        MiStepDragTarget promoted = pending.inMain(mainBounds);
        check(target.windowMode() == 6 && promoted.windowMode() == 1
                && promoted.taskId() == target.taskId() && promoted.binding() == target.binding(),
                "promotion changes the geometry and required mode of the same task");
        check(promoted.inRenderedArea(200, 850) && promoted.contains(900, 1150)
                && !promoted.inRenderedArea(900, 1150),
                "stationary old-cell drops can use share only, never native main coordinates");
        check(!promoted.settling() && !promoted.acceptsMode(6), "only the confirmed role is now valid");
        check(!target.inOriginalCell(900, 1150) && pending.inOriginalCell(900, 1150)
                && promoted.inOriginalCell(900, 1150), "old-cell identity begins with hover promotion");
        check(!promoted.inOriginalCell(900, 1040) && !promoted.inOriginalCell(200, 850),
                "only the original visible side cell can keep a stationary drop");
        check(!MiStepAppContentSource.supports("com.android.fileexplorer", 12123)
                && !MiStepAppContentSource.supports("com.mi.android.globalFileexplorer", 12124),
                "both file managers keep their selection gestures");
        check(!MiStepAppContentSource.supports("non.app", 1000)
                && MiStepAppContentSource.supports("test.app", 12125), "ordinary app scopes only");
        check("image/jpeg".equals(MiStepDragShare.commonMime("image/jpeg", "image/jpeg")),
                "one exact image format remains available to target apps");
        check("image/*".equals(MiStepDragShare.commonMime("image/jpeg", "image/png")),
                "mixed image formats retain image compatibility");
        check("application/*".equals(MiStepDragShare.commonMime("application/pdf", "application/zip")),
                "PDF and ZIP stay together as a multi-file share");
        check("*/*".equals(MiStepDragShare.commonMime("image/*", "application/pdf"))
                && "*/*".equals(MiStepDragShare.commonMime("*/*", "image/jpeg")),
                "mixed payloads cannot narrow their MIME later");
        check(ZoomCommand.isZoomed("anim 0.72 600 0 260")
                && ZoomCommand.isZoomed("0.72 600 0")
                && !ZoomCommand.isZoomed("1 0 0"),
                "animated and steady zoom states remain visible");
        check(!MiStepAppContentSource.isPasswordVariation(InputType.TYPE_CLASS_TEXT)
                && MiStepAppContentSource.isPasswordVariation(
                        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD)
                && MiStepAppContentSource.isPasswordVariation(
                        InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD),
                "only genuine password input types are masked");
        check(MiStepAppContentSource.MAX_TEXT >= 100_000
                && MiStepPortalInput.MAX_TOUCH_AGE >= 60_000L,
                "relaxed limits support normal long text and holds");
        System.out.println("MiStepContentDrop checks=" + checks + " passed");
    }
}
