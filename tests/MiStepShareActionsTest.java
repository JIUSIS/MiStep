package com.jiusis.mistep;

import java.util.List;

/** 分享栏内置动作：内容类型匹配、开关过滤、顺序与回退地址。 */
public final class MiStepShareActionsTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        List<MiStepShareActions.Id> all = MiStepShareActions.DEFAULT_ORDER;
        check(MiStepShareActions.available(MiStepShareActions.Kind.TEXT, all, all).equals(
                List.of(MiStepShareActions.Id.SHELF, MiStepShareActions.Id.SEARCH,
                        MiStepShareActions.Id.TRANSLATE, MiStepShareActions.Id.MAP)),
                "text keeps every text action in default order");
        check(MiStepShareActions.available(MiStepShareActions.Kind.IMAGE, all, all).equals(
                List.of(MiStepShareActions.Id.SHELF, MiStepShareActions.Id.EDIT_IMAGE)),
                "image keeps shelf and edit only");
        check(MiStepShareActions.available(MiStepShareActions.Kind.FILE, all, all).equals(
                List.of(MiStepShareActions.Id.SHELF)), "files keep only the shelf action");

        // 开关过滤：只保留启用的动作。
        List<MiStepShareActions.Id> enabled = List.of(
                MiStepShareActions.Id.SHELF, MiStepShareActions.Id.MAP);
        check(MiStepShareActions.available(MiStepShareActions.Kind.TEXT, enabled, all).equals(
                List.of(MiStepShareActions.Id.SHELF, MiStepShareActions.Id.MAP)),
                "disabled actions are filtered out");
        check(MiStepShareActions.available(MiStepShareActions.Kind.TEXT, List.of(), all).isEmpty(),
                "all disabled yields no actions");

        // 顺序：用户自定义顺序生效，缺失项按默认顺序补齐。
        List<MiStepShareActions.Id> order = List.of(MiStepShareActions.Id.MAP,
                MiStepShareActions.Id.SHELF, MiStepShareActions.Id.SEARCH);
        check(MiStepShareActions.available(MiStepShareActions.Kind.TEXT, all, order).equals(
                List.of(MiStepShareActions.Id.MAP, MiStepShareActions.Id.SHELF,
                        MiStepShareActions.Id.SEARCH)),
                "custom order is respected");

        check(!"android.intent.action.WEB_SEARCH".isEmpty()
                && MiStepShareActions.action(MiStepShareActions.Id.SEARCH)
                        .equals("android.intent.action.WEB_SEARCH"), "search action string");
        check(MiStepShareActions.action(MiStepShareActions.Id.TRANSLATE)
                .equals("android.intent.action.TRANSLATE"), "translate action string");
        check(MiStepShareActions.action(MiStepShareActions.Id.MAP)
                .equals("android.intent.action.VIEW"), "map uses VIEW");
        check(MiStepShareActions.action(MiStepShareActions.Id.EDIT_IMAGE)
                .equals("android.intent.action.EDIT"), "image edit action string");
        check(MiStepShareActions.action(MiStepShareActions.Id.SHELF).isEmpty(),
                "shelf action stays local");

        check(MiStepShareActions.url(MiStepShareActions.Id.SEARCH, "小米 14").endsWith("q=%E5%B0%8F%E7%B1%B3%2014"),
                "search url encodes spaces as %20");
        check(MiStepShareActions.url(MiStepShareActions.Id.MAP, "望京 & 地铁").equals(
                "geo:0,0?q=%E6%9C%9B%E4%BA%AC%20%26%20%E5%9C%B0%E9%93%81"),
                "map url encodes reserved characters");
        check(MiStepShareActions.url(MiStepShareActions.Id.TRANSLATE, "hello world")
                .equals("https://www.bing.com/translator?text=hello%20world"), "translate url");
        check(MiStepShareActions.url(MiStepShareActions.Id.EDIT_IMAGE, "x") == null,
                "edit has no browser fallback");
        check(MiStepShareActions.encode("") .isEmpty(), "empty text encodes to empty");

        check(MiStepShareActions.label(MiStepShareActions.Id.SHELF).equals("暂存"), "shelf label");
        check(MiStepShareActions.label(MiStepShareActions.Id.EDIT_IMAGE).equals("编辑图片"),
                "edit label");
        check(all.stream().allMatch(id -> MiStepShareActions.railLabel(id).length() == 2),
                "rail uses two-character action labels in the compact slots");
        check(MiStepShareActions.railTitle(MiStepShareActions.Kind.TEXT).equals("分享文字")
                        && MiStepShareActions.railTitle(MiStepShareActions.Kind.IMAGE).equals("分享图片")
                        && MiStepShareActions.railTitle(MiStepShareActions.Kind.FILE).equals("分享文件"),
                "drag title identifies the content type");
        check(MiStepShareActions.supports(MiStepShareActions.Id.SHELF, MiStepShareActions.Kind.FILE),
                "shelf supports files");
        check(!MiStepShareActions.supports(MiStepShareActions.Id.SEARCH, MiStepShareActions.Kind.IMAGE),
                "search never applies to images");

        System.out.println("MiStepShareActions: " + checks + " checks passed");
    }
}
