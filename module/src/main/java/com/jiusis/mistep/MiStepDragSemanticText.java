package com.jiusis.mistep;

import android.graphics.Rect;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import java.util.ArrayDeque;
import java.util.HashSet;
import de.robv.android.xposed.XposedHelpers;

/** Reads the visible non-editor text at the touch point in a scoped app's own view. */
final class MiStepDragSemanticText {
    private static final int LIMIT = 48;

    private MiStepDragSemanticText() {}

    static String at(View view, int x, int y) {
        AccessibilityNodeProvider provider = view.getAccessibilityNodeProvider();
        if (provider == null) return null;
        var queue = new ArrayDeque<Integer>();
        var seen = new HashSet<Integer>();
        queue.add(AccessibilityNodeProvider.HOST_VIEW_ID);
        Rect bounds = new Rect();
        String found = null;
        long bestArea = Long.MAX_VALUE;
        for (int inspected = 0; inspected < LIMIT && !queue.isEmpty(); inspected++) {
            int id = queue.removeLast();
            if (!seen.add(id)) continue;
            AccessibilityNodeInfo node = provider.createAccessibilityNodeInfo(id);
            if (node == null) continue;
            try {
                boolean host = id == AccessibilityNodeProvider.HOST_VIEW_ID;
                if (node.isPassword() || !host && !node.isVisibleToUser()) continue;
                node.getBoundsInScreen(bounds);
                if (!bounds.contains(x, y) && (!host || !bounds.isEmpty())) continue;
                int children = node.getChildCount();
                for (int i = Math.min(children, LIMIT - queue.size()) - 1; i >= 0; i--) {
                    long child = (Long) XposedHelpers.callMethod(node, "getChildId", i);
                    int virtual = (Integer) XposedHelpers.callStaticMethod(
                            AccessibilityNodeInfo.class, "getVirtualDescendantId", child);
                    if (virtual != AccessibilityNodeProvider.HOST_VIEW_ID) queue.add(virtual);
                }
                CharSequence value = node.getText();
                if (value == null) continue;
                int start = Math.min(node.getTextSelectionStart(), node.getTextSelectionEnd());
                int end = Math.max(node.getTextSelectionStart(), node.getTextSelectionEnd());
                if (start >= 0 && end > start && end <= value.length()) {
                    if (end - start <= MiStepAppContentSource.MAX_TEXT)
                        return nonBlank(value.subSequence(start, end).toString());
                } else if (children == 0 && !bounds.isEmpty()
                        && value.length() <= MiStepAppContentSource.MAX_TEXT) {
                    long area = (long) bounds.width() * bounds.height();
                    String text = nonBlank(value.toString());
                    if (text != null && area < bestArea) {
                        found = text;
                        bestArea = area;
                    }
                }
            } finally {
                node.recycle();
            }
        }
        return found;
    }

    private static String nonBlank(String value) { return value.isBlank() ? null : value; }
}
