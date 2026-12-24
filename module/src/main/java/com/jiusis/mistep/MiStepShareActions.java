package com.jiusis.mistep;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * 分享栏内置动作：按内容类型匹配、按用户开关与顺序排序。
 * 纯逻辑部分（匹配/排序/动作串/搜索 URL）不依赖 Android，便于离线验证；
 * 只有构建 Intent 与启动应用需要 Android。
 */
final class MiStepShareActions {
    enum Id { RECOGNIZE, SHELF, SEARCH, TRANSLATE, MAP, EDIT_IMAGE }

    enum Kind { TEXT, IMAGE, FILE }

    static final List<Id> DEFAULT_ORDER = List.of(
            Id.SHELF, Id.SEARCH, Id.TRANSLATE, Id.MAP, Id.EDIT_IMAGE);

    /** 只有这些动作会启动外部应用；暂存在本地完成。 */
    private static final String ACTION_SEARCH = "android.intent.action.WEB_SEARCH";
    private static final String ACTION_TRANSLATE = "android.intent.action.TRANSLATE";
    private static final String ACTION_VIEW = "android.intent.action.VIEW";
    private static final String ACTION_EDIT = "android.intent.action.EDIT";

    private MiStepShareActions() {}

    static String label(Id id) {
        return switch (id) {
            case RECOGNIZE -> "识别文字";
            case SHELF -> "暂存";
            case SEARCH -> "搜索文字";
            case TRANSLATE -> "翻译文字";
            case MAP -> "地图查询";
            case EDIT_IMAGE -> "编辑图片";
        };
    }

    static String railLabel(Id id) {
        return switch (id) {
            case RECOGNIZE -> "识字";
            case SHELF -> "暂存";
            case SEARCH -> "搜索";
            case TRANSLATE -> "翻译";
            case MAP -> "地图";
            case EDIT_IMAGE -> "编辑";
        };
    }

    static String railTitle(Kind kind) {
        return switch (kind) {
            case TEXT -> "分享文字";
            case IMAGE -> "分享图片";
            case FILE -> "分享文件";
        };
    }

    /** 动作是否适用于该类内容。 */
    static boolean supports(Id id, Kind kind) {
        return switch (id) {
            case RECOGNIZE -> kind == Kind.IMAGE;
            case SHELF -> true;
            case SEARCH, TRANSLATE, MAP -> kind == Kind.TEXT;
            case EDIT_IMAGE -> kind == Kind.IMAGE;
        };
    }

    /** 按用户顺序过滤：未启用或类型不符的动作不出现。 */
    static List<Id> available(Kind kind, List<Id> enabled, List<Id> order) {
        List<Id> result = new ArrayList<>();
        for (Id id : order == null || order.isEmpty() ? DEFAULT_ORDER : order) {
            if (enabled != null && !enabled.contains(id)) continue;
            if (supports(id, kind)) result.add(id);
        }
        return result;
    }

    /** 动作对应的系统 Intent action 串。 */
    static String action(Id id) {
        return switch (id) {
            case SEARCH -> ACTION_SEARCH;
            case TRANSLATE -> ACTION_TRANSLATE;
            case MAP -> ACTION_VIEW;
            case EDIT_IMAGE -> ACTION_EDIT;
            case SHELF, RECOGNIZE -> "";
        };
    }

    /** 无匹配应用时的回退地址：搜索/翻译/地图都只走本机默认浏览器或系统地图。 */
    static String url(Id id, String text) {
        String query = encode(text == null ? "" : text.trim());
        return switch (id) {
            case SEARCH -> "https://www.bing.com/search?q=" + query;
            case TRANSLATE -> "https://www.bing.com/translator?text=" + query;
            case MAP -> "geo:0,0?q=" + query;
            default -> null;
        };
    }

    /** UTF-8 百分号编码，空格按 %20 输出（geo:/https: 都接受）。 */
    static String encode(String text) {
        try {
            return URLEncoder.encode(text, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException unsupported) {
            return text;
        }
    }

    /** 构建可启动的 Intent；调用方负责按包名路由或直接启动。 */
    static Intent intent(Context context, Id id, String text, List<Uri> uris) {
        Intent result = new Intent(action(id)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        switch (id) {
            case SEARCH -> result.putExtra(android.app.SearchManager.QUERY, text);
            case TRANSLATE -> result.putExtra(Intent.EXTRA_TEXT, text);
            case MAP -> result.setData(Uri.parse(url(Id.MAP, text)));
            case EDIT_IMAGE -> {
                Uri uri = uris == null || uris.isEmpty() ? null : uris.get(0);
                if (uri == null) return null;
                result.setDataAndType(uri, "image/*")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            case SHELF, RECOGNIZE -> {
                return null;
            }
        }
        return result;
    }

    /** 搜索/翻译没有可用应用时用默认浏览器打开回退地址。 */
    static Intent browserFallback(Id id, String text) {
        String address = url(id, text);
        return address == null ? null : new Intent(Intent.ACTION_VIEW, Uri.parse(address))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
}
