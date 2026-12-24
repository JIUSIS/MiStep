package com.jiusis.mistep;

import android.app.Activity;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ResultReceiver;
import android.util.Log;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 透明代理投递页：把外部图片转成短期 MediaStore URI 再交给目标应用。
 * exported=false、无 intent-filter，不会产生桌面图标；失败时把内容收入暂存架。
 */
public final class MiStepShareProxyActivity extends Activity {
    private static final String TAG = "MiStepDrag";
    private static final String EXTRA_TOKEN = "mistep_share_token";
    private static final String WECHAT = "com.tencent.mm";

    static Intent launch(Context context, String token) {
        // 显式组件：在 SystemUI 进程里 new Intent(context, ...) 会把包名解析成 com.android.systemui。
        return new Intent()
                .setComponent(new ComponentName("com.jiusis.mistep",
                        MiStepShareProxyActivity.class.getName()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                        | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                .putExtra(EXTRA_TOKEN, token);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String token = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_TOKEN);
        MiStepShareRequests.Request request = MiStepShareRequests.take(token);
        if (request == null) {
            finish();
            return;
        }
        IBinder grant = request.grant();
        ResultReceiver receipt = request.receipt();
        new Thread(() -> {
            boolean delivered = false;
            try {
                delivered = deliver(request.intent());
            } catch (Throwable unavailable) {
                Log.w(TAG, "share proxy failed: " + unavailable.getClass().getSimpleName());
            } finally {
                MiStepDropPermissionContract.release(grant);
            }
            boolean result = delivered;
            runOnUiThread(() -> {
                if (receipt != null) receipt.send(result ? 0 : 1, null);
                if (!result) Toast.makeText(this, "目标暂时无法接收，内容已暂存", Toast.LENGTH_SHORT).show();
                finish();
            });
        }, "MiStepShareProxy").start();
    }

    private boolean deliver(Intent original) {
        ClipData clip = original.getClipData();
        List<Uri> uris = MiStepDropPermissionContract.uris(clip);
        String mime = original.getType() == null ? "*/*" : original.getType();
        ComponentName component = original.getComponent();
        String target = component == null ? null : component.getPackageName();
        List<Uri> prepared = new ArrayList<>();
        List<Uri> createdMedia = new ArrayList<>();
        for (Uri uri : uris) {
            Uri local = localize(uri, target, mime, createdMedia);
            prepared.add(local == null ? uri : local);
        }
        Intent intent = new Intent(original);
        intent.setClipData(null);
        if (prepared.isEmpty()) {
            intent.setType(mime);
        } else if (prepared.size() == 1) {
            intent.setType(mime);
            intent.putExtra(Intent.EXTRA_STREAM, prepared.get(0));
            ClipData single = new ClipData("Mi Step", new String[]{mime},
                    new ClipData.Item(prepared.get(0)));
            intent.setClipData(single);
        } else {
            intent.setType(mime);
            intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, new ArrayList<>(prepared));
            ClipData many = new ClipData("Mi Step", new String[]{mime},
                    new ClipData.Item(prepared.get(0)));
            for (int index = 1; index < prepared.size(); index++)
                many.addItem(new ClipData.Item(prepared.get(index)));
            intent.setClipData(many);
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(intent);
            Log.i(TAG, "share proxy delivered target=" + target + " mime=" + mime
                    + " count=" + prepared.size() + " created=" + createdMedia.size());
            return true;
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "share proxy startActivity failed: " + unavailable.getClass().getSimpleName());
            for (Uri created : createdMedia) MiStepDragMedia.delete(getContentResolver(), created);
            return false;
        }
    }

    /**
     * 微信或跨进程委派租约场景下（外源 URI 在代理页结束即释权、模块 Provider 可能被 HMA 屏蔽）：
     * 公开 MediaStore 原图/原视频直接无损透传（支持任意大视频零拷贝）；
     * .MiStepDrag 隐藏目录、模块 Provider 与外源文档则转存到隐藏目录（图片 Pictures/.MiStepDrag/，
     * 文件/视频 Download/.MiStepDrag/<真实文件名>），90 秒后自动删除。
     */
    private Uri localize(Uri uri, String target, String mime, List<Uri> createdMedia) {
        String authority = uri.getAuthority();
        if (authority == null) return null;
        boolean media = "media".equals(authority);
        boolean ownProvider = MiStepDragImageProvider.ROOT.getAuthority().equals(authority);
        boolean external = !media && !ownProvider;
        if (media && !isMiStepTempMedia(uri)) {
            // 相册/系统原本的公开 MediaStore 原图与原视频直接透传，不重复拷贝也不受 64 MiB 上限限制。
            return uri;
        }
        if (!WECHAT.equals(target) && !external && !ownProvider && !media) return uri;
        String actual = mime;
        if (actual == null || "*/*".equals(actual) || "application/octet-stream".equals(actual)) {
            try {
                String resolved = getContentResolver().getType(uri);
                if (resolved != null && !resolved.isEmpty()) actual = resolved;
            } catch (RuntimeException ignored) { }
        }
        boolean image = actual != null && actual.startsWith("image/");
        if (image) {
            // 非微信且本模块自有缓存图片直接透传，0 字节写外部存储。
            if (!WECHAT.equals(target) && ownProvider) return uri;
            byte[] bytes = read(uri, MiStepDragImageProvider.MAX_BYTES);
            if (bytes == null) return uri;
            Uri published = MiStepDragMedia.publish(this, bytes);
            if (published == null) return uri;
            createdMedia.add(published);
            scheduleDelete(published);
            return published;
        }
        // 非图片文件/视频：外源 URI（如文件管理器）或发往微信/模块 Provider 统一直流转存到隐藏 Downloads，
        // 避免代理页关闭后委派租约失效或微信 HMA 屏蔽模块 Provider。
        String name = displayName(uri);
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) return uri;
            Uri published = MiStepDragMedia.publishFile(this, input, name, actual);
            if (published == null) return uri;
            createdMedia.add(published);
            scheduleDelete(published);
            return published;
        } catch (IOException | RuntimeException unavailable) {
            return uri;
        }
    }

    private boolean isMiStepTempMedia(Uri uri) {
        try (android.database.Cursor cursor = getContentResolver().query(uri,
                new String[]{android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                        android.provider.MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String path = cursor.getString(0);
                String name = cursor.getString(1);
                if (path != null && (path.contains(".MiStepDrag") || path.contains("MiStepDrag")))
                    return true;
                if (name != null && name.startsWith("MiStep-")) return true;
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    private void scheduleDelete(Uri published) {
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                () -> MiStepDragMedia.delete(getContentResolver(), published),
                MiStepDragMedia.TTL_MS);
    }

    private String displayName(Uri uri) {
        try (android.database.Cursor cursor = getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String value = cursor.getString(0);
                if (value != null && !value.isBlank()) return value;
            }
        } catch (RuntimeException ignored) { }
        String last = uri.getLastPathSegment();
        return last == null || last.isBlank() ? "MiStep-file" : last;
    }

    private byte[] read(Uri uri, int limit) {
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) return null;
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) > 0) {
                if (output.size() + read > limit) return null;
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

}
