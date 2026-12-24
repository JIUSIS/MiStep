package com.jiusis.mistep;

import android.content.ClipDescription;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import java.util.ArrayList;
import java.util.List;

/** 分享栏内置动作的开关、顺序与已发现目标的使用次数；缺省全开，向后兼容旧配置。 */
final class MiStepShareActionSettings {
    private static final String PREFS = "mistep_share_actions";
    private static final String ENABLED = "enabled", ORDER = "order", USAGE = "usage";
    private static final String MODULE_PACKAGE = "com.jiusis.mistep";

    private MiStepShareActionSettings() {}

    /** 本次拖拽内容的类型：纯文本 / 图片 / 其它文件。 */
    static MiStepShareActions.Kind kind(ClipDescription description) {
        if (description == null) return MiStepShareActions.Kind.FILE;
        if (description.hasMimeType("text/plain") && description.getMimeTypeCount() == 1)
            return MiStepShareActions.Kind.TEXT;
        return description.hasMimeType("image/*")
                ? MiStepShareActions.Kind.IMAGE : MiStepShareActions.Kind.FILE;
    }

    /** 分享栏实际展示的内置动作（已按开关与顺序过滤）。 */
    static List<MiStepShareActions.Id> actions(Context context, ClipDescription description) {
        Bundle remote = remote(context);
        MiStepShareActions.Kind kind = kind(description);
        List<MiStepShareActions.Id> result = MiStepShareActions.available(kind,
                enabled(context, remote), order(context, remote));
        // 单张图片时「识别文字」固定第一格，不受设置开关影响。
        if (kind == MiStepShareActions.Kind.IMAGE && !result.contains(MiStepShareActions.Id.RECOGNIZE))
            result.add(0, MiStepShareActions.Id.RECOGNIZE);
        return result;
    }

    /** 模块进程写、SystemUI 进程读：跨进程只走设置 Provider 的只读快照。 */
    static Bundle snapshot(Context context) {
        SharedPreferences preferences = preferences(context);
        Bundle result = new Bundle();
        result.putInt(ENABLED, preferences.getInt(ENABLED, defaultMask()));
        result.putString(ORDER, preferences.getString(ORDER, ""));
        return result;
    }

    private static Bundle remote(Context context) {
        if (context == null || MODULE_PACKAGE.equals(context.getPackageName())) return null;
        try {
            return context.getContentResolver().call(WorkspaceSettingsStore.URI,
                    WorkspaceSettingsStore.READ_SHARE_ACTIONS, null, null);
        } catch (RuntimeException unavailable) {
            return null; // 读不到就按默认全开处理，不影响拖拽。
        }
    }

    static List<MiStepShareActions.Id> order(Context context) { return order(context, remote(context)); }

    private static List<MiStepShareActions.Id> order(Context context, Bundle remote) {
        String stored = remote != null ? remote.getString(ORDER, "")
                : preferences(context).getString(ORDER, "");
        return parseOrder(stored);
    }

    /** 顺序串解析：跳过未知 token，缺失项按默认顺序补齐（纯逻辑）。 */
    static List<MiStepShareActions.Id> parseOrder(String stored) {
        List<MiStepShareActions.Id> result = new ArrayList<>();
        if (stored != null && !stored.isEmpty()) for (String token : stored.split(",")) {
            MiStepShareActions.Id id = parse(token);
            if (id != null && !result.contains(id)) result.add(id);
        }
        for (MiStepShareActions.Id id : MiStepShareActions.DEFAULT_ORDER) if (!result.contains(id)) result.add(id);
        return result;
    }

    static String orderText(List<MiStepShareActions.Id> order) {
        StringBuilder text = new StringBuilder();
        for (MiStepShareActions.Id item : order) {
            if (text.length() > 0) text.append(',');
            text.append(item.name());
        }
        return text.toString();
    }

    /** 开关位掩码：位序与 Id 声明顺序一致（纯逻辑）。 */
    static int maskOf(List<MiStepShareActions.Id> enabled) {
        int mask = 0;
        if (enabled != null) for (MiStepShareActions.Id id : enabled) mask |= bit(id);
        return mask;
    }

    static List<MiStepShareActions.Id> fromMask(int mask) {
        List<MiStepShareActions.Id> result = new ArrayList<>();
        for (MiStepShareActions.Id id : MiStepShareActions.DEFAULT_ORDER)
            if ((mask & bit(id)) != 0) result.add(id);
        return result;
    }

    static List<MiStepShareActions.Id> enabled(Context context) { return enabled(context, remote(context)); }

    private static List<MiStepShareActions.Id> enabled(Context context, Bundle remote) {
        int mask = remote != null ? remote.getInt(ENABLED, defaultMask())
                : preferences(context).getInt(ENABLED, defaultMask());
        return fromMask(mask);
    }

    static boolean isEnabled(Context context, MiStepShareActions.Id id) {
        return enabled(context).contains(id);
    }

    static void setEnabled(Context context, MiStepShareActions.Id id, boolean on) {
        int mask = preferences(context).getInt(ENABLED, defaultMask());
        int next = on ? mask | bit(id) : mask & ~bit(id);
        preferences(context).edit().putInt(ENABLED, next).commit();
    }

    /** 调整动作顺序；返回是否发生变化。 */
    static boolean move(Context context, MiStepShareActions.Id id, int delta) {
        List<MiStepShareActions.Id> order = order(context);
        int from = order.indexOf(id), to = from + delta;
        if (from < 0 || to < 0 || to >= order.size()) return false;
        order.remove(from);
        order.add(to, id);
        return preferences(context).edit().putString(ORDER, orderText(order)).commit();
    }

    /** 记录一次成功的分享，用于把常用分享目标排在前面。 */
    static void usedTarget(Context context, String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        preferences(context).edit().putString(USAGE, merge(context, pkg, usage(context, pkg) + 1)).commit();
    }

    static int targetRank(Context context, String pkg) {
        return pkg == null ? 0 : usage(context, pkg);
    }

    private static int usage(Context context, String pkg) {
        String stored = preferences(context).getString(USAGE, "");
        for (String entry : stored.split(",")) {
            int split = entry.lastIndexOf(':');
            if (split <= 0) continue;
            if (entry.substring(0, split).equals(pkg)) {
                try {
                    return Integer.parseInt(entry.substring(split + 1));
                } catch (NumberFormatException malformed) {
                    return 0;
                }
            }
        }
        return 0;
    }

    private static String merge(Context context, String pkg, int count) {
        StringBuilder text = new StringBuilder();
        for (String entry : preferences(context).getString(USAGE, "").split(",")) {
            int split = entry.lastIndexOf(':');
            if (split <= 0 || entry.substring(0, split).equals(pkg)) continue;
            if (text.length() > 0) text.append(',');
            text.append(entry);
        }
        if (text.length() > 0) text.append(',');
        text.append(pkg).append(':').append(count);
        return text.toString();
    }

    private static int defaultMask() {
        int mask = 0;
        for (MiStepShareActions.Id id : MiStepShareActions.DEFAULT_ORDER) mask |= bit(id);
        return mask;
    }

    private static int bit(MiStepShareActions.Id id) { return 1 << id.ordinal(); }

    private static MiStepShareActions.Id parse(String token) {
        for (MiStepShareActions.Id id : MiStepShareActions.Id.values())
            if (id.name().equals(token)) return id;
        return null;
    }

    private static SharedPreferences preferences(Context context) {
        return context.createDeviceProtectedStorageContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
