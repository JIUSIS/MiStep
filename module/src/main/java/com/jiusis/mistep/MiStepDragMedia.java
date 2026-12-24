package com.jiusis.mistep;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;

/**
 * 短期隐藏 MediaStore 中转：
 * 图片仅写入带点号隐藏目录 Pictures/.MiStepDrag/，彻底避免被系统相册扫描或云同步；
 * 通用文件优先写入隐藏目录 Download/.MiStepDrag/（不污染下载列表且视频不进相册），
 * 仅当个别 ROM 拒绝 Download 下点号目录时回退 Download/MiStepDrag/。
 */
final class MiStepDragMedia {
    private static final String IMAGE_PATH = Environment.DIRECTORY_PICTURES + "/.MiStepDrag/";
    private static final String IMAGE_PATH_NO_SLASH = IMAGE_PATH.substring(0, IMAGE_PATH.length() - 1);
    /** 仅用于清理旧版本遗留在公开目录 Pictures/MiStepDrag/ 的残留图，绝不再向其写入。 */
    private static final String LEGACY_PUBLIC_IMAGE_PATH = Environment.DIRECTORY_PICTURES + "/MiStepDrag/";
    private static final String LEGACY_PUBLIC_IMAGE_NO_SLASH =
            LEGACY_PUBLIC_IMAGE_PATH.substring(0, LEGACY_PUBLIC_IMAGE_PATH.length() - 1);
    private static final String FILE_PATH = Environment.DIRECTORY_DOWNLOADS + "/.MiStepDrag/";
    private static final String FILE_PATH_NO_SLASH = FILE_PATH.substring(0, FILE_PATH.length() - 1);
    private static final String FILE_FALLBACK_PATH = Environment.DIRECTORY_DOWNLOADS + "/MiStepDrag/";
    private static final String FILE_FALLBACK_NO_SLASH =
            FILE_FALLBACK_PATH.substring(0, FILE_FALLBACK_PATH.length() - 1);
    private static final Uri IMAGES = MediaStore.Images.Media.getContentUri(
            MediaStore.VOLUME_EXTERNAL_PRIMARY);
    private static final Uri DOWNLOADS = MediaStore.Downloads.getContentUri(
            MediaStore.VOLUME_EXTERNAL_PRIMARY);
    /** 90 秒短生命周期：足够选人发送，绝不长期驻留。 */
    static final long TTL_MS = 90_000L;
    private static final int MAX_IMAGES = 16;
    private static final int MAX_FILES = 16;

    private MiStepDragMedia() {}

    static Uri publish(Context context, byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        ContentResolver resolver = context.getContentResolver();
        if (!hasImageCapacity(context, resolver)) return null;
        return publishImageTo(resolver, IMAGE_PATH, bytes);
    }

    /** 把任意文件流式发布到隐藏 Download/.MiStepDrag/（失败时回退 Download/MiStepDrag/），保留真实文件名与扩展名。 */
    static Uri publishFile(Context context, InputStream input, String displayName, String mime) {
        if (input == null) return null;
        ContentResolver resolver = context.getContentResolver();
        if (!hasFileCapacity(context, resolver)) return null;
        String cleanName = MiStepDragFilePolicy.cleanName(displayName);
        String cleanMime = MiStepDragFilePolicy.normalizeMime(mime);
        Uri row = insertFileRow(resolver, FILE_PATH, cleanName, cleanMime);
        if (row == null) row = insertFileRow(resolver, FILE_FALLBACK_PATH, cleanName, cleanMime);
        if (row == null) return null;
        try {
            long total = 0;
            try (OutputStream output = resolver.openOutputStream(row, "w")) {
                if (output == null) throw new IOException("No file output");
                byte[] buffer = new byte[16 * 1024];
                int read;
                while ((read = input.read(buffer)) > 0) {
                    total += read;
                    if (!MiStepDragFilePolicy.sizeAllowed(total)) {
                        throw new IOException("Drag file exceeds size limit");
                    }
                    output.write(buffer, 0, read);
                }
            }
            if (total <= 0) {
                delete(resolver, row);
                return null;
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(row, ready, null, null) == 1) return row;
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            android.util.Log.i("MiStepDrag", "MediaStore file publish failed err="
                    + unavailable.getClass().getSimpleName());
        }
        delete(resolver, row);
        return null;
    }

