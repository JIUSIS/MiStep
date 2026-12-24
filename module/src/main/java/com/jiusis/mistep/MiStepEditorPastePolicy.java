package com.jiusis.mistep;

/** 一键直贴的前置校验：只在同一聚焦输入框、同一应用、近期触摸时放行。 */
final class MiStepEditorPastePolicy {
    static final int MAX_TEXT = 20_000;
    static final long MAX_AGE_MS = 30_000L;

    private MiStepEditorPastePolicy() {}

    /** 焦点与 IME 焦点必须是同一个窗口与同一个编辑器。 */
    static boolean sameEditor(boolean hasFocusWindow, boolean hasEditor,
            boolean focusMatchesEditor, boolean editorTypeEditable) {
        return hasFocusWindow && hasEditor && focusMatchesEditor && editorTypeEditable;
    }

    static boolean textAcceptable(CharSequence text) {
        return text != null && text.length() > 0 && text.length() <= MAX_TEXT
                && !text.toString().isBlank();
    }

    static boolean sameRestoredEditor(int savedUid, int savedField, Object savedWindow, Object savedEditor,
            int uid, int field, Object window, Object editor) {
        if (savedUid < 0 || savedUid != uid || savedField != field
                || savedWindow == null || !savedWindow.equals(window) || editor == null) return false;
        // A View without an ID needs the original connection to identify the field.
        return savedField > 0 || (savedEditor != null && savedEditor.equals(editor));
    }

    /**
     * 放行条件：工作区活跃、未锁屏、同用户、聚焦编辑器一致、文本合法、时间戳未过期。
     */
    static boolean allows(boolean active, boolean locked, boolean sameUser, boolean focusMatches,
            boolean editorEditable, CharSequence text, long timestamp, long now) {
        if (!active || locked || !sameUser || !focusMatches || !editorEditable) return false;
        if (!textAcceptable(text)) return false;
        long age = now - timestamp;
        return age >= 0 && age <= MAX_AGE_MS;
    }
}
