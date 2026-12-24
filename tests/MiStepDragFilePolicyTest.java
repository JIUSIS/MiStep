package com.jiusis.mistep;

/** 文件中转策略：文件名清洗、路径段校验、大小上限与 MIME 规范化。 */
public final class MiStepDragFilePolicyTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        // 1) 文件名清洗：路径分隔符/控制字符被移除，空名回退「文件」。
        check(MiStepDragFilePolicy.cleanName("报告/2026.pdf").equals("报告2026.pdf"),
                "path separators are stripped");
        check(MiStepDragFilePolicy.cleanName("a\\b:c*d?e\"f<g>h|i.txt").equals("abcdefghi.txt"),
                "windows reserved characters are stripped");
        check(MiStepDragFilePolicy.cleanName("line\nbreak\u0000.txt").equals("linebreak.txt"),
                "control characters are stripped");
        check(MiStepDragFilePolicy.cleanName("   ").equals("文件"), "blank name falls back");
        check(MiStepDragFilePolicy.cleanName(null).equals("文件"), "null name falls back");
        check(MiStepDragFilePolicy.cleanName("x".repeat(400)).length() == 128,
                "long names are capped");

        // 2) 路径段只接受 UUID。
        check(MiStepDragFilePolicy.validSegment("0f0a1b2c-1111-4222-8333-444455556666"),
                "uuid segment is accepted");
        check(!MiStepDragFilePolicy.validSegment("../../etc/passwd"), "traversal is rejected");
        check(!MiStepDragFilePolicy.validSegment("0f0a1b2c-1111-4222-8333-44445555666"),
                "short segment is rejected");
        check(!MiStepDragFilePolicy.validSegment(null), "null segment is rejected");

        // 3) 大小上限：0 与超过 64 MiB 都拒绝。
        check(MiStepDragFilePolicy.sizeAllowed(1), "tiny file is allowed");
        check(MiStepDragFilePolicy.sizeAllowed(MiStepDragFilePolicy.MAX_BYTES),
                "exact limit is allowed");
        check(!MiStepDragFilePolicy.sizeAllowed(0), "empty file is rejected");
        check(!MiStepDragFilePolicy.sizeAllowed(MiStepDragFilePolicy.MAX_BYTES + 1),
                "oversized file is rejected");

        // 4) MIME 规范化。
        check(MiStepDragFilePolicy.normalizeMime("application/pdf").equals("application/pdf"),
                "plain mime passes");
        check(MiStepDragFilePolicy.normalizeMime("IMAGE/JPEG").equals("image/jpeg"),
                "mime is lower-cased");
        check(MiStepDragFilePolicy.normalizeMime(null).equals("application/octet-stream"),
                "null mime falls back");
        check(MiStepDragFilePolicy.normalizeMime("").equals("application/octet-stream"),
                "empty mime falls back");
        check(MiStepDragFilePolicy.normalizeMime("not-a-mime").equals("application/octet-stream"),
                "malformed mime falls back");
        check(MiStepDragFilePolicy.normalizeMime("text/plain; charset=utf-8")
                        .equals("application/octet-stream"),
                "parameterised mime is not trusted");

        System.out.println("MiStepDragFilePolicy: " + checks + " checks passed");
    }
}