    private static Uri insertFileRow(ContentResolver resolver, String relativePath,
            String cleanName, String cleanMime) {
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath);
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, cleanName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, cleanMime);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            return resolver.insert(DOWNLOADS, values);
        } catch (RuntimeException | LinkageError unavailable) {
            android.util.Log.i("MiStepDrag", "MediaStore file insert rejected path=" + relativePath
                    + " err=" + unavailable.getClass().getSimpleName());
            return null;
        }
    }

    /** 把图片流发布到隐藏目录 Pictures/.MiStepDrag/（不会进相册）。 */
    static Uri publishImageStream(Context context, InputStream input, String displayName, String mime) {
        if (input == null) return null;
        ContentResolver resolver = context.getContentResolver();
        if (!hasImageCapacity(context, resolver)) return null;
        String cleanName = MiStepDragFilePolicy.cleanName(displayName);
        String cleanMime = MiStepDragFilePolicy.normalizeMime(mime);
        if (!cleanMime.startsWith("image/")) cleanMime = "image/jpeg";
        if (!cleanName.contains(".")) cleanName = "MiStep-" + UUID.randomUUID() + ".jpg";
        Uri row = null;
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, IMAGE_PATH);
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, cleanName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, cleanMime);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            row = resolver.insert(IMAGES, values);
            if (row == null) return null;
            long total = 0;
            try (OutputStream output = resolver.openOutputStream(row, "w")) {
                if (output == null) throw new IOException("No image stream output");
                byte[] buffer = new byte[16 * 1024];
                int read;
                while ((read = input.read(buffer)) > 0) {
                    total += read;
                    if (!MiStepDragFilePolicy.sizeAllowed(total)) {
                        throw new IOException("Drag image exceeds size limit");
                    }
                    output.write(buffer, 0, read);
                }
            }
            if (total <= 0) {
                delete(resolver, row);
                return null;
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(row, ready, null, null) == 1) return row;
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            android.util.Log.i("MiStepDrag", "MediaStore image stream publish failed err="
                    + unavailable.getClass().getSimpleName());
        }
        delete(resolver, row);
        return null;
    }

    private static Uri publishImageTo(ContentResolver resolver, String relativePath, byte[] bytes) {
        Uri row = null;
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath);
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, "MiStep-" + UUID.randomUUID() + ".jpg");
            values.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            row = resolver.insert(IMAGES, values);
            if (row == null) return null;
            try (OutputStream output = resolver.openOutputStream(row, "w")) {
                if (output == null) throw new IOException("No image output");
                output.write(bytes);
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(row, ready, null, null) == 1) return row;
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            android.util.Log.i("MiStepDrag", "MediaStore publish failed path=" + relativePath
                    + " err=" + unavailable.getClass().getSimpleName());
        }
        delete(resolver, row);
        return null;
    }

    private static boolean hasImageCapacity(Context context, ContentResolver resolver) {
        int live = 0;
        long cutoff = (System.currentTimeMillis() - TTL_MS) / 1000;
        String[] columns = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.RELATIVE_PATH};
        try (var rows = resolver.query(IMAGES, columns,
                "(" + MediaStore.MediaColumns.RELATIVE_PATH + "=? OR "
                        + MediaStore.MediaColumns.RELATIVE_PATH + "=? OR "
                        + MediaStore.MediaColumns.RELATIVE_PATH + "=? OR "
                        + MediaStore.MediaColumns.RELATIVE_PATH + "=?) AND "
                        + MediaStore.MediaColumns.OWNER_PACKAGE_NAME + "=?",
                new String[]{IMAGE_PATH, IMAGE_PATH_NO_SLASH, LEGACY_PUBLIC_IMAGE_PATH,
                        LEGACY_PUBLIC_IMAGE_NO_SLASH, context.getPackageName()}, null)) {
            if (rows == null) return true;
            while (rows.moveToNext()) {
                String path = rows.getString(2);
                boolean legacyPublic = path != null && !path.contains(".MiStepDrag");
                if (legacyPublic || rows.getLong(1) < cutoff)
                    delete(resolver, Uri.withAppendedPath(IMAGES, Long.toString(rows.getLong(0))));
                else live++;
            }
        } catch (SecurityException | IllegalArgumentException unavailable) {
            return true;
        }
        return live < MAX_IMAGES;
    }

    private static boolean hasFileCapacity(Context context, ContentResolver resolver) {
        int live = 0;
        long cutoff = (System.currentTimeMillis() - TTL_MS) / 1000;
        String[] columns = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED};
        try (var rows = resolver.query(DOWNLOADS, columns,
                "(" + MediaStore.MediaColumns.RELATIVE_PATH + "=? OR "
                        + MediaStore.MediaColumns.RELATIVE_PATH + "=? OR "
                        + MediaStore.MediaColumns.RELATIVE_PATH + "=? OR "
                        + MediaStore.MediaColumns.RELATIVE_PATH + "=?) AND "
                        + MediaStore.MediaColumns.OWNER_PACKAGE_NAME + "=?",
                new String[]{FILE_PATH, FILE_PATH_NO_SLASH, FILE_FALLBACK_PATH,
                        FILE_FALLBACK_NO_SLASH, context.getPackageName()}, null)) {
            if (rows == null) return true;
            while (rows.moveToNext()) {
                if (rows.getLong(1) < cutoff)
                    delete(resolver, Uri.withAppendedPath(DOWNLOADS, Long.toString(rows.getLong(0))));
                else live++;
            }
        } catch (SecurityException | IllegalArgumentException unavailable) {
            return true;
        }
        return live < MAX_FILES;
    }

    static void cleanup(Context context) {
        ContentResolver resolver = context.getContentResolver();
        hasImageCapacity(context, resolver);
        hasFileCapacity(context, resolver);
    }

    static void delete(ContentResolver resolver, Uri row) {
        if (row == null) return;
        try {
            resolver.delete(row, null, null);
        } catch (RuntimeException unavailable) {
            android.util.Log.w("MiStepDrag", "Media expiry will retry on next lift");
        }
    }
}
