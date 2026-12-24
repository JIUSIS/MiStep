package com.jiusis.mistep;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.Intent;
import android.net.Uri;
import android.os.PersistableBundle;
import java.util.List;

public final class DragShareRegression {
    private static int checks;

    public static void main(String[] args) {
        var words = new ClipData("text", new String[]{"text/plain"}, new ClipData.Item("first"));
        words.addItem(new ClipData.Item("second"));
        Intent text = MiStepDragShare.intent(words);
        check(Intent.ACTION_SEND.equals(text.action), "text uses SEND");
        check("first\nsecond".equals(text.extras.get(Intent.EXTRA_TEXT)), "text preserves item order");
        check(text.getClipData() == null && text.flags == Intent.FLAG_ACTIVITY_NEW_TASK,
                "text gets no URI grant");

        Uri pdf = Uri.parse("content://fixture/first.pdf");
        Uri zip = Uri.parse("content://fixture/second.zip");
        var files = new ClipData("files", new String[]{"application/pdf", "application/zip"},
                new ClipData.Item(pdf));
        files.addItem(new ClipData.Item(zip));
        Intent share = MiStepDragShare.intent(files);
        check(Intent.ACTION_SEND_MULTIPLE.equals(share.action), "mixed files use SEND_MULTIPLE");
        check("application/*".equals(share.type), "compatible family MIME");
        check(List.of(pdf, zip).equals(share.extras.get(Intent.EXTRA_STREAM)), "original ordered URIs");
        check(share.getClipData().getItemCount() == 2 && share.getClipData().getItemAt(1).getUri() == zip,
                "both URIs are carried for Android grants");
        check(share.flags == (Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION),
                "no write, prefix or persistable authority");

        Uri image = Uri.parse("content://media/external_primary/images/media/42");
        Intent photo = MiStepDragShare.intent(new ClipData("image", new String[]{"image/jpeg"},
                new ClipData.Item(image)));
        check(Intent.ACTION_SEND.equals(photo.action) && "image/jpeg".equals(photo.type)
                && photo.extras.get(Intent.EXTRA_STREAM) == image, "single image shares the MediaStore URI");
        Intent labeledPhoto = MiStepDragShare.intent(new ClipData("image",
                new String[]{"text/plain", "image/jpeg", "text/uri-list"}, new ClipData.Item(image)));
        check("image/jpeg".equals(labeledPhoto.type) && labeledPhoto.extras.get(Intent.EXTRA_STREAM) == image,
                "secondary text and URI markers must not hide the picture's actual share routes");

        reject("file:///fixture/secret.txt", "file schemes");
        Uri cloneFile = Uri.parse("content://10@fixture/entry");
        Intent cloneShare = MiStepDragShare.intent(new ClipData("clone", new String[]{"application/pdf"},
                new ClipData.Item(cloneFile)));
        check(cloneShare != null && Intent.ACTION_SEND.equals(cloneShare.action)
                && cloneShare.extras.get(Intent.EXTRA_STREAM) == cloneFile,
                "other-user content URIs remain shareable");
        reject("https://example.invalid/file", "implicit downloads");
        check(MiStepDragShare.intent(new ClipData("intent", new String[]{"text/plain"},
                new ClipData.Item(new Intent("fixture")))) == null, "embedded intents are rejected");
        check(MiStepDragShare.intent(new ClipData("task", new String[]{"application/vnd.android.task"},
                new ClipData.Item("task"))) == null, "system task drags are excluded");
        PersistableBundle extras = new PersistableBundle();
        extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
        words.getDescription().setExtras(extras);
        check(MiStepDragShare.intent(words) == null, "marked sensitive content cannot share");
        check(MiStepDragImageProvider.MAX_BYTES >= 4 * 1024 * 1024
                && MiStepDragImageProvider.MAX_EDGE >= 4_096,
                "image transport accommodates full-size screenshots and photos");
        System.out.println("Production drag/share payload checks=" + checks + " passed");
    }

    private static void reject(String raw, String context) {
        check(MiStepDragShare.intent(new ClipData("bad", new String[]{"application/pdf"},
                new ClipData.Item(Uri.parse(raw)))) == null, context);
    }

    private static void check(boolean condition, String context) {
        checks++;
        if (!condition) throw new AssertionError(context);
    }
}
