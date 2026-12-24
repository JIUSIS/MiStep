package com.jiusis.mistep;

public final class MiStepContentSourcePolicyTest {
    private static int checks;

    static final class NeatWithGetText {
        public CharSequence getHint() { return "hint"; }
        public CharSequence getText() { return "正文"; }
    }

    static final class NeatWithObfuscatedText {
        public CharSequence getHint() { return "hint"; }
        public CharSequence a() { return "混淆正文"; }
    }

    static final class NeatWithAmbiguousText {
        public CharSequence getHint() { return "hint"; }
        public CharSequence a() { return "a"; }
        public CharSequence k() { return "k"; }
    }

    private static void check(boolean value, String reason) {
        checks++;
        if (!value) throw new AssertionError(reason);
    }

    private static int rgba(int red, int green, int blue) {
        return 0xff000000 | red << 16 | green << 8 | blue;
    }

    public static void main(String[] args) {
        check(MiStepContentSourcePolicy.isActionControlClass("android.widget.Button"),
                "standard text buttons are excluded");
        check(MiStepContentSourcePolicy.isActionControlClass("android.widget.ImageButton"),
                "icon buttons are excluded");
        check(MiStepContentSourcePolicy.isActionControlClass("miui.widget.SeekBar"),
                "sliders are excluded");
        check(!MiStepContentSourcePolicy.isActionControlClass("com.tencent.mm.ui.chat.WxImageView"),
                "message image views remain available");
        check(!MiStepContentSourcePolicy.isActionControlClass("android.widget.TextView"),
                "ordinary text remains available");
        check(MiStepContentSourcePolicy.isWechatNeatTextClassName(
                        "com.tencent.neattextview.textview.view.NeatTextView"),
                "the stable NeatTextView base type is recognized");
        check(!MiStepContentSourcePolicy.isWechatNeatTextClassName(
                        "com.tencent.mm.ui.chatting.ChattingImageBGView"),
                "unrelated WeChat views are not text sources by class name");
        try {
            java.lang.reflect.Method direct = MiStepContentSourcePolicy.resolveNeatTextGetter(
                    NeatWithGetText.class);
            java.lang.reflect.Method obfuscated = MiStepContentSourcePolicy.resolveNeatTextGetter(
                    NeatWithObfuscatedText.class);
            check(direct != null && "getText".equals(direct.getName())
                            && "正文".contentEquals((CharSequence) direct.invoke(new NeatWithGetText())),
                    "public getText is preferred for NeatTextView text");
            check(obfuscated != null && "a".equals(obfuscated.getName())
                            && "混淆正文".contentEquals(
                                    (CharSequence) obfuscated.invoke(new NeatWithObfuscatedText())),
                    "the unique unknown CharSequence getter is resolved without hardcoding its name");
            check(MiStepContentSourcePolicy.resolveNeatTextGetter(NeatWithAmbiguousText.class)
                            == null,
                    "multiple unknown CharSequence getters are rejected conservatively");
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("NeatTextView getter fixture invocation failed", error);
        }
        check("不爽".equals(MiStepContentSourcePolicy.selectedText("好不爽啊", 1, 3)),
                "a valid NeatTextView selection is preferred over its full text");
        check(MiStepContentSourcePolicy.selectedText("好不爽啊", -1, 3) == null
                        && MiStepContentSourcePolicy.selectedText("好不爽啊", 1, 8) == null,
                "invalid text selections are rejected instead of clamped");
        check(MiStepContentSourcePolicy.selectedText("   ", 0, 3) == null
                        && MiStepContentSourcePolicy.boundedText("  好不爽啊  ") != null,
                "blank text is rejected while meaningful text whitespace is preserved");
        check(MiStepContentSourcePolicy.boundedText("x".repeat(
                        MiStepContentSourcePolicy.MAX_TEXT + 1)) == null,
                "oversized reflected text is rejected");
        check(!MiStepContentSourcePolicy.isActionControlMetadata(
                        "test.fixture.MessageSwitch", "android.view.ViewGroup", true),
                "a passive content container must not exclude its children by implementation name");
        check(MiStepContentSourcePolicy.isActionControlMetadata(
                        "test.fixture.CompoundButton", "android.view.ViewGroup", false),
                "an actionable composite control is still excluded");
        check(MiStepContentSourcePolicy.isActionControlMetadata(
                        "test.fixture.PassiveLayout", "android.widget.Button", true),
                "explicit accessibility button role remains excluded");
        check(MiStepContentSourcePolicy.isActionControlMetadata(
                        "test.fixture.CustomImageButton", "android.view.View", false),
                "custom leaf action controls remain excluded");
        check(MiStepContentSourcePolicy.textStillAvailable("一段微信消息", "一段微信消息"),
                "unchanged text remains available");
        check(MiStepContentSourcePolicy.textStillAvailable("一段微信消息", "微信消息"),
                "selection substring remains available");
        check(MiStepContentSourcePolicy.textStillAvailable("微信消息", null),
                "temporary empty read does not cancel prepared text");
        check(!MiStepContentSourcePolicy.textStillAvailable("旧消息", "新消息"),
                "unrelated text replacement is rejected");
        check(MiStepContentSourcePolicy.isWechatTextContent(
                        "com.tencent.mm", true, "微信消息"),
                "recognized NeatTextView text inside a clickable bubble remains draggable");
        check(!MiStepContentSourcePolicy.isWechatTextContent(
                        "com.tencent.mm", false, "微信消息"),
                "wechat image or container without a TextView is not treated as text");
        check(!MiStepContentSourcePolicy.isWechatTextContent(
                        "com.tencent.mobileqq", true, "QQ消息"),
                "other packages keep the generic action-control policy");
        check(MiStepContentSourcePolicy.containsTouch(174, 897, 503, 954, 462, 930)
                        && !MiStepContentSourcePolicy.containsTouch(174, 897, 503, 954, 462, 1012),
                "a nearby username cannot be selected when the original point misses its bounds");
        check(MiStepContentSourcePolicy.containsTouch(547, 1311, 653, 1413, 632, 1356)
                        && !MiStepContentSourcePolicy.containsTouch(547, 1311, 653, 1413, 677, 1371),
                "time text only hit-tests at its own point, never by nearest distance");
        check(MiStepContentSourcePolicy.isWechatBackdrop("com.tencent.mm.ui.chatting.ChattingImageBGView",
                        true, 360, 80, 1200, 2608),
                "the explicit chat wallpaper class is never a drag image candidate");
        check(MiStepContentSourcePolicy.isWechatBackdrop("android.widget.ImageView",
                        true, 1200, 2013, 1200, 2608),
                "a full-width tall chat background is excluded from image candidates");
        check(!MiStepContentSourcePolicy.isWechatBackdrop("android.widget.ImageView",
                        true, 409, 600, 1200, 2608)
                        && !MiStepContentSourcePolicy.isWechatBackdrop("test.fixture.View",
                                false, 1200, 2013, 1200, 2608),
                "real message images remain eligible and large non-image views are not recast");
        check(MiStepContentSourcePolicy.isWechatChatTimestamp("21:37")
                        && MiStepContentSourcePolicy.isWechatChatTimestamp("昨天 18:32")
                        && MiStepContentSourcePolicy.isWechatChatTimestamp("前天 08:05")
                        && MiStepContentSourcePolicy.isWechatChatTimestamp("星期日 21:37")
                        && MiStepContentSourcePolicy.isWechatChatTimestamp("周一 08:05")
                        && MiStepContentSourcePolicy.isWechatChatTimestamp("上午 9:03")
                        && MiStepContentSourcePolicy.isWechatChatTimestamp("2026年12月20日 21:37")
                        && MiStepContentSourcePolicy.isWechatChatTimestamp("12月20日 星期日"),
                "common Chinese chat time and date separators are recognized");
        check(MiStepContentSourcePolicy.isWechatChatMetadata(
                        "21:37", true, true, true, true, true, false, false),
                "a centered narrow single-line chat timestamp is filtered");
        check(!MiStepContentSourcePolicy.isWechatChatMetadata(
                        "21:37", true, true, true, false, true, false, false)
                        && !MiStepContentSourcePolicy.isWechatChatMetadata(
                                "21:37", false, true, true, true, true, false, false),
                "left/right chat text and timestamps outside chat lists remain draggable");
        check(!MiStepContentSourcePolicy.isWechatChatMetadata(
                        "21:37", true, false, true, false, false, false, false),
                "a NeatTextView message containing a time is not treated as a timestamp");
        check(MiStepContentSourcePolicy.isWechatChatMetadata(
                        "有人撤回了一条消息", true, false, true, true, false, false, false)
                        && MiStepContentSourcePolicy.isWechatChatMetadata(
                                "拍了拍", true, true, true, true, false, false, false)
                        && !MiStepContentSourcePolicy.isWechatChatMetadata(
                                "拍了拍", true, true, true, false, false, false, false),
                "centered system notices are filtered without rejecting off-center messages");
        check(MiStepContentSourcePolicy.isWechatChatMetadata(
                        "有人撤回了一条消息", true, true, true, true, false, false, false, true)
                        && !MiStepContentSourcePolicy.isWechatChatMetadata(
                                "有人撤回了一条消息", true, true, true, true, false, false, false,
                                false),
                "system notices require symmetric side margins to avoid rejecting a long message bubble");
        check(MiStepContentSourcePolicy.isWechatChatMetadata(
                        "00:15", true, true, true, false, false, true, false)
                        && !MiStepContentSourcePolicy.isWechatChatMetadata(
                                "00:15", true, true, true, false, false, false, false),
                "video duration is rejected only inside a video control");
        check(MiStepContentSourcePolicy.isWechatChatMetadata(
                        "群员 kendo沐风", true, true, true, false, false, false, true)
                        && !MiStepContentSourcePolicy.isWechatChatMetadata(
                                "普通文字", false, true, true, false, false, false, true)
                        && !MiStepContentSourcePolicy.isWechatChatMetadata(
                                "普通文字", true, false, true, false, false, false, true),
                "only structurally identified plain-text sender labels are filtered");
        check(!MiStepContentSourcePolicy.isWechatChatMetadata(
                        "4000块", true, true, true, false, false, false, false)
                        && !MiStepContentSourcePolicy.isWechatChatMetadata(
                                "21:37", true, true, true, false, false, false, false),
                "short message bubbles remain eligible, including text that resembles a time");

        int[] black = new int[256];
        java.util.Arrays.fill(black, rgba(1, 2, 1));
        check(MiStepContentSourcePolicy.isUniformDark(black),
                "uniform near-black captures are rejected");
        black[130] = rgba(255, 255, 255);
        check(!MiStepContentSourcePolicy.isUniformDark(black),
                "dark images containing actual detail are preserved");
        int[] transparent = new int[256];
        check(!MiStepContentSourcePolicy.isUniformDark(transparent),
                "transparent frames remain handled by their existing alpha check");
        System.out.println("MiStepContentSourcePolicy " + checks + " checks passed");
    }
}
