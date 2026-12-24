package com.jiusis.mistep;

import android.graphics.Bitmap;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.Spinner;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.Locale;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

/** Distinguishes content-bearing views from action controls and blank capture results. */
final class MiStepContentSourcePolicy {
    static final int MAX_TEXT = 100_000;
    private static final String CHAT_CLOCK = "(?:[01]?\\d|2[0-3]):[0-5]\\d(?::[0-5]\\d)?";
    private static final String CHAT_PART = "(?:凌晨|早上|上午|中午|下午|晚上)";
    private static final String CHAT_WEEKDAY = "(?:星期|周)[一二三四五六日天]";
    private static final Pattern CHAT_TIMESTAMP = Pattern.compile(
            "(?:" + CHAT_CLOCK
                    + "|(?:昨天|前天)\\s*" + CHAT_CLOCK
                    + "|" + CHAT_WEEKDAY + "\\s*" + CHAT_CLOCK
                    + "|" + CHAT_PART + "\\s*" + CHAT_CLOCK
                    + "|\\d{1,2}月\\d{1,2}日(?:\\s*" + CHAT_WEEKDAY + ")?"
                    + "(?:\\s*" + CHAT_PART + ")?(?:\\s*" + CHAT_CLOCK + ")?"
                    + "|\\d{4}年\\d{1,2}月\\d{1,2}日(?:\\s*" + CHAT_WEEKDAY + ")?"
                    + "(?:\\s*" + CHAT_PART + ")?(?:\\s*" + CHAT_CLOCK + ")?)");
    private static final Pattern VIDEO_DURATION =
            Pattern.compile("\\d{1,2}:\\d{2}(?::\\d{2})?");
    private static final Map<Class<?>, Method> NEAT_TEXT_GETTERS = new WeakHashMap<>();

    private MiStepContentSourcePolicy() {}

