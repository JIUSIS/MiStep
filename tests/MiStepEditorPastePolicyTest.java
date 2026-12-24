package com.jiusis.mistep;

/** 一键直贴策略：同窗同编辑器、文本边界与时间戳过期。 */
public final class MiStepEditorPastePolicyTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        check(MiStepEditorPastePolicy.sameEditor(true, true, true, true), "same window and editor passes");
        check(!MiStepEditorPastePolicy.sameEditor(true, true, false, true), "different editor is refused");
        check(!MiStepEditorPastePolicy.sameEditor(false, true, true, true), "missing focus window refused");
        check(!MiStepEditorPastePolicy.sameEditor(true, false, true, true), "missing editor refused");
        check(!MiStepEditorPastePolicy.sameEditor(true, true, true, false), "non-editable refused");

        check(MiStepEditorPastePolicy.textAcceptable("hello"), "plain text passes");
        check(!MiStepEditorPastePolicy.textAcceptable(""), "empty text refused");
        check(!MiStepEditorPastePolicy.textAcceptable("   "), "blank text refused");
        check(!MiStepEditorPastePolicy.textAcceptable(null), "null text refused");
        check(!MiStepEditorPastePolicy.textAcceptable("x".repeat(MiStepEditorPastePolicy.MAX_TEXT + 1)),
                "oversized text refused");

        Object window = new Object(), connection = new Object(), rebound = new Object();
        check(MiStepEditorPastePolicy.sameRestoredEditor(10123, 88, window, connection,
                10123, 88, window, rebound), "same identified field may reconnect after popup");
        check(!MiStepEditorPastePolicy.sameRestoredEditor(10123, 88, window, connection,
                10123, 89, window, rebound), "another field in the same window is refused");
        check(!MiStepEditorPastePolicy.sameRestoredEditor(10123, 88, window, connection,
                10123, 88, new Object(), rebound), "another window in the same app is refused");
        check(!MiStepEditorPastePolicy.sameRestoredEditor(10123, 88, window, connection,
                10124, 88, window, rebound), "another owner is refused");
        check(!MiStepEditorPastePolicy.sameRestoredEditor(10123, -1, window, connection,
                10123, -1, window, rebound), "unidentified field with a new connection is refused");
        check(MiStepEditorPastePolicy.sameRestoredEditor(10123, -1, window, connection,
                10123, -1, window, connection), "unidentified field with the same connection passes");

        long now = 1_000_000L;
        check(MiStepEditorPastePolicy.allows(true, false, true, true, true, "hi", now - 100, now),
                "fresh paste passes");
        check(!MiStepEditorPastePolicy.allows(false, false, true, true, true, "hi", now, now),
                "inactive workspace refused");
        check(!MiStepEditorPastePolicy.allows(true, true, true, true, true, "hi", now, now),
                "locked screen refused");
        check(!MiStepEditorPastePolicy.allows(true, false, false, true, true, "hi", now, now),
                "other user refused");
        check(!MiStepEditorPastePolicy.allows(true, false, true, false, true, "hi", now, now),
                "focus mismatch refused");
        check(!MiStepEditorPastePolicy.allows(true, false, true, true, true, "hi",
                now - MiStepEditorPastePolicy.MAX_AGE_MS - 1, now), "expired request refused");
        check(!MiStepEditorPastePolicy.allows(true, false, true, true, true, "hi", now + 5, now),
                "future timestamp refused");

        System.out.println("MiStepEditorPastePolicy: " + checks + " checks passed");
    }
}
