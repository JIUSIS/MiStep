"""Exercise real preference migration, snapshots and the system gesture-line gate."""
import os
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
src = root / 'module/src/main/java/com/jiusis/mistep'
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
files = {
'android/net/Uri.java': 'package android.net;public class Uri {public static Uri parse(String s){return new Uri();}}',
'android/os/Bundle.java': '''package android.os;import java.util.*;public class Bundle {
 Map<String,Object> values=new HashMap<>();public void putInt(String k,int v){values.put(k,v);}
 public int getInt(String k,int fallback){return (Integer)values.getOrDefault(k,fallback);}
 public void putBoolean(String k,boolean v){values.put(k,v);}
 public boolean getBoolean(String k,boolean fallback){return (Boolean)values.getOrDefault(k,fallback);}}''',
'android/content/ContentResolver.java': '''package android.content;public class ContentResolver {
 public int notifications;public void notifyChange(Object uri,Object observer){notifications++;}}''',
'android/content/SharedPreferences.java': '''package android.content;import java.util.*;public class SharedPreferences {
 public Map<String,Object> values=new HashMap<>();public boolean commit=true;
 public int getInt(String key,int fallback){return (Integer)values.getOrDefault(key,fallback);}
 public boolean getBoolean(String key,boolean fallback){return (Boolean)values.getOrDefault(key,fallback);}
 public Editor edit(){return new Editor();}
 public class Editor {Map<String,Object> pending=new HashMap<>();
  public Editor putInt(String k,int v){pending.put(k,v);return this;}
  public Editor putBoolean(String k,boolean v){pending.put(k,v);return this;}
  public boolean commit(){if(commit)values.putAll(pending);return commit;}}}''',
'android/content/Context.java': '''package android.content;public class Context {
 public static final int MODE_PRIVATE=0;public SharedPreferences prefs=new SharedPreferences();
 public ContentResolver resolver=new ContentResolver();public Context createDeviceProtectedStorageContext(){return this;}
 public SharedPreferences getSharedPreferences(String name,int mode){return prefs;}
 public ContentResolver getContentResolver(){return resolver;}}''',
'android/provider/Settings.java': '''package android.provider;public class Settings {public static class Global {
 public static int hidden;public static boolean fail;public static int getInt(Object r,String name,int fallback){
 if(!"hide_gesture_line".equals(name))throw new AssertionError("wrong key");
 if(fail)throw new IllegalStateException();return hidden;}}}''',
'com/jiusis/mistep/SettingsRegression.java': '''package com.jiusis.mistep;
import android.content.*;import android.os.*;import android.provider.Settings;
public class SettingsRegression {
 static int checks;static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
 public static void main(String[] args) {
  Context c=new Context();
  check(WorkspaceSettingsStore.read(c).entryGesture==0,"old install retains corner default");
  c.prefs.values.put("hidden_buttons",2);c.prefs.values.put("swap_mode",1);
  WorkspaceOptions old=WorkspaceSettingsStore.read(c);
  check(old.hiddenButtons==2&&old.swapMode==1&&old.entryGesture==0,"old preferences migrate without loss");
  check(!old.keepOnLock&&!WorkspaceOptions.DEFAULT.keepOnLock,"old installs retain lock-exit default");
  check(WorkspaceSettingsStore.write(c,old.withKeepOnLock(true)),"lock choice saves independently of gesture line");
  check(WorkspaceSettingsStore.read(c).keepOnLock,"lock choice persists");
  check(WorkspaceSettingsStore.decode(WorkspaceSettingsStore.bundle(WorkspaceSettingsStore.read(c))).keepOnLock,"lock choice reaches SystemUI snapshot");
  check(old.withKeepOnLock(true).withVisible(3,false).withSwapMode(0).withEntryGesture(1).keepOnLock,"all other choices preserve lock preference");
  check(!WorkspaceSettingsStore.decode(new Bundle()).keepOnLock,"old provider snapshot defaults to exit");
  check(WorkspaceSettingsStore.write(c,old),"lock option can be disabled");
  check(old.crossAppDrag&&WorkspaceSettingsStore.decode(new Bundle()).crossAppDrag,
        "existing installs with no saved drag choice use the enabled feature");
  WorkspaceOptions drag=old.withCrossAppDrag(true).withKeepOnLock(true).withScrollSideTasks(true)
       .withVisible(3,false).withSwapMode(0).withEntryGesture(0);
  check(WorkspaceSettingsStore.write(c,drag),"cross-app drag choice saves independently");
  WorkspaceOptions restoredDrag=WorkspaceSettingsStore.decode(
       WorkspaceSettingsStore.bundle(WorkspaceSettingsStore.read(c)));
  check(restoredDrag.crossAppDrag&&restoredDrag.keepOnLock&&restoredDrag.scrollSideTasks,
        "new option survives workspace choices, preferences and the provider snapshot");
  check(WorkspaceSettingsStore.write(c,old.withCrossAppDrag(false)),"can turn cross-app drag back off");
  check(!WorkspaceSettingsStore.decode(WorkspaceSettingsStore.bundle(WorkspaceSettingsStore.read(c))).crossAppDrag,
        "an explicit off choice survives the enabled default");
  check(old.launcherAction==WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE&&old.showSettingsEntry,
        "existing installs default to workspace launch and visible Settings entry");
  check(WorkspaceSettingsStore.decode(new Bundle()).launcherAction==WorkspaceOptions.LAUNCHER_OPEN_WORKSPACE
        &&WorkspaceSettingsStore.decode(new Bundle()).showSettingsEntry,
        "old provider snapshot retains launcher and Settings entry defaults");
  WorkspaceOptions entryCustom=old.withLauncherAction(WorkspaceOptions.LAUNCHER_OPEN_SETTINGS)
        .withShowSettingsEntry(false);
  check(WorkspaceSettingsStore.write(c,entryCustom),"launcher action and Settings entry toggle persist");
  WorkspaceOptions entrySnapshot=WorkspaceSettingsStore.decode(
        WorkspaceSettingsStore.bundle(WorkspaceSettingsStore.read(c)));
  check(entrySnapshot.launcherAction==WorkspaceOptions.LAUNCHER_OPEN_SETTINGS&&!entrySnapshot.showSettingsEntry,
        "launcher action and Settings entry survive preferences and provider snapshot");
  check(entrySnapshot.withVisible(4,false).withSwapMode(0).withKeepOnLock(true).launcherAction
        ==WorkspaceOptions.LAUNCHER_OPEN_SETTINGS
        &&!entrySnapshot.withVisible(4,false).withSwapMode(0).withKeepOnLock(true).showSettingsEntry,
        "unrelated edits preserve launcher action and Settings entry");
  check(WorkspaceSettingsStore.write(c,old),"launcher action and Settings entry restore cleanly");
  c.resolver.notifications=0;
  WorkspaceOptions bottom=old.withEntryGesture(1);
  check(!WorkspaceSettingsStore.write(c,bottom),"visible line cannot enable bottom");
  check(c.resolver.notifications==0&&WorkspaceSettingsStore.read(c).entryGesture==0,"rejected selection does not persist or notify");
  Settings.Global.hidden=1;
  check(WorkspaceSettingsStore.write(c,bottom),"hidden line allows selection");
  check(c.resolver.notifications==1,"saved selection notifies live host");
  WorkspaceOptions decoded=WorkspaceSettingsStore.decode(WorkspaceSettingsStore.bundle(WorkspaceSettingsStore.read(c)));
  check(decoded.entryGesture==1&&decoded.hiddenButtons==2&&decoded.swapMode==1,"snapshot carries all user choices");
  check(decoded.withVisible(3,false).entryGesture==1,"button toggle preserves entry");
  check(decoded.withSwapMode(0).entryGesture==1,"swap toggle preserves entry");
  Settings.Global.hidden=0;
  check(EntryGesturePolicy.effectiveMode(decoded.entryGesture,EntryGestureSettings.lineHidden(c))==0,"line reappears uses original corner");
  check(WorkspaceSettingsStore.write(c,decoded.withVisible(4,false)),"other settings still save while bottom blocked");
  check(WorkspaceSettingsStore.read(c).entryGesture==1,"runtime fallback does not overwrite choice");
  check(WorkspaceSettingsStore.write(c,decoded.withEntryGesture(0)),"corner can always be selected");
  Settings.Global.hidden=2;
  check(!WorkspaceSettingsStore.write(c,bottom),"unknown line state does not enable");
  Settings.Global.hidden=1;Settings.Global.fail=true;
  check(!WorkspaceSettingsStore.write(c,bottom),"failed system read does not enable");
  Settings.Global.fail=false;
  WorkspaceOptions baseOptions=WorkspaceSettingsStore.read(c);
  check(!baseOptions.quickAppOpenInSide&&!WorkspaceOptions.DEFAULT.quickAppOpenInSide,
        "quick app side defaults to false for old installs");
  check(!WorkspaceSettingsStore.decode(new Bundle()).quickAppOpenInSide,
        "old provider snapshot defaults quick app side to false");
  WorkspaceOptions quickOn=baseOptions.withQuickAppOpenInSide(true);
  check(quickOn.quickAppOpenInSide&&!baseOptions.quickAppOpenInSide,"withQuickAppOpenInSide toggles only the new flag");
  c.resolver.notifications=0;
  check(WorkspaceSettingsStore.write(c,quickOn),"quick app side choice saves");
  check(c.resolver.notifications==1,"quick app side change notifies live host");
  check(WorkspaceSettingsStore.read(c).quickAppOpenInSide,"quick app side reads back true");
  Bundle quickBundle=WorkspaceSettingsStore.bundle(WorkspaceSettingsStore.read(c));
  check(quickBundle.getBoolean("quick_app_open_in_side",false),"bundle carries quick_app_open_in_side key");
  check(WorkspaceSettingsStore.decode(quickBundle).quickAppOpenInSide,"quick app side survives provider snapshot");
  WorkspaceOptions quickKept=WorkspaceSettingsStore.read(c).withVisible(4,false).withSwapMode(1)
        .withKeepOnLock(true).withScrollSideTasks(true).withCrossAppDrag(false)
        .withLauncherAction(1).withEntryGesture(0).withShowSettingsEntry(false);
  check(quickKept.quickAppOpenInSide,"other option edits preserve quick app side");
  check(quickOn.equals(quickOn)&&quickOn.hashCode()==quickOn.hashCode()&&!quickOn.equals(baseOptions),
        "equals/hashCode include quickAppOpenInSide");
  check(!quickOn.withQuickAppOpenInSide(false).equals(quickOn),"toggled option is not equal");
  check(WorkspaceSettingsStore.write(c,quickOn.withQuickAppOpenInSide(false)),"quick app side can be turned back off");
  check(!WorkspaceSettingsStore.read(c).quickAppOpenInSide,"quick app side explicit off persists");
  check(WorkspaceSettingsStore.write(c,baseOptions),"restore base options before failure checks");
  c.prefs.commit=false;
  int notifications=c.resolver.notifications;
  check(!WorkspaceSettingsStore.write(c,bottom),"commit failure is reported");
  check(c.resolver.notifications==notifications,"failed write does not notify");
  check(new WorkspaceOptions(0,0,99).entryGesture==0,"unknown entry stored value uses corner");
  check(WorkspaceSettingsStore.decode(new Bundle()).entryGesture==0,"old provider snapshot retains corner");
  try {WorkspaceSettingsStore.decode(null);throw new AssertionError("missing snapshot accepted");}
  catch(IllegalArgumentException expected){checks++;}
  System.out.println("production settings migration, lock preference and gesture gate checks="+checks+" passed");
 }
}'''
}
paths = []
for name, body in files.items():
    path = out / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(body, encoding='utf-8')
    paths.append(str(path))
paths += [str(src / name) for name in [
    'WorkspaceOptions.java', 'WorkspaceSettingsStore.java', 'EntryGesturePolicy.java',
    'EntryGestureSettings.java']]
jdk = Path(os.environ['MISTEP_JAVA_BIN'])
subprocess.run([str(jdk / 'javac.exe'), '-encoding', 'UTF-8', '--release', '17', '-d', str(out), *paths], check=True)
subprocess.run([str(jdk / 'java.exe'), '-cp', str(out), 'com.jiusis.mistep.SettingsRegression'], check=True)
