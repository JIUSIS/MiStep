package com.jiusis.mistep;

import android.app.KeyguardManager;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.provider.Settings;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Only stores caller-supplied images. Android checks the per-URI grant on every read. */
public final class MiStepDragImageProvider extends ContentProvider {
    static final Uri ROOT = Uri.parse("content://com.jiusis.mistep.drag");
    static final int MAX_BYTES = 4 * 1024 * 1024;
    static final int MAX_EDGE = 4_096;
    private static final int MAX_FILES = 16;
    private static final long LIFETIME_MS = 120_000L;
    private final Handler expiry = new Handler(Looper.getMainLooper());
    private volatile IBinder portal;
    private final Set<Uri> portalImages = ConcurrentHashMap.newKeySet();
    private File directory;
    private File fileDirectory;
    /** <uuid> → 中转文件的显示名与真实 MIME。 */
    private record FileMeta(String name, String mime) {}
    private final java.util.Map<String, FileMeta> fileMeta = new ConcurrentHashMap<>();

    @Override public boolean onCreate() {
        directory = new File(getContext().getCacheDir(), "drag-images");
        fileDirectory = new File(getContext().getCacheDir(), "drag-files");
        new Thread(() -> {
            MiStepDragMedia.cleanup(getContext());
            // 进程被杀后残留的中转文件也要清掉。
            File[] stale = fileDirectory.listFiles();
            if (stale != null) for (File file : stale) {
                long age = System.currentTimeMillis() - file.lastModified();
                if (age < 0 || age >= MiStepDragFilePolicy.TTL_MS) file.delete();
            }
        }, "MiStep-DragCleanup").start();
        return true;
    }

