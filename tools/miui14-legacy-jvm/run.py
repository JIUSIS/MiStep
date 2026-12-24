"""Replay the MIUI 14 SDK 33 Legacy TaskView compatibility contract."""
from pathlib import Path
import os
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
OUT = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "build/tests/miui14-legacy-jvm"
OUT.mkdir(parents=True, exist_ok=True)
JDK = Path(os.environ["MISTEP_JAVA_BIN"])

FILES = {
    "android/animation/Animator.java": "package android.animation;public class Animator {}",
    "android/animation/AnimatorListenerAdapter.java": r'''
package android.animation;
public class AnimatorListenerAdapter { public void onAnimationEnd(Animator animation) {} }
''',
    "android/animation/ValueAnimator.java": r'''
package android.animation;
import java.util.*;
import java.util.function.Consumer;
public class ValueAnimator extends Animator {
 public static ValueAnimator latest;
 private final List<Consumer<ValueAnimator>> updates=new ArrayList<>();
 private final List<AnimatorListenerAdapter> listeners=new ArrayList<>();
 private float value; public long duration; public boolean cancelled;
 public static ValueAnimator ofFloat(float... values){latest=new ValueAnimator();return latest;}
 public void setDuration(long duration){this.duration=duration;}
 public void setInterpolator(Object interpolator){}
 public void addUpdateListener(Consumer<ValueAnimator> update){updates.add(update);}
 public void addListener(AnimatorListenerAdapter listener){listeners.add(listener);}
 public void removeAllUpdateListeners(){updates.clear();}
 public void removeAllListeners(){listeners.clear();}
 public Object getAnimatedValue(){return value;}
 public void start(){tick(0);}
 public void tick(float fraction){value=fraction;for(var update:new ArrayList<>(updates))update.accept(this);}
 public void end(){tick(1);for(var listener:new ArrayList<>(listeners))listener.onAnimationEnd(this);}
 public void cancel(){cancelled=true;for(var listener:new ArrayList<>(listeners))listener.onAnimationEnd(this);}
}
''',
    "android/view/animation/PathInterpolator.java": r'''
package android.view.animation;
public class PathInterpolator { public PathInterpolator(float a,float b,float c,float d){} }
''',
    "android/graphics/Rect.java": r'''
package android.graphics;
public class Rect {
 public int left, top, right, bottom;
 public Rect() {}
 public Rect(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;}
 public int width(){return right-left;} public int height(){return bottom-top;}
 public String toString(){return "["+left+","+top+","+right+","+bottom+"]";}
}
''',
    "de/robv/android/xposed/XposedHelpers.java": r'''
package de.robv.android.xposed;
import java.lang.reflect.*;
public final class XposedHelpers {
 private static Field field(Object o,String name)throws Exception{
  for(Class<?> c=o.getClass();c!=null;c=c.getSuperclass())try{Field f=c.getDeclaredField(name);f.setAccessible(true);return f;}catch(NoSuchFieldException e){}
  throw new NoSuchFieldException(name);
 }
 private static Method method(Object o,String name,Object[] args)throws Exception{
  for(Class<?> c=o.getClass();c!=null;c=c.getSuperclass())for(Method m:c.getDeclaredMethods()){
   if(!m.getName().equals(name)||m.getParameterCount()!=args.length)continue;
   boolean ok=true;Class<?>[] t=m.getParameterTypes();
   for(int i=0;i<t.length;i++)if(args[i]==null?t[i].isPrimitive():!box(t[i]).isInstance(args[i]))ok=false;
   if(ok){m.setAccessible(true);return m;}
  }
  throw new NoSuchMethodException(name);
 }
 private static Class<?> box(Class<?> c){if(c==int.class)return Integer.class;if(c==boolean.class)return Boolean.class;if(c==float.class)return Float.class;if(c==long.class)return Long.class;return c;}
 public static Object getObjectField(Object o,String n){try{return field(o,n).get(o);}catch(Exception e){throw new NoSuchFieldError(n);}}
 public static int getIntField(Object o,String n){try{return field(o,n).getInt(o);}catch(Exception e){throw new NoSuchFieldError(n);}}
 public static boolean getBooleanField(Object o,String n){try{return field(o,n).getBoolean(o);}catch(Exception e){throw new NoSuchFieldError(n);}}
 public static void setObjectField(Object o,String n,Object v){try{field(o,n).set(o,v);}catch(Exception e){throw new NoSuchFieldError(n);}}
 public static void setBooleanField(Object o,String n,boolean v){try{field(o,n).setBoolean(o,v);}catch(Exception e){throw new NoSuchFieldError(n);}}
 public static Object callMethod(Object o,String n,Object...a){try{return method(o,n,a).invoke(o,a);}catch(InvocationTargetException e){Throwable t=e.getCause();if(t instanceof RuntimeException)throw(RuntimeException)t;if(t instanceof Error)throw(Error)t;throw new IllegalStateException(t);}catch(Exception e){throw new NoSuchMethodError(n);}}
 public static Object newInstance(Class<?> c,Object...a){try{for(Constructor<?> k:c.getDeclaredConstructors()){if(k.getParameterCount()!=a.length)continue;k.setAccessible(true);return k.newInstance(a);}throw new NoSuchMethodException();}catch(Exception e){throw new IllegalStateException(e);}}
}
''',
    "com/android/wm/shell/TaskView.java": r'''
package com.android.wm.shell;
public class TaskView {
 public Object mTaskOrganizer,mSyncQueue,mTaskToken,mTaskInfo,mTaskLeash,mSurfaceControl;
 public android.view.SurfaceControl.Transaction mTransaction=new android.view.SurfaceControl.Transaction();
 public boolean mSurfaceCreated=true;
 public TaskView(Object context,Object organizer,Object transitions,Object queue){
  mTaskOrganizer=organizer;mSyncQueue=queue;mSurfaceControl=new android.view.SurfaceControl("task-view");
 }
 public Object getSurfaceControl(){return mSurfaceControl;}
 public void onTaskAppeared(Object info,Object leash){
  try{mTaskInfo=info;mTaskToken=info.getClass().getField("token").get(info);mTaskLeash=leash;}
  catch(Exception e){throw new IllegalStateException(e);}
  if(mSurfaceCreated)mTransaction.reparent(leash,mSurfaceControl).show(leash).apply();
  de.robv.android.xposed.XposedHelpers.callMethod(mTaskOrganizer,"setInterceptBackPressedOnTaskRoot",mTaskToken,true);
 }
 public void onTaskVanished(Object info){
  de.robv.android.xposed.XposedHelpers.callMethod(mTaskOrganizer,"setInterceptBackPressedOnTaskRoot",mTaskToken,false);
  mTransaction.reparent(mTaskLeash,null).apply();
  mTaskInfo=null;mTaskToken=null;mTaskLeash=null;
 }
}
''',
    "com/android/wm/shell/TaskViewTransitions.java": r'''
package com.android.wm.shell;
import java.util.ArrayList;
public class TaskViewTransitions {
 public ArrayList<Object> mTaskViews=new ArrayList<>();
}
''',
    "com/android/wm/shell/common/SyncTransactionQueue.java": r'''
package com.android.wm.shell.common;
public class SyncTransactionQueue {
 public interface TransactionRunnable { void runWithTransaction(android.view.SurfaceControl.Transaction tx); }
 public Object queued; public android.view.SurfaceControl.Transaction lastTx;
 public final java.util.ArrayList<Object> mQueue=new java.util.ArrayList<>();
 public Object mInFlight;
 public boolean deferred;
 public int submissions;
 public java.util.function.Consumer<Object> applyWct;
 public java.util.ArrayList<TransactionRunnable> callbacks=new java.util.ArrayList<>();
 public void queue(Object wct){queued=wct;submissions++;if(deferred){mQueue.add(wct);mInFlight=wct;}}
 public void runInSync(TransactionRunnable r){
  if(com.jiusis.mistep.NativeLegacyFixture.inSync(this,r))return;
  if(mInFlight!=null){callbacks.add(r);return;}
  lastTx=new android.view.SurfaceControl.Transaction();r.runWithTransaction(lastTx);lastTx.apply();
 }
 public void flush(){
  Object wct=mInFlight;mInFlight=null;mQueue.remove(wct);applyWct.accept(wct);
  var pending=new java.util.ArrayList<>(callbacks);callbacks.clear();
  lastTx=new android.view.SurfaceControl.Transaction();
  for(var cb:pending)cb.runWithTransaction(lastTx);
  lastTx.apply();
 }
}
''',
    "com/android/wm/shell/ShellTaskOrganizer.java": r'''
package com.android.wm.shell;
public class ShellTaskOrganizer {}
''',
    "com/android/wm/shell/RootTaskDisplayAreaOrganizer.java": r'''
package com.android.wm.shell;
public class RootTaskDisplayAreaOrganizer {
 public Sparse mLeashes=new Sparse();
 public static class Sparse {
  java.util.Map<Integer,Object> map=new java.util.HashMap<>();
  public Object get(int k){return map.get(k);} public void put(int k,Object v){map.put(k,v);}
 }
}
''',
    "com/android/wm/shell/transition/Transitions.java": r'''
package com.android.wm.shell.transition;
public class Transitions { public static boolean ENABLE_SHELL_TRANSITIONS=false; }
''',
    "android/window/WindowContainerTransaction.java": r'''
package android.window;
import java.util.ArrayList;
public class WindowContainerTransaction {
 public ArrayList<String> ops=new ArrayList<>();
 public java.util.Map<Object,Integer> modes=new java.util.HashMap<>();
 public java.util.Map<Object,android.graphics.Rect> bounds=new java.util.HashMap<>();
 public WindowContainerTransaction setBounds(Object token,android.graphics.Rect r){ops.add("bounds");bounds.put(token,r);return this;}
 public WindowContainerTransaction setWindowingMode(Object token,int mode){ops.add("mode:"+mode);modes.put(token,mode);return this;}
}
''',
    "android/view/SurfaceControl.java": r'''
package android.view;
public class SurfaceControl {
 public final String name; public SurfaceControl(String n){name=n;}
 public static final java.util.List<SurfaceControl> motionParents=new java.util.ArrayList<>();
 public Object parent,crop;
 public float scale=1, x,y,alpha=1;
 public int layer;
 public boolean shown, valid=true, removed, released;
 public boolean isValid(){return valid;} public int getLayerId(){return System.identityHashCode(this);}
 public void release(){released=true;}
 public static class Builder {
  private String name; private Object parent;
  public Builder setName(String name){this.name=name;return this;}
  public Builder setContainerLayer(){return this;}
  public Builder setParent(Object parent){this.parent=parent;return this;}
  public SurfaceControl build(){
   SurfaceControl surface=new SurfaceControl(name);surface.parent=parent;motionParents.add(surface);return surface;
  }
 }
 public static class Transaction {
  public java.util.ArrayList<String> ops=new java.util.ArrayList<>();
  public java.util.ArrayList<Runnable> writes=new java.util.ArrayList<>(), commits=new java.util.ArrayList<>();
  public Transaction reparent(Object leash,Object parent){ops.add("reparent");writes.add(()->((SurfaceControl)leash).parent=parent);return this;}
  public Transaction setPosition(Object leash,float x,float y){
   ops.add("position");writes.add(()->{((SurfaceControl)leash).x=x;((SurfaceControl)leash).y=y;});return this;
  }
  public Transaction setMatrix(Object leash,float a,float b,float c,float d){ops.add("matrix");writes.add(()->((SurfaceControl)leash).scale=a);return this;}
  public Transaction setWindowCrop(Object leash,Object crop){ops.add("crop");writes.add(()->((SurfaceControl)leash).crop=crop);return this;}
  public Transaction show(Object leash){ops.add("show");writes.add(()->((SurfaceControl)leash).shown=true);return this;}
  public Transaction hide(Object leash){ops.add("hide");writes.add(()->((SurfaceControl)leash).shown=false);return this;}
  public Transaction setAlpha(Object leash,float alpha){ops.add("alpha");writes.add(()->((SurfaceControl)leash).alpha=alpha);return this;}
  public Transaction setLayer(Object leash,int layer){writes.add(()->((SurfaceControl)leash).layer=layer);return this;}
  public Transaction remove(Object leash){writes.add(()->{var surface=(SurfaceControl)leash;surface.removed=true;surface.parent=null;});return this;}
  public void merge(Transaction nested){writes.addAll(nested.writes);nested.writes.clear();}
  public void addTransactionCommittedListener(java.util.concurrent.Executor executor,Runnable run){commits.add(()->executor.execute(run));}
  public void apply(){if(com.jiusis.mistep.NativeLegacyFixture.merge(this))return;writes.forEach(Runnable::run);writes.clear();commits.forEach(Runnable::run);commits.clear();}
  public void close(){}
 }
}
''',
    "com/jiusis/mistep/LegacyTaskRegression.java": r'''
package com.jiusis.mistep;
import java.util.*;
import android.view.SurfaceControl;
public class LegacyTaskRegression {
 static int checks; static void check(boolean v,String why){checks++;if(!v)throw new AssertionError(why);}
 public static class Sparse {
  final ArrayList<Integer> keys=new ArrayList<>(); final ArrayList<Object> vals=new ArrayList<>();
  public Object get(int k){int i=keys.indexOf(k);return i<0?null:vals.get(i);}
  public void put(int k,Object v){int i=keys.indexOf(k);if(i<0){keys.add(k);vals.add(v);}else vals.set(i,v);}
  public int size(){return keys.size();} public int keyAt(int i){return keys.get(i);}
  public Object valueAt(int i){return vals.get(i);} public void removeAt(int i){keys.remove(i);vals.remove(i);}
  public void remove(int k){int i=keys.indexOf(k);if(i>=0)removeAt(i);}
 }
 public static class Info {
  public int taskId=7,userId=0,displayId=0,mode=1; public Object token=new Object();
  public int getWindowingMode(){return mode;} public int getActivityType(){return 1;}
  public boolean hasParentTask(){return false;}
 }
 public static class Appeared {
  Info info; SurfaceControl leash; Appeared(Info i,SurfaceControl l){info=i;leash=l;}
  public Info getTaskInfo(){return info;} public SurfaceControl getLeash(){return leash;}
 }
 public static class Fallback {
  public HashSet<Integer> attached=new HashSet<>();
  public void onTaskAppeared(Object info,Object leash){attached.add(((Info)info).taskId);}
  public void onTaskVanished(Object info){attached.remove(((Info)info).taskId);}
 }
 public static class Organizer {
  public Object mLock=new Object(); public Sparse mTasks=new Sparse(); public Sparse mTaskListeners=new Sparse();
  public Map<Object,Boolean> intercept=new HashMap<>();
  public Object getTaskListener(Object info,boolean top){
   Info task=(Info)info;Object v=mTaskListeners.get(task.taskId);
   return v!=null?v:task.mode==1?mTaskListeners.get(-2):mTaskListeners.get(-3);
  }
  public void setInterceptBackPressedOnTaskRoot(Object token,boolean value){intercept.put(token,value);}
  public boolean updateTaskListenerIfNeeded(Object info,Object leash,Object old,Object next){
   if(!Thread.holdsLock(mLock))throw new AssertionError("listener update outside organizer lock");
   if(old==next)return false;
   if(old!=null)de.robv.android.xposed.XposedHelpers.callMethod(old,"onTaskVanished",info);
   if(next!=null)de.robv.android.xposed.XposedHelpers.callMethod(next,"onTaskAppeared",info,leash);
   return true;
  }
 }
 public static class Wct { public ArrayList<String> ops=new ArrayList<>(); }
 public static void main(String[] args){
  ClassLoader loader=LegacyTaskRegression.class.getClassLoader();
  check(ShellCompat.isLegacyTaskViewMode(loader),"MIUI legacy mode was not admitted");
  check(ShellCompat.transitionWorkspaceBlocker(loader)==null,"SDK33 legacy blocker remained");
  com.android.wm.shell.TaskViewTransitions views=new com.android.wm.shell.TaskViewTransitions();
  com.android.wm.shell.common.SyncTransactionQueue queue=new com.android.wm.shell.common.SyncTransactionQueue();
  Organizer organizer=new Organizer(); Fallback fallback=new Fallback(); organizer.mTaskListeners.put(-2,fallback);
  Info info=new Info(); SurfaceControl leash=new SurfaceControl("task");
  organizer.mTasks.put(info.taskId,new Appeared(info,leash));
  com.android.wm.shell.TaskView view=new com.android.wm.shell.TaskView(null,organizer,null,queue);
  views.mTaskViews.add(view);
  ShellCompat.call(views,"unregisterTaskView",view);
  check(views.mTaskViews.isEmpty(),"ArrayList TaskView unregister failed");
  ShellCompat.call(views,"registerTaskView",view);
  check(views.mTaskViews.size()==1&&views.mTaskViews.get(0)==view,"ArrayList TaskView register failed");
  android.window.WindowContainerTransaction wct=new android.window.WindowContainerTransaction();
  check(ShellCompat.transaction(organizer,wct,"setForceTranslucent",info.token,true)==wct,"missing WCT role op did not skip");
  check(ShellCompat.transaction(organizer,wct,"setAlwaysOnTop",info.token,true)==wct,"missing WCT always-on-top did not skip");
  check(ShellCompat.transaction(organizer,wct,"setDensityDpi",info.token,0)==wct,"missing WCT density op did not skip");
  ShellCompat.call(views,"startRootTask",view,info,leash,wct);
  check(view.mTaskToken==info.token,"legacy listener did not bind exact task");
  check(queue.queued==wct,"legacy WCT bypassed SyncTransactionQueue");
  check(queue.lastTx.ops.contains("reparent"),"legacy leash was not reparented");
  java.util.ArrayList<Object> active=new java.util.ArrayList<>(); active.add(new Object()); FakeTransitions transitions=new FakeTransitions(active);
  check(!Boolean.TRUE.equals(ShellCompat.call(transitions,"isIdle")),"active MIUI transition reported idle");
  active.clear();check(Boolean.TRUE.equals(ShellCompat.call(transitions,"isIdle")),"empty MIUI transition not idle");
  // 验证现代 HyperOS TaskView 路径不再强耦合 SyncTransactionQueue。
  try{
   var modernDir=new java.io.File(args[0]);
   ClassLoader parentNoSync=new ClassLoader(loader){
    @Override protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException{
     if("com.android.wm.shell.common.SyncTransactionQueue".equals(name))throw new ClassNotFoundException(name);
     return super.loadClass(name,resolve);
    }
   };
   var modern=new java.net.URLClassLoader(new java.net.URL[]{modernDir.toURI().toURL()},parentNoSync){
    @Override protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException{
     if("com.android.wm.shell.taskview.TaskView".equals(name)
        ||"android.window.WindowContainerTransaction".equals(name)){
      Class<?> loaded=findLoadedClass(name);
      if(loaded==null)loaded=findClass(name);
      if(resolve)resolveClass(loaded);
      return loaded;
     }
     return super.loadClass(name,resolve);
    }
   };
   String modernBlocker=ShellCompat.transitionWorkspaceBlocker(modern);
   check(modernBlocker==null,"modern HyperOS blocker still required SyncTransactionQueue: "+modernBlocker);
  }catch(Exception e){throw new AssertionError("modern classloader check failed",e);}
  System.out.println("MIUI14 legacy ShellCompat checks="+checks+" passed");
 }
 public static class FakeTransitions { public java.util.ArrayList<Object> mActiveTransitions; FakeTransitions(java.util.ArrayList<Object> v){mActiveTransitions=v;} }
}
''',
    "com/jiusis/mistep/NativeLegacyFixture.java": r'''
package com.jiusis.mistep;
import android.graphics.Rect;
import android.view.SurfaceControl;
import android.window.WindowContainerTransaction;
import com.android.wm.shell.RootTaskDisplayAreaOrganizer;
import com.android.wm.shell.TaskView;
import com.android.wm.shell.common.SyncTransactionQueue;
import com.jiusis.mistep.LegacyTaskRegression.*;
import java.util.*;

public final class NativeLegacyFixture {
 static final Rect LOGICAL=new Rect(0,0,1080,2460);
 final SyncTransactionQueue queue=new SyncTransactionQueue();
 final Organizer organizer=new Organizer();
 final Fallback nativeFull=new Fallback(), other=new Fallback();
 final RootTaskDisplayAreaOrganizer area=new RootTaskDisplayAreaOrganizer();
 final SurfaceControl display=new SurfaceControl("display");
 final TaskView view=new TaskView(null,organizer,null,queue);
 final Info a=new Info(), b=new Info(), peer=new Info();
 final SurfaceControl aLayer=add(a,11),bLayer=add(b,22),peerLayer=add(peer,33);
 final ArrayDeque<Runnable> later=new ArrayDeque<>();
 final ArrayList<MiStepLegacyTaskTransfer.Result> results=new ArrayList<>();
 boolean current=true;

 NativeLegacyFixture(){
  area.mLeashes.put(0,display);ShellCompat.rootTaskDisplayArea=area;
  organizer.mTaskListeners.put(-2,nativeFull);organizer.mTaskListeners.put(-3,other);
  queue.deferred=true;
  queue.applyWct=value->{
   var wct=(WindowContainerTransaction)value;
   for(Info task:new Info[]{a,b,peer})if(wct.modes.containsKey(task.token)){
    int mode=wct.modes.get(task.token);task.mode=mode==0?1:mode;
   }
  };
 }
 SurfaceControl add(Info info,int id){
  info.taskId=id;
  SurfaceControl leash=new SurfaceControl("canonical-"+id);leash.parent=display;
  organizer.mTasks.put(id,new Appeared(info,leash));nativeFull.onTaskAppeared(info,leash);
  return leash;
 }
 public static boolean merge(Object tx){return MiStepLegacyTaskTransfer.mergeNativeApply(tx);}
 public static boolean inSync(Object queue,Object cb){return MiStepLegacyTaskTransfer.runNativeSync(queue,cb);}
 MiStepLegacyTaskTransfer.Key key(Info info){return key(info,info==null?null:info.token);}
 MiStepLegacyTaskTransfer.Key key(Info info,Object token){
  return info==null?null:new MiStepLegacyTaskTransfer.Key(info.taskId,info.userId,token);
 }
 void start(Info out,Info in){start(out,in,key(in));}
 void start(Info out,Info in,MiStepLegacyTaskTransfer.Key replacement){
  start(out,in,replacement,null);
 }
 void startAnimated(Info out,Info in){
  var main=new LiveSwapGeometry.Rect(0,622,807,1838);
  var side=new LiveSwapGeometry.Rect(813,622,280.8,639.6);
  var motion=new MiStepLegacyTaskMotion(new SurfaceControl("host"),
    out==null?null:new LiveSwapGeometry.Task(out.taskId,out.token,1080,2460,side,main),
    in==null?null:new LiveSwapGeometry.Task(in.taskId,in.token,1080,2460,main,side));
  start(out,in,key(in),motion);
 }
 void start(Info out,Info in,MiStepLegacyTaskTransfer.Key replacement,MiStepLegacyTaskTransfer.Motion motion){
  start(out,in,replacement,motion,null);
 }
 void start(Info out,Info in,MiStepLegacyTaskTransfer.Key replacement,MiStepLegacyTaskTransfer.Motion motion,
   java.util.function.Consumer<java.util.function.Consumer<Boolean>> beforeCommit){
  start(out,in,replacement,motion,beforeCommit,null,null);
 }
 void start(Info out,Info in,MiStepLegacyTaskTransfer.Key replacement,MiStepLegacyTaskTransfer.Motion motion,
   java.util.function.Consumer<java.util.function.Consumer<Boolean>> beforeCommit,
   java.util.function.Consumer<java.util.function.Consumer<Boolean>> beforeRollback,
   java.util.function.BiConsumer<Object,Boolean> onSurfaceCommit){
  WindowContainerTransaction wct=new WindowContainerTransaction(),undo=new WindowContainerTransaction();
  if(out!=null){wct.setWindowingMode(out.token,0);undo.setWindowingMode(out.token,out.mode);}
  if(in!=null){wct.setWindowingMode(in.token,6);undo.setWindowingMode(in.token,0);}
  new MiStepLegacyTaskTransfer(view,key(out),out==null?0:out.mode,replacement,LOGICAL,0.26f,wct,undo,
    k->k.id==a.taskId?a:k.id==b.taskId?b:peer,()->current,later::add,later::add,null,motion,
    beforeCommit,beforeRollback,onSurfaceCommit,results::add).start();
 }
 static final class FakeBackdrop {
  final ArrayList<String> calls=new ArrayList<>();
  public void stage(Object tx,boolean finishing,boolean rollback,boolean flip){
   calls.add(finishing+":"+rollback+":"+flip);
  }
 }
 void flushLater(){while(!later.isEmpty())later.remove().run();}
 void settle(){queue.flush();flushLater();}
 MiStepLegacyTaskTransfer.Result last(){return results.get(results.size()-1);}
 void checkSide(Info info,SurfaceControl layer){
  LegacyTaskRegression.check(info.mode==6&&view.mTaskToken==info.token&&view.mTaskLeash==layer,
     "same task not bound to legacy TaskView");
  LegacyTaskRegression.check(layer.parent==view.mSurfaceControl&&layer.scale==0.26f&&layer.crop==LOGICAL
     &&layer.x==0&&layer.y==0&&layer.shown,"legacy side parent, crop or matrix wrong");
  LegacyTaskRegression.check(organizer.mTaskListeners.get(info.taskId)==view
     &&Boolean.TRUE.equals(organizer.intercept.get(info.token)),"exact side listener or back interception wrong");
 }
 void checkMain(Info info,SurfaceControl layer){
  LegacyTaskRegression.check(info.mode==1&&layer.parent==display&&layer.crop==null&&layer.scale==1&&layer.shown,
     "fullscreen real leash not restored");
  LegacyTaskRegression.check(organizer.mTaskListeners.get(info.taskId)==null&&nativeFull.attached.contains(info.taskId)
     &&Boolean.FALSE.equals(organizer.intercept.get(info.token)),"original native fullscreen ownership not restored");
 }
 public static void main(String[] args){
  var f=new NativeLegacyFixture();
  f.start(null,f.a);
  LegacyTaskRegression.check(f.queue.submissions==1&&f.view.mTaskToken==null&&f.aLayer.parent==f.display
     &&f.organizer.mTaskListeners.get(f.a.taskId)==f.nativeFull,"task transferred before WCT sync");
  f.queue.flush();
  LegacyTaskRegression.check(f.results.isEmpty(),"success published before Surface commit callback");
  while(!f.later.isEmpty())f.later.remove().run();
  LegacyTaskRegression.check(f.last().committed,"collect not committed");
  f.checkSide(f.a,f.aLayer);
  WindowContainerTransaction position=new WindowContainerTransaction();
  LegacyTaskRegression.check(MiStepLegacyTaskTransfer.writeLogicalBounds(f.view,position,LOGICAL)
     &&position.bounds.get(f.a.token)==LOGICAL,"physical view bounds overrode logical window bounds");
  f.start(f.a,f.b);f.settle();
  LegacyTaskRegression.check(f.last().committed&&f.queue.submissions==2,"swap not one synchronized WCT");
  f.checkMain(f.a,f.aLayer);f.checkSide(f.b,f.bLayer);
  f.start(f.b,f.a);f.settle();f.checkMain(f.b,f.bLayer);f.checkSide(f.a,f.aLayer);
  f.start(f.a,f.b);f.current=false;f.settle();
  LegacyTaskRegression.check(f.queue.mInFlight!=null&&f.last().committed,
     "cancelled swap settled before inverse WCT");
  f.settle();
  LegacyTaskRegression.check(!f.last().committed&&f.last().original,
     "cancelled swap did not restore original roles");
  f.checkMain(f.b,f.bLayer);f.checkSide(f.a,f.aLayer);
  f.current=true;f.start(f.a,null);f.settle();f.checkMain(f.a,f.aLayer);
  LegacyTaskRegression.check(f.view.mTaskToken==null
     &&!MiStepLegacyTaskTransfer.writeLogicalBounds(f.view,position,LOGICAL),"empty Legacy view was rewritten");
  int submitted=f.queue.submissions;
  f.start(null,f.a,f.key(f.a,new Object()));
  LegacyTaskRegression.check(!f.last().committed&&f.queue.submissions==submitted,"stale token submitted a WCT");
  LegacyTaskRegression.check(f.organizer.mTaskListeners.get(-2)==f.nativeFull
     &&f.organizer.mTaskListeners.get(-3)==f.other&&f.peerLayer.parent==f.display&&f.peer.mode==1,
     "unrelated native task or global listener changed");
  var animated=new NativeLegacyFixture();
  animated.startAnimated(null,animated.a);
  animated.flushLater();
  var animator=android.animation.ValueAnimator.latest;
  LegacyTaskRegression.check(animator.duration==300&&animated.results.isEmpty()&&animated.queue.submissions==0
      &&animated.aLayer.parent!=animated.display&&animated.aLayer.parent!=animated.view.mSurfaceControl,
      "collect changed native visibility before borrowing the live task");
  animator.tick(.5f);
  LegacyTaskRegression.check(Math.abs(animated.aLayer.x-406.5f)<.01f
      &&animated.aLayer.scale>.26f&&animated.aLayer.scale<.75f
      &&animated.a.mode==1&&animated.view.mTaskLeash==null,
      "collect changed native roles or lost the same real task at midpoint");
  var movingA=(SurfaceControl)animated.aLayer.parent;
  animator.end();
  LegacyTaskRegression.check(animated.queue.submissions==1&&animated.queue.mInFlight!=null
      &&animated.aLayer.parent==movingA&&!movingA.removed&&animated.aLayer.shown
      &&animated.aLayer.x==813f&&animated.results.isEmpty(),
      "collect dropped the last live frame while the role WCT was pending");
  animated.settle();
  animated.checkSide(animated.a,animated.aLayer);
  LegacyTaskRegression.check(animated.last().animated&&animated.last().committed,
      "collect animation did not wait for final canonical commit");
  animated.startAnimated(animated.a,animated.b);animated.flushLater();
  animator=android.animation.ValueAnimator.latest;animator.tick(.5f);
  LegacyTaskRegression.check(animated.aLayer.x>0&&animated.aLayer.x<813
      &&animated.bLayer.x>0&&animated.bLayer.x<813
      &&animated.aLayer.parent!=animated.bLayer.parent
      &&animated.queue.submissions==1&&animated.view.mTaskToken==animated.a.token
      &&animated.a.mode==6&&animated.b.mode==1,"swap lost a moving task or changed roles too early");
  animator.end();animated.settle();
  animated.checkMain(animated.a,animated.aLayer);animated.checkSide(animated.b,animated.bLayer);
  animated.startAnimated(animated.b,animated.a);animated.flushLater();
  android.animation.ValueAnimator.latest.end();animated.settle();
  animated.checkMain(animated.b,animated.bLayer);animated.checkSide(animated.a,animated.aLayer);
  animated.startAnimated(animated.a,animated.b);animated.flushLater();
  animator=android.animation.ValueAnimator.latest;animator.tick(.4f);
  animated.current=false;animator.tick(.5f);animated.flushLater();
  LegacyTaskRegression.check(animated.queue.submissions==3&&!animated.last().submitted,
      "pre-WCT cancellation changed native roles");
  animated.checkSide(animated.a,animated.aLayer);animated.checkMain(animated.b,animated.bLayer);
  LegacyTaskRegression.check(!animated.last().committed&&animated.last().original&&!animated.last().animated,
      "cancelled motion reported animated success");
  animated.current=true;animated.startAnimated(animated.a,null);animated.flushLater();
  android.animation.ValueAnimator.latest.tick(.5f);
  LegacyTaskRegression.check(animated.results.size()==4&&animated.queue.submissions==3
      &&animated.view.mTaskToken==animated.a.token,"promotion replaced native visibility during animation");
  android.animation.ValueAnimator.latest.end();
  animated.current=false;animated.settle();
  LegacyTaskRegression.check(animated.results.size()==4&&animated.queue.submissions==5
      &&animated.queue.mInFlight!=null,"post-WCT cancellation did not wait for inverse WCT");
  animated.settle();
  animated.checkSide(animated.a,animated.aLayer);
  animated.current=true;animated.startAnimated(animated.a,null);animated.flushLater();
  android.animation.ValueAnimator.latest.end();animated.settle();
  animated.checkMain(animated.a,animated.aLayer);
  for(SurfaceControl parent:SurfaceControl.motionParents)
   LegacyTaskRegression.check(parent.removed&&parent.released,"temporary real task animation parent leaked");
  // 验证 beta41 新增：Collect beforeCommit 门禁、clipRect 裁切、cellBackground/sideContainer/backdrop 协作与回滚。
  var gated=new NativeLegacyFixture();
  var host=new SurfaceControl("host-gated");
  var cellBg=new SurfaceControl("cell-bg"); cellBg.shown=true;
  var backdrop=new FakeBackdrop();
  var clip=new Rect(0,622,1080,2460);
  var mainR=new LiveSwapGeometry.Rect(273,622,807,1838);
  var sideR=new LiveSwapGeometry.Rect(0,622,267,608);
  @SuppressWarnings("unchecked")
  final java.util.function.Consumer<Boolean>[] handoffCb=new java.util.function.Consumer[1];
  var collectMotion=new MiStepLegacyTaskMotion(host,null,
      new LiveSwapGeometry.Task(gated.a.taskId,gated.a.token,1080,2460,mainR,sideR),
      cellBg,null,backdrop,false,clip);
  gated.start(null,gated.a,gated.key(gated.a),collectMotion,cb->handoffCb[0]=cb);
  gated.flushLater();
  var gatedParent=(SurfaceControl)gated.aLayer.parent;
  LegacyTaskRegression.check(!cellBg.shown&&backdrop.calls.equals(List.of("false:false:false"))
      &&clip.toString().equals(String.valueOf(gatedParent.crop)),
      "collect stage did not hide cellBackground, stage backdrop or clip below topStrip");
  android.animation.ValueAnimator.latest.end();
  LegacyTaskRegression.check(handoffCb[0]!=null&&gated.queue.submissions==0
      &&gated.aLayer.parent==gatedParent&&!gatedParent.removed&&gated.aLayer.x==0f,
      "collect submitted WCT before Host hid '+' and committed handoff frame");
  handoffCb[0].accept(true);
  gated.flushLater();
  LegacyTaskRegression.check(gated.queue.submissions==1&&gated.queue.mInFlight!=null,
      "collect did not submit WCT after handoff confirmation");
  gated.settle();
  gated.checkSide(gated.a,gated.aLayer);
  LegacyTaskRegression.check(cellBg.shown&&backdrop.calls.equals(List.of("false:false:false","true:false:false")),
      "collect finish did not restore cellBackground or stage backdrop finish");
  // 验证 Promote hideSideOnFinish：起飞同步隐藏 cellBg 与 sideContainer，取消回滚时完整还原，成功后保持隐藏。
  var promoteBg=new SurfaceControl("promote-bg"); promoteBg.shown=true;
  var sideCont=(SurfaceControl)gated.view.mSurfaceControl; sideCont.shown=true;
  var promoteBackdrop=new FakeBackdrop();
  var promoteCancelMotion=new MiStepLegacyTaskMotion(host,
      new LiveSwapGeometry.Task(gated.a.taskId,gated.a.token,1080,2460,sideR,mainR),
      null,promoteBg,sideCont,promoteBackdrop,true,clip);
  gated.start(gated.a,null,null,promoteCancelMotion,null);
  gated.flushLater();
  LegacyTaskRegression.check(!promoteBg.shown&&!sideCont.shown,
      "promote stage did not hide cellBackground and sideContainer to reveal '+'");
  gated.current=false;
  android.animation.ValueAnimator.latest.tick(.5f);
  gated.flushLater();
  LegacyTaskRegression.check(promoteBg.shown&&sideCont.shown
      &&promoteBackdrop.calls.equals(List.of("false:false:false","true:true:false")),
      "promote rollback did not restore cellBackground, sideContainer or backdrop");
  gated.current=true;
  var promoteOkMotion=new MiStepLegacyTaskMotion(host,
      new LiveSwapGeometry.Task(gated.a.taskId,gated.a.token,1080,2460,sideR,mainR),
      null,promoteBg,sideCont,promoteBackdrop,true,clip);
  gated.start(gated.a,null,null,promoteOkMotion,null);
  gated.flushLater();
  android.animation.ValueAnimator.latest.end();
  gated.settle();
  gated.checkMain(gated.a,gated.aLayer);
  LegacyTaskRegression.check(!promoteBg.shown&&!sideCont.shown,
      "promote success unexpectedly re-showed retired cellBackground or sideContainer");
  // 验证 beforeCommit 拒绝时安全回滚、零 WCT 提交。
  handoffCb[0]=null;
  int beforeRefuseSubs=gated.queue.submissions;
  var refuseMotion=new MiStepLegacyTaskMotion(host,null,
      new LiveSwapGeometry.Task(gated.b.taskId,gated.b.token,1080,2460,mainR,sideR),
      cellBg,null,new FakeBackdrop(),false,clip);
  gated.start(null,gated.b,gated.key(gated.b),refuseMotion,cb->handoffCb[0]=cb);
  gated.flushLater();
  android.animation.ValueAnimator.latest.end();
  handoffCb[0].accept(false);
  gated.flushLater();
  LegacyTaskRegression.check(gated.queue.submissions==beforeRefuseSubs&&!gated.last().committed
      &&gated.last().original&&cellBg.shown,
      "collect handoff refusal submitted WCT or failed to restore original state");
  LegacyTaskRegression.check(gated.b.mode==1&&gated.bLayer.parent==gated.display
      &&gated.bLayer.crop==null&&gated.bLayer.scale==1f&&gated.bLayer.shown
      &&gated.organizer.mTaskListeners.get(gated.b.taskId)==null
      &&!Boolean.TRUE.equals(gated.organizer.intercept.get(gated.b.token)),
      "collect handoff refusal corrupted untouched fullscreen task");
  for(SurfaceControl parent:SurfaceControl.motionParents)
   LegacyTaskRegression.check(parent.removed&&parent.released,"beta41 motion parent leaked");
  // 验证 beta42 新增：GROW_IN_PLACE 原地放大翻边（含同伴副任务横穿、Z 序、isBorrowingPeer、finishReplay 合并与双向回滚）。
  var flip=new NativeLegacyFixture();
  var flipHost=new SurfaceControl("host-flip");
  // 先将 a 放入主交换槽 view，并将 peer 绑定到独立的同伴槽 peerView（模拟两格副窗共存）。
  flip.start(null,flip.a); flip.settle();
  var peerView=new TaskView(null,flip.organizer,null,flip.queue);
  flip.peer.mode=6;
  flip.organizer.mTaskListeners.put(flip.peer.taskId,peerView);
  flip.nativeFull.onTaskVanished(flip.peer);
  peerView.onTaskAppeared(flip.peer,flip.peerLayer);
  flip.peerLayer.parent=peerView.mSurfaceControl;
  flip.peerLayer.scale=0.25f;
  var bg1=new SurfaceControl("flip-bg-1"); bg1.shown=true;
  var bg2=new SurfaceControl("flip-bg-2"); bg2.shown=true;
  var flipBackdrop=new FakeBackdrop();
  var leftSide1=new LiveSwapGeometry.Rect(0,622,267,608);
  var rightSide1=new LiveSwapGeometry.Rect(813,622,267,608);
  var leftSide2=new LiveSwapGeometry.Rect(0,1236,267,608);
  var rightSide2=new LiveSwapGeometry.Rect(813,1236,267,608);
  var rightMain=new LiveSwapGeometry.Rect(273,622,807,1838);
  var leftMain=new LiveSwapGeometry.Rect(0,622,807,1838);
  var peerSpec=new MiStepLegacyTaskMotion.Peer(
      new LiveSwapGeometry.Task(flip.peer.taskId,flip.peer.token,1080,2460,leftSide2,rightSide2),
      peerView,LOGICAL,0.25f,0.26f);
  var flipMotion=new MiStepLegacyTaskMotion(flipHost,
      new LiveSwapGeometry.Task(flip.a.taskId,flip.a.token,1080,2460,leftSide1,leftMain),
      new LiveSwapGeometry.Task(flip.b.taskId,flip.b.token,1080,2460,rightMain,rightSide1),
      new MiStepLegacyTaskMotion.Peer[]{peerSpec},
      new Object[]{bg1,bg2},null,flipBackdrop,false,true,clip);
  @SuppressWarnings("unchecked")
  final java.util.function.Consumer<Boolean>[] flipCommitCb=new java.util.function.Consumer[1];
  final SurfaceControl zoomTargetLayer=new SurfaceControl("zoom-display");
  final ArrayList<Boolean> commitRollbackFlags=new ArrayList<>();
  flip.start(flip.a,flip.b,flip.key(flip.b),flipMotion,cb->flipCommitCb[0]=cb,null,(tx,rb)->{
   commitRollbackFlags.add(rb);
   var replay=new SurfaceControl.Transaction();
   replay.setPosition(zoomTargetLayer,rb?273f:0f,622f);
   ((SurfaceControl.Transaction)tx).merge(replay);
  });
  flip.flushLater();
  LegacyTaskRegression.check(MiStepLegacyTaskMotion.isBorrowingPeer(peerView,flip.peer.taskId,flip.peer.token),
      "flip stage did not mark peer as borrowed");
  var outP=(SurfaceControl)flip.aLayer.parent;
  var inP=(SurfaceControl)flip.bLayer.parent;
  var peerP=(SurfaceControl)flip.peerLayer.parent;
  LegacyTaskRegression.check(peerP.layer>outP.layer&&outP.layer>inP.layer,
      "flip Z-order wrong: peer must sit above outgoing and incoming");
  LegacyTaskRegression.check(!bg1.shown&&!bg2.shown&&flipBackdrop.calls.equals(List.of("false:false:true")),
      "flip stage did not hide all cellBackgrounds or expand backdrop with flip=true");
  android.animation.ValueAnimator.latest.tick(.5f);
  LegacyTaskRegression.check(Math.abs(flip.aLayer.x-0f)<.01f&&flip.aLayer.scale>.3f
      &&flip.bLayer.x>273f&&flip.bLayer.x<813f
      &&Math.abs(flip.peerLayer.x-406.5f)<.5f,
      "grow-in-place flip midpoint geometry wrong");
  android.animation.ValueAnimator.latest.end();
  LegacyTaskRegression.check(flipCommitCb[0]!=null&&flip.queue.submissions==1,
      "flip submitted WCT before layout/zoom beforeCommit completed");
  flipCommitCb[0].accept(true);
  flip.flushLater();
  flip.settle();
  LegacyTaskRegression.check(flip.last().committed&&flip.last().animated,
      "flip did not commit cleanly");
  flip.checkMain(flip.a,flip.aLayer);
  flip.checkSide(flip.b,flip.bLayer);
  LegacyTaskRegression.check(!MiStepLegacyTaskMotion.isBorrowingPeer(peerView,flip.peer.taskId,flip.peer.token)
      &&flip.peerLayer.parent==peerView.mSurfaceControl&&flip.peerLayer.scale==0.26f
      &&flip.peerLayer.x==0f&&flip.peerLayer.y==0f&&flip.peerLayer.layer==0&&flip.peerLayer.shown,
      "flip commit did not restore peer to its TaskView at targetScale");
  LegacyTaskRegression.check(bg1.shown&&bg2.shown&&flipBackdrop.calls.equals(List.of("false:false:true","true:false:true"))
      &&commitRollbackFlags.equals(List.of(false))&&zoomTargetLayer.x==0f&&zoomTargetLayer.y==622f,
      "flip commit did not merge WMS finishReplay or restore backgrounds/backdrop");
  // 验证 post-WCT 取消时先走 beforeRollback 再交 undo WCT，并把同伴和 zoom 全部还原。
  var flipCancelBackdrop=new FakeBackdrop();
  var peerSpec2=new MiStepLegacyTaskMotion.Peer(
      new LiveSwapGeometry.Task(flip.peer.taskId,flip.peer.token,1080,2460,rightSide2,leftSide2),
      peerView,LOGICAL,0.26f,0.25f);
  var flipCancelMotion=new MiStepLegacyTaskMotion(flipHost,
      new LiveSwapGeometry.Task(flip.b.taskId,flip.b.token,1080,2460,rightSide1,rightMain),
      new LiveSwapGeometry.Task(flip.a.taskId,flip.a.token,1080,2460,leftMain,leftSide1),
      new MiStepLegacyTaskMotion.Peer[]{peerSpec2},
      new Object[]{bg1,bg2},null,flipCancelBackdrop,false,true,clip);
  @SuppressWarnings("unchecked")
  final java.util.function.Consumer<Boolean>[] cancelCommitCb=new java.util.function.Consumer[1];
  @SuppressWarnings("unchecked")
  final java.util.function.Consumer<Boolean>[] rollbackCb=new java.util.function.Consumer[1];
  final ArrayList<Boolean> cancelSurfaceFlags=new ArrayList<>();
  flip.start(flip.b,flip.a,flip.key(flip.a),flipCancelMotion,
      cb->cancelCommitCb[0]=cb, cb->rollbackCb[0]=cb, (tx,rb)->{
   cancelSurfaceFlags.add(rb);
   var replay=new SurfaceControl.Transaction();
   replay.setPosition(zoomTargetLayer,rb?0f:273f,622f);
   ((SurfaceControl.Transaction)tx).merge(replay);
  });
  flip.flushLater();
  android.animation.ValueAnimator.latest.end();
  cancelCommitCb[0].accept(true);
  flip.flushLater();
  int subsBeforeCancel=flip.queue.submissions;
  flip.current=false;
  flip.settle();
  LegacyTaskRegression.check(rollbackCb[0]!=null&&flip.queue.submissions==subsBeforeCancel,
      "post-WCT flip cancel did not wait for beforeRollback before submitting undo WCT");
  rollbackCb[0].accept(true);
  flip.flushLater();
  LegacyTaskRegression.check(flip.queue.submissions==subsBeforeCancel+1&&flip.queue.mInFlight!=null,
      "beforeRollback completion did not submit undo WCT");
  flip.settle();
  LegacyTaskRegression.check(!flip.last().committed&&flip.last().original
      &&!MiStepLegacyTaskMotion.isBorrowingPeer(peerView,flip.peer.taskId,flip.peer.token),
      "post-WCT flip cancel did not restore original roles or clear peer borrow");
  flip.checkMain(flip.a,flip.aLayer);
  flip.checkSide(flip.b,flip.bLayer);
  LegacyTaskRegression.check(flip.peerLayer.parent==peerView.mSurfaceControl&&flip.peerLayer.scale==0.26f
      &&cancelSurfaceFlags.equals(List.of(true))&&zoomTargetLayer.x==0f
      &&flipCancelBackdrop.calls.equals(List.of("false:false:true","true:true:true")),
      "post-WCT flip cancel did not restore peer scale, WMS zoom replay or backdrop");
  // 验证动画中途同伴任务状态突变时立即中断并回滚，零额外 WCT 提交。
  flip.current=true;
  var peerMidDrop=new MiStepLegacyTaskMotion.Peer(
      new LiveSwapGeometry.Task(flip.peer.taskId,flip.peer.token,1080,2460,rightSide2,leftSide2),
      peerView,LOGICAL,0.26f,0.25f);
  var peerDropMotion=new MiStepLegacyTaskMotion(flipHost,
      new LiveSwapGeometry.Task(flip.b.taskId,flip.b.token,1080,2460,rightSide1,rightMain),
      new LiveSwapGeometry.Task(flip.a.taskId,flip.a.token,1080,2460,leftMain,leftSide1),
      new MiStepLegacyTaskMotion.Peer[]{peerMidDrop},
      new Object[]{bg1,bg2},null,new FakeBackdrop(),false,true,clip);
  int subsBeforePeerDrop=flip.queue.submissions;
  flip.start(flip.b,flip.a,flip.key(flip.a),peerDropMotion,null,null,null);
  flip.flushLater();
  flip.peer.mode=1;
  android.animation.ValueAnimator.latest.tick(.4f);
  flip.flushLater();
  LegacyTaskRegression.check(flip.queue.submissions==subsBeforePeerDrop&&!flip.last().committed
      &&!MiStepLegacyTaskMotion.isBorrowingPeer(peerView,flip.peer.taskId,flip.peer.token)
      &&flip.peerLayer.parent==peerView.mSurfaceControl,
      "mid-animation peer role change did not abort cleanly before WCT");
  for(SurfaceControl parent:SurfaceControl.motionParents)
   LegacyTaskRegression.check(parent.removed&&parent.released,"beta42 motion parent leaked");
  LegacyTaskRegression.check(animated.aLayer.layer==0&&animated.bLayer.layer==0
      &&animated.peerLayer.parent==animated.display&&animated.peer.mode==1,
      "animation overwrote native task order or touched a peer");
  // 验证 MiStepTransactionCommit.transactionId：Android 14+ 优先 getId()，Android 13 无 getId() 时回退至非零 mNativeObject。
  Object txWithGetId=new Object(){public long getId(){return 4242L;}};
  Object txApi33=new Object(){@SuppressWarnings("unused") private final long mNativeObject=0x7f123456L;};
  Object txClosed=new Object(){@SuppressWarnings("unused") private final long mNativeObject=0L;};
  LegacyTaskRegression.check(MiStepTransactionCommit.transactionId(txWithGetId)==4242L,
      "transactionId did not prefer API34+ getId()");
  LegacyTaskRegression.check(MiStepTransactionCommit.transactionId(txApi33)==0x7f123456L,
      "transactionId did not fall back to API33 mNativeObject");
  LegacyTaskRegression.check(MiStepTransactionCommit.transactionId(txClosed)==0L
      &&MiStepTransactionCommit.transactionId(null)==0L,
      "transactionId accepted zero/closed native pointer");
  System.out.println("MIUI14 legacy native sync transfer checks="+LegacyTaskRegression.checks+" passed");
 }
}
''',
    "com/jiusis/mistep/MiStepDesktopLaunchBridge.java": r'''
package com.jiusis.mistep;
public final class MiStepDesktopLaunchBridge {
 static Object lease; static boolean top,viewport;
 static Object recentsLease(Object task){return lease;}
 static boolean recentsLeaseAlive(Object value){return value!=null&&value==lease;}
 static boolean ownsTopTask(Object task){return top;}
 static boolean ownsTopViewport(Object task){return viewport;}
}
''',
    "com/jiusis/mistep/SideRoleLegacyRegression.java": r'''
package com.jiusis.mistep;
public class SideRoleLegacyRegression {
 static int checks; static void check(boolean v,String why){checks++;if(!v)throw new AssertionError(why);}
 static class Task {int mode=6; Object display; Task(Object d){display=d;} public Object getDisplayContent(){return display;} public int getWindowingMode(){return mode;}}
 static class ModernTask {int mode=6; boolean force; public int getWindowingMode(){return mode;} public boolean isForceTranslucent(){return force;}}
 static class Change {public int getWindowingMode(){return 6;} public int getChangeMask(){return 64;}}
 public static void main(String[] args){
  Object display=new Object(); Task task=new Task(display);
  check(!MiStepSideRoleChange.isSide(task),"unleased Android13 mode6 task was classified as side");
  MiStepDesktopLaunchBridge.lease=new Object();
  check(MiStepSideRoleChange.isSide(task),"active lease did not classify Android13 side task");
  check(MiStepSideRoleChange.isSide(task),"cached ClassValue path failed on repeat Android13 isSide check");
  check(MiStepSideRoleChange.enter(task,new Change(),display)==task,"legacy side role callback was rejected");
  MiStepSideRoleChange.exit(task);
  MiStepDesktopLaunchBridge.lease=null; MiStepDesktopLaunchBridge.top=true;
  check(MiStepSideRoleChange.isSide(task),"TOP lease fallback did not classify side task");
  task.mode=1; check(!MiStepSideRoleChange.isSide(task),"fullscreen task retained side role");
  ModernTask modern=new ModernTask();
  check(!MiStepSideRoleChange.isSide(modern),"modern task without forceTranslucent classified as side");
  modern.force=true;
  check(MiStepSideRoleChange.isSide(modern)&&MiStepSideRoleChange.isSide(modern),"modern cached isForceTranslucent failed");
  System.out.println("MIUI14 legacy side-role checks="+checks+" passed");
 }
}
''',
    "com/jiusis/mistep/LegacySideVisibilityRegression.java": r'''
package com.jiusis.mistep;
public class LegacySideVisibilityRegression {
 static int checks; static void check(boolean v,String why){checks++;if(!v)throw new AssertionError(why);}
 static class Task {
  boolean always; Task(boolean value){always=value;}
  public boolean isAlwaysOnTopWhenVisible(){return always;}
  public void setAlwaysOnTop(boolean value){always=value;}
 }
 public static void main(String[] args){
  Task falseFirst=new Task(false);
  MiStepLegacySideVisibility.reconcile(falseFirst,true);
  check(falseFirst.always,"active side lease did not set native AOT");
  check(MiStepLegacySideVisibility.isTracked(falseFirst),"original AOT state was not retained");
  MiStepLegacySideVisibility.reconcile(falseFirst,false);
  check(!falseFirst.always&&!MiStepLegacySideVisibility.isTracked(falseFirst),
        "lease exit did not restore an originally false AOT state");
  Task trueFirst=new Task(true);
  MiStepLegacySideVisibility.reconcile(trueFirst,true);
  MiStepLegacySideVisibility.reconcile(trueFirst,false);
  check(trueFirst.always&&!MiStepLegacySideVisibility.isTracked(trueFirst),
        "lease exit changed an originally true AOT state");
  Task unrelated=new Task(false);
  MiStepLegacySideVisibility.reconcile(unrelated,false);
  check(!unrelated.always&&!MiStepLegacySideVisibility.isTracked(unrelated),
        "unleased task AOT was changed");
  Task retry=new Task(false);
  MiStepLegacySideVisibility.reconcile(retry,true);
  retry.always=false;
  MiStepLegacySideVisibility.reconcile(retry,true);
  check(retry.always,"active exact lease did not reassert its AOT requirement");
  MiStepLegacySideVisibility.reconcile(retry,false);
  check(!retry.always,"AOT restoration failed after an external clear");
  System.out.println("MIUI14 legacy AOT checks="+checks+" passed");
 }
}
''',
}

