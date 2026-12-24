import os
"""Run actual MiStepStatusBar/lease with controlled animator and draw callbacks."""
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
src = Path(sys.argv[2]) if len(sys.argv) > 2 else root / 'module/src/main/java/com/jiusis/mistep'
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
files = {
'android/animation/Animator.java': 'package android.animation;public class Animator {}',
'android/animation/AnimatorListenerAdapter.java': 'package android.animation;public class AnimatorListenerAdapter {public void onAnimationEnd(Animator a){}public void onAnimationCancel(Animator a){}}',
'android/animation/ValueAnimator.java': r'''package android.animation;import java.util.*;public class ValueAnimator extends Animator {
 public static List<ValueAnimator> all=new ArrayList<>();public float from,to,value;public long duration;public boolean ended,cancelled;
 public List<AnimatorUpdateListener>updates=new ArrayList<>();public List<AnimatorListenerAdapter>listeners=new ArrayList<>();
 public interface AnimatorUpdateListener {void onAnimationUpdate(ValueAnimator a);}
 public static ValueAnimator ofFloat(float...values){ValueAnimator a=new ValueAnimator();a.from=values[0];a.to=values[values.length-1];a.value=a.from;all.add(a);return a;}
 public ValueAnimator setDuration(long ms){duration=ms;return this;}public void setInterpolator(Object o){}public void addUpdateListener(AnimatorUpdateListener l){updates.add(l);}public void addListener(AnimatorListenerAdapter l){listeners.add(l);}
 public Object getAnimatedValue(){return value;}public void start(){step(0);}public void step(float fraction){value=from+(to-from)*fraction;for(var l:updates)l.onAnimationUpdate(this);}
 public void end(){step(1);ended=true;for(var l:listeners)l.onAnimationEnd(this);}public void cancel(){cancelled=true;for(var l:listeners)l.onAnimationCancel(this);for(var l:listeners)l.onAnimationEnd(this);}
 public static ValueAnimator latest(){return all.get(all.size()-1);}
}''',
'android/os/Looper.java': 'package android.os;public class Looper {static final Looper main=new Looper();public static Looper myLooper(){return main;}}',
'android/os/Message.java': 'package android.os;public class Message {public int what,arg1,arg2;public Object obj;}',
'android/os/Build.java': 'package android.os;public class Build {public static class VERSION {public static int SDK_INT=34;}}',
'com/jiusis/mistep/MiStepInputTrace.java': 'package com.jiusis.mistep;final class MiStepInputTrace {static void cornerDecision(String decision){}}',
'de/robv/android/xposed/XC_MethodHook.java': 'package de.robv.android.xposed;public class XC_MethodHook {public static class MethodHookParam {public Object[] args;public Object thisObject;public Object result;public void setResult(Object r){result=r;}public boolean hasThrowable(){return false;}} public class Unhook {public void unhook(){}} protected void beforeHookedMethod(MethodHookParam p) throws Throwable {} protected void afterHookedMethod(MethodHookParam p) throws Throwable {} public void before(MethodHookParam p) throws Throwable {beforeHookedMethod(p);}public void after(MethodHookParam p) throws Throwable {afterHookedMethod(p);}}',
'de/robv/android/xposed/XposedHelpers.java': '''package de.robv.android.xposed;public class XposedHelpers {
 public static XC_MethodHook expandChanged, expandVisibility, commandHook;
 public static Object findAndHookMethod(String n,ClassLoader c,String m,Object...a){
  if(m.equals("handleMessage"))commandHook=(XC_MethodHook)a[a.length-1];
  return null;
 }
 public static Object findAndHookMethod(Class<?> n,String m,Object...a){
  if(m.equals("onExpandChanged"))expandChanged=(XC_MethodHook)a[a.length-1];
  if(m.equals("onExpandChange"))expandVisibility=(XC_MethodHook)a[a.length-1];
  return null;
 }
 public static java.lang.reflect.Method findMethodExactIfExists(Class<?> c,String n,Object...a){
  try{return c.getDeclaredMethod(n,java.util.Arrays.copyOf(a,a.length,Class[].class));}
  catch(NoSuchMethodException missing){return null;}
 }
 public static Class<?> findClass(String n,ClassLoader c){try{return Class.forName(n,true,c);}catch(Exception e){throw new RuntimeException(e);}}
 public static Class<?> findClassIfExists(String n,ClassLoader c){try{return Class.forName(n,false,c);}catch(ClassNotFoundException e){return null;}}
 public static Object getObjectField(Object o,String n){try{return o.getClass().getField(n).get(o);}catch(Exception e){throw new RuntimeException(e);}}
 public static Object callMethod(Object o,String n,Object...a){try{for(var m:o.getClass().getMethods())if(m.getName().equals(n)&&m.getParameterCount()==a.length)return m.invoke(o,a);throw new NoSuchMethodException(n);}catch(Exception e){throw new RuntimeException(e);}}
 public static int getIntField(Object o,String n){try{return o.getClass().getField(n).getInt(o);}catch(Exception e){throw new RuntimeException(e);}}}''',
'de/robv/android/xposed/XposedBridge.java': 'package de.robv.android.xposed;public class XposedBridge {public static XC_MethodHook constructors,legacySettled;public static void log(String s){}public static void hookAllConstructors(Class<?> c,XC_MethodHook h){constructors=h;}public static java.util.Set<XC_MethodHook.Unhook> hookAllMethods(Class<?> c,String n,XC_MethodHook h){if(n.equals("onExpandChanged"))legacySettled=h;return java.util.Set.of();}}',
'com/android/systemui/controlcenter/phone/ControlPanelWindowManager.java': '''package com.android.systemui.controlcenter.phone;
public class ControlPanelWindowManager {
 public void onExpandChanged(int state) {}
 public void onExpandChange(boolean expanded) {}
}''',
'com/android/systemui/controlcenter/policy/ControlCenterControllerImpl.java': '''package com.android.systemui.controlcenter.policy;
public class ControlCenterControllerImpl {
 public int state=1, requests;
 public boolean isCollapsed(){return state==0;}
 public void collapseControlCenter(boolean animated,boolean switchPanels) {
  if(!animated||switchPanels)throw new AssertionError("OS1 native collapse parameters");
  requests++;
 }
}''',
'android/os/Handler.java': 'package android.os;import java.util.*;public class Handler {public List<Runnable>delayed=new ArrayList<>();public Looper getLooper(){return Looper.myLooper();}public boolean post(Runnable r){r.run();return true;}public void postDelayed(Runnable r,long d){delayed.add(r);}public void removeCallbacks(Runnable r){delayed.remove(r);}}',
'android/view/animation/LinearInterpolator.java': 'package android.view.animation;public class LinearInterpolator {}',
'android/view/Display.java': 'package android.view;public class Display {public static final int DEFAULT_DISPLAY=0;public int id;public int getDisplayId(){return id;}}',
'android/view/WindowManager.java': 'package android.view;public interface WindowManager {class LayoutParams {public static final int TYPE_STATUS_BAR=2000;public int type=TYPE_STATUS_BAR;public String title="StatusBar";public CharSequence getTitle(){return title;}}}',
'android/view/ViewTreeObserver.java': 'package android.view;public class ViewTreeObserver {public Runnable pending;public void registerFrameCommitCallback(Runnable r){pending=r;}public void commit(){Runnable r=pending;pending=null;if(r!=null)r.run();}}',
'android/view/View.java': r'''package android.view;import java.util.*;public class View {
 public static final int VISIBLE=0;public float alpha=.63f;public int invalidates;public boolean attached=true,hardware=true,shown=true;public int windowVisibility;public Display display=new Display();public WindowManager.LayoutParams params=new WindowManager.LayoutParams();public ViewTreeObserver observer=new ViewTreeObserver();public List<Runnable>nextFrame=new ArrayList<>();
 public Object getLayoutParams(){return params;}public Display getDisplay(){return display;}public float getTransitionAlpha(){return alpha;}public void setTransitionAlpha(float a){alpha=a;}public void invalidate(){invalidates++;}
 public boolean isAttachedToWindow(){return attached;}public boolean isShown(){return shown;}public int getWindowVisibility(){return windowVisibility;}public boolean isHardwareAccelerated(){return hardware;}public ViewTreeObserver getViewTreeObserver(){return observer;}
 public void postOnAnimation(Runnable r){nextFrame.add(r);}public void pulse(){var copy=new ArrayList<>(nextFrame);nextFrame.clear();for(var r:copy)r.run();}
}''',
'android/view/inspector/WindowInspector.java': 'package android.view.inspector;import android.view.View;import java.util.*;import java.util.function.Consumer;public class WindowInspector {public static List<View>views=new ArrayList<>();public static List<Consumer<List<View>>>listeners=new ArrayList<>();public static List<View>getGlobalWindowViews(){return views;}public static void addGlobalWindowViewsListener(java.util.concurrent.Executor e,Consumer<List<View>>l){listeners.add(l);}public static void removeGlobalWindowViewsListener(Consumer<List<View>>l){listeners.remove(l);}public static void notifyViews(){for(var l:new ArrayList<>(listeners))l.accept(views);}}',
'com/jiusis/mistep/StatusFadeRegression.java': r'''package com.jiusis.mistep;
import android.animation.*;import android.view.*;import android.view.inspector.*;import android.os.*;import java.util.*;
import com.android.systemui.controlcenter.policy.ControlCenterControllerImpl;
import de.robv.android.xposed.*;
public class StatusFadeRegression {
 static int checks;static void check(boolean b,String why){checks++;if(!b)throw new AssertionError(why);}static boolean near(float a,float b){return Math.abs(a-b)<.00001;}
 static void nativeState(int display,int window,int state){try{var m=MiStepStatusBar.class.getDeclaredMethod("nativeWindowStateChanged",int.class,int.class,int.class);m.setAccessible(true);m.invoke(null,display,window,state);}catch(NoSuchMethodException old201){/* Replay the real old restoration behavior. */}catch(Exception e){throw new RuntimeException(e);}}
 static void state(String field,Object value){try{var f=MiStepStatusBar.class.getDeclaredField(field);f.setAccessible(true);f.set(null,value);}catch(Exception e){throw new RuntimeException(e);}}
 static void panelChanged(){try{var m=MiStepStatusBar.class.getDeclaredMethod("nativePanelChanged");m.setAccessible(true);m.invoke(null);}catch(Exception e){throw new RuntimeException(e);}}
 static void hookMessage(int what,int arg1,int arg2,Object obj){try{Message m=new Message();m.what=what;m.arg1=arg1;m.arg2=arg2;m.obj=obj;var p=new XC_MethodHook.MethodHookParam();p.args=new Object[]{m};XposedHelpers.commandHook.before(p);}catch(Throwable e){throw new RuntimeException(e);}}
 static void topApp(boolean hides){hookMessage(37<<16,hides?1:0,0,null);}
 static void nativeSettings(boolean known,boolean hides,boolean stateKnown,int windowState){state("nativeTopAppPolicyKnown",known);state("nativeTopAppHidesStatusBar",hides);state("nativeStateKnown",stateKnown);state("nativeWindowState",windowState);}
 static void cleanBar(MiStepStatusBar bar){bar.restore();endAll();WindowInspector.listeners.clear();}
 static void endAll(){for(var a:new ArrayList<>(ValueAnimator.all))if(!a.cancelled&&!a.ended)a.end();}
 public interface ExpansionApi {default float getExpansion(){return ((Expansion)this).expansion;}default float getBlurRatio(){return ((Expansion)this).blur;}default boolean getVisible(){return ((Expansion)this).visible;}}
 public static class Expansion implements ExpansionApi {public float expansion=1,blur=1;public boolean visible=true;}
 public static class Center {public Expansion e=new Expansion();public boolean expanded=true;public int collapses,expands;public Object getExpandController(){return e;}public boolean getExpanded(){return expanded;}public void collapse(boolean animate){check(animate,"native collapse must animate");collapses++;expanded=false;}public void expand(boolean animate){check(animate,"native expand must animate");expands++;expanded=true;e.expansion=1;e.blur=1;e.visible=true;}}
 public static class Service {public int collapses,expands;public void collapsePanels(){collapses++;}public void expandNotificationsPanel(){expands++;}}
 public static class ShadeContext {public Service service=new Service();public Object getSystemService(String name){check(name.equals("statusbar"),"only native statusbar service");return service;}}
 static void legacyCenter(MiStepStatusBar bar,View view) throws Throwable {
  MiStepStatusBar.install(StatusFadeRegression.class.getClassLoader());
  check(XposedBridge.constructors!=null&&XposedHelpers.expandChanged!=null,"OS1 controller and collapsed-state hooks installed");
  var center=new ControlCenterControllerImpl();var callback=new XC_MethodHook.MethodHookParam();
  callback.thisObject=center;XposedBridge.constructors.after(callback);
  callback.args=new Object[]{1};XposedHelpers.expandChanged.after(callback);
  check(!MiStepStatusBar.allowsBottomGesture(1080,2400,false),"OS1 expanded center blocks gesture admission");
  var ticket=new Object();int[] admitted={0};WindowInspector.views=new ArrayList<>(List.of(view));
  bar.hideFor(ticket,()->{});endAll();bar.runAfterHiddenFrame(ticket,()->admitted[0]++);
  view.observer.commit();view.pulse();
  check(admitted[0]==0&&center.requests==1,"OS1 asynchronous collapse requests once and holds swap");
  center.state=3;callback.args[0]=3;XposedHelpers.expandChanged.after(callback);
  check(admitted[0]==0,"OS1 closing animation holds the swap");
  center.state=0;callback.args[0]=0;XposedHelpers.expandChanged.after(callback);XposedHelpers.expandChanged.after(callback);
  check(admitted[0]==1&&MiStepStatusBar.allowsBottomGesture(1080,2400,false),"OS1 fully collapsed window resumes swap once");
  bar.finish(ticket);endAll();
 }
 static void miui14Center() throws Throwable {
  Build.VERSION.SDK_INT=33;
  XposedHelpers.expandChanged=null;
  MiStepStatusBar.install(StatusFadeRegression.class.getClassLoader());
  check(XposedHelpers.expandVisibility!=null&&XposedHelpers.expandChanged==null
        &&XposedBridge.legacySettled!=null,"A13 boolean visibility plus settled lease observer");
  var callback=new XC_MethodHook.MethodHookParam();
  long admitted=MiStepStatusBar.cornerGestureContext();
  callback.args=new Object[]{3};
  XposedBridge.legacySettled.after(callback);
  check(MiStepStatusBar.keepsCornerGesture(admitted),"A13 intermediate panel state does not invalidate swipe");
  callback.args[0]=true;
  XposedHelpers.expandVisibility.after(callback);
  check(!MiStepStatusBar.keepsCornerGesture(admitted)&&!MiStepStatusBar.allowsCornerGesture(1080,2460,false),
        "A13 visible native panel cancels current and rejects new swipe");
  callback.args[0]=false;
  XposedHelpers.expandVisibility.after(callback);
  check(!MiStepStatusBar.keepsCornerGesture(admitted)&&MiStepStatusBar.allowsCornerGesture(1080,2460,false),
        "A13 closed panel permits a new gesture but cannot revive stale one");
 }
 static void nonImmersiveTransientNativeDuringFadeIn(MiStepStatusBar bar) {
  cleanBar(bar);
  View v=new View();v.alpha=.55f;WindowInspector.views=new ArrayList<>(List.of(v));
  nativeSettings(true,false,true,2);
  Object t=new Object();bar.hideFor(t,()->{});
  ValueAnimator out=ValueAnimator.latest();check(out.duration==120,"swap fade-out still 120ms");out.end();check(v.alpha==0,"swap hides the real bar");
  bar.finish(t);
  ValueAnimator in=ValueAnimator.latest();check(in!=out&&in.duration==180,"non-immersive main at landing starts the 180ms fade-in immediately");
  in.step(.25f);float quarter=v.alpha;check(quarter>0&&quarter<.55,"fade-in has visible intermediate alpha");
  int count=ValueAnimator.all.size();
  nativeState(0,1,2);
  check(!in.cancelled&&near(v.alpha,quarter)&&ValueAnimator.all.size()==count,"non-immersive transient native hidden must not cancel status fade-in");
  in.step(.75f);check(v.alpha>.55f*.5,"fade-in continues toward visible");in.end();check(near(v.alpha,.55f),"fade-in restores saved original alpha");
 }
 static void explicitPolicyReleasesDeferred(MiStepStatusBar bar) {
  cleanBar(bar);
  View v=new View();v.alpha=.62f;WindowInspector.views=new ArrayList<>(List.of(v));
  nativeSettings(false,false,true,2);
  Object t=new Object();bar.hideFor(t,()->{});ValueAnimator out=ValueAnimator.latest();out.end();bar.finish(t);
  int animators=ValueAnimator.all.size();
  check(v.alpha==0&&ValueAnimator.all.size()==animators&&!WindowInspector.listeners.isEmpty(),"unknown hide policy keeps deferred bar hidden and observes rebuilt roots");
  topApp(false);
  check(WindowInspector.listeners.isEmpty()&&ValueAnimator.all.size()==animators+1,"explicit non-immersive policy releases deferred bar and starts fade-in");
  ValueAnimator in=ValueAnimator.latest();check(in.duration==180,"policy release uses the normal 180ms fade-in");
  in.step(.5f);check(v.alpha>.31&&v.alpha<.62,"policy release fades from hidden toward saved alpha");
  View rebuilt=new View();rebuilt.alpha=.5f;WindowInspector.views.add(rebuilt);WindowInspector.notifyViews();
  check(near(rebuilt.alpha,.5f),"rebuilt root is not hidden after non-immersive release");
  in.end();check(near(v.alpha,.62f),"policy release completes at saved alpha");
 }
 static void staleImmersivePolicyCleared(MiStepStatusBar bar) {
  cleanBar(bar);
  View v=new View();v.alpha=.48f;WindowInspector.views=new ArrayList<>(List.of(v));
  nativeSettings(true,true,true,2);
  Object t=new Object();bar.hideFor(t,()->{});ValueAnimator out=ValueAnimator.latest();out.end();bar.finish(t);
  int animators=ValueAnimator.all.size();
  check(v.alpha==0&&ValueAnimator.all.size()==animators&&!WindowInspector.listeners.isEmpty(),"stale immersive policy defers reveal at landing");
  topApp(false);
  check(WindowInspector.listeners.isEmpty()&&ValueAnimator.all.size()==animators+1,"explicit non-immersive top app clears stale immersive defer");
  ValueAnimator in=ValueAnimator.latest();in.step(.5f);check(v.alpha>.2&&v.alpha<.48,"stale policy release fades toward saved alpha");in.end();check(near(v.alpha,.48f),"stale policy release restores saved alpha");
 }
 static void trueImmersiveStaysHiddenUntilNativeShown(MiStepStatusBar bar) {
  cleanBar(bar);
  View v=new View();v.alpha=.58f;WindowInspector.views=new ArrayList<>(List.of(v));
  nativeSettings(true,true,true,2);
  Object t=new Object();bar.hideFor(t,()->{});ValueAnimator out=ValueAnimator.latest();out.end();bar.finish(t);
  int animators=ValueAnimator.all.size();
  check(v.alpha==0&&ValueAnimator.all.size()==animators&&!WindowInspector.listeners.isEmpty(),"true immersive main keeps deferred status bar hidden at landing");
  nativeState(0,1,2);topApp(true);check(v.alpha==0&&ValueAnimator.all.size()==animators,"repeated hidden policy/state cannot reveal immersive bar");
  View rebuilt=new View();rebuilt.alpha=.42f;WindowInspector.views.add(rebuilt);WindowInspector.notifyViews();
  check(rebuilt.alpha==0,"true immersive rebuild is also kept hidden");
  nativeState(0,1,0);
  check(ValueAnimator.all.size()==animators+2,"native show fades original and rebuilt bars back");
  ValueAnimator first=ValueAnimator.all.get(animators),second=ValueAnimator.all.get(animators+1);first.step(.5f);second.step(.5f);
  check(v.alpha>0&&v.alpha<.58&&rebuilt.alpha>0&&rebuilt.alpha<.42,"both bars are mid-fade after native show");
  nativeState(0,1,2);
  check(v.alpha==0&&rebuilt.alpha==0&&first.cancelled&&second.cancelled,"native hidden during immersive fade-in re-defers immediately");
  check(WindowInspector.listeners.size()==1,"immersive deferred bars observe roots again");
  nativeState(0,1,0);endAll();
  check(near(v.alpha,.58f)&&near(rebuilt.alpha,.42f)&&WindowInspector.listeners.isEmpty(),"native show after re-defer restores both saved alphas");
 }
 static void policyBecomingImmersiveReDefers(MiStepStatusBar bar) {
  cleanBar(bar);
  View v=new View();v.alpha=.5f;WindowInspector.views=new ArrayList<>(List.of(v));
  nativeSettings(true,false,true,2);
  Object t=new Object();bar.hideFor(t,()->{});ValueAnimator out=ValueAnimator.latest();out.end();bar.finish(t);
  ValueAnimator in=ValueAnimator.latest();in.step(.5f);check(v.alpha>0&&v.alpha<.5,"non-immersive fade-in underway");
  topApp(true);
  check(v.alpha==0&&in.cancelled&&!WindowInspector.listeners.isEmpty(),"top app becoming immersive re-defers the ongoing fade-in");
  topApp(false);
  check(WindowInspector.listeners.isEmpty()&&v.alpha==0,"leaving immersive releases deferred bar");
  ValueAnimator restored=ValueAnimator.latest();restored.step(.5f);check(v.alpha>=.25f&&v.alpha<.5,"released bar fades in");restored.end();check(near(v.alpha,.5f),"immersive excursion returns to original alpha");
 }
 public static void main(String[]args) throws Throwable {
  Handler handler=new Handler();List<String>errors=new ArrayList<>();MiStepStatusBar bar=new MiStepStatusBar(handler,message->{if(!message.startsWith("live status fade ")&&!message.startsWith("native status "))errors.add(message);});View view=new View();WindowInspector.views.add(view);Object originalParams=view.params;
  View foreign=new View();foreign.params.type=2038;View otherDisplay=new View();otherDisplay.display.id=2;WindowInspector.views.add(foreign);WindowInspector.views.add(otherDisplay);
  Object one=new Object(),two=new Object();int[]started={0};bar.hideFor(one,()->{});
  check(near(view.alpha,.63f),"hide begins from the live alpha instead of snapping to zero");
  ValueAnimator out=ValueAnimator.latest();check(out.duration==120,"bounded 120ms fade out");out.step(.5f);check(view.alpha>0&&view.alpha<.63f,"fade out has visible intermediate alpha");
  bar.runAfterHiddenFrame(one,()->started[0]++);check(view.observer.pending==null&&started[0]==0,"swap cannot pass draw gate while status bar is fading");
  out.end();check(view.alpha==0&&view.observer.pending!=null,"hidden draw is requested only after zero alpha");view.observer.commit();check(started[0]==0,"committed frame alone does not start swap");view.pulse();check(started[0]==1,"one composition opportunity starts the matching swap once");
  check(foreign.alpha==.63f&&otherDisplay.alpha==.63f&&view.params==originalParams,"unrelated windows, display and insets are untouched");
  bar.finish(one);check(view.alpha==0&&!bar.owns(one),"normal completion starts gradual reveal from hidden state");ValueAnimator in=ValueAnimator.latest();check(in.duration==180,"bounded 180ms fade in");in.step(.5f);check(view.alpha>0&&view.alpha<.63f,"fade in has visible intermediate alpha");in.end();check(near(view.alpha,.63f),"fade in restores exact original alpha");
  bar.hideFor(one,()->{});ValueAnimator.latest().end();bar.finish(one);ValueAnimator interrupted=ValueAnimator.latest();interrupted.step(.3f);float midpoint=view.alpha;
  bar.hideFor(two,()->{});ValueAnimator replacement=ValueAnimator.latest();check(near(view.alpha,midpoint)&&replacement!=interrupted,"next swap reverses current fade without a bright snap");interrupted.end();check(near(view.alpha,midpoint)&&bar.owns(two),"late old fade completion cannot reveal the next swap");
  replacement.end();bar.finish(two);ValueAnimator.latest().end();check(near(view.alpha,.63f),"rapid swap retains OEM alpha rather than saving an animation midpoint");
  bar.hideFor(one,()->{});ValueAnimator hide=ValueAnimator.latest();hide.step(.5f);bar.runAfterHiddenFrame(one,()->started[0]++);bar.restore();check(near(view.alpha,.63f)&&!bar.owns(one),"exit or lock restores immediately during fade out");hide.end();view.observer.commit();view.pulse();check(started[0]==1&&near(view.alpha,.63f),"late fade or draw after exit cannot start a swap or strand alpha");
  bar.hideFor(one,()->{});ValueAnimator.latest().end();bar.finish(one);ValueAnimator reveal=ValueAnimator.latest();reveal.step(.5f);bar.restore();check(near(view.alpha,.63f),"exit during fade in settles the original alpha immediately");reveal.end();check(near(view.alpha,.63f),"late reveal end after restore is inert");
  bar.hideFor(one,()->{});ValueAnimator old=ValueAnimator.latest();View rebuilt=new View();rebuilt.alpha=.4f;WindowInspector.views.add(rebuilt);WindowInspector.notifyViews();ValueAnimator rebuiltOut=ValueAnimator.latest();check(rebuiltOut!=old&&rebuilt.alpha==.4f,"rebuilt real status window joins the fade with its own alpha");old.end();rebuiltOut.end();bar.restore();check(near(view.alpha,.63f)&&near(rebuilt.alpha,.4f),"exit restores every status window independently");
  WindowInspector.views=new ArrayList<>(List.of(view));bar.hideFor(one,()->{});bar.runAfterHiddenFrame(one,()->started[0]++);ValueAnimator.latest().end();view.observer.commit();View late=new View();late.alpha=.4f;WindowInspector.views.add(late);WindowInspector.notifyViews();ValueAnimator lateOut=ValueAnimator.latest();view.pulse();check(started[0]==1,"root joining a pending hidden frame delays swap admission");lateOut.end();view.observer.commit();late.observer.commit();view.pulse();late.pulse();check(started[0]==2,"replacement root must fade and commit before admission");
  View during=new View();during.alpha=.2f;WindowInspector.views.add(during);WindowInspector.notifyViews();check(during.alpha==0,"root rebuilt after admission stays hidden throughout the live swap");bar.restore();check(near(view.alpha,.63f)&&near(late.alpha,.4f)&&near(during.alpha,.2f),"late roots still restore their own OEM alpha");
  WindowInspector.views=new ArrayList<>(List.of(view));bar.hideFor(one,()->{});bar.runAfterHiddenFrame(one,()->started[0]++);view.attached=false;ValueAnimator.latest().end();check(started[0]==3,"detached status root does not strand swap admission");bar.restore();view.attached=true;
  WindowInspector.views=new ArrayList<>(List.of(foreign));bar.hideFor(one,()->{});bar.runAfterHiddenFrame(one,()->started[0]++);check(started[0]==4,"no attached status window requires no invented bitmap or animation");bar.restore();
  WindowInspector.views=new ArrayList<>(List.of(view));nativeState(0,1,0);bar.hideFor(one,()->{});ValueAnimator.latest().end();nativeState(0,1,2);int animators=ValueAnimator.all.size();bar.finish(one);
  check(view.alpha==0&&ValueAnimator.all.size()==animators&&!bar.owns(one),"immersive main must not fade the hidden native bar back into its hide animation");
  check(handler.delayed.isEmpty(),"native hidden drawing does not retain a swap deadline or input cooldown");
  nativeState(2,1,0);nativeState(0,2,0);check(view.alpha==0,"other display and navigation bar visibility cannot reveal the main status bar");
  View nativeRebuilt=new View();nativeRebuilt.alpha=.41f;WindowInspector.views.add(nativeRebuilt);WindowInspector.notifyViews();check(nativeRebuilt.alpha==0,"a rebuilt root stays hidden during the native hide handoff");
  nativeState(0,1,0);for(var a:new ArrayList<>(ValueAnimator.all))if(!a.cancelled&&!a.ended)a.end();check(near(view.alpha,.63f)&&near(nativeRebuilt.alpha,.41f),"native status show restores exact OEM alpha for original and rebuilt roots");WindowInspector.views=new ArrayList<>(List.of(view));
  bar.hideFor(one,()->{});ValueAnimator.latest().end();bar.finish(one);ValueAnimator lateReveal=ValueAnimator.latest();lateReveal.step(.2f);nativeState(0,1,2);check(view.alpha==0,"native hide arriving during reveal immediately suppresses that stale reveal");lateReveal.end();check(view.alpha==0,"late cancelled reveal cannot expose a hidden native bar");
  bar.hideFor(two,()->{});nativeState(0,1,0);check(view.alpha==0,"native show during next swap cannot bypass its hidden frame ownership");bar.finish(two);ValueAnimator.latest().end();check(near(view.alpha,.63f),"replacement swap preserves original alpha across native-hidden drawing");
  bar.hideFor(one,()->{});ValueAnimator.latest().end();nativeState(0,1,2);bar.finish(one);bar.restore();check(near(view.alpha,.63f),"exit restores a native-hidden deferred alpha immediately");nativeState(0,1,0);check(near(view.alpha,.63f),"late native show after exit leaves the restored bar unchanged");
  bar.hideFor(one,()->{});ValueAnimator.latest().end();nativeState(0,1,2);for(var timeout:new ArrayList<>(handler.delayed))timeout.run();check(!bar.owns(one)&&view.alpha==0,"watchdog ends a timed out swap while native drawing stays hidden");nativeState(0,1,0);ValueAnimator.latest().end();check(near(view.alpha,.63f),"native show must restore alpha even when the lease ended through watchdog cleanup");
  check(WindowInspector.listeners.isEmpty()&&handler.delayed.isEmpty()&&errors.isEmpty(),"all listeners and watchdogs released without errors");
  View island=new View();island.params.type=2009;island.params.title="DynamicIslandWindow";island.alpha=.72f;
  View wrongIsland=new View();wrongIsland.params.type=2009;wrongIsland.params.title="OtherWindow";View distantIsland=new View();distantIsland.params.type=2009;distantIsland.params.title="DynamicIslandWindow";distantIsland.display.id=2;
  WindowInspector.views=new ArrayList<>(List.of(view,island,wrongIsland,distantIsland));int[]overlayStarted={0};
  Center center=new Center();state("nativeControlCenter",new java.lang.ref.WeakReference<Object>(center));
  bar.hideFor(one,()->{});endAll();bar.runAfterHiddenFrame(one,()->overlayStarted[0]++);
  check(view.alpha==0&&island.alpha==0,"bar and real island hidden before reparent");check(near(wrongIsland.alpha,.63f)&&near(distantIsland.alpha,.63f),"exact island title/type/default-display scope");
  view.observer.commit();view.pulse();check(overlayStarted[0]==0,"status hidden frame alone cannot admit visible island");
  island.observer.commit();island.pulse();check(overlayStarted[0]==0&&center.collapses==1,"island hidden frame still waits for real native collapse");
  center.e.expansion=0;panelChanged();check(overlayStarted[0]==0,"zero expansion with remaining blur does not admit");
  center.e.blur=0;panelChanged();check(overlayStarted[0]==0,"remaining visible panel does not admit");
  center.e.visible=false;panelChanged();panelChanged();check(overlayStarted[0]==1,"fully collapsed native panel admits once after both overlays committed");
  bar.finish(one);endAll();check(center.expands==0&&!center.expanded&&near(view.alpha,.63f)&&near(island.alpha,.72f),"native panel stays collapsed while status drawing and island restore on finish");
  state("nativeControlCenter",new java.lang.ref.WeakReference<Object>(null));nativeState(0,1,2);
  bar.hideFor(one,()->{});endAll();bar.finish(one);endAll();check(island.alpha==.72f&&view.alpha==0,"fullscreen status-bar policy cannot strand an independent island");nativeState(0,1,0);endAll();
  WindowInspector.views=new ArrayList<>(List.of(island));island.shown=false;bar.hideFor(one,()->{});bar.runAfterHiddenFrame(one,()->overlayStarted[0]++);
  check(island.alpha==0&&island.observer.pending==null&&overlayStarted[0]==2,"non-drawing island hides immediately and needs no impossible frame commit");
  island.shown=true;WindowInspector.notifyViews();check(island.alpha==0,"island becoming visible during swap remains hidden");bar.finish(one);endAll();
  center=new Center();state("nativeControlCenter",new java.lang.ref.WeakReference<Object>(center));WindowInspector.views=new ArrayList<>(List.of(view,island));
  bar.hideFor(one,()->{});endAll();bar.runAfterHiddenFrame(one,()->overlayStarted[0]++);view.observer.commit();island.observer.commit();view.pulse();island.pulse();
  bar.restore();center.e.expansion=0;center.e.blur=0;center.e.visible=false;panelChanged();check(center.expands==0&&overlayStarted[0]==2&&island.alpha==.72f,"lock/exit restores drawing but never reopens native panel or starts late swap");
  center=new Center();state("nativeControlCenter",new java.lang.ref.WeakReference<Object>(center));bar.hideFor(one,()->{});endAll();for(var timeout:new ArrayList<>(handler.delayed))timeout.run();endAll();
  check(!bar.owns(one)&&center.expands==0&&near(island.alpha,.72f),"watchdog leaves native panel collapsed and restores island even when expiry callback does nothing");
  state("nativeControlCenter",new java.lang.ref.WeakReference<Object>(null));ShadeContext shade=new ShadeContext();state("nativeShadeContext",new java.lang.ref.WeakReference<Object>(shade));state("nativePanelExpanded",true);
  bar.hideFor(one,()->{});endAll();bar.runAfterHiddenFrame(one,()->overlayStarted[0]++);view.observer.commit();island.observer.commit();view.pulse();island.pulse();
  check(shade.service.collapses==1&&overlayStarted[0]==2,"native notification panel also collapses before swap");state("nativePanelExpanded",false);panelChanged();check(overlayStarted[0]==3,"native shade collapse callback admits");bar.finish(one);endAll();
  check(shade.service.expands==0,"notification shade stays collapsed after swap too");state("nativeShadeContext",new java.lang.ref.WeakReference<Object>(null));
  legacyCenter(bar,view);
  miui14Center();
  check(WindowInspector.listeners.isEmpty()&&handler.delayed.isEmpty()&&errors.isEmpty(),"overlay/native panel paths leave no listeners timers or errors");
  nonImmersiveTransientNativeDuringFadeIn(bar);
  explicitPolicyReleasesDeferred(bar);
  staleImmersivePolicyCleared(bar);
  trueImmersiveStaysHiddenUntilNativeShown(bar);
  policyBecomingImmersiveReDefers(bar);
  cleanBar(bar);
  check(WindowInspector.listeners.isEmpty()&&handler.delayed.isEmpty()&&errors.isEmpty(),"native policy regressions leave no listeners timers or errors");
  System.out.println("actual live status fade checks="+checks+" passed");
 }
}'''
}
paths = []
for name, body in files.items():
    p = out / name
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(body, encoding='utf8')
    paths.append(str(p))
jdk = Path(os.environ["MISTEP_JAVA_BIN"])
subprocess.run([str(jdk / 'javac.exe'), '-encoding', 'UTF-8', '--release', '17', '-d', str(out),
                str(src / 'WindowRootsCompat.java'),str(src / 'MiStepStatusBar.java'), str(src / 'StatusBarMessages.java'), str(src / 'SwapStatusBarLease.java'), str(src / 'SwapPanelLease.java'), *paths], check=True)
subprocess.run([str(jdk / 'java.exe'), '-cp', str(out), 'com.jiusis.mistep.StatusFadeRegression'], check=True)