    static boolean workspaceVisible(Context context) {
        try {
            KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
            if (keyguard == null || keyguard.isKeyguardLocked()) return false;
            if (Settings.Global.getInt(context.getContentResolver(),
                    MiStepAppContentSource.ACTIVE_USER_SETTING, -1) >= 0) {
                return true;
            }
            String lease = Settings.Global.getString(context.getContentResolver(), "mistep_zoom");
            long now = System.currentTimeMillis();
            ZoomChannelState state = new ZoomChannelState(now - android.os.SystemClock.elapsedRealtime());
            if (!state.offerEncoded(lease, now)) return false;
            return ZoomCommand.isZoomed(state.current(now).command);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static volatile IBinder conversations;
    private static volatile IBinder pasteEndpoint;

    @Override public Bundle call(String method, String arg, Bundle extras) {
        if (extras != null) extras.setClassLoader(MiStepDragImageProvider.class.getClassLoader());
        int caller = Binder.getCallingUid();
        String source = getCallingPackage();
        if ("pick_documents".equals(method))
            return documentPicker(source, caller, extras);
        if ("paste_register".equals(method)) {
            if (caller != 1000 || extras == null) return null;
            IBinder endpoint = extras.getBinder("endpoint");
            if (endpoint == null) return null;
            pasteEndpoint = endpoint;
            return MiStepPortalRelay.accepted();
        }
        if ("paste_status".equals(method) || "paste_commit".equals(method)) {
            if (!"com.android.systemui".equals(source)) return null;
            IBinder endpoint = pasteEndpoint;
            if (endpoint == null) return null;
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(MiStepEditorPaste.DESCRIPTOR);
                data.writeTypedObject(extras, 0);
                int code = "paste_status".equals(method)
                        ? MiStepEditorPaste.STATUS : MiStepEditorPaste.COMMIT;
                if (!endpoint.transact(code, data, reply, 0)) return null;
                reply.readException();
                return reply.readTypedObject(Bundle.CREATOR);
            } catch (android.os.RemoteException | RuntimeException unavailable) {
                return null;
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
        if ("conversation_register".equals(method)) {
            // 仅 system_server（uid 1000）可注册联系人中继端点。
            if (caller != 1000 || extras == null) return null;
            IBinder endpoint = extras.getBinder("endpoint");
            if (endpoint == null) return null;
            conversations = endpoint;
            return MiStepPortalRelay.accepted();
        }
        if ("conversation_list".equals(method)) {
            if (!"com.android.systemui".equals(source) || extras == null) return null;
            IBinder endpoint = conversations;
            if (endpoint == null) return null;
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(MiStepConversationShare.DESCRIPTOR);
                data.writeTypedObject(extras.getParcelable("types", android.content.ClipDescription.class), 0);
                data.writeInt(extras.getInt("count", 1));
                if (!endpoint.transact(MiStepConversationShare.QUERY, data, reply, 0)) return null;
                reply.readException();
                return reply.readTypedObject(Bundle.CREATOR);
            } catch (android.os.RemoteException | RuntimeException unavailable) {
                return null;
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
        if ("prepare_share".equals(method)) {
            if (!"com.android.systemui".equals(source) || extras == null) return null;
            if (!WorkspaceSettingsStore.read(getContext()).crossAppDrag
                    || !workspaceVisible(getContext())) return null;
            Intent intent = extras.getParcelable("intent", Intent.class);
            if (intent == null) return null;
            String token = MiStepShareRequests.enqueue(intent, extras.getBinder("grant"),
                    extras.getParcelable("receipt", android.os.ResultReceiver.class));
            if (token == null) return null;
            Bundle reply = new Bundle();
            reply.putString("token", token);
            return reply;
        }
        if (MiStepPortalRelay.REGISTER.equals(method)) {
            if (!"com.android.systemui".equals(source) || extras == null) return null;
            IBinder endpoint = extras.getBinder("endpoint");
            if (endpoint == null) return null;
            portal = endpoint;
            return MiStepPortalRelay.accepted();
        }
        if (MiStepPortalRelay.DISCARD.equals(method)) {
            if ("com.android.systemui".equals(source) && extras != null) {
                Uri uri = extras.getParcelable("uri", Uri.class);
                if (uri != null && portalImages.remove(uri)) {
                    long identity = Binder.clearCallingIdentity();
                    try {
                        if (ROOT.getAuthority().equals(uri.getAuthority())) removeUri(uri);
                        else MiStepDragMedia.delete(getContext().getContentResolver(), uri);
                    } finally {
                        Binder.restoreCallingIdentity(identity);
                    }
                }
            }
            return null;
        }
        if (!WorkspaceSettingsStore.read(getContext()).crossAppDrag) return null;
        if (MiStepPortalRelay.STATUS.equals(method) || MiStepPortalRelay.OFFER.equals(method)) {
            if (!MiStepPortalExtraction.CATCHER.equals(source) && !MiStepPortalExtraction.PORTAL.equals(source))
                return null;
            int operation = MiStepPortalRelay.STATUS.equals(method)
                    ? MiStepPortalRelay.READ_STATE : MiStepPortalRelay.STAGE_CONTENT;
            return forwardPortal(operation, extras);
        }
        if (!workspaceVisible(getContext())) return null;
        if ("stage_stream".equals(method)) {
            if (!"com.android.systemui".equals(source) || extras == null) return null;
            return stageStream(extras);
        }
        if (MiStepPortalRelay.STORE.equals(method)) {
            if (!"com.android.systemui".equals(source) || extras == null) return null;
            Bundle stored = storeImage(source, extras.getByteArray("image"));
            if (stored != null) {
                Uri uri = stored.getParcelable("uri", Uri.class);
                portalImages.add(uri);
                expiry.postDelayed(() -> portalImages.remove(uri), MiStepDragMedia.TTL_MS);
            }
            return stored;
        }
        if (!MiStepAppContentSource.supports(source, caller)
                || extras == null)
            return null;
        if (MiStepPortalRelay.APP_WORDS.equals(method)) {
            Bundle request = new Bundle(extras);
            request.putString("source", source);
            return forwardPortal(MiStepPortalRelay.STAGE_APP_WORDS, request);
        }
        return "store_image".equals(method) ? storeImage(source, extras.getByteArray("image")) : null;
    }

    private Bundle forwardPortal(int operation, Bundle request) {
        long identity = Binder.clearCallingIdentity();
        try {
            return MiStepPortalRelay.forward(portal, operation, request);
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private synchronized Bundle storeImage(String source, byte[] bytes) {
        String extension = imageExtension(bytes);
        if (extension == null) return null;
        long identity = Binder.clearCallingIdentity();
        try {
            // 起拖阶段一律用模块私有缓存 URI；投递给微信时由 MiStepShareProxyActivity 转 MediaStore。
            if (!directory.isDirectory() && !directory.mkdirs()) return null;
            File[] live = directory.listFiles();
            if (live == null) return null;
            int count = 0;
            for (File image : live) {
                if (expired(image)) remove(image);
                else count++;
            }
            if (count >= MAX_FILES) return null;
            File image = new File(directory, UUID.randomUUID() + extension);
            Uri uri = ROOT.buildUpon().appendPath(image.getName()).build();
            try {
                try (FileOutputStream stream = new FileOutputStream(image)) { stream.write(bytes); }
                getContext().grantUriPermission(source, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                expiry.postDelayed(() -> remove(image), LIFETIME_MS);
                return result(uri);
            } catch (IOException | RuntimeException unavailable) {
                remove(image);
                return null;
            }
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    /** SystemUI 传入只读句柄，模块流式落盘并颁发自有 URI（杜绝路径穿越）。 */
    private synchronized Bundle stageStream(Bundle extras) {
        ParcelFileDescriptor fd = extras.getParcelable("fd", ParcelFileDescriptor.class);
        if (fd == null) return null;
        long identity = Binder.clearCallingIdentity();
        String name = MiStepDragFilePolicy.cleanName(extras.getString("name"));
        String mime = MiStepDragFilePolicy.normalizeMime(extras.getString("mime"));
        try (ParcelFileDescriptor descriptor = fd) {
            if (!fileDirectory.isDirectory() && !fileDirectory.mkdirs()) return null;
            pruneFiles();
            if (fileMeta.size() >= MiStepDragFilePolicy.MAX_FILES) return null;
            String id = UUID.randomUUID().toString();
            File target = new File(fileDirectory, id + ".bin");
            long total = 0;
            try (java.io.FileInputStream input =
                         new java.io.FileInputStream(descriptor.getFileDescriptor());
                 FileOutputStream output = new FileOutputStream(target)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) > 0) {
                    total += read;
                    if (!MiStepDragFilePolicy.sizeAllowed(total)) {
                        target.delete();
                        return null;
                    }
                    output.write(buffer, 0, read);
                }
            } catch (IOException | RuntimeException unavailable) {
                target.delete();
                return null;
            }
            if (total <= 0) {
                target.delete();
                return null;
            }
            fileMeta.put(id, new FileMeta(name, mime));
            // 末尾附带清洗后的真实文件名与扩展名，避免微信/WPS 等按末段后缀识别失败。
            Uri uri = ROOT.buildUpon().appendPath("file").appendPath(id).appendPath(name).build();
            try {
                getContext().grantUriPermission("com.android.systemui", uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (RuntimeException unavailable) {
                fileMeta.remove(id);
                target.delete();
                return null;
            }
            expiry.postDelayed(() -> removeFile(id), MiStepDragFilePolicy.TTL_MS);
            Bundle reply = result(uri);
            reply.putString("mime", mime);
            reply.putString("name", name);
            return reply;
        } catch (IOException | RuntimeException unavailable) {
            return null;
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private void pruneFiles() {
        File[] live = fileDirectory == null ? null : fileDirectory.listFiles();
        if (live == null) return;
        for (File file : live) {
            long age = System.currentTimeMillis() - file.lastModified();
            if (age < 0 || age >= MiStepDragFilePolicy.TTL_MS) {
                String id = file.getName().replace(".bin", "");
                removeFile(id);
            }
        }
    }

    private synchronized void removeFile(String id) {
        FileMeta meta = fileMeta.remove(id);
        long identity = Binder.clearCallingIdentity();
        try {
            Uri base = ROOT.buildUpon().appendPath("file").appendPath(id).build();
            try {
                getContext().revokeUriPermission(base, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                if (meta != null) {
                    Uri named = base.buildUpon().appendPath(meta.name()).build();
                    getContext().revokeUriPermission(named, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                }
            } catch (RuntimeException unavailable) {
                // 文件删除后授权也随之不可读。
            }
            if (fileDirectory != null) new File(fileDirectory, id + ".bin").delete();
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private void removeUri(Uri uri) {
        java.util.List<String> segments = uri.getPathSegments();
        if ((segments.size() == 2 || segments.size() == 3) && "file".equals(segments.get(0))) {
            removeFile(segments.get(1));
        } else {
            String name = uri.getLastPathSegment();
            if (name != null) remove(new File(directory, name));
        }
    }

    private Bundle documentPicker(String source, int caller, Bundle extras) {
        if (!"com.android.systemui".equals(source) || extras == null
                || !WorkspaceSettingsStore.read(getContext()).crossAppDrag
                || !workspaceVisible(getContext())) return null;
        var receiver = extras.getParcelable("receiver", android.os.ResultReceiver.class);
        if (receiver == null) return null;
        long identity = Binder.clearCallingIdentity();
        try {
            return MiStepDragPicker.prepare(getContext(), receiver);
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private static Bundle result(Uri uri) {
        Bundle reply = new Bundle();
        reply.putParcelable("uri", uri);
        return reply;
    }

    static String imageExtension(byte[] bytes) {
        if (bytes == null || bytes.length < 4 || bytes.length > MAX_BYTES) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0
                || bounds.outWidth > MAX_EDGE || bounds.outHeight > MAX_EDGE
                || bounds.outMimeType == null) return null;
        return switch (bounds.outMimeType) {
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            case "image/jpeg" -> ".jpg";
            default -> null;
        };
    }

    private static boolean expired(File image) {
        long age = System.currentTimeMillis() - image.lastModified();
        return age < 0 || age >= LIFETIME_MS;
    }

    private synchronized void remove(File image) {
        try {
            getContext().revokeUriPermission(ROOT.buildUpon().appendPath(image.getName()).build(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (RuntimeException unavailable) {
            // Removing the bytes also makes a surviving URI grant unreadable.
        } finally {
            image.delete();
        }
    }

    private File resolve(Uri uri) {
        java.util.List<String> segments = uri.getPathSegments();
        if (segments.size() == 1) {
            String name = segments.get(0);
            if (name == null || !name.matches("[a-f0-9-]{36}\\.(jpg|png|webp)")) return null;
            File image = new File(directory, name);
            return image.isFile() && !expired(image) ? image : null;
        }
        if ((segments.size() == 2 || segments.size() == 3) && "file".equals(segments.get(0))) {
            String id = segments.get(1);
            if (!MiStepDragFilePolicy.validSegment(id) || !fileMeta.containsKey(id)) return null;
            File file = new File(fileDirectory, id + ".bin");
            long age = System.currentTimeMillis() - file.lastModified();
            if (!file.isFile() || age < 0 || age >= MiStepDragFilePolicy.TTL_MS) {
                removeFile(id);
                return null;
            }
            return file;
        }
        return null;
    }

    @Override public String getType(Uri uri) {
        java.util.List<String> segments = uri == null ? java.util.List.of() : uri.getPathSegments();
        if ((segments.size() == 2 || segments.size() == 3) && "file".equals(segments.get(0))) {
            FileMeta meta = fileMeta.get(segments.get(1));
            return meta == null ? MiStepDragFilePolicy.DEFAULT_MIME : meta.mime();
        }
        String name = uri == null ? null : uri.getLastPathSegment();
        if (name != null && name.endsWith(".png")) return "image/png";
        if (name != null && name.endsWith(".webp")) return "image/webp";
        return "image/jpeg";
    }

    @Override public synchronized ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        File image = resolve(uri);
        if (!"r".equals(mode) || image == null) throw new FileNotFoundException("Drag image expired");
        return ParcelFileDescriptor.open(image, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public synchronized Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) {
        String[] columns = projection == null
                ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        File image = resolve(uri);
        if (image != null) {
            java.util.List<String> segments = uri.getPathSegments();
            String display = "MiStep image.jpg";
            if ((segments.size() == 2 || segments.size() == 3) && "file".equals(segments.get(0))) {
                FileMeta meta = fileMeta.get(segments.get(1));
                if (meta != null) display = meta.name();
            }
            Object[] row = new Object[columns.length];
            for (int i = 0; i < columns.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) row[i] = display;
                if (OpenableColumns.SIZE.equals(columns[i])) row[i] = image.length();
            }
            cursor.addRow(row);
        }
        return cursor;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
