package com.jiusis.mistep;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 日志包文件名约定：MiStep-logs-yyyyMMdd-HHmmss.zip；供控制器与离线验证共用。 */
final class RuntimeLogFiles {
    private RuntimeLogFiles() {}

    /** 生成带时间戳的日志包名。 */
    static String name(Date time) {
        return "MiStep-logs-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(time) + ".zip";
    }

    /** 只接受本模块生成的日志包名，避免把任意缓存文件交给保存框或删除。 */
    static boolean valid(String name) {
        return name != null && name.matches("MiStep-logs-[0-9]{8}-[0-9]{6}[.]zip");
    }
}
