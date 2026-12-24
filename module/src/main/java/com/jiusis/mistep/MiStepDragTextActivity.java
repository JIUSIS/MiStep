package com.jiusis.mistep;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Standard Android selection-menu entry for apps that provide PROCESS_TEXT. */
public final class MiStepDragTextActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent request = getIntent();
        if (!Intent.ACTION_PROCESS_TEXT.equals(request.getAction()) || !workspaceReady()) {
            finish();
            return;
        }
        CharSequence selection = request.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
        if (selection == null || selection.length() > MiStepAppContentSource.MAX_TEXT
                || selection.toString().isBlank()) {
            finish();
            return;
        }
        MiStepWordPicker picker = MiStepWordPicker.forWindow(
                this, selection.toString(), this::workspaceReady,
                () -> MiStepDragPopup.hide(getWindow()),
                delivered -> {
                    if (delivered) finish();
                    else MiStepDragPopup.restore(getWindow());
                }, this::finish);
        setContentView(picker);
        MiStepWordPicker.fitWindow(getWindow(), picker);
    }

    private boolean workspaceReady() {
        return WorkspaceSettingsStore.read(this).crossAppDrag
                && MiStepDragImageProvider.workspaceVisible(this);
    }
}
