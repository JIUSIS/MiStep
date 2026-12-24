import os
"""Run the production exact-task bridge against caller, scene and native-task changes."""
from pathlib import Path
import subprocess, sys
root = Path(__file__).resolve().parents[2]
src = root / 'module/src/main/java/com/jiusis/mistep'
out = Path(sys.argv[1]); out.mkdir(parents=True, exist_ok=True)
files = {
'com/jiusis/mistep/MiStepTopPointerFocus.java':'package com.jiusis.mistep;import android.os.Bundle;class MiStepTopPointerFocus {static boolean contains(Bundle b,float x,float y){return false;}}',
'android/graphics/Rect.java': 'package android.graphics;\n\n/** JVM-only geometry fake. Never packaged into the application. */\npublic class Rect {\n    public int left, top, right, bottom;\n    public Rect(int left, int top, int right, int bottom) {\n        this.left=left; this.top=top; this.right=right; this.bottom=bottom;\n    }\n    public int width() { return right-left; }\n    public int height() { return bottom-top; }\n    public boolean isEmpty() { return left>=right || top>=bottom; }\n    @Override public boolean equals(Object other) {\n        if (!(other instanceof Rect)) return false;\n        Rect rect=(Rect)other;\n        return left==rect.left && top==rect.top && right==rect.right && bottom==rect.bottom;\n    }\n    @Override public int hashCode() { return java.util.Objects.hash(left,top,right,bottom); }\n}\n',
'android/Manifest.java': 'package android; public class Manifest {public static class permission {public static final String WRITE_SECURE_SETTINGS="secure";}}',
'android/os/IBinder.java': 'package android.os; public interface IBinder {boolean isBinderAlive();void linkToDeath(DeathRecipient r,int f);boolean unlinkToDeath(DeathRecipient r,int f);interface DeathRecipient {void binderDied();}}',
'android/os/Binder.java': 'package android.os;public class Binder implements IBinder {public static int uid=10127;public boolean alive=true;public static int getCallingUid(){return uid;}public boolean isBinderAlive(){return alive;}public void linkToDeath(DeathRecipient r,int f){}public boolean unlinkToDeath(DeathRecipient r,int f){return true;}}',
'android/os/SystemClock.java': 'package android.os;public class SystemClock {public static long now=10000;public static long uptimeMillis(){return now;}}',
'android/os/Build.java': 'package android.os;public class Build {public static class VERSION {public static int SDK_INT=34;}}',
'android/os/UserHandle.java': 'package android.os;public class UserHandle {public static int getUserId(int uid){return uid/100000;}}',
'android/os/Bundle.java': '''package android.os;import java.util.*;public class Bundle {
 Map<String,Object>m=new HashMap<>();public Bundle(){}public Bundle(Bundle b){m.putAll(b.m);}
 public void putBinder(String k,IBinder v){m.put(k,v);}public IBinder getBinder(String k){return (IBinder)m.get(k);}
 public void putInt(String k,int v){m.put(k,v);}public int getInt(String k){return getInt(k,0);}public int getInt(String k,int d){return m.containsKey(k)?(Integer)m.get(k):d;}
 public void putLong(String k,long v){m.put(k,v);}public long getLong(String k,long d){return m.containsKey(k)?(Long)m.get(k):d;}
 public void putBoolean(String k,boolean v){m.put(k,v);}public boolean getBoolean(String k,boolean d){return m.containsKey(k)?(Boolean)m.get(k):d;}
 public void putString(String k,String v){m.put(k,v);}public String getString(String k){return (String)m.get(k);}
 public <T>T getParcelable(String k,Class<T>t){return (T)m.get(k);}public void putParcelable(String k,Object v){m.put(k,v);}
 public <T>void putParcelableArrayList(String k,ArrayList<T>v){m.put(k,v);}public <T>ArrayList<T>getParcelableArrayList(String k,Class<T>t){return (ArrayList<T>)m.get(k);}}
''',
'android/content/ComponentName.java': 'package android.content;public record ComponentName(String pkg,String cls) {public String getPackageName(){return pkg;}public String getClassName(){return cls;}}',
'android/content/Intent.java': '''package android.content;import java.util.*;import android.os.*;public class Intent {
 public static final String ACTION_MAIN="android.intent.action.MAIN",CATEGORY_LAUNCHER="android.intent.category.LAUNCHER";public static final int FLAG_RECEIVER_FOREGROUND=1;
 public String action,pkg;public ComponentName component;Set<String>categories=new HashSet<>();Map<String,Object>extras=new HashMap<>();
 public Intent(String a){action=a;}public String getAction(){return action;}public Intent addCategory(String c){categories.add(c);return this;}public boolean hasCategory(String c){return categories.contains(c);}public ComponentName getComponent(){return component;}public Intent setComponent(ComponentName c){component=c;return this;}
 public Intent setPackage(String p){pkg=p;return this;}public Intent addFlags(int f){return this;}public Intent putExtra(String k,Object v){extras.put(k,v);return this;}public Bundle getBundleExtra(String k){return (Bundle)extras.get(k);}}
''',
'android/content/pm/ActivityInfo.java': 'package android.content.pm;public class ActivityInfo {public String targetActivity;}',
'android/content/pm/PackageManager.java': 'package android.content.pm;import android.content.*;import java.util.*;public class PackageManager {public Map<ComponentName,String>aliases=new HashMap<>();public ActivityInfo getActivityInfo(ComponentName c,int f){ActivityInfo a=new ActivityInfo();a.targetActivity=aliases.get(c);return a;}public String[]packages={"com.miui.home"};public String[]getPackagesForUid(int u){return packages;}}',
'android/content/Context.java': '''package android.content;import java.util.*;import android.content.pm.*;public class Context {public PackageManager pm=new PackageManager();public List<Intent>sent=new ArrayList<>();public boolean fail;public PackageManager getPackageManager(){return pm;}public void sendBroadcast(Intent i,String p){if(fail)throw new IllegalStateException();sent.add(i);}}''',
'de/robv/android/xposed/XposedHelpers.java': '''package de.robv.android.xposed;import java.lang.reflect.*;public class XposedHelpers {
 public static Object getObjectField(Object o,String n){try{var f=o.getClass().getDeclaredField(n);f.setAccessible(true);return f.get(o);}catch(Exception e){throw new IllegalStateException(e);}}
 public static int getIntField(Object o,String n){return (Integer)getObjectField(o,n);}
 public static Class<?>findClass(String n,ClassLoader l){try{return Class.forName(n,true,l);}catch(Exception e){throw new IllegalStateException(e);}}
 public static Object callMethod(Object o,String n,Object...a){return call(o.getClass(),o,n,a);}public static Object callStaticMethod(Class<?>c,String n,Object...a){return call(c,null,n,a);}
 static Object call(Class<?>c,Object o,String n,Object[]a){try{for(var m:c.getDeclaredMethods())if(m.getName().equals(n)&&m.getParameterCount()==a.length){m.setAccessible(true);return m.invoke(o,a);}throw new NoSuchMethodException(n);}catch(Exception e){throw new IllegalStateException(e);}}}
''',
'com/android/server/wm/WindowContainer.java': 'package com.android.server.wm;import android.os.*;import java.util.*;public class WindowContainer {public static Map<IBinder,Object>tasks=new HashMap<>();public static Object fromBinder(IBinder b){return tasks.get(b);}}',
'com/jiusis/mistep/DesktopRouteRegression.java': '''package com.jiusis.mistep;
import android.os.*;import android.content.*;import com.android.server.wm.WindowContainer;import java.util.*;
public class DesktopRouteRegression {
 static int checks;static void check(boolean v,String m){checks++;if(!v)throw new AssertionError(m);}
 static class Token {IBinder binder=new Binder();IBinder asBinder(){return binder;}}
 static class Info {int taskId=7,userId=0,displayId=0,mode=6;Token token=new Token();Intent baseIntent;ComponentName baseActivity=new ComponentName("com.android.settings","Settings"),topActivity;boolean parent;ArrayList<Object>launchCookies=new ArrayList<>();boolean hasParentTask(){return parent;}int getActivityType(){return 1;}int getWindowingMode(){return mode;}}
 static class Display {int id=0;int getDisplayId(){return id;}}
 static class Task {int mTaskId=7,mUserId=0,mode=6,type=1,taskInfoReads;boolean probeReentry,nestedSide;Info info=new Info();Display display=new Display();int getWindowingMode(){return mode;}Info getTaskInfo(){taskInfoReads++;info.mode=mode;if(probeReentry)nestedSide=MiStepSideRoleChange.isSide(this);return info;}int getActivityType(){return type;}Display getDisplayContent(){return display;}}
 static class Root {Task home=new Task();Root(){home.type=2;}Task getTopDisplayFocusedRootTask(){return home;}}
 static class Atms {Object mGlobalLock=new Object();Root mRootWindowContainer=new Root();}
 Context ctx=new Context();Atms atms=new Atms();Task task=new Task();Binder owner=new Binder();Bundle row=new Bundle();long sequence=1;
 Intent entry=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(new ComponentName("com.android.settings","Settings"));
 DesktopRouteRegression(){SystemClock.now+=1000;WindowContainer.tasks.clear();WindowContainer.tasks.put(task.info.token.binder,task);row.putBinder("task",task.info.token.binder);row.putInt("taskId",7);row.putInt("userId",0);row.putInt("displayId",0);row.putString("package","com.android.settings");row.putLong("scene",3);row.putLong("binding",8);register(new ArrayList<>(List.of(row)));}
 void register(ArrayList<Bundle>rows){register(rows,null,false);}
 void register(ArrayList<Bundle>rows,Bundle top,boolean retained){Bundle state=new Bundle();state.putBinder("owner",owner);state.putLong("sequence",sequence++);state.putBundle("topLaunch",top);state.putBoolean("retained",retained);state.putParcelableArrayList("rows",rows);state.putParcelableArrayList("recents",new ArrayList<>(List.of(row)));MiStepDesktopLaunchBridge.update(new Intent("update").putExtra("state",state));}
 boolean recent(int id){return MiStepDesktopLaunchBridge.beforeRecents(ctx,atms,new Object[]{id,null});}
 boolean route(){return MiStepDesktopLaunchBridge.before(ctx,atms,new Object[]{"com.miui.home",entry});}
 public static void main(String[]args){
  var h=new DesktopRouteRegression();check(h.route()&&h.ctx.sent.size()==1,"confirmed mode6 task routes once through Host");Bundle b=h.ctx.sent.get(0).getBundleExtra("binding");check(b.getBoolean("hostRoute",false)&&b.getBinder("task")==h.task.info.token.binder&&b.getLong("deadline",0)==SystemClock.now+1500,"exact binding and bounded handoff deadline");check(h.task.mode==6,"bridge never restores fullscreen or mutates the native task");check(h.route()&&h.ctx.sent.size()==1,"duplicate click cannot leak a competing native launch");
  h=new DesktopRouteRegression();h.ctx.pm.packages=new String[]{"other"};check(!h.route()&&h.ctx.sent.isEmpty(),"unrelated caller untouched");
  h=new DesktopRouteRegression();h.atms.mRootWindowContainer.home.type=1;check(!h.route(),"unrelated application-main scene untouched");
  h=new DesktopRouteRegression();h.task.mode=1;check(!h.route(),"already fullscreen task stays with native owner");
  h=new DesktopRouteRegression();h.task.mTaskId=8;check(!h.route(),"reused task ID rejected");
  h=new DesktopRouteRegression();h.task.info.token=new Token();check(!h.route(),"replaced task token rejected");
  h=new DesktopRouteRegression();h.task.info.parent=true;check(!h.route(),"embedded child rejected");
  h=new DesktopRouteRegression();h.task.info.displayId=1;check(!h.route(),"secondary display rejected");
  h=new DesktopRouteRegression();h.task.info.userId=10;check(!h.route(),"other user rejected");
  h=new DesktopRouteRegression();h.task.info.baseActivity=new ComponentName("different","Main");check(!h.route(),"different task package rejected");
  h=new DesktopRouteRegression();h.register(new ArrayList<>(List.of(h.row,new Bundle(h.row))));check(!h.route(),"ambiguous package rejected");
  h=new DesktopRouteRegression();h.owner.alive=false;check(!h.route(),"dead Host registry rejected");
  h=new DesktopRouteRegression();h.ctx.fail=true;check(!h.route(),"failed enqueue leaves original launch available");
  h=new DesktopRouteRegression();h.register(new ArrayList<>());check(!h.route(),"inactive/busy registration cannot capture a native launch");
  h=new DesktopRouteRegression();h.atms.mRootWindowContainer.home.type=1;check(h.recent(7)&&h.ctx.sent.size()==1,"exact Recents selection works while an app is behind Recents");check(h.recent(7)&&h.ctx.sent.size()==1,"repeated Recents click is coalesced");
  h=new DesktopRouteRegression();check(!h.recent(8),"unowned task stays native");
  h=new DesktopRouteRegression();h.task.info.token=new Token();check(!h.recent(7),"Recents token replacement rejected");
  h=new DesktopRouteRegression();h.task.info.userId=10;check(!h.recent(7),"Recents other-user task rejected");
  h=new DesktopRouteRegression();h.task.info.displayId=1;check(!h.recent(7),"Recents other-display task rejected");
  h=new DesktopRouteRegression();h.task.info.parent=true;check(!h.recent(7),"Recents embedded task rejected");
  h=new DesktopRouteRegression();h.task.mode=1;check(!h.recent(7),"Recents fullscreen task stays native");
  h=new DesktopRouteRegression();h.ctx.pm.packages=new String[]{"other"};check(!h.recent(7),"Recents untrusted caller rejected");
  h=new DesktopRouteRegression();h.register(new ArrayList<>());check(!h.recent(7),"inactive registry cannot route Recents");
  h=new DesktopRouteRegression();h.register(new ArrayList<>(),h.row,false);
  check(h.route()&&h.ctx.sent.size()==1&&h.task.mode==6,"Launcher selects active TOP before the native mode change");
  check(!h.recent(7),"active TOP launch registration does not change Recents filtering");
  h=new DesktopRouteRegression();h.register(new ArrayList<>(),h.row,false);h.atms.mRootWindowContainer.home=h.task;
  check(h.route()&&h.ctx.sent.size()==1,"the exact TOP task can still hold focus when a desktop icon is selected");
  h=new DesktopRouteRegression();h.register(new ArrayList<>(),h.row,false);h.atms.mRootWindowContainer.home.type=1;
  check(!h.route(),"another focused app cannot be mistaken for Home or the selected TOP");
  h=new DesktopRouteRegression();h.register(new ArrayList<>(),h.row,false);h.task.info.token=new Token();
  check(!h.route()&&h.ctx.sent.isEmpty(),"replaced TOP token cannot capture the icon");
  h=new DesktopRouteRegression();h.register(new ArrayList<>(List.of(h.row)),h.row,false);
  check(!h.route(),"ambiguous lower cell and TOP both leave the native launch alone");
  h=new DesktopRouteRegression();h.register(new ArrayList<>(),null,true);
  check(h.route()&&h.ctx.sent.size()==1&&h.ctx.sent.get(0).getBundleExtra("binding").getBoolean("retainedRoute",false)&&h.task.mode==6,
      "Launcher selects only the exact retained task before native fullscreen");
  h=new DesktopRouteRegression();h.register(new ArrayList<>(),null,true);
  check(h.recent(7)&&h.ctx.sent.size()==1&&h.ctx.sent.get(0).getBundleExtra("binding").getBoolean("retainedRoute",false),"hidden Recents selects exact retained task and asks for native foreground handoff");
  check(h.route()&&h.ctx.sent.size()==1,"icon and Recents coalesce the same retained handoff");
  h=new DesktopRouteRegression();h.register(new ArrayList<>(),null,true);h.task.info.baseActivity=new ComponentName("com.android.settings","IndependentTask");
  check(!h.route()&&h.ctx.sent.isEmpty(),"hidden retained icon never captures a different same-package entry");
  h=new DesktopRouteRegression();h.register(new ArrayList<>(),null,true);h.task.mode=1;
  check(!h.route()&&h.ctx.sent.isEmpty(),"retained task already in native fullscreen is not intercepted");
  h=new DesktopRouteRegression();h.ctx.fail=true;check(!h.recent(7),"failed Recents handoff stays native");h.ctx.fail=false;check(h.recent(7)&&h.ctx.sent.size()==1,"retry after enqueue failure really dispatches");
  h=new DesktopRouteRegression();h.task.info.userId=999;h.row.putInt("userId",999);h.register(new ArrayList<>(List.of(h.row)));
  check(!h.route(),"owner icon cannot route a clone side task");
  check(MiStepDesktopLaunchBridge.before(h.ctx,h.atms,new Object[]{"com.miui.home",h.entry},999),"explicit clone launcher user routes its own task");
  check(h.ctx.sent.get(0).getBundleExtra("binding").getInt("userId")==999,"clone handoff retains user");
  h=new DesktopRouteRegression();check(!MiStepDesktopLaunchBridge.before(h.ctx,h.atms,new Object[]{"com.miui.home",h.entry},999),"clone icon cannot route owner task");
  check(!MiStepDesktopLaunchBridge.before(h.ctx,h.atms,new Object[]{"com.miui.home",h.entry},-1),"unknown launch user stays native");
  h=new DesktopRouteRegression();h.register(new ArrayList<>(),null,true);
  check(MiStepDesktopLaunchBridge.before(h.ctx,h.atms,new Object[]{Integer.valueOf(3),h.entry,"com.miui.home"}),"mixed non-String arguments do not throw and still route the desktop entry");
  check(!MiStepDesktopLaunchBridge.before(h.ctx,h.atms,new Object[]{Integer.valueOf(3),new Object()}),"arguments without a launcher string stay native");
  h=new DesktopRouteRegression();h.task.info.baseActivity=new ComponentName("com.android.settings","MiniProgram");
  check(!h.route()&&h.ctx.sent.isEmpty(),"same-package independent task cannot capture the application launcher");
  check(h.recent(7)&&h.ctx.sent.size()==1,"explicit Recents task selection retains the independent task identity");
  h=new DesktopRouteRegression();h.task.info.topActivity=new ComponentName("com.android.settings","MiniProgram");
  check(h.route(),"a navigation page does not replace the original task entry");
  h=new DesktopRouteRegression();h.task.info.baseActivity=new ComponentName("com.android.settings","Main");h.task.info.baseIntent=h.entry;
  check(h.route(),"the original launch intent retains a trampoline task identity");
  h=new DesktopRouteRegression();h.ctx.pm.aliases.put(h.entry.getComponent(),"Main");h.task.info.baseActivity=new ComponentName("com.android.settings","Main");
  check(h.route(),"manifest activity aliases resolve to their declared target");
  h=new DesktopRouteRegression();Task mini=new Task();mini.mTaskId=8;mini.info.taskId=8;mini.info.baseActivity=new ComponentName("com.android.settings","MiniProgram");
  WindowContainer.tasks.put(mini.info.token.binder,mini);Bundle other=new Bundle(h.row);other.putInt("taskId",8);other.putBinder("task",mini.info.token.binder);
  h.register(new ArrayList<>(List.of(other,h.row)));check(h.route()&&h.ctx.sent.get(0).getBundleExtra("binding").getInt("taskId")==7,"same-package independent side tasks select only the requested application entry");
  h=new DesktopRouteRegression();ArrayList<Bundle> overflow=new ArrayList<>();
  for(int i=0;i<5;i++) {Bundle peer=new Bundle(h.row);peer.putString("package","peer."+i);overflow.add(peer);}
  h.row.putBoolean("sideClipped",true);overflow.add(h.row);h.register(overflow);
  check(h.route()&&h.ctx.sent.size()==1&&h.ctx.sent.get(0).getBundleExtra("binding").getBinder("task")==h.task.info.token.binder,
      "the sixth task can route by exact launcher entry while clipped");
  check(!TaskLaunchIdentity.matches(h.ctx.pm,null,h.task.info),"missing launcher component never matches by package");
  Build.VERSION.SDK_INT=33;
  h=new DesktopRouteRegression();
  check(MiStepSideRoleChange.isSide(h.task)&&h.recent(7),"SDK 33 exact side lease was not retained for Recents");
  Task unowned=new Task();
  check(!MiStepSideRoleChange.isSide(unowned),"same-ID native task with another binder inherited the side lease");
  h.task.mUserId=10;check(!MiStepSideRoleChange.isSide(h.task),"legacy lease leaked across users");
  h.task.mUserId=0;h.task.display.id=1;check(!MiStepSideRoleChange.isSide(h.task),"legacy lease leaked across displays");
  h.task.display.id=0;
  unowned.mode=1;unowned.mTaskId=8;unowned.info.taskId=8;
  WindowContainer.tasks.put(unowned.info.token.binder,unowned);
  Bundle pending=new Bundle(h.row);pending.putInt("taskId",8);pending.putBinder("task",unowned.info.token.binder);
  pending.putBinder("request",new Binder());pending.putBinder("owner",new Binder());
  check(!MiStepDesktopLaunchBridge.prepareLegacySide(h.atms,pending),"different scene owner prepared a side lease");
  pending.putBinder("owner",h.owner);
  check(MiStepDesktopLaunchBridge.prepareLegacySide(h.atms,pending)&&!MiStepSideRoleChange.isSide(unowned),
     "prepared lease modified a fullscreen task");
  unowned.mode=6;check(MiStepSideRoleChange.isSide(unowned),"exact prepared mode-6 task did not join workspace");
  SystemClock.now+=5051;
  check(!MiStepSideRoleChange.isSide(unowned)&&MiStepSideRoleChange.isSide(h.task),
     "expired handoff lease remained active or affected a peer");
  // 验证 beta41 collectReveal 精准租约生命周期：仅对持有租约的 mode=1 全屏任务返回 true，转 mode=6/释放/超时后立即失效。
  Task collectTask=new Task();collectTask.mode=1;collectTask.mTaskId=99;collectTask.info.taskId=99;
  Task bystander=new Task();bystander.mode=1;bystander.mTaskId=100;bystander.info.taskId=100;
  WindowContainer.tasks.put(collectTask.info.token.binder,collectTask);
  WindowContainer.tasks.put(bystander.info.token.binder,bystander);
  Binder collectReq=new Binder();
  Bundle collectBundle=new Bundle(h.row);collectBundle.putInt("taskId",99);collectBundle.putBinder("task",collectTask.info.token.binder);
  collectBundle.putBinder("request",collectReq);collectBundle.putBinder("owner",h.owner);collectBundle.putBoolean("collectReveal",true);
  check(MiStepDesktopLaunchBridge.prepareLegacySide(h.atms,collectBundle),"collectReveal prepareLegacySide refused");
  check(MiStepDesktopLaunchBridge.isLegacyCollectReveal(collectTask)&&!MiStepSideRoleChange.isSide(collectTask),
     "collectReveal did not match exact fullscreen task or polluted isSide");
  check(!MiStepDesktopLaunchBridge.isLegacyCollectReveal(bystander),"collectReveal leaked to unrelated fullscreen task");
  collectTask.mode=6;
  check(!MiStepDesktopLaunchBridge.isLegacyCollectReveal(collectTask)&&MiStepSideRoleChange.isSide(collectTask),
     "mode-6 task retained collectReveal or failed side handoff");
  collectTask.mode=1;
  check(MiStepDesktopLaunchBridge.releaseLegacySide(h.owner,collectReq),"releasing collectReveal lease did not report revealed=true");
  check(!MiStepDesktopLaunchBridge.isLegacyCollectReveal(collectTask),"released collectReveal lease remained active");
  Binder expReq=new Binder();collectBundle.putBinder("request",expReq);
  check(MiStepDesktopLaunchBridge.prepareLegacySide(h.atms,collectBundle)&&MiStepDesktopLaunchBridge.isLegacyCollectReveal(collectTask),
     "second collectReveal lease failed");
  SystemClock.now+=5051;
  check(!MiStepDesktopLaunchBridge.isLegacyCollectReveal(collectTask),"expired collectReveal lease remained active");
  Binder plainReq=new Binder();collectBundle.putBinder("request",plainReq);collectBundle.putBoolean("collectReveal",false);
  check(MiStepDesktopLaunchBridge.prepareLegacySide(h.atms,collectBundle)&&!MiStepDesktopLaunchBridge.isLegacyCollectReveal(collectTask),
     "non-collectReveal lease activated collectReveal");
  check(!MiStepDesktopLaunchBridge.releaseLegacySide(h.owner,plainReq),"releasing non-collectReveal lease reported revealed=true");
  h=new DesktopRouteRegression();
  Task launched=new Task();launched.mTaskId=42;launched.info.taskId=42;
  Binder cookie=new Binder(),request=new Binder();
  Bundle launch=new Bundle();launch.putBinder("owner",h.owner);launch.putBinder("request",request);
  launch.putBinder("cookie",cookie);launch.putInt("userId",0);launch.putInt("displayId",0);
  check(MiStepDesktopLaunchBridge.prepareLegacySideLaunch(h.atms,launch),"exact launch cookie lease was refused");
  launched.info.launchCookies.add(cookie);
  launched.probeReentry=true;
  Object lease=MiStepDesktopLaunchBridge.recentsLease(launched);
  check(lease!=null&&MiStepDesktopLaunchBridge.recentsLeaseAlive(lease)&&MiStepSideRoleChange.isSide(launched),
      "preannounced exact launch cookie did not classify its new mode-6 task");
  check(!launched.nestedSide&&launched.taskInfoReads>=2,"launch-cookie visibility recursion was not bounded");
  Task peer=new Task();peer.mTaskId=42;peer.info.taskId=42;
  check(!MiStepSideRoleChange.isSide(peer),"a same-ID task without the launch cookie inherited the lease");
  launched.info.userId=10;check(!MiStepSideRoleChange.isSide(launched),"launch cookie lease leaked across users");
  launched.info.userId=0;launched.info.displayId=1;check(!MiStepSideRoleChange.isSide(launched),"launch cookie lease leaked across displays");
  launched.info.displayId=0;launched.mode=1;check(!MiStepSideRoleChange.isSide(launched),"fullscreen launch retained side lease");
  launched.mode=6;MiStepDesktopLaunchBridge.releaseLegacySideLaunch(h.owner,request);
  check(!MiStepSideRoleChange.isSide(launched),"released launch cookie lease remained active");
  Binder expiredCookie=new Binder(),expiredRequest=new Binder();
  launch.putBinder("cookie",expiredCookie);launch.putBinder("request",expiredRequest);
  check(MiStepDesktopLaunchBridge.prepareLegacySideLaunch(h.atms,launch),"second exact launch lease was refused");
  launched.info.launchCookies.clear();launched.info.launchCookies.add(expiredCookie);
  SystemClock.now+=5051;
  check(!MiStepSideRoleChange.isSide(launched),"expired launch cookie lease remained active");
  System.out.println("actual desktop route checks="+checks+" passed");
 }
}
'''
}
files['android/os/Bundle.java']=files['android/os/Bundle.java'].replace('Map<String,Object>m=', 'public Bundle getBundle(String k){return (Bundle)m.get(k);}public void putBundle(String k,Bundle b){m.put(k,b);}public float getFloat(String k,float d){return m.containsKey(k)?(Float)m.get(k):d;} Map<String,Object>m=')
files['com/jiusis/mistep/NativeRawInputBridge.java']='package com.jiusis.mistep;class NativeRawInputBridge {static void updateTop(int uid,float scale){}static void updateTop(int uid,float scale,float left,float top){}}'
files['com/jiusis/mistep/MiStepTopRawInput.java']='package com.jiusis.mistep;import android.os.Bundle;class MiStepTopRawInput {static int uid(Bundle b,ClassLoader l){return -1;}}'
for name, text in files.items():
    path=out/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(text,encoding='utf8')
jdk=Path(os.environ["MISTEP_JAVA_BIN"])
subprocess.run([str(jdk/'javac.exe'),'-encoding','UTF-8','--release','17','-d',str(out)]+[str(out/n) for n in files]+[str(src/n) for n in ['MiStepDesktopLaunchBridge.java','DesktopIconLaunchPolicy.java','HomePackages.java','MiStepSideRoleChange.java','TaskLaunchIdentity.java']],check=True)
subprocess.run([str(jdk/'java.exe'),'-cp',str(out),'com.jiusis.mistep.DesktopRouteRegression'],check=True)
