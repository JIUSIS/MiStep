package com.jiusis.mistep;

import java.util.Arrays;

public final class ControlCenterTilesTest {
    private static int checks;

    private static void check(boolean value, String reason) {
        checks++;
        if (!value) throw new AssertionError(reason);
    }

    private static int[] localIds(ControlCenterTiles.Action[] actions) {
        return Arrays.stream(actions).mapToInt(ControlCenterTiles.Action::builtin).toArray();
    }

    public static void main(String[] args) {
        ControlCenterTiles.Action[] defaults = ControlCenterTiles.decode(null);
        check(defaults.length == 10, "ten slots have defaults");
        check(Arrays.equals(localIds(defaults), new int[]{WorkspaceOptions.WIFI, WorkspaceOptions.MOBILE_DATA,
                WorkspaceOptions.BLUETOOTH, WorkspaceOptions.VPN, WorkspaceOptions.PAYMENT,
                WorkspaceOptions.SCANNER, WorkspaceOptions.TRANSIT, WorkspaceOptions.DND,
                WorkspaceOptions.ROTATION_LOCK, ControlCenterTiles.EMPTY}),
                "island keeps the four links, upper row the three codes, lower row DND/lock/add");
        check(Arrays.equals(defaults, ControlCenterTiles.decode(ControlCenterTiles.encode(defaults))),
                "valid assignments survive persistence");

        // 旧版八格：前七格原位，勿扰/方向锁定补进中下，第八格内容挪到最后一格。
        ControlCenterTiles.Action[] migrated = ControlCenterTiles.decode("1,2,3,4,6,7,8,-1");
        check(migrated.length == 10, "legacy eight slots become ten");
        check(Arrays.equals(localIds(migrated), new int[]{1, 2, 3, 4, 6, 7, 8, WorkspaceOptions.DND,
                WorkspaceOptions.ROTATION_LOCK, ControlCenterTiles.EMPTY}),
                "legacy layout fills the new lower row with DND, rotation lock and the old eighth slot");
        ControlCenterTiles.Action[] legacyTorch = ControlCenterTiles.decode("1,2,3,4,6,7,8,16");
        check(legacyTorch[9].builtin() == WorkspaceOptions.TORCH, "a legacy custom eighth tile survives migration");
        check(Arrays.equals(defaults, ControlCenterTiles.decode("1,2,3,4,6,6,8,-1")),
                "legacy duplicate saved actions fall back to defaults");
        check(Arrays.equals(defaults, ControlCenterTiles.decode("1,2,3,4,6,7,8,19,20,99")),
                "ten-slot payload with an unknown action falls back to defaults");
        check(Arrays.equals(defaults, ControlCenterTiles.decode("1,2,3,4,6,7,8,19,20,1")),
                "ten-slot payload with a duplicate action falls back to defaults");

        ControlCenterTiles.Action torch = ControlCenterTiles.Action.local(WorkspaceOptions.TORCH);
        ControlCenterTiles.Action[] replaced = ControlCenterTiles.assign(defaults, 9, torch);
        check(replaced[9].equals(torch), "empty slot accepts an action");
        check(ControlCenterTiles.assign(replaced, 3, torch)[9].builtin() == WorkspaceOptions.VPN,
                "reassigning a function swaps its old slot");
        check(ControlCenterTiles.assign(defaults, 5, ControlCenterTiles.Action.local(ControlCenterTiles.EMPTY))[5].empty(),
                "existing action can be removed");
        check(Arrays.equals(defaults, ControlCenterTiles.decode(ControlCenterTiles.encode(defaults))),
                "round trip after edits keeps the same order");
        ControlCenterTiles.Action nativeAction = ControlCenterTiles.Action.nativeTile("autobrightness");
        ControlCenterTiles.Action[] nativeLayout = ControlCenterTiles.assign(defaults, 9, nativeAction);
        check(nativeLayout[9].equals(nativeAction), "native tile is assignable");
        check(Arrays.equals(nativeLayout, ControlCenterTiles.decode(ControlCenterTiles.encode(nativeLayout))),
                "native tile specs survive persistence");
        check(ControlCenterTiles.assign(nativeLayout, 3, nativeAction)[9].builtin() == WorkspaceOptions.VPN,
                "native tile duplicate swaps its old slot");
        check(ControlCenterTiles.Action.nativeTile(
                "custom(com.example/.ExampleTile)").isNative(), "native service spec persists");
        check(!ControlCenterTiles.validNativeSpec("edit"), "the system editor is not a shortcut");
        check(!ControlCenterTiles.validNativeSpec("custom(invalid)"), "malformed service spec is rejected");
        check(Arrays.equals(defaults, ControlCenterTiles.decode(
                "1,2,3,4,6,7,8,qs:night,20,qs:night")), "duplicate native specs are rejected");
        check(ControlCenterTiles.visible(nativeAction, WorkspaceOptions.DEFAULT),
                "native tile does not consume a built-in visibility bit");

        // 三码二级菜单只在中排三键组里出现。
        check(ControlCenterTiles.menuStart(defaults, 4) == ControlCenterTiles.UPPER_START
                        && ControlCenterTiles.menuStart(defaults, 6) == ControlCenterTiles.UPPER_START,
                "upper code row opens its own capsule");
        check(ControlCenterTiles.menuStart(defaults, 7) == ControlCenterTiles.LOWER_START
                        && ControlCenterTiles.menuStart(defaults, 8) == ControlCenterTiles.LOWER_START,
                "lower row opens its own capsule");
        check(ControlCenterTiles.menuStart(defaults, 0) == ControlCenterTiles.UPPER_START,
                "an island tile falls back to the code capsule");
        check(ControlCenterTiles.isCode(WorkspaceOptions.PAYMENT)
                && ControlCenterTiles.isCode(WorkspaceOptions.SCANNER)
                && ControlCenterTiles.isCode(WorkspaceOptions.TRANSIT)
                && !ControlCenterTiles.isCode(WorkspaceOptions.DND),
                "only the three code entries own a second-level menu");

        check(ControlCenterTiles.isIsland(0) && ControlCenterTiles.isIsland(3)
                && !ControlCenterTiles.isIsland(4) && !ControlCenterTiles.isIsland(9),
                "the island is exactly the first four slots");

        int[] choices = ControlCenterTiles.choices();
        boolean dnd = false, rotation = false;
        for (int choice : choices) {
            dnd |= choice == WorkspaceOptions.DND;
            rotation |= choice == WorkspaceOptions.ROTATION_LOCK;
        }
        check(dnd && rotation, "both new actions are selectable");
        WorkspaceOptions hidden = WorkspaceOptions.DEFAULT;
        for (int action : choices) if (action != ControlCenterTiles.EMPTY)
            hidden = hidden.withVisible(action, false);
        for (int action : choices) {
            boolean independent = action == ControlCenterTiles.EMPTY || action == WorkspaceOptions.CLIPBOARD
                    || action == WorkspaceOptions.TORCH || action == WorkspaceOptions.SCREENSHOT
                    || action == WorkspaceOptions.SCREEN_RECORD;
            check(ControlCenterTiles.visible(action, hidden) == independent, "hidden tile policy: " + action);
            check(ControlCenterTiles.visible(action, WorkspaceOptions.DEFAULT), "default tile: " + action);
        }
        System.out.println("ControlCenterTiles " + checks + " checks passed");
    }
}
