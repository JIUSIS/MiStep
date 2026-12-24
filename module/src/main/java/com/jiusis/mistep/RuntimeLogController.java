package com.jiusis.mistep;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.util.Log;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One app-private staged archive, shared by all instances of the settings page. */
final class RuntimeLogController {
    static final int EXPORT_REQUEST = 7310;
    static final String ROOT_HINT = "未获得 Root 权限，请在 KernelSU / Magisk / APatch 中为米步授予 Root 后重试";
    private static final String IDLE = "尚未抓取运行日志";
    private static final String READY = "日志包已生成，可选择保存位置";
    private static final String EXPORT_STATE = "runtime_log_picker_v2";
    private static Job shared;
    private final Activity activity;
    private final Job job;
    private String description = "", pickerName;
    private boolean visible;
    Runnable changed = () -> {};

    RuntimeLogController(Activity activity, Bundle state) {
        this.activity = activity;
        if (shared == null) shared = new Job(activity.getApplicationContext());
        job = shared;
        if (state != null) {
            description = state.getString("runtime_log_description", "");
            String restored = state.getString(EXPORT_STATE);
            if (job.staged != null && job.staged.getName().equals(restored)) {
                pickerName = restored;
                job.pickerName = restored;
            }
        }
    }

    void save(Bundle state) {
        state.putString(EXPORT_STATE, pickerName);
        state.putString("runtime_log_description", description);
    }

    void resume() {
        job.page = this;
        changed.run();
    }

    void pause() {
        if (job.page == this) job.page = null;
    }

    void close() {
        pause();
        if (activity.isFinishing() && pickerName != null && pickerName.equals(job.pickerName)) {
            job.pickerName = null;
        }
    }

    void setVisible(boolean visible) { this.visible = visible; }
    String description() { return description; }
    void description(String text) { description = text; }
    boolean hasPending() { return job.staged != null; }
    boolean busy() { return job.operation != null || job.pickerName != null; }
    String status() { return job.status; }
    String preview() {
        if (job.preview != null) return job.preview;
        return hasPending() ? job.staged.getName() : IDLE;
    }
    String actionLabel() {
        if (job.operation != null) return job.operation;
        if (job.pickerName != null) return "正在选择保存位置…";
        return hasPending() ? "保存这次日志包" : "一键抓取日志包";
    }

    void runAction() {
        if (busy()) return;
        if (hasPending()) openPicker();
        else job.capture(description);
    }

    void discard() {
        if (!busy() && hasPending()) job.discard();
    }

    private void openPicker() {
        if (busy() || !hasPending() || activity.isFinishing() || activity.isDestroyed()) return;
        pickerName = job.staged.getName();
        job.pickerName = pickerName;
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip").putExtra(Intent.EXTRA_TITLE, pickerName);
        try {
            activity.startActivityForResult(create, EXPORT_REQUEST);
        } catch (RuntimeException unavailable) {
            pickerName = null;
            job.pickerName = null;
            job.status = "无法打开文件保存页面，日志包已保留";
            job.toast(job.status);
        }
        changed.run();
    }

    boolean onResult(int request, int result, Intent data) {
        if (request != EXPORT_REQUEST) return false;
        String name = pickerName;
        pickerName = null;
        if (name == null || !name.equals(job.pickerName)) return true;
        job.pickerName = null;
        if (!hasPending() || !name.equals(job.staged.getName())) return true;
        Uri uri = data == null ? null : data.getData();
        if (result != Activity.RESULT_OK) {
            job.status = "已取消保存，可继续保存这次日志包";
            changed.run();
        } else if (uri == null || !"content".equals(uri.getScheme())) {
            job.status = "未能获取有效保存位置，日志包已保留";
            changed.run();
        } else {
            job.export(uri);
        }
        return true;
    }

    private static final class Job {
        private final Context context;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final ExecutorService worker = Executors.newSingleThreadExecutor(r ->
                new Thread(r, "MiStep-diagnostics"));
        private final File directory;
        private RuntimeLogController page;
        private File staged;
        private String status = IDLE, preview, operation, pickerName;

