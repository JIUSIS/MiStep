package com.jiusis.mistep;

import java.util.Locale;

/** 内容面板文件/图片中转的纯策略：文件名清洗、路径段校验、大小上限与 MIME 规范化。 */
final class MiStepDragFilePolicy {
    static final long MAX_BYTES = 64L * 1024 * 1024;
    static final int MAX_FILES = 16;
    static final long TTL_MS = 120_000L;
    static final String DEFAULT_MIME = "application/octet-stream";
    private static final int MAX_NAME = 128;

    private MiStepDragFilePolicy() {}

    /** 去掉路径分隔符与控制字符，限制长度；空名回退「文件」。 */
    static String cleanName(String name) {
        if (name == null) return "文件";
        StringBuilder out = new StringBuilder(Math.min(name.length(), MAX_NAME));
        for (int i = 0; i < name.length() && out.length() < MAX_NAME; i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7f) continue;
            if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?' || c == '"'
                    || c == '<' || c == '>' || c == '|') continue;
            out.append(c);
        }
        String cleaned = out.toString().trim();
        return cleaned.isEmpty() ? "文件" : cleaned;
    }

    /** 中转文件名只允许 36 位 UUID（杜绝路径穿越）。 */
    static boolean validSegment(String segment) {
        return segment != null && segment.matches("[a-f0-9-]{36}");
    }

    static boolean sizeAllowed(long bytes) {
        return bytes > 0 && bytes <= MAX_BYTES;
    }

    /** 只接受规范的 type/subtype；空或异常回退二进制流。 */
    static String normalizeMime(String mime) {
        if (mime == null) return DEFAULT_MIME;
        String value = mime.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty() || value.length() > 100) return DEFAULT_MIME;
        int slash = value.indexOf('/');
        if (slash <= 0 || slash == value.length() - 1) return DEFAULT_MIME;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '/' || c == '.' || c == '+' || c == '-' || c == '_') continue;
            if (c >= 'a' && c <= 'z') continue;
            if (c >= '0' && c <= '9') continue;
            return DEFAULT_MIME;
        }
        return value;
    }
}
