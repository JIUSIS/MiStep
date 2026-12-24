package com.jiusis.mistep;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

public final class RuntimeDiagnosticBundleTest {
    static int checks;
    static void check(boolean b) { checks++; if (!b) throw new AssertionError(checks); }
    public static void main(String[] args) throws Exception {
        ArrayList<RuntimeDiagnosticBundle.Part> parts = new ArrayList<>();
        parts.add(new RuntimeDiagnosticBundle.Part("01-log.txt", "TRUNCATED", "recent bounded module records",
                "MiStepProbe: failure\njava.lang.Exception: example\n    at MiStep.test(Test.java:1)\n中文", 0, 20));
        parts.add(new RuntimeDiagnosticBundle.Part("02-root.txt", "ERROR", "root denied", "denied", 1, 8));
        RuntimeDiagnosticBundle bundle = new RuntimeDiagnosticBundle("2026-11-08", parts).withDescription("底部左右滑无响应");
        parts.clear(); check(bundle.parts.size() == 3);
        check(bundle.preview().contains("TRUNCATED") && bundle.preview().contains("ERROR"));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(); bundle.writeZip(bytes);
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(bytes.toByteArray()), StandardCharsets.UTF_8)) {
            ZipEntry entry; while ((entry = input.getNextEntry()) != null) entries.put(entry.getName(), input.readAllBytes());
        }
        check(entries.size() == 5 && entries.containsKey("README.txt"));
        Properties index = new Properties(); index.load(new InputStreamReader(new ByteArrayInputStream(entries.get("manifest.properties")), StandardCharsets.UTF_8));
        check(index.getProperty("schema").equals("mistep-diagnostics-1"));
        for (int i = 0; i < 3; i++) {
            String prefix = "part."+i+"."; byte[] data = entries.get(index.getProperty(prefix+"file"));
            check(Integer.parseInt(index.getProperty(prefix+"bytes")) == data.length);
            check(index.getProperty(prefix+"sha256").equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data))));
        }
        check(new String(entries.get("01-log.txt"), StandardCharsets.UTF_8).contains("    at MiStep.test(Test.java:1)\n中文"));
        check(new String(entries.get("00-user-report.txt"), StandardCharsets.UTF_8).equals("底部左右滑无响应"));
        check(bundle.withDescription("新描述").parts.size() == 3);
        check(bundle.parts.get(0).text.equals("底部左右滑无响应"));
        try { new RuntimeDiagnosticBundle.Part("../private.txt", "OK", "", "", 0, 0); throw new AssertionError(); }
        catch (IllegalArgumentException expected) { checks++; }
        try { new RuntimeDiagnosticBundle("", List.of(bundle.parts.get(0), bundle.parts.get(0))); throw new AssertionError(); }
        catch (IllegalArgumentException expected) { checks++; }
        String boot = "01234567-0123-0123-0123-012345678901";
        var process = new RuntimeDiagnosticBundle.Part("04-processes.txt", "OK", "",
                "bootId=" + boot + "\nserverPID=45\nsystemUiPID=90\nversionName=example\nversionCode=101\n", 0, 0);
        var server = new RuntimeDiagnosticBundle.Part("24-loaded-server.txt", "OK", "",
                "bootId=" + boot + "\npid=45\n=== attached to system_server (android) build=example description example-101 ===\n"
                        + "rawProfile=arm64-dynamic\nrawReady=true\n", 0, 0);
        var ui = new RuntimeDiagnosticBundle.Part("25-loaded-systemui.txt", "OK", "",
                "bootId=" + boot + "\npid=90\n=== attached to com.android.systemui build=example example-101 ===\n", 0, 0);
        var history = new RuntimeDiagnosticBundle.Part("08-module-logcat.txt", "OK", "",
                "12-05 10:00:00.000  2037  2037 I MiStepRawInput: native raw signed publish ready=false\n", 0, 0);
        var analyzed = RuntimeDiagnosticBundle.analyze(List.of(process, server, ui, history));
        check(analyzed.status.equals("OK") && analyzed.text.contains("已就绪") && analyzed.text.contains("arm64-dynamic"));
        var oldBuild = new RuntimeDiagnosticBundle.Part(server.name, "OK", "", server.text.replace("example-101", "example-100"), 0, 0);
        var wrongBuild = RuntimeDiagnosticBundle.analyze(List.of(process, oldBuild, ui));
        check(wrongBuild.status.equals("INCOMPLETE") && wrongBuild.text.contains("加载版本不匹配：example-100"));
        check(wrongBuild.text.contains("未提供状态") && !wrongBuild.text.contains("arm64-dynamic"));
        var wrong = new RuntimeDiagnosticBundle.Part(server.name, "OK", "", server.text.replace("pid=45", "pid=44"), 0, 0);
        check(RuntimeDiagnosticBundle.analyze(List.of(process, wrong, ui)).status.equals("INCOMPLETE"));
        check(RuntimeDiagnosticBundle.analyze(List.of(process, history)).text.contains("未提供状态"));
        var notReady = new RuntimeDiagnosticBundle.Part(server.name, "OK", "", server.text.replace("rawReady=true", "rawReady=false"), 0, 0);
        check(RuntimeDiagnosticBundle.analyze(List.of(process, notReady, ui)).text.contains("未就绪"));
        var unknownVersion = new RuntimeDiagnosticBundle.Part(process.name, "OK", "", process.text.replace("versionCode=101", ""), 0, 0);
        check(RuntimeDiagnosticBundle.analyze(List.of(unknownVersion, server, ui)).status.equals("INCOMPLETE"));
        // Root 探针失败（或超时）时整包只剩 SKIPPED，不应再弹保存框。
        check(!new RuntimeDiagnosticBundle("t", List.of(new RuntimeDiagnosticBundle.Part(
                "02-root.txt", "ROOT_UNAVAILABLE", "", "uid=2000(shell)", 1, 5))).rootAvailable());
        check(!new RuntimeDiagnosticBundle("t", List.of(new RuntimeDiagnosticBundle.Part(
                "02-root.txt", "TIMEOUT", "", "0", -1, 5))).rootAvailable());
        check(!new RuntimeDiagnosticBundle("t", List.of()).rootAvailable());
        check(new RuntimeDiagnosticBundle("t", List.of(new RuntimeDiagnosticBundle.Part(
                "02-root.txt", "OK", "", "0\nuid=0(root)", 0, 5))).rootAvailable());
        // 首行两侧空白可容忍，但必须是单个 0。
        check(new RuntimeDiagnosticBundle("t", List.of(new RuntimeDiagnosticBundle.Part(
                "02-root.txt", "OK", "", " 0 \nuid=0(root)", 0, 5))).rootAvailable());
        check(!new RuntimeDiagnosticBundle("t", List.of(new RuntimeDiagnosticBundle.Part(
                "02-root.txt", "OK", "", "00\nuid=0", 0, 5))).rootAvailable());
        check(!new RuntimeDiagnosticBundle("t", List.of(new RuntimeDiagnosticBundle.Part(
                "02-root.txt", "OK", "", "uid=0\n0", 0, 5))).rootAvailable());
        check(analyzed.text.contains("一键抓取日志包") && !analyzed.text.contains("录制问题后导出"));
        System.out.println("RuntimeDiagnosticBundle checks="+checks+" passed");
        if (args.length == 1 && args[0].equals("--sources")) {
            for (RuntimeDiagnosticSources.Source source : RuntimeDiagnosticSources.ALL)
                System.out.println(source.name()+"\t"+Base64.getEncoder().encodeToString(source.script().getBytes(StandardCharsets.UTF_8)));
        }
    }
}
