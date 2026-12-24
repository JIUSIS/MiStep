package com.jiusis.mistep;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 近期图片与近期文件：有界查询与按需缩略图，避免一次性解码大图。 */
final class MiStepRecentMedia {
    record Item(Uri uri, String name, String mime, long size, long modified) {}

    private static final String[] COLUMNS = {
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.IS_PENDING, MediaStore.MediaColumns.IS_TRASHED};

    private MiStepRecentMedia() {}

    /** MediaStore.Images 最近图片：Java 侧过滤临时/回收站/空文件与自身中转图，避免受限 SQL 报错。 */
    static List<Item> images(Context context, int limit) {
        if (limit <= 0) return new ArrayList<>();
        Bundle args = new Bundle();
        args.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                MediaStore.MediaColumns.DATE_ADDED + " DESC, "
                        + MediaStore.MediaColumns._ID + " DESC");
        args.putInt(ContentResolver.QUERY_ARG_LIMIT, limit * 2);
        return read(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, limit, args);
    }

    /** 近期文件：排除图片、目录项、系统日志与隐藏目录，并与 Downloads 合并按修改时间倒序展示。 */
    static List<Item> files(Context context, int limit) {
        if (limit <= 0) return new ArrayList<>();
        Bundle args = new Bundle();
        args.putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                MediaStore.MediaColumns.SIZE + " > 0 AND ("
                        + MediaStore.MediaColumns.MIME_TYPE + " IS NULL OR "
                        + MediaStore.MediaColumns.MIME_TYPE + " NOT LIKE 'image/%')");
        args.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                MediaStore.MediaColumns.DATE_MODIFIED + " DESC, "
                        + MediaStore.MediaColumns.DATE_ADDED + " DESC, "
                        + MediaStore.MediaColumns._ID + " DESC");
        args.putInt(ContentResolver.QUERY_ARG_LIMIT, limit * 8);
        List<Item> fromFiles = read(context,
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), limit, args, true);
        Bundle downloads = new Bundle();
        downloads.putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                MediaStore.MediaColumns.SIZE + " > 0");
        downloads.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                MediaStore.MediaColumns.DATE_MODIFIED + " DESC, "
                        + MediaStore.MediaColumns._ID + " DESC");
        downloads.putInt(ContentResolver.QUERY_ARG_LIMIT, limit * 4);
        List<Item> fromDownloads = read(context,
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, limit, downloads, true);
        if (fromFiles.isEmpty()) return fromDownloads;
        if (fromDownloads.isEmpty()) return fromFiles;
        java.util.LinkedHashMap<String, Item> merged = new java.util.LinkedHashMap<>();
        for (Item item : fromDownloads) merged.putIfAbsent(item.name() + "|" + item.size(), item);
        for (Item item : fromFiles) merged.putIfAbsent(item.name() + "|" + item.size(), item);
        List<Item> combined = new ArrayList<>(merged.values());
        combined.sort((left, right) -> Long.compare(right.modified(), left.modified()));
        return combined.size() <= limit ? combined : new ArrayList<>(combined.subList(0, limit));
    }

    private static List<Item> read(Context context, Uri collection, int limit, Bundle args) {
        return read(context, collection, limit, args, false);
    }

    private static List<Item> read(Context context, Uri collection, int limit, Bundle args,
            boolean filterSystemJunk) {
        List<Item> result = new ArrayList<>();
        try (android.database.Cursor rows = context.getContentResolver()
                .query(collection, COLUMNS, args, null)) {
            if (rows == null) return result;
            int idIndex = rows.getColumnIndex(MediaStore.MediaColumns._ID);
            int nameIndex = rows.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME);
            int mimeIndex = rows.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE);
            int sizeIndex = rows.getColumnIndex(MediaStore.MediaColumns.SIZE);
            int modifiedIndex = rows.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED);
            int pathIndex = rows.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH);
            int pendingIndex = rows.getColumnIndex(MediaStore.MediaColumns.IS_PENDING);
            int trashedIndex = rows.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED);
            while (rows.moveToNext() && result.size() < limit) {
                long id = idIndex < 0 ? -1 : rows.getLong(idIndex);
                String name = nameIndex < 0 ? null : rows.getString(nameIndex);
                long size = sizeIndex < 0 ? 0 : rows.getLong(sizeIndex);
                int pending = pendingIndex < 0 ? 0 : rows.getInt(pendingIndex);
                int trashed = trashedIndex < 0 ? 0 : rows.getInt(trashedIndex);
                String path = pathIndex < 0 ? null : rows.getString(pathIndex);
                if (id < 0 || size <= 0 || pending != 0 || trashed != 0) continue;
                if (name == null || name.isEmpty() || directoryName(name)) continue;
                // 排除自己生成的临时拖拽目录与隐藏目录。
                if (path != null && (path.contains(".MiStepDrag") || path.contains("MiStepDrag"))) continue;
                if (filterSystemJunk && isSystemJunk(path, name)) continue;
                result.add(new Item(android.content.ContentUris.withAppendedId(collection, id),
                        name, mimeIndex < 0 ? null : rows.getString(mimeIndex), size,
                        modifiedIndex < 0 ? 0 : rows.getLong(modifiedIndex)));
            }
        } catch (RuntimeException unavailable) {
            android.util.Log.w("MiStepDrag", "recent media unavailable: "
                    + unavailable.getClass().getSimpleName());
        }
        return result;
    }

    /** 排除系统日志、应用内部缓存和点号隐藏目录，避免挤占「近期文件」列表。 */
    private static boolean isSystemJunk(String path, String name) {
        if (name.startsWith(".")) return true;
        String lowerName = name.toLowerCase(java.util.Locale.ROOT);
        if (lowerName.endsWith(".tmp") || lowerName.endsWith(".log") || lowerName.endsWith(".bak")
                || lowerName.endsWith(".nomedia")) return true;
        if (path == null) return false;
        if (path.startsWith("MIUI/debug_log") || path.startsWith("Android/data")
                || path.startsWith("Android/obb")) return true;
        for (String segment : path.split("/")) {
            if (segment.startsWith(".")) return true;
        }
        return false;
    }

    /** 无扩展名的多半是目录项，列表里没有拖动价值。 */
    private static boolean directoryName(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 || dot == name.length() - 1;
    }

    /** 按最长边上限解码缩略图；失败返回 null。 */
    static Bitmap thumbnail(Context context, Uri uri, int maxEdge) {
        ContentResolver resolver = context.getContentResolver();
        try (ParcelFileDescriptor descriptor = resolver.openFileDescriptor(uri, "r")) {
            if (descriptor == null) return null;
            BitmapFactory.Options size = new BitmapFactory.Options();
            size.inJustDecodeBounds = true;
            BitmapFactory.decodeFileDescriptor(descriptor.getFileDescriptor(), null, size);
            if (size.outWidth <= 0 || size.outHeight <= 0) return null;
            int sample = 1;
            while (Math.max(size.outWidth, size.outHeight) / (sample * 2) >= Math.max(1, maxEdge)) sample *= 2;
            try (ParcelFileDescriptor read = resolver.openFileDescriptor(uri, "r")) {
                if (read == null) return null;
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = sample;
                return BitmapFactory.decodeFileDescriptor(read.getFileDescriptor(), null, options);
            }
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

    /** 人类可读的大小标签，用于列表副标题。 */
    static String sizeLabel(long bytes) {
        if (bytes <= 0) return "";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
        return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024f * 1024f));
    }
}
