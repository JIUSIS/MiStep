package com.jiusis.mistep;

import android.content.ClipData;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** 内容暂存架：最新在前、按内容去重、有界淘汰；纯逻辑部分可离线验证。 */
final class MiStepContentShelf {
    static final int MAX = 24;
    private static final String PREFS = "mistep_content_shelf";
    private static final String KEY = "entries";
    private static final String PAYLOAD_SCHEME = "mistep-shelf";
    private static final long MAX_TOTAL_BYTES = 128L * 1024 * 1024;
    private static final ThreadPoolExecutor IO = new ThreadPoolExecutor(1, 1, 15L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4), new ThreadPoolExecutor.AbortPolicy());
    static { IO.allowCoreThreadTimeOut(true); }

    /** kind 为 text / image / file；附件值指向本地副本。旧 content URI 仍可读出。 */
    record Entry(String kind, String value) {
        /** 单条编码为 kind|base64(value)，避免换行破坏存储格式。 */
        String encode() {
            return kind + "|" + Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private MiStepContentShelf() {}

    /** 最新一条在前；同 kind+value 去重，超过上限淘汰最旧。 */
    static List<Entry> add(List<Entry> current, Entry entry) {
        List<Entry> result = new ArrayList<>();
        if (valid(entry)) result.add(entry);
        if (current != null) for (Entry item : current) {
            if (!valid(item) || result.contains(item)) continue;
            result.add(item);
        }
        return result.size() > MAX ? new ArrayList<>(result.subList(0, MAX)) : result;
    }

    static List<Entry> remove(List<Entry> current, int index) {
        List<Entry> result = new ArrayList<>();
        if (current == null) return result;
        for (int i = 0; i < current.size(); i++) if (i != index && valid(current.get(i))) result.add(current.get(i));
        return result;
    }

    static List<Entry> clear() { return new ArrayList<>(); }

    static String encodeAll(List<Entry> entries) {
        StringBuilder out = new StringBuilder();
        if (entries != null) for (Entry entry : entries) {
            if (!valid(entry)) continue;
            if (out.length() > 0) out.append('\n');
            out.append(entry.encode());
        }
        return out.toString();
    }

    static List<Entry> decodeAll(String text) {
        List<Entry> result = new ArrayList<>();
        if (text == null || text.isEmpty()) return result;
        for (String line : text.split("\n")) {
            int split = line.indexOf('|');
            if (split <= 0 || split + 1 >= line.length()) continue;
            try {
                String value = new String(Base64.getDecoder().decode(line.substring(split + 1)),
                        StandardCharsets.UTF_8);
                if (!value.isEmpty() && result.size() < MAX) result.add(new Entry(line.substring(0, split), value));
            } catch (IllegalArgumentException malformed) {
                // 损坏行直接跳过，其余暂存内容仍然可用。
            }
        }
        return result;
    }

    static List<Entry> load(Context context) {
        return decodeAll(preferences(context).getString(KEY, ""));
    }

    private static boolean save(Context context, List<Entry> entries) {
        return preferences(context).edit().putString(KEY, encodeAll(entries)).commit();
    }

    /** 调用方持有拖拽读取授权直至回调，成功只在本地副本与列表都落盘后返回。 */
    static boolean addAsync(Context context, ClipData data, Consumer<Boolean> done) {
        if (data == null || data.getItemCount() == 0 || data.getItemCount() > MAX) {
            done.accept(false);
            return false;
        }
        return submit(() -> archive(context, data), done);
    }

    static void removeAsync(Context context, Entry entry, Consumer<Boolean> done) {
        submit(() -> {
            List<Entry> current = load(context);
            List<Entry> next = new ArrayList<>(current);
            if (entry == null) next.clear();
            else next.remove(entry);
            return update(context, current, next);
        }, done);
    }

    private static boolean submit(BooleanSupplier operation, Consumer<Boolean> done) {
        Handler main = new Handler(Looper.getMainLooper());
        try {
            IO.execute(() -> {
                boolean saved = false;
                try { saved = operation.getAsBoolean(); }
                catch (RuntimeException unavailable) {
                    android.util.Log.w("MiStepDrag", "shelf storage: " + unavailable.getClass().getSimpleName());
                } finally {
                    boolean result = saved;
                    main.post(() -> done.accept(result));
                }
            });
            return true;
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            done.accept(false);
            return false;
        }
    }

    private static boolean archive(Context context, ClipData data) {
        List<Entry> current = load(context);
        List<Entry> next = current;
        List<File> created = new ArrayList<>();
        long remaining = MAX_TOTAL_BYTES;
        boolean saved = false;
        try {
            for (int i = 0; i < data.getItemCount(); i++) {
                ClipData.Item item = data.getItemAt(i);
                Uri source = item.getUri();
                if (source != null) {
                    if (!"content".equals(source.getScheme())) return false;
                    Entry entry = copyPayload(context, source, remaining, created);
                    remaining -= created.get(created.size() - 1).length();
                    next = add(next, entry);
                } else if (item.getText() != null && !item.getText().toString().isBlank()) {
                    next = add(next, new Entry("text", item.getText().toString()));
                }
            }
            if (next == current) return false;
            long total = 0;
            for (int i = 0; i < next.size(); i++) {
                File file = payload(context, next.get(i));
                if (file == null) continue;
                total += file.length();
                if (total > MAX_TOTAL_BYTES) {
                    next = new ArrayList<>(next.subList(0, i));
                    break;
                }
            }
            saved = update(context, current, next);
            return saved;
        } catch (IOException unavailable) {
            return false;
        } finally {
            if (!saved) for (File file : created) file.delete();
        }
    }

    private static Entry copyPayload(Context context, Uri source, long remaining, List<File> created)
            throws IOException {
        File directory = directory(context);
        if (!directory.isDirectory() && !directory.mkdirs())
            throw new IOException("shelf storage unavailable");
        String id = UUID.randomUUID().toString();
        File target = new File(directory, id + ".bin");
        String mime = MiStepDragFilePolicy.normalizeMime(context.getContentResolver().getType(source));
        String name = source.getLastPathSegment();
        try (var cursor = context.getContentResolver().query(source,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && cursor.getColumnCount() > 0)
                name = cursor.getString(0);
        } catch (RuntimeException unavailable) {
            // 有些内容提供者仅支持读取流。
        }
        name = MiStepDragFilePolicy.cleanName(name);
        created.add(target);
        try (InputStream input = context.getContentResolver().openInputStream(source)) {
            if (input == null) throw new IOException("attachment unresolved");
            try (OutputStream output = new FileOutputStream(target)) {
                copyBounded(input, output, Math.min(remaining, MiStepDragFilePolicy.MAX_BYTES));
            }
        }
        Uri local = new Uri.Builder().scheme(PAYLOAD_SCHEME).authority("local").appendPath(id)
                .appendPath(name).appendQueryParameter("mime", mime).build();
        return new Entry(mime.startsWith("image/") ? "image" : "file", local.toString());
    }

    static long copyBounded(InputStream input, OutputStream output, long limit) throws IOException {
        byte[] chunk = new byte[8192];
        long written = 0;
        int read;
        while ((read = input.read(chunk)) != -1) {
            if (read == 0 || read > limit - written) throw new IOException("attachment size unavailable");
            output.write(chunk, 0, read);
            written += read;
        }
        if (written == 0) throw new IOException("empty attachment");
        return written;
    }

    private static boolean update(Context context, List<Entry> previous, List<Entry> next) {
        File directory = directory(context);
        Set<File> kept = new HashSet<>();
        for (Entry entry : next) {
            File file = payload(context, entry);
            if (file != null) kept.add(file);
        }
        if (!save(context, next)) {
            save(context, previous);
            return false;
        }
        File[] files = directory.listFiles();
        if (files != null) for (File file : files) {
            if (file.isFile() && file.getName().endsWith(".bin") && !kept.contains(file))
                file.delete();
        }
        return true;
    }

    private static File directory(Context context) {
        // SystemUI 可能默认使用 DE，附件放入同一用户的凭据保护目录。
        Context storage = context.isDeviceProtectedStorage()
                ? (Context) ShellCompat.call(context, "createCredentialProtectedStorageContext")
                : context;
        File files = storage.getFilesDir();
        if (files == null) throw new IllegalStateException("shelf storage unavailable");
        return new File(files, "mistep-content-shelf");
    }

    private static File payload(Context context, Entry entry) {
        return isAttachment(entry) ? payload(context, Uri.parse(entry.value())) : null;
    }

    private static File payload(Context context, Uri uri) {
        if (!isOwned(uri)) return null;
        return new File(directory(context), uri.getPathSegments().get(0) + ".bin");
    }

    static boolean isOwned(Uri uri) {
        return uri != null && PAYLOAD_SCHEME.equals(uri.getScheme()) && "local".equals(uri.getAuthority())
                && uri.getPathSegments().size() == 2
                && MiStepDragFilePolicy.validSegment(uri.getPathSegments().get(0));
    }

    static ParcelFileDescriptor openPayload(Context context, Uri uri) throws FileNotFoundException {
        File file = payload(context, uri);
        if (file == null || !file.isFile()) throw new FileNotFoundException("shelf attachment unavailable");
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    static boolean isAttachment(Entry entry) {
        return entry != null && ("image".equals(entry.kind()) || "file".equals(entry.kind()));
    }

    static MiStepRecentMedia.Item mediaItem(Entry entry) {
        if (!isAttachment(entry)) return null;
        Uri uri = Uri.parse(entry.value());
        boolean local = isOwned(uri);
        if (!local && !"content".equals(uri.getScheme())) return null;
        String mime = local ? uri.getQueryParameter("mime")
                : "image".equals(entry.kind()) ? "image/*" : MiStepDragFilePolicy.DEFAULT_MIME;
        return new MiStepRecentMedia.Item(uri, uri.getLastPathSegment(), mime, 0L, 0L);
    }

    private static boolean valid(Entry entry) {
        return entry != null && entry.kind() != null && entry.value() != null && !entry.value().isEmpty();
    }

    private static SharedPreferences preferences(Context context) {
        return context.createDeviceProtectedStorageContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 暂存条目的展示文案：文字截断显示，URI 显示末段文件名。 */
    static String label(Entry entry) {
        if (entry == null) return "";
        if (!"text".equals(entry.kind())) {
            try {
                Uri uri = Uri.parse(entry.value());
                String last = uri.getLastPathSegment();
                return (last == null || last.isEmpty() ? entry.value() : last);
            } catch (RuntimeException unavailable) {
                return entry.value();
            }
        }
        String text = entry.value().replace('\n', ' ').trim();
        return text.length() <= 80 ? text : text.substring(0, 80) + "…";
    }
}