    static boolean isActionControl(View view) {
        View current = view;
        for (int depth = 0; current != null && depth < 5; depth++) {
            boolean passiveContainer = current instanceof ViewGroup
                    && !(current instanceof Spinner) && !current.isClickable();
            if (isActionControlMetadata(current.getClass().getName(),
                    current.getAccessibilityClassName(), passiveContainer)) return true;
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    static boolean isActionControlMetadata(CharSequence implementation, CharSequence role,
            boolean passiveContainer) {
        // A passive layout's implementation name is not an action role.
        // Explicit accessibility control roles still exclude their descendants.
        return isActionControlClass(role)
                || (!passiveContainer && isActionControlClass(implementation));
    }

    static boolean isActionControlClass(CharSequence className) {
        if (className == null) return false;
        String name = className.toString().toLowerCase(Locale.ROOT);
        return name.endsWith("button") || name.endsWith("switch") || name.endsWith("checkbox")
                || name.endsWith("radiobutton") || name.endsWith("togglebutton")
                || name.endsWith("seekbar") || name.endsWith("spinner") || name.endsWith("chip");
    }

    /**
     * 长按期间微信可能把整段文本切换为选区子串，允许这种仍属于同一源控件的变化。
     * 空的当前值也保留已经准备好的文本，避免长按菜单短暂改写 TextView 时误取消起拖。
     */
    static boolean textStillAvailable(String offered, String current) {
        if (offered == null || offered.isBlank()) return false;
        if (current == null || current.isBlank()) return true;
        return offered.equals(current) || offered.contains(current) || current.contains(offered);
    }

    /** 微信真实文字气泡可位于可点击容器内，但空装饰控件和动作按钮仍拒绝。 */
    static boolean isWechatNeatTextClassName(CharSequence className) {
        return className != null
                && "com.tencent.neattextview.textview.view.NeatTextView".contentEquals(className);
    }

    /**
     * 解析 NeatTextView 的正文 getter。只接受 getText 或唯一的公开无参 CharSequence 方法，
     * 避免把 getHint 或多个未知候选误当成正文。
     */
    static Method resolveNeatTextGetter(Class<?> neatClass) {
        if (neatClass == null) return null;
        synchronized (NEAT_TEXT_GETTERS) {
            if (NEAT_TEXT_GETTERS.containsKey(neatClass)) return NEAT_TEXT_GETTERS.get(neatClass);
        }
        Method resolved = null;
        try {
            Method direct = neatClass.getMethod("getText");
            if (isNeatTextGetter(direct)) resolved = direct;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {}
        if (resolved == null) {
            Method candidate = null;
            for (Method method : neatClass.getDeclaredMethods()) {
                if (!isNeatTextGetter(method) || isNeatTextExcluded(method.getName())) continue;
                if (candidate != null) {
                    candidate = null;
                    break;
                }
                candidate = method;
            }
            resolved = candidate;
        }
        synchronized (NEAT_TEXT_GETTERS) {
            NEAT_TEXT_GETTERS.put(neatClass, resolved);
        }
        return resolved;
    }

    private static boolean isNeatTextGetter(Method method) {
        return method != null && Modifier.isPublic(method.getModifiers())
                && !Modifier.isStatic(method.getModifiers())
                && !method.isSynthetic() && !method.isBridge()
                && method.getParameterCount() == 0
                && CharSequence.class.isAssignableFrom(method.getReturnType());
    }

    private static boolean isNeatTextExcluded(String name) {
        return "getHint".equals(name) || "getContentDescription".equals(name)
                || "getAccessibilityClassName".equals(name) || "getTooltipText".equals(name)
                || "getStateDescription".equals(name) || "toString".equals(name);
    }

    static String selectedText(CharSequence text, int start, int end) {
        if (text == null || text.length() > MAX_TEXT || start < 0 || end <= start
                || end > text.length()) return null;
        String selected = text.subSequence(start, end).toString();
        return selected.isBlank() ? null : selected;
    }

    static String boundedText(CharSequence text) {
        if (text == null || text.length() > MAX_TEXT) return null;
        String value = text.toString();
        return value.isBlank() ? null : value;
    }

    static boolean isWechatTextContent(String pkg, boolean textSource, CharSequence text) {
        return "com.tencent.mm".equals(pkg) && textSource && text != null
                && !text.toString().isBlank();
    }

    static boolean isWechatBackdrop(CharSequence className, boolean imageView,
            int width, int height, int rootWidth, int rootHeight) {
        return (className != null && className.toString().contains("ChattingImageBGView"))
                || (imageView && rootWidth > 0 && rootHeight > 0
                        && width >= rootWidth * 9 / 10 && height >= rootHeight * 7 / 10);
    }

    static boolean containsTouch(int left, int top, int right, int bottom, int x, int y) {
        return x >= left && x < right && y >= top && y < bottom;
    }

    static boolean isWechatChatMetadata(CharSequence text, boolean inChatList,
            boolean plainTextView, boolean singleLine, boolean centered, boolean narrow,
            boolean videoControl, boolean senderStructure) {
        return isWechatChatMetadata(text, inChatList, plainTextView, singleLine, centered, narrow,
                videoControl, senderStructure, centered);
    }

    static boolean isWechatChatMetadata(CharSequence text, boolean inChatList,
            boolean plainTextView, boolean singleLine, boolean centered, boolean narrow,
            boolean videoControl, boolean senderStructure, boolean symmetricCentered) {
        if (!inChatList || text == null || text.toString().isBlank()) return false;
        String value = text.toString().trim().replaceAll("\\s+", " ");
        if (plainTextView && singleLine && senderStructure) return true;
        if (centered && symmetricCentered && singleLine
                && (value.contains("撤回了一条消息") || value.contains("重新编辑")
                        || value.contains("拍了拍"))) return true;
        if (plainTextView && singleLine && centered && symmetricCentered && narrow
                && CHAT_TIMESTAMP.matcher(value).matches()) return true;
        return plainTextView && singleLine && videoControl
                && VIDEO_DURATION.matcher(value).matches();
    }

    static boolean isWechatChatTimestamp(CharSequence text) {
        if (text == null) return false;
        return CHAT_TIMESTAMP.matcher(text.toString().trim().replaceAll("\\s+", " ")).matches();
    }

    static boolean isWechatVideoDuration(CharSequence text) {
        return text != null && VIDEO_DURATION.matcher(text.toString().trim()).matches();
    }

    static boolean isUniformDark(int[] colors) {
        if (colors == null || colors.length < 16) return false;
        int visible = 0;
        int dark = 0;
        int lightest = 0;
        int darkest = 255;
        for (int color : colors) {
            int alpha = color >>> 24;
            if (alpha <= 8) continue;
            visible++;
            int red = color >> 16 & 0xff;
            int green = color >> 8 & 0xff;
            int blue = color & 0xff;
            int luma = (red * 54 + green * 183 + blue * 19) >> 8;
            darkest = Math.min(darkest, luma);
            lightest = Math.max(lightest, luma);
            if (red <= 18 && green <= 18 && blue <= 18) dark++;
        }
        return visible >= colors.length * .95f && dark >= visible * .98f
                && lightest <= 18 && lightest - darkest <= 10;
    }

    static boolean isBlankCapture(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled() || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0)
            return true;
        final int sampleSide = 16;
        int[] samples = new int[sampleSide * sampleSide];
        int index = 0;
        for (int row = 0; row < sampleSide; row++) {
            int y = (int) ((row + .5f) * bitmap.getHeight() / sampleSide);
            for (int column = 0; column < sampleSide; column++) {
                int x = (int) ((column + .5f) * bitmap.getWidth() / sampleSide);
                samples[index++] = bitmap.getPixel(Math.min(bitmap.getWidth() - 1, x),
                        Math.min(bitmap.getHeight() - 1, y));
            }
        }
        return isUniformDark(samples);
    }
}
