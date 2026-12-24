package com.jiusis.mistep;

import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/**
 * 状态栏快捷磁贴：单击收起控制中心并切换 MiStep 工作区，长按由系统路由至 SettingsActivity。
 */
public final class MiStepTileService extends TileService {
    private static final String ZOOM_SETTING_KEY = "mistep_zoom";
    private static final String MSG_UNAVAILABLE = "Mi Step 服务未生效，请在 LSPosed 启用并勾选系统界面后重启";

    @Override
    public void onTileAdded() {
        super.onTileAdded();
        syncTileState();
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        syncTileState();
    }

    @Override
    public void onClick() {
        super.onClick();
        Runnable trigger = () -> {
            android.content.Context appContext = getApplicationContext();
            LauncherIconState.requestWorkspaceToggle(appContext, true, false, () ->
                    Toast.makeText(appContext, MSG_UNAVAILABLE, Toast.LENGTH_LONG).show());
        };
        if (isLocked()) {
            unlockAndRun(trigger);
        } else {
            trigger.run();
        }
    }

    private void syncTileState() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean active = false;
        try {
            String raw = Settings.Global.getString(getContentResolver(), ZOOM_SETTING_KEY);
            active = EntryPortalPolicy.isZoomStateActive(raw, System.currentTimeMillis());
        } catch (RuntimeException ignored) {
            active = false;
        }
        tile.setLabel("Mi Step");
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= 29) {
            tile.setSubtitle(active ? "已开启" : "点击切换");
        }
        tile.updateTile();
    }
}
