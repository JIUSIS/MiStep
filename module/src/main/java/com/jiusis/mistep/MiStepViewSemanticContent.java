package com.jiusis.mistep;

import android.graphics.Rect;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 声明式/虚拟节点内容提取：从宿主节点按可见区域与触点分支向下遍历（最多 64 个），
 * 跳过不可见/密码/可编辑/敏感节点，返回命中文本片段或面积最小的图片局部矩形。
 */
final class MiStepViewSemanticContent {
    static final int MAX_NODES = 64;
    private static final String[] IMAGE_TOKENS = {"image", "photo", "picture", "图片", "图像", "照片"};

    /** text 为命中的文本；image 为相对 view 左上角的图片矩形（无则 null）。 */
    record Result(String text, Rect image) {
        boolean hasImage() { return image != null && !image.isEmpty(); }
    }

    private MiStepViewSemanticContent() {}

    static Result find(View view, int screenX, int screenY, int minImage) {
        if (view == null) return null;
        AccessibilityNodeProvider provider;
        try {
            provider = view.getAccessibilityNodeProvider();
        } catch (RuntimeException unavailable) {
            return null;
        }
        if (provider == null) return null;
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        Rect visible = new Rect();
        if (!view.getGlobalVisibleRect(visible) || visible.isEmpty())
            visible.set(location[0], location[1], location[0] + view.getWidth(), location[1] + view.getHeight());
        Deque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        AccessibilityNodeInfo host = null;
        try {
            host = view.createAccessibilityNodeInfo();
        } catch (RuntimeException ignored) {
            // 没有宿主节点时只能依赖虚拟子节点。
        }
        if (host != null) queue.add(host);
        Set<Integer> seen = new HashSet<>();
        String text = null;
        Rect image = null;
        int visited = 0;
        try {
            while (!queue.isEmpty() && visited < MAX_NODES) {
                AccessibilityNodeInfo node = queue.removeFirst();
                visited++;
                try {
                    if (!node.isVisibleToUser() || node.isPassword() || node.isEditable()
                            || node.isCheckable()
                            || MiStepContentSourcePolicy.isActionControlClass(node.getClassName())
                            || sensitive(node)) continue;
                    Rect bounds = new Rect();
                    node.getBoundsInScreen(bounds);
                    if (bounds.isEmpty() || !bounds.intersect(visible)
                            || !bounds.contains(screenX, screenY)) continue;
                    CharSequence label = node.getContentDescription() != null
                            ? node.getContentDescription() : node.getText();
                    if (looksLikeImage(node.getClassName(), label)) {
                        if (minImage <= 0 || bounds.width() * bounds.height() >= minImage) {
                            Rect local = new Rect(bounds);
                            local.offset(-location[0], -location[1]);
                            local.intersect(0, 0, view.getWidth(), view.getHeight());
                            if (!local.isEmpty() && (image == null
                                    || local.width() * local.height() < image.width() * image.height()))
                                image = local;
                        }
                    }
                    if (text == null && label != null && !label.toString().isBlank())
                        text = text(node, label);
                    // 普通应用进程拿不到无障碍服务时 node.getChild() 恒为 null，
                    // 必须走 getChildId() + provider.createAccessibilityNodeInfo(虚拟 id)。
                    for (int i = 0; i < node.getChildCount() && visited + queue.size() < MAX_NODES; i++) {
                        AccessibilityNodeInfo child = null;
                        try {
                            long childId = childId(node, i);
                            int virtualId = virtualId(childId);
                            if (virtualId >= 0) {
                                if (!seen.add(virtualId)) continue;
                                child = provider.createAccessibilityNodeInfo(virtualId);
                            } else {
                                child = node.getChild(i);
                            }
                        } catch (RuntimeException ignored) {
                            child = null;
                        }
                        if (child != null) queue.add(child);
                    }
                } finally {
                    node.recycle();
                }
            }
        } catch (RuntimeException unavailable) {
            // 节点被宿主回收时停止遍历，保留已找到的内容。
        }
        while (!queue.isEmpty()) queue.removeFirst().recycle();
        return text == null && image == null ? null : new Result(text, image);
    }

    /** 部分 SDK 未导出 getChildId，用反射拿原始 long（含虚拟 id 编码）。 */
    private static long childId(AccessibilityNodeInfo node, int index) {
        try {
            Object value = AccessibilityNodeInfo.class
                    .getMethod("getChildId", int.class).invoke(node, index);
            return value instanceof Long id ? id : -1L;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return -1L;
        }
    }

    private static int virtualId(long childId) {
        if (childId < 0) return -1;
        try {
            Object value = AccessibilityNodeInfo.class
                    .getMethod("getVirtualDescendantId", long.class).invoke(null, childId);
            return value instanceof Integer id ? id : -1;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return -1;
        }
    }

    /** 敏感节点在部分 SDK 里没有公开方法，用反射判定，取不到就按不敏感处理。 */
    private static boolean sensitive(AccessibilityNodeInfo node) {
        try {
            return Boolean.TRUE.equals(
                    AccessibilityNodeInfo.class.getMethod("isSensitive").invoke(node));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    /** 选中片段优先，其次整段文本。 */
    private static String text(AccessibilityNodeInfo node, CharSequence label) {
        CharSequence raw = node.getText();
        if (raw == null) return label.toString();
        int start = node.getTextSelectionStart();
        int end = node.getTextSelectionEnd();
        if (start >= 0 && end > start && end <= raw.length())
            return raw.subSequence(start, end).toString();
        return raw.toString();
    }

    /** 类名是 ImageView 或内容描述含图片词时视为图片节点。 */
    static boolean looksLikeImage(CharSequence className, CharSequence description) {
        String cls = className == null ? "" : className.toString().toLowerCase(Locale.ROOT);
        if (cls.endsWith("imageview") || cls.endsWith("image")) return true;
        String desc = description == null ? "" : description.toString().toLowerCase(Locale.ROOT);
        for (String token : IMAGE_TOKENS) if (desc.contains(token)) return true;
        return false;
    }
}
