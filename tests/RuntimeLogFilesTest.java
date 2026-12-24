package com.jiusis.mistep;

import java.util.Date;

/** 一键抓包的命名约定与保存框校验（不依赖 Android，可离线验证）。 */
public final class RuntimeLogFilesTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        String name = RuntimeLogFiles.name(new Date(0));
        check(name.matches("MiStep-logs-[0-9]{8}-[0-9]{6}[.]zip"), "package name carries a timestamp");
        check(RuntimeLogFiles.valid(name), "generated name is accepted");
        check(RuntimeLogFiles.valid("MiStep-logs-20261129-231500.zip"), "exact timestamp name accepted");
        check(!RuntimeLogFiles.valid("report-0123456789abcdef0123456789abcdef.zip"),
                "legacy internal archive is not offered to the picker");
        check(!RuntimeLogFiles.valid("../MiStep-logs-20261129-231500.zip"), "traversal is rejected");
        check(!RuntimeLogFiles.valid("MiStep-logs-2026-11-29.zip"), "wrong timestamp shape rejected");
        check(!RuntimeLogFiles.valid(null), "null name rejected");
        check(RuntimeLogFiles.name(new Date(0)).equals(RuntimeLogFiles.name(new Date(0))),
                "same timestamp yields the same name");

        System.out.println("RuntimeLogFiles checks=" + checks + " passed");
    }
}