for name, source in FILES.items():
    path = OUT / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(source, encoding="utf-8")

shell = ROOT / "module/src/main/java/com/jiusis/mistep/ShellCompat.java"
side = ROOT / "module/src/main/java/com/jiusis/mistep/MiStepSideRoleChange.java"
transfer = ROOT / "module/src/main/java/com/jiusis/mistep/MiStepLegacyTaskTransfer.java"
visibility = ROOT / "module/src/main/java/com/jiusis/mistep/MiStepLegacySideVisibility.java"
commit = ROOT / "module/src/main/java/com/jiusis/mistep/MiStepTransactionCommit.java"
motion = ROOT / "module/src/main/java/com/jiusis/mistep/MiStepLegacyTaskMotion.java"
geometry = ROOT / "module/src/main/java/com/jiusis/mistep/LiveSwapGeometry.java"
sources = [str(OUT / name) for name in FILES if name.endswith(".java")]
subprocess.run([str(JDK / "javac.exe"), "-encoding", "UTF-8", "--release", "17", "-d", str(OUT),
                *sources, str(shell), str(side), str(transfer), str(visibility), str(commit),
                str(motion), str(geometry)], check=True)
MODERN_OUT = OUT / "modern_classes"
MODERN_OUT.mkdir(parents=True, exist_ok=True)
modern_files = {
    "com/android/wm/shell/taskview/TaskView.java": "package com.android.wm.shell.taskview; public class TaskView {}",
    "android/window/WindowContainerTransaction.java": (
        "package android.window; public class WindowContainerTransaction {"
        " public Object setForceTranslucent(Object t, boolean v){return this;}"
        " public Object setAlwaysOnTop(Object t, boolean v){return this;} }"
    ),
}
modern_srcs = []
for name, source in modern_files.items():
    p = MODERN_OUT / name
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(source, encoding="utf-8")
    modern_srcs.append(str(p))
subprocess.run([str(JDK / "javac.exe"), "-encoding", "UTF-8", "--release", "17", "-d", str(MODERN_OUT),
                *modern_srcs], check=True)
subprocess.run([str(JDK / "java.exe"), "-cp", str(OUT), "com.jiusis.mistep.LegacyTaskRegression", str(MODERN_OUT)],
               check=True)
subprocess.run([str(JDK / "java.exe"), "-cp", str(OUT), "com.jiusis.mistep.SideRoleLegacyRegression"],
               check=True)
subprocess.run([str(JDK / "java.exe"), "-cp", str(OUT), "com.jiusis.mistep.LegacySideVisibilityRegression"],
               check=True)
subprocess.run([str(JDK / "java.exe"), "-cp", str(OUT), "com.jiusis.mistep.NativeLegacyFixture"],
               check=True)
