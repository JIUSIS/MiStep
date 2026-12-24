package com.jiusis.mistep;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.List;

/** Stop and discard only the recording left by a previous release. */
final class RuntimeSystemTrace {
    static void discardPrevious(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("mistep-diagnostic-session", 0);
        String token = prefs.getString("token", "");
        if (!token.matches("[a-f0-9]{32}")) return;
        String dir = "/data/local/tmp/mistep-diagnostics-" + token;
        StringBuilder script = new StringBuilder("if [ -d '").append(dir).append("' ]; then\n");
        for (String name : List.of("perfetto", "logcat")) {
            String marker = dir + (name.equals("perfetto") ? "/config.pb" : "/system-logcat.txt");
            script.append("p=$(cat '").append(dir).append('/').append(name)
                    .append(".pid' 2>/dev/null); case $p in ''|*[!0-9]*) ;; *) ")
                    .append("if [ -r /proc/$p/cmdline ] && tr '\\000' ' ' < /proc/$p/cmdline | grep -Fq '")
                    .append(marker).append("'; then kill -TERM $p; fi;; esac\n");
        }
        script.append("sleep 1\n");
        for (String file : List.of("launch.sh", "start-result.txt", "config.pb", "window.pftrace", "identity.txt",
                "before-window.txt", "before-logcat.txt", "system-logcat.txt", "system-logcat.txt.1",
                "system-logcat.txt.2", "system-logcat.txt.3", "logcat.pid", "perfetto.pid", "perfetto.log")) {
            script.append("rm -f '").append(dir).append('/').append(file).append("'\n");
        }
        script.append("rmdir '").append(dir).append("' || exit 1\nfi\nprintf 'clean\\n'\n");
        RuntimeDiagnosticBundle.Part result = RuntimeDiagnosticCollector.command(
                "cleanup.txt", "清理旧版会话", script.toString(), 5);
        if ("OK".equals(result.status) && "clean".equals(result.text.trim())) {
            prefs.edit().remove("token").remove("sources").apply();
        }
    }
}
