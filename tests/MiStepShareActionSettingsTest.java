package com.jiusis.mistep;

import java.util.List;

/** 分享栏设置的跨进程编解码：开关位掩码与顺序串（纯逻辑）。 */
public final class MiStepShareActionSettingsTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        List<MiStepShareActions.Id> all = MiStepShareActions.DEFAULT_ORDER;

        // 1) 掩码往返：全开、全关、单开。
        check(MiStepShareActionSettings.fromMask(MiStepShareActionSettings.maskOf(all)).equals(all),
                "all enabled round-trips through the mask");
        check(MiStepShareActionSettings.fromMask(0).isEmpty(), "zero mask disables everything");
        check(MiStepShareActionSettings.maskOf(List.of(MiStepShareActions.Id.MAP))
                == (1 << MiStepShareActions.Id.MAP.ordinal()), "single bit matches the id ordinal");
        check(MiStepShareActionSettings.fromMask(1 << MiStepShareActions.Id.SHELF.ordinal())
                .equals(List.of(MiStepShareActions.Id.SHELF)), "single bit decodes to one action");
        check(MiStepShareActionSettings.maskOf(null) == 0, "null list has no bits");
        check(MiStepShareActionSettings.maskOf(List.of()) == 0, "empty list has no bits");

        // 2) 顺序串：往返、未知 token 跳过、缺失项补默认。
        check(MiStepShareActionSettings.parseOrder(MiStepShareActionSettings.orderText(all)).equals(all),
                "default order round-trips");
        List<MiStepShareActions.Id> custom = List.of(MiStepShareActions.Id.MAP,
                MiStepShareActions.Id.SHELF, MiStepShareActions.Id.SEARCH,
                MiStepShareActions.Id.TRANSLATE, MiStepShareActions.Id.EDIT_IMAGE);
        check(MiStepShareActionSettings.parseOrder(MiStepShareActionSettings.orderText(custom)).equals(custom),
                "custom order round-trips");
        check(MiStepShareActionSettings.parseOrder("MAP,NOPE,,,,SHELF").subList(0, 2)
                .equals(List.of(MiStepShareActions.Id.MAP, MiStepShareActions.Id.SHELF)),
                "unknown and empty tokens are skipped");
        check(MiStepShareActionSettings.parseOrder("MAP").size() == all.size(),
                "missing ids are appended from the defaults");
        check(MiStepShareActionSettings.parseOrder("").equals(all), "empty text yields the default order");
        check(MiStepShareActionSettings.parseOrder(null).equals(all), "null text yields the default order");
        check(MiStepShareActionSettings.parseOrder("MAP,MAP,SHELF").get(1)
                .equals(MiStepShareActions.Id.SHELF), "duplicate tokens are ignored");

        // 3) 顺序串本身不能带上空格等无关字符。
        check(MiStepShareActionSettings.orderText(custom).equals("MAP,SHELF,SEARCH,TRANSLATE,EDIT_IMAGE"),
                "order text is a plain comma list");

        System.out.println("MiStepShareActionSettings: " + checks + " checks passed");
    }
}