        Job(Context context) {
            this.context = context;
            directory = new File(context.getNoBackupFilesDir(), "runtime-logs");
            File[] files = directory.listFiles((dir, name) -> RuntimeLogFiles.valid(name));
            if (files != null) for (File file : files) {
                if (file.isFile() && file.length() > 0
                        && (staged == null || file.lastModified() > staged.lastModified())) staged = file;
            }
            if (staged != null) status = READY;
        }

        void capture(String notes) {
            begin("正在抓取最近日志并打包…");
            worker.execute(() -> {
                File temp = new File(directory, ".capture.tmp");
                try {
                    RuntimeDiagnosticBundle report = RuntimeDiagnosticCollector.collect(context, notes);
                    purgeOldCache();
                    String summary = RuntimeLogText.tail(report.preview(), RuntimeLogText.PREVIEW);
                    if (!report.rootAvailable()) {
                        main.post(() -> {
                            preview = summary;
                            finish(ROOT_HINT);
                            toast(ROOT_HINT);
                        });
                        return;
                    }
                    if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Staging unavailable");
                    try (FileOutputStream output = new FileOutputStream(temp)) {
                        report.writeZip(output);
                    }
                    File archive = new File(directory, RuntimeLogFiles.name(new Date()));
                    Files.move(temp.toPath(), archive.toPath(), StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                    main.post(() -> {
                        staged = archive;
                        preview = summary;
                        finish(READY);
                        if (page != null && page.visible) page.openPicker();
                    });
                } catch (Exception error) {
                    temp.delete();
                    Log.e("MiStepDiagnostics", "Capture failed", error);
                    main.post(() -> finish("抓取失败，请重试"));
                }
            });
        }

        void export(Uri uri) {
            File archive = staged;
            begin("正在保存日志包…");
            worker.execute(() -> {
                if (!archive.isFile() || archive.length() == 0) {
                    boolean cleaned = deleteDocument(uri);
                    main.post(() -> {
                        staged = null;
                        finish(cleaned ? "本地日志包已失效，请重新抓取"
                                : "本地日志包已失效，请重新抓取。请检查目标位置的空文件");
                    });
                    return;
                }
                try (OutputStream output = context.getContentResolver().openOutputStream(uri, "wt")) {
                    if (output == null) throw new IOException("Document unavailable");
                    Files.copy(archive.toPath(), output);
                } catch (Exception error) {
                    boolean cleaned = deleteDocument(uri);
                    main.post(() -> finish(cleaned ? "保存失败，日志包已保留，可重试"
                            : "保存失败，日志包已保留。请检查目标位置的残缺文件"));
                    return;
                }
                remove(archive, "日志已导出，可作为问题反馈附件", "日志已导出，待保存副本清理失败");
            });
        }

        void discard() {
            File archive = staged;
            begin("正在丢弃日志包…");
            worker.execute(() -> remove(archive, "已丢弃这次抓取", "无法丢弃日志包，请重试"));
        }

        private void remove(File archive, String success, String failure) {
            boolean deleted = archive.delete() || !archive.exists();
            main.post(() -> {
                if (deleted) staged = null;
                finish(deleted ? success : failure);
            });
        }

        private boolean deleteDocument(Uri uri) {
            try {
                // ACTION_CREATE_DOCUMENT returns a newly created document, not an existing file.
                return DocumentsContract.isDocumentUri(context, uri)
                        && DocumentsContract.deleteDocument(context.getContentResolver(), uri);
            } catch (Exception unavailable) {
                return false;
            }
        }

        private void begin(String label) {
            operation = label;
            status = label;
            notifyPage();
        }

        private void finish(String message) {
            operation = null;
            status = message;
            notifyPage();
        }

        private void notifyPage() {
            if (page != null) page.changed.run();
        }

        private void toast(String message) {
            if (page != null && page.visible) Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
        }

        private void purgeOldCache() {
            File[] oldArchives = new File(context.getCacheDir(), "runtime-logs").listFiles((dir, name) ->
                    RuntimeLogFiles.valid(name) || name.matches("report-[0-9a-f-]{36}[.]zip"));
            File[] oldRecordings = new File(context.getCacheDir(), "mistep-native-recordings").listFiles((dir, name) ->
                    name.matches("[a-f0-9]{32}([.]pftrace|-[-a-z0-9.]+[.]txt)"));
            if (oldArchives != null) for (File file : oldArchives) file.delete();
            if (oldRecordings != null) for (File file : oldRecordings) file.delete();
        }
    }
}
