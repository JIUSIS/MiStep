package com.jiusis.mistep;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/**
 * 桌面图标透明无动画中转入口：按用户设置或长按快捷方式直接进入 MiStep 工作区或打开 MiStep 设置。
 * 独立 taskAffinity 且不进最近任务，避免触发工作区时把已存在的设置页误带到前台。
 */
public final class LauncherActivity extends Activity {
    private static final String MSG_UNAVAILABLE = "Mi Step 服务未生效，请在 LSPosed 启用并勾选系统界面后重启";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent launch = getIntent();
        String action = launch == null ? null : launch.getAction();
        String explicit = launch == null ? null : launch.getStringExtra(EntryPortalPolicy.EXTRA_LAUNCH_ACTION);
        int configured = WorkspaceSettingsStore.read(this).launcherAction;
        int target = EntryPortalPolicy.resolveLaunchTarget(configured, action, explicit);
        if (target == WorkspaceOptions.LAUNCHER_OPEN_SETTINGS) {
            Intent settings = new Intent(this, SettingsActivity.class);
            settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(settings);
            finish();
            overridePendingTransition(0, 0);
            return;
        }
        android.content.Context appContext = getApplicationContext();
        finish();
        overridePendingTransition(0, 0);
        LauncherIconState.requestWorkspaceToggle(appContext, false, true, () ->
                Toast.makeText(appContext, MSG_UNAVAILABLE, Toast.LENGTH_LONG).show());
    }
}
