package com.jiusis.mistep;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ResultReceiver;
import java.util.LinkedHashSet;
import java.util.concurrent.atomic.AtomicInteger;

/** The user chooses files with the system picker. The workspace receives only those URIs. */
public final class MiStepDragPicker extends Activity {
    private static final String SYSTEM_UI = "com.android.systemui";
    private static final int PICK = 1;
    private static final int MAX_FILES = 128;
    static final long TTL_MS = 5 * 60_000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicInteger NEXT = new AtomicInteger();

    static Bundle prepare(Context context, ResultReceiver receiver) {
        Intent launch = new Intent(context, MiStepDragPicker.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                .putExtra("receiver", receiver);
        ActivityOptions options = ActivityOptions.makeBasic();
        if (Build.VERSION.SDK_INT >= 35)
            ActivityOptionsCompat.allowPendingIntentBackgroundStart(options, true);
        PendingIntent picker = PendingIntent.getActivity(context, NEXT.incrementAndGet(), launch,
                PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE, options.toBundle());
        MAIN.postDelayed(picker::cancel, 15_000L);
        Bundle result = new Bundle();
        result.putParcelable("picker", picker);
        return result;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) return;
        Intent select = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(select, PICK);
        } catch (RuntimeException unavailable) {
            respond(null);
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent selection) {
        super.onActivityResult(code, result, selection);
        if (code != PICK) return;
        ClipData picked = null;
        try {
            if (result == RESULT_OK && selection != null) picked = readSelection(selection);
        } catch (RuntimeException unavailable) {
            android.util.Log.w("MiStepDrag", "Document picker result unavailable");
        }
        respond(picked);
    }

    private ClipData readSelection(Intent selection) {
        var uris = new LinkedHashSet<Uri>();
        ClipData result = selection.getClipData();
        if (result == null) uris.add(selection.getData());
        else {
            if (result.getItemCount() > MAX_FILES) return null;
            for (int i = 0; i < result.getItemCount(); i++) uris.add(result.getItemAt(i).getUri());
        }
        ClipData picked = null;
        Context app = getApplicationContext();
        for (Uri uri : uris) {
            if (uri == null || !"content".equals(uri.getScheme()) || uri.getAuthority() == null)
                continue;
            grantUriPermission(SYSTEM_UI, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            MAIN.postDelayed(() -> {
                try {
                    app.revokeUriPermission(SYSTEM_UI, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (RuntimeException unavailable) {
                    android.util.Log.w("MiStepDrag", "Document grant expiry unavailable");
                }
            }, TTL_MS);
            String mime = getContentResolver().getType(uri);
            if (picked == null) {
                picked = new ClipData("Mi Step", new String[]{mime == null ? "*/*" : mime},
                        new ClipData.Item(uri));
            } else {
                picked.addItem(getContentResolver(), new ClipData.Item(uri));
            }
        }
        return picked;
    }

    private void respond(ClipData picked) {
        ResultReceiver receiver = getIntent().getParcelableExtra("receiver", ResultReceiver.class);
        if (receiver != null) {
            Bundle result = new Bundle();
            result.putParcelable("clip", picked);
            receiver.send(picked == null ? RESULT_CANCELED : RESULT_OK, result);
        }
        finish();
    }
}
