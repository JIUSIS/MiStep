import os
"""Execute actual Host entry/exit methods with real-surface and deterministic animator doubles."""
from pathlib import Path
import subprocess
import sys
root=Path(__file__).resolve().parents[2]; src=root/'module/src/main/java/com/jiusis/mistep'
out=Path(sys.argv[1]);out.mkdir(parents=True,exist_ok=True)
host=(src/'MiStepHost.java').read_text(encoding='utf-8-sig')
def member(signature):
 a=host.index(signature);b=host.index('{',a);d=1;i=b+1
 while d:
  if host[i]=='{':d+=1
  elif host[i]=='}':d-=1
  i+=1
 return host[a:i]
methods='\n'.join(member(s) for s in ['    private static final class LiveSwapVisualLease', '    private void beginWorkspaceEntry(', '    private void awaitWorkspaceFrame(', '    private void finishRetainedResumeCheck(', '    private void hideReturningTaskSurface(', '    private boolean retainedResumeStaging(', '    private void setWorkspaceAlpha(', '    private static boolean shouldCacheTopCubeLayer(', '    private Object safeLiveHostRootSurface(', '    private static void applySideSurfaceLayer(', '    private void resetWorkspaceCubeVisuals(', '    private android.graphics.RectF workspaceMainHole(', '    private void updateWorkspaceBacking(', '    private void updateWorkspaceBackdropVisibility(', '    private void playWorkspaceFade(', '    private void suspendSession(', '    private void finishPendingSuspend(', '    private boolean ownsCellPresentation(', '    private boolean cellPresentationVisible(', '    private void updateCellSurfaceVisibility('])
files={
'android/animation/Animator.java':'package android.animation;public class Animator {}',
'android/animation/AnimatorListenerAdapter.java':'package android.animation;public class AnimatorListenerAdapter {public void onAnimationEnd(Animator a){}}',
'android/animation/ValueAnimator.java':r'''package android.animation;
import java.util.*;import java.util.function.*;public class ValueAnimator extends Animator {
 float from,to,value;List<Consumer<ValueAnimator>>updates=new ArrayList<>();List<AnimatorListenerAdapter>listeners=new ArrayList<>();
 public static ValueAnimator ofFloat(float...f){ValueAnimator v=new ValueAnimator();v.from=f[0];v.to=f[1];v.value=v.from;return v;}
 public long delay;public void setStartDelay(long d){delay=d;}public void setCurrentPlayTime(long t){tick(t/300f);}public void setDuration(long d){}public void setInterpolator(Object i){}public void addUpdateListener(Consumer<ValueAnimator>u){updates.add(u);}public void addListener(AnimatorListenerAdapter l){listeners.add(l);}
 public Object getAnimatedValue(){return value;}public void tick(float p){value=from+(to-from)*p;for(var u:updates)u.accept(this);}public void start(){tick(0f);}
 public void cancel(){for(var l:listeners)l.onAnimationEnd(this);}public void end(){tick(1f);for(var l:listeners)l.onAnimationEnd(this);}
}''',
'android/view/animation/PathInterpolator.java':'package android.view.animation;public class PathInterpolator {public PathInterpolator(float a,float b,float c,float d){}}',
'android/view/animation/LinearInterpolator.java':'package android.view.animation;public class LinearInterpolator {}',
'android/graphics/Rect.java':'package android.graphics;public class Rect {public int left,top,right,bottom;public Rect(){}public Rect(int a,int b,int c,int d){left=a;top=b;right=c;bottom=d;}public void set(int a,int b,int c,int d){left=a;top=b;right=c;bottom=d;}}',
'android/graphics/RectF.java':'package android.graphics;public class RectF {public float left,top,right,bottom;public RectF(float a,float b,float c,float d){left=a;top=b;right=c;bottom=d;}}',
'android/graphics/Matrix.java':r'''package android.graphics;
import java.util.*;public class Matrix {public float[] lastDst;public Matrix(){}public Matrix(Matrix src){if(src!=null&&src.lastDst!=null)lastDst=Arrays.copyOf(src.lastDst,src.lastDst.length);}public void reset(){lastDst=null;}public boolean setPolyToPoly(float[] src,int sIdx,float[] dst,int dIdx,int count){if(count!=4||dst==null||dst.length<dIdx+8)return false;lastDst=Arrays.copyOfRange(dst,dIdx,dIdx+8);return true;}}''',
'android/view/SurfaceControl.java':r'''package android.view;
import java.util.*;public class SurfaceControl {public boolean valid=true,visible=true;public float alpha=1,sx=1,sy=1,x=0,y=0;public int layer=-2;public Object relativeParent;public boolean isValid(){return valid;}
 public static class Transaction {List<Runnable>ops=new ArrayList<>();
  public Transaction setAlpha(Object o,float a){ops.add(()->((SurfaceControl)o).alpha=a);return this;}
  public Transaction setLayer(Object o,int z){ops.add(()->{SurfaceControl s=(SurfaceControl)o;s.layer=z;s.relativeParent=null;});return this;}
  public Transaction setRelativeLayer(Object o,Object rel,int z){ops.add(()->{SurfaceControl s=(SurfaceControl)o;s.layer=z;s.relativeParent=rel;});return this;}
  public Transaction setMatrix(Object o,float dsdx,float dtdx,float dtdy,float dsdy){ops.add(()->{SurfaceControl s=(SurfaceControl)o;s.sx=dsdx;s.sy=dsdy;});return this;}
  public Transaction setPosition(Object o,float px,float py){ops.add(()->{SurfaceControl s=(SurfaceControl)o;s.x=px;s.y=py;});return this;}
  public Transaction show(Object o){ops.add(()->((SurfaceControl)o).visible=true);return this;}
  public Transaction hide(Object o){ops.add(()->((SurfaceControl)o).visible=false);return this;}
  public void apply(){ops.forEach(Runnable::run);}public void close(){}}
}''',
'com/jiusis/mistep/LiquidGlassSpec.java':'package com.jiusis.mistep;final class LiquidGlassSpec {static final int TIER_SOLID=0,TIER_SHADER=1,TIER_BLUR=2,TIER_NATIVE=3;}',
'com/jiusis/mistep/MiStepLiquidGlass.java':'package com.jiusis.mistep;final class MiStepLiquidGlass {static int currentTier=LiquidGlassSpec.TIER_BLUR;static int tier(){return currentTier;}static void warmup(){}}',
'de/robv/android/xposed/XposedHelpers.java':r'''package de.robv.android.xposed;
public class XposedHelpers {public static Object callMethod(Object o,String n,Object...a){try{for(var m:o.getClass().getMethods())if(m.getName().equals(n)&&m.getParameterCount()==a.length)return m.invoke(o,a);throw new NoSuchMethodException(n);}catch(Exception e){throw new IllegalStateException(e);}}}''',
'com/jiusis/mistep/WorkspaceRegression.java':r'''package com.jiusis.mistep;
import java.util.*;import android.graphics.Rect;import android.view.SurfaceControl;import de.robv.android.xposed.XposedHelpers;
public class WorkspaceRegression {
 static class SideDismiss {boolean isTracking(){return false;}void settle(boolean b){}}
 static class ContentDrag {int closes;void close(){closes++;}}
 ContentDrag contentDrag=new ContentDrag();
 ContentDrag portalSource=new ContentDrag();
 SideDismiss sideDismiss;
 static int checks;static void check(boolean b,String m){checks++;if(!b)throw new AssertionError(m);}
 static class Drawable {int alpha=255;void setAlpha(int a){alpha=a;}}
 static class WallpaperCropDrawable extends Drawable {android.graphics.RectF hole;void setMainHole(android.graphics.RectF r){hole=r;}}
 static class View {static final int VISIBLE=0,GONE=8,LAYER_TYPE_NONE=0,LAYER_TYPE_HARDWARE=2;float alpha=1,scaleX=1,scaleY=1,pivotX,pivotY,x,y,translationX,translationY;int left,top,width=1080,height=622,layerType;int pickerCloses;android.graphics.Matrix animationMatrix;Rect clipBounds;Drawable background=new WallpaperCropDrawable();
  Drawable getBackground(){return background;}float getAlpha(){return alpha;}int getVisibility(){return VISIBLE;}int getLeft(){return left;}int getTop(){return top;}int getWidth(){return width;}int getHeight(){return height;}
  void setAlpha(float v){alpha=v;}void setAnimationMatrix(android.graphics.Matrix m){animationMatrix=m;}void setLayerType(int t,Object p){layerType=t;}
  void setPivotX(float v){pivotX=v;}void setPivotY(float v){pivotY=v;}void setScaleX(float v){scaleX=v;}void setScaleY(float v){scaleY=v;}
  void setX(float v){x=v;translationX=v-left;}void setY(float v){y=v;translationY=v-top;}
  void setTranslationX(float v){translationX=v;x=left+v;}void setTranslationY(float v){translationY=v;y=top+v;}
  void setClipBounds(Rect r){clipBounds=r==null?null:new Rect(r.left,r.top,r.right,r.bottom);}
  int invalidates;void invalidate(){invalidates++;}
  void closeQuickAppPicker(){pickerCloses++;}}
 static class Observer {Runnable frame;void registerFrameCommitCallback(Runnable r){frame=r;}}
 static class FrameLayout extends View {Observer observer=new Observer();boolean attached=true,hardware=true;
  boolean isAttachedToWindow(){return attached;}boolean isHardwareAccelerated(){return hardware;}Observer getViewTreeObserver(){return observer;}void draw(){Runnable r=observer.frame;observer.frame=null;if(r!=null)r.run();}}
 static class Queue {List<Runnable>q=new ArrayList<>();void post(Runnable r){q.add(r);}void postDelayed(Runnable r,long d){q.add(r);}void flush(){while(!q.isEmpty())q.remove(0).run();}}
 static class Controller {SurfaceControl surface=new SurfaceControl();Object token=new Object();}
  void cancelAllSideLaunchPops(){}
 void cancelSideLaunchPop(Slot slot,boolean restoreSurface){}
 void beginSideLaunchPopBackdrop(Slot slot){}
void releaseSideScrollCancelled(){}
static class Slot {boolean launchPopPending;boolean launchPopDeferCompact;long launchPopGeneration;Object launchPopAnimator;float launchPopFactor=1f;float launchPopAlpha=1f;Object launchPopBackdrop;Object launchPopLease;int index=1,sideRow=-1;int taskId=1;Object taskToken;boolean occupied=true,parked,promoting,launching,frozen,sidePrepared;int[] rect={813,622,1080,1231};Object sideViewportParent,sideViewportSurface;Controller controller=new Controller();View hint=new View(),view=new View();Slot(){taskToken=controller.token;}}
 static class Bitmap {void recycle(){}}
 static class StatusBar {void restore(){}}
 static class Clipboard {void close(){}}static class MiStepClipboard {static Clipboard get(Object c){return new Clipboard();}}
 static class MiStepCropPanel {static int dismissals;static void dismiss(){dismissals++;}}
 static class SystemClock {static long uptimeMillis(){return 10000;}}
 static class Promotion {boolean nativeSwap,externalLaunch,cancelled;}
 static final int ACTIVE=1,RESUMING=2,SUSPENDING=3,SUSPENDED=4,SLOT_COUNT=4,CELL_SLOT_COUNT=4,SLOT_MAIN=0,SLOT_TOP=4;static final long ZOOM_ANIM_MS=300;
 FrameLayout root=new FrameLayout(),topLiveClip=new FrameLayout();View topBar=new View(),tabletTools=new View(),topStripBacking=new View(),mainGapBacking=new View(),topTaskPane=new View();boolean topFace,taskCellsCovered;Roll topRoll;View[]sideBackingViews={null,new View(),new View(),new View()};Slot[]slots={new Slot(),new Slot(),new Slot(),new Slot()};
 boolean sideArmed,sideCaptured,sideScrolling;Object sideScrollAnimator;
 boolean isSideMotionRunning(){return sideScrollAnimator!=null;}
 void finishSideScroll(){sideCaptured=false;sideScrollAnimator=null;}
 final List<Slot> sideOrder=new ArrayList<>();
 int sideLayouts;
 void layoutSideViewport(boolean all){
  check(all&&zoomWrites==0,"restore the real side viewport before starting the zoom");
  sideLayouts++;
 }
 boolean presentsSlot(Slot s){return true;}
 static class Roll{boolean rolling(){return false;}boolean showingTask(){return false;}}
 static class CellMotion{void finish(){}}
 Queue main=new Queue();Object ctx=new Object();CellMotion cellMotion;StatusBar statusBar=new StatusBar();Promotion promotion;Bitmap mainBackdrop,wallpaperBackdrop=new Bitmap();
  final GhostHold gestureHold=new GhostHold();
static final class GhostHold { void clear(){} }
boolean screenOn=true,zoomed=true,suspendRequested,landscapeSuspended,resumeAfterTabletResize,transferBusy,workspaceEntering,keyguardLocked;int scene=ACTIVE,zoomWrites,parks,returns,ready;long sceneEpoch=1,workspaceGeneration,zoomAnimUntil;String pendingSuspendReason;
 static class Layout {boolean tabletLandscape;boolean mainOnRight;float mainScale=.7471545f;int mainOffsetX,mainOffsetY=622,topStrip=622,mainWidth=807,sideWidth=273;}
 static class DeviceProfile {static boolean tablet;static boolean isTablet(Object c){return tablet;}}
 Layout layout=new Layout();int screenW=1080,screenH=2460;long workspaceZoomStart=10032;
 FrameLayout sideInputViewport=new FrameLayout();
 int sideInputClipResets;
 void updateSideInputViewportBounds(){sideInputClipResets++;sideInputViewport.setClipBounds(new Rect(layout.mainWidth,layout.topStrip,screenW,screenH));}
 boolean workspaceAnimatingEnter=true,workspaceCubeApplied,workspaceTopLayerHeld,workspaceCubeTopSettled,workspaceCubeSideHidden,workspaceSideBackingMoved,workspaceTopClipApplied;
 static java.lang.reflect.Constructor<?> sSurfaceTxCtor;
 final float[] workspaceTopSrc=new float[8],workspaceTopQuad=new float[8],workspaceSideTransform=new float[4],workspaceSlotOrigin=new float[2];
 final int[] workspaceSideClip=new int[4];
 final Rect workspaceSideClipRect=new Rect(),workspaceTopClipRect=new Rect();
 final android.graphics.Matrix workspaceTopMatrix=new android.graphics.Matrix();
 SurfaceControl hostRootSurface=new SurfaceControl();
 Object liveHostRootSurface(){return hostRootSurface;}
 Object workspaceBackdrop;int backdropAcquires;void prepareWorkspaceBackdrop(long g,int attempt,Runnable ready){backdropAcquires++;ready.run();}
 android.animation.ValueAnimator workspaceAnimator;float workspaceAlpha=1f;
 void writeZoomAnimated(boolean on){zoomWrites++;}void writeZoom(boolean on){zoomWrites++;}void setZoomState(boolean on){zoomed=on;}void scheduleMainCropClear(long d){}void publishDesktopSideTasks(){}
 void resetTopForSuspend(){}
 boolean retentionAllowed,retainedOnExit;long retainedExitSourceEpoch=-1;int retainedHides;
 boolean retainedForLock;int keyguardResumeIndex;Runnable pendingReveal;SurfaceControl sideViewport;
 void confirmRetainedResume(long epoch,int attempt,boolean restored,Runnable reveal){
  check(epoch==sceneEpoch&&zoomWrites==0,"retained group checked before zoom");pendingReveal=reveal;
 }
 boolean canRetainBoundTasks(){return retentionAllowed;}
 void finishRetainedSuspend(long epoch){retainedHides++;}
 void closeSwapPreview(){}void closeCellMovePreview(){}void restoreCarrierToMain(){}void hideIme(){}void log(String s){}void cancelMainSideSwitch(){}
 void failPromotion(Promotion p,String s){if(p==promotion&&p.externalLaunch){p.cancelled=true;promotion=null;main.post(this::finishPendingSuspend);}}
 boolean keepsTop;
 void returnUnboundOwnedCandidates(long epoch,Runnable r){returns++;r.run();}
 void parkNext(int i,boolean keepTop){parks++;keepsTop=keepTop;}
 Object getSurfaceField(Object o,String n){return o==null?null:((Controller)o).surface;}
 boolean controllerOwns(Slot s,int id,Object token){return s.taskId==id&&s.controller.token==token;}
 void closeSurfaceObject(Object t,String n){if(t!=null)((SurfaceControl.Transaction)t).close();}
 __METHODS__
 public static void main(String[]args){
  var external=new WorkspaceRegression();Promotion handoff=new Promotion();handoff.externalLaunch=true;
  external.promotion=handoff;external.screenOn=false;external.suspendSession("screen-lock");external.main.flush();
  check(handoff.cancelled&&external.promotion==null&&!external.suspendRequested
         &&external.scene==SUSPENDING&&external.parks==1,"screen lock ends external promotion and returns real tasks");
  var kept=new WorkspaceRegression();kept.retentionAllowed=true;kept.suspendSession("exit");
  check(kept.contentDrag.closes==1,"suspending invalidates the drag destination");
  check(kept.portalSource.closes==1,"suspending clears the portal source");
  check(kept.retainedHides==0&&kept.returns==0,"retained task hiding waits for real exit fade");
  kept.workspaceAnimator.end();check(kept.retainedHides==1&&kept.returns==0&&kept.parks==0,"normal exit retains bindings without native handback");
  kept=new WorkspaceRegression();kept.retentionAllowed=true;kept.suspendSession("homekey");kept.workspaceAnimator.end();
  check(kept.retainedHides==1&&kept.returns==0,"ordinary Home exit retains live binding");
  DeviceProfile.tablet=true;
  var rotated=new WorkspaceRegression();rotated.retentionAllowed=true;
  rotated.suspendSession("display-layout-change");rotated.workspaceAnimator.end();
  check(rotated.retainedHides==0&&rotated.returns==1&&rotated.parks==1
      &&rotated.keepsTop&&rotated.resumeAfterTabletResize,"active tablet resize uses safe handback with TOP restore");
  rotated.suspendSession("screen-lock");
  check(!rotated.resumeAfterTabletResize,"locking during tablet handback cancels reopening");
  DeviceProfile.tablet=false;
  kept=new WorkspaceRegression();kept.retentionAllowed=true;kept.suspendSession("screen-lock");kept.workspaceAnimator.end();
  check(kept.retainedHides==0&&kept.returns==1,"screen lock keeps its separate lifecycle");
  kept=new WorkspaceRegression();kept.retentionAllowed=true;kept.slots[1].launching=true;kept.suspendSession("exit");
  check(kept.suspendRequested&&"exit".equals(kept.pendingSuspendReason),"exit reason survives an in-flight app collection");
  kept.slots[1].launching=false;kept.finishPendingSuspend();kept.workspaceAnimator.end();
  check(kept.retainedHides==1&&kept.returns==0,"settled collection exits into retained live bindings");
  var h=new WorkspaceRegression();h.beginWorkspaceEntry(()->h.ready++);
  check(h.backdropAcquires==0,"native backdrop acquisition must wait for the first committed Host frame");
  check(h.workspaceAlpha==0&&h.topBar.alpha==0&&h.mainGapBacking.alpha==0&&h.slots[1].controller.surface.alpha==0,"entry hides controls, gap background and actual task parents before first buffer");
  check(h.tabletTools.alpha==0,"permanent tablet title is hidden before the first workspace frame");
  check(h.zoomWrites==0&&h.root.observer.frame!=null,"main zoom waits for committed Host buffer");h.root.draw();h.main.flush();
  check(h.backdropAcquires==1,"one native backdrop acquisition follows committed visibility");
  check(h.zoomWrites==1&&h.workspaceAnimator!=null,"one real main zoom starts after frame");
  h.workspaceAnimator.tick(.35f);
  check(h.workspaceAlpha==.35f&&h.topBar.animationMatrix!=null&&h.slots[2].controller.surface.alpha==0f,"beat 1 flips topBar while side door waits");
  h.workspaceAnimator.tick(.75f);
  check(h.workspaceAlpha==.75f&&h.topBar.animationMatrix==null&&h.slots[2].controller.surface.alpha==1f
      &&h.slots[2].controller.surface.layer==1&&h.slots[2].controller.surface.sx<1f,"beat 2 settles topBar and swings real side door out");
  h.workspaceAnimator.end();
  check(h.topBar.animationMatrix==null&&h.slots[2].controller.surface.layer==-2
      &&h.slots[2].controller.surface.sx==1f&&h.slots[2].controller.surface.sy==1f
      &&h.slots[2].hint.scaleX==1f&&h.slots[2].hint.scaleY==1f,"portrait entry settles all cube transforms cleanly");
  check(h.tabletTools.alpha==1,"permanent tablet title reaches full opacity with the real workspace");
  check(h.workspaceAlpha==1&&h.ready==1,"entry continuation follows end frame");
  h=new WorkspaceRegression();h.beginWorkspaceEntry(null);h.scene=SUSPENDING;h.root.draw();h.main.flush();check(h.zoomWrites==0,"stale entry cannot shrink a closing workspace");
  h=new WorkspaceRegression();h.beginWorkspaceEntry(null);h.keyguardLocked=true;h.root.draw();h.main.flush();check(h.zoomWrites==0,"late entry frame cannot magnify keyguard");
  h=new WorkspaceRegression();h.wallpaperBackdrop=null;h.beginWorkspaceEntry(null);check(h.root.observer.frame==null&&!h.main.q.isEmpty(),"entry waits for wallpaper instead of showing a black surround");h.wallpaperBackdrop=new Bitmap();h.main.flush();check(h.root.observer.frame!=null,"wallpaper readiness schedules real frame gate");
  h=new WorkspaceRegression();int cropDismissals=MiStepCropPanel.dismissals;
  h.suspendSession("test");check(h.scene==SUSPENDING&&h.zoomWrites==1&&h.returns==0,"exit does not hand tasks back during real zoom");
  check(MiStepCropPanel.dismissals==cropDismissals+1,"exit dismisses crop before waiting for task return");
  check(h.topBar.pickerCloses==1,"exit closes the shortcut editor before task handback");
  Object owner=h.slots[1].taskToken;h.workspaceAnimator.tick(.25f);check(h.slots[1].controller.surface.alpha>0f&&h.slots[1].controller.surface.sx<1f&&h.slots[1].controller.surface.layer==1&&h.topBar.animationMatrix==null&&h.slots[1].taskToken==owner,"exit reverses side door first on real content without changing owner");
  check(h.tabletTools.alpha==.75f,"permanent tablet title follows exit timeline");
  h.workspaceAnimator.end();check(h.returns==1&&h.parks==1&&h.workspaceAlpha==0&&h.slots[1].controller.surface.layer==-2&&h.topBar.animationMatrix==null,"task handback starts only after exit cube settles");
  check(h.tabletTools.alpha==0,"permanent tablet title is fully hidden before task handback");
  h=new WorkspaceRegression();h.playWorkspaceFade(true,0,()->{throw new AssertionError("stale entry completed");});var old=h.workspaceAnimator;old.tick(.4f);h.workspaceGeneration++;h.playWorkspaceFade(false,1,null);float beforeLate=h.workspaceAlpha;old.tick(.8f);old.end();check(h.workspaceAlpha==beforeLate,"cancelled animator cannot alter new exit");
  h.slots[1].occupied=false;h.updateCellSurfaceVisibility(h.slots[1]);check(!h.slots[1].controller.surface.visible,"empty TaskView cannot leave its old resize background visible");
  h.slots[1].occupied=true;h.updateCellSurfaceVisibility(h.slots[1]);check(h.slots[1].controller.surface.visible,"same live binding reveals the actual container");
  h.slots[1].occupied=false;h.updateCellSurfaceVisibility(h.slots[1]);h.setWorkspaceAlpha(.6f);
  check(h.slots[1].view.alpha==0&&h.slots[1].controller.surface.alpha==0,"workspace fade cannot resurrect an empty native resize board");
  h.slots[1].occupied=true;h.updateCellSurfaceVisibility(h.slots[1]);
  h.slots[1].promoting=true;h.slots[1].occupied=false;h.updateCellSurfaceVisibility(h.slots[1]);check(h.slots[1].controller.surface.visible,"Shell owns container visibility during a role transition");
  h.slots[1].controller.surface.alpha=.37f;h.setWorkspaceAlpha(.2f);
  check(h.slots[1].controller.surface.alpha==.37f,"workspace fade respects Shell presentation ownership during handoff");
  h=new WorkspaceRegression();h.taskCellsCovered=true;h.setWorkspaceAlpha(.8f);
  check(h.slots[1].controller.surface.alpha==0&&h.slots[1].hint.alpha==0,"workspace callback cannot expose covered cells or plus hints");
  h=new WorkspaceRegression();h.scene=RESUMING;h.sideOrder.add(h.slots[1]);h.beginWorkspaceEntry(null);
  check(h.sideLayouts==0,"wait for the newly visible Host surface");
  h.root.draw();h.main.flush();
  check(h.sideLayouts==1&&h.zoomWrites==1,"retained entry reconnects its viewport before zoom");
  h=new WorkspaceRegression();h.scene=RESUMING;h.retainedOnExit=true;h.sideOrder.add(h.slots[1]);
  h.sideViewport=new SurfaceControl();
  h.beginWorkspaceEntry(null);h.root.draw();h.main.flush();
  check(h.sideLayouts==1&&h.zoomWrites==0&&h.pendingReveal!=null,"retained entry waits for the visible task group");
  var renewed=new SurfaceControl();h.slots[2].controller.surface=renewed;
  h.hideReturningTaskSurface(renewed);
  check(renewed.alpha==0,"a recreated task parent stays transparent during staging");
  h.finishRetainedResumeCheck(h.sceneEpoch,0,true,"hidden",h.pendingReveal);h.main.flush();
  check(h.zoomWrites==0&&h.workspaceAlpha==0&&h.sideViewport.alpha==0,"an incomplete group cannot start zoom or expose the viewport");
  h.finishRetainedResumeCheck(h.sceneEpoch,1,true,null,h.pendingReveal);
  check(h.zoomWrites==1&&h.workspaceAnimator!=null,"confirmed retained group starts one workspace animation");
  h.workspaceAnimator.tick(.75f);
  check(h.slots[1].controller.surface.alpha==1f&&renewed.alpha==1f&&h.sideViewport.alpha==1f&&h.sideViewport.layer==1,"retained parents swing together during beat 2 reveal");
  h.workspaceAnimator.end();
  check(h.sideViewport.layer==-2&&h.sideViewport.sx==1f&&h.sideViewport.sy==1f,"settled retained viewport restores native sublayer and identity matrix");
  h=new WorkspaceRegression();h.scene=RESUMING;h.retainedOnExit=true;
  h.beginWorkspaceEntry(null);h.root.draw();h.main.flush();
  long staleEpoch=h.sceneEpoch;h.suspendSession("homekey");
  h.finishRetainedResumeCheck(staleEpoch,1,true,null,h.pendingReveal);
  check(h.scene==SUSPENDING&&h.zoomWrites==1,"late group readiness cannot restart zoom after Home");
  h=new WorkspaceRegression();h.scene=RESUMING;h.beginWorkspaceEntry(null);h.suspendSession("exit-before-first-frame");
  check(h.scene==SUSPENDING&&!h.workspaceEntering,"exit during pending resume frame cannot strand RESUMING");h.root.draw();h.main.flush();check(h.zoomWrites==1,"late entry frame cannot restart zoom after exit");h.workspaceAnimator.end();check(h.parks==1,"pending-entry exit returns tasks");
  h=new WorkspaceRegression();h.scene=RESUMING;h.beginWorkspaceEntry(null);h.screenOn=false;h.suspendSession("screen-lock");
  check(h.scene==SUSPENDING&&h.parks==1&&h.workspaceAnimator==null,"screen lock restores immediately without waiting for hidden display frames");h.root.draw();h.main.flush();check(h.zoomWrites==1&&!h.zoomed,"late unlocked entry never re-enables zoom");
  h=new WorkspaceRegression();h.tabletTools=null;h.beginWorkspaceEntry(null);
  check(h.workspaceAlpha==0,"portrait workspace remains valid without a permanent tablet title");
  for(boolean mainRight:new boolean[]{false,true}) {
   h=new WorkspaceRegression();h.screenW=3048;h.screenH=2032;h.layout.mainScale=.7017717f;h.layout.mainOffsetY=606;h.layout.topStrip=606;h.layout.tabletLandscape=true;h.layout.mainOffsetX=mainRight?909:0;
   h.playWorkspaceFade(false,0,null);check(h.workspaceAnimator.delay==32,"Host shares the published monotonic start");
   for(float p:new float[]{0f,.25f,.5f,.75f,1f}) {
    h.setWorkspaceAlpha(p);var hole=((WallpaperCropDrawable)h.topStripBacking.background).hole;
    check(h.topStripBacking.alpha==1&&h.mainGapBacking.alpha==1,"wallpaper stays opaque outside moving main");
    check(Math.abs(hole.left-h.layout.mainOffsetX*p)<.01&&Math.abs(hole.top-606*p)<.01,"hole follows actual main offset");
    check(Math.abs(hole.right-hole.left-3048*(1+(.7017717f-1)*p))<.01,"hole uses the same main scale");
    check(h.slots[1].controller.surface.alpha==p&&((WallpaperCropDrawable)h.slots[1].hint.background).hole!=null,"real task fade and wallpaper exclusion coexist");
   }
   h.workspaceBackdrop=new Object();h.setWorkspaceAlpha(.5f);
   check(h.topStripBacking.alpha==1&&h.mainGapBacking.alpha==1,"cutout wallpaper remains opaque while the native buffer reaches its first composition");
   check(h.slots[1].hint.background.alpha==255&&h.slots[1].controller.surface.alpha==.5f,"hint wallpaper stays opaque while the actual task remains live");
   h.setWorkspaceAlpha(1f);check(h.slots[1].hint.background.alpha==255,"settled hint wallpaper restores opacity");
   h.setWorkspaceAlpha(.5f);h.workspaceBackdrop=null;h.setWorkspaceAlpha(.5f);
   check(h.slots[1].hint.background.alpha==255,"failed or released native wallpaper restores original hint background");
   h.layout.tabletLandscape=false;h.workspaceAnimatingEnter=true;h.setWorkspaceAlpha(.35f);
   check(((WallpaperCropDrawable)h.topStripBacking.background).hole!=null&&h.topStripBacking.alpha==1f&&h.topBar.animationMatrix!=null,"portrait beat 1 keeps cutout wallpaper and applies cube matrix");
   h.setWorkspaceAlpha(1f);
   check(((WallpaperCropDrawable)h.topStripBacking.background).hole==null&&h.topStripBacking.alpha==1f&&h.topBar.animationMatrix==null,"portrait steady state clears hole and cube matrix");
  }
  h=new WorkspaceRegression();h.screenW=3048;h.screenH=2032;h.layout.mainScale=.7017717f;h.layout.mainOffsetY=606;h.layout.topStrip=606;h.layout.tabletLandscape=true;h.wallpaperBackdrop=null;
  h.topStripBacking.background=new Drawable();h.mainGapBacking.background=new Drawable();
  for(View backing:h.sideBackingViews)if(backing!=null)backing.background=new Drawable();
  Object coldTask=h.slots[1].taskToken;h.beginWorkspaceEntry(null);
  check(h.topStripBacking.alpha==0&&h.mainGapBacking.alpha==0,"cold tablet entry hides uncut placeholder strip and gap");
  for(int i=1;i<CELL_SLOT_COUNT;i++)check(h.sideBackingViews[i].alpha==0,"cold tablet entry cannot expose white page placeholders slot="+i);
  check(h.zoomWrites==0&&h.root.observer.frame==null,"cold entry keeps the real main unscaled until wallpaper is ready");
  h.mainGapBacking=new View();h.mainGapBacking.background=new Drawable();h.updateWorkspaceBackdropVisibility();
  check(h.mainGapBacking.alpha==0,"an asynchronously created placeholder obeys the same cold-entry gate");
  h.wallpaperBackdrop=new Bitmap();h.topStripBacking.background=new WallpaperCropDrawable();h.mainGapBacking.background=new WallpaperCropDrawable();
  for(View backing:h.sideBackingViews)if(backing!=null)backing.background=new WallpaperCropDrawable();
  float coldSurfaceAlpha=h.slots[1].controller.surface.alpha;h.updateWorkspaceBackdropVisibility();
  check(h.topStripBacking.alpha==1&&h.mainGapBacking.alpha==1,"real cutout wallpaper becomes drawable after replacement");
  check(((WallpaperCropDrawable)h.topStripBacking.background).hole.right==3048&&((WallpaperCropDrawable)h.topStripBacking.background).hole.bottom==2032,"wallpaper replacement excludes the entire still-fullscreen main");
  check(h.slots[1].controller.surface.alpha==coldSurfaceAlpha&&h.slots[1].taskToken==coldTask,"asynchronous wallpaper replacement never changes live task visibility or identity");
  h.main.flush();check(h.root.observer.frame!=null&&h.zoomWrites==0,"wallpaper readiness still waits for a real Host frame");
  h.root.draw();h.main.flush();check(h.zoomWrites==1,"cold entry starts one zoom after the actual frame gate");
  for (boolean tablet : new boolean[]{false, true}) {
   h = new WorkspaceRegression();
   h.layout.tabletLandscape = tablet;
   View backing = h.sideBackingViews[2];
   View hint = h.slots[2].hint;
   LiveSwapVisualLease lease = new LiveSwapVisualLease(backing, hint);
   h.layout.mainOffsetX = 909;
   backing.background = new WallpaperCropDrawable();
   h.updateWorkspaceBackdropVisibility();
   check(backing.alpha == 0f && hint.alpha == 0f,
       "wallpaper refresh cannot cover the live backdrop while the empty hint is held");
   h.setWorkspaceAlpha(.75f);
   check(backing.alpha == 0f && hint.alpha == 0f,
       "workspace fade also keeps both held drawings hidden");
   check(h.sideBackingViews[3].alpha == 1f,
       "unheld cells keep cutout wallpaper opaque during active transition");
   lease.restore();
   check(backing.alpha == 1f && hint.alpha == (tablet ? .75f : 1f),
       "final release restores the latest requested alpha for both drawings");
  }
  // 额外验证中断复位：微叠段（u=0.58，两拍同时进行）调 resetWorkspaceCubeVisuals() 立即清矩阵与相对层序（防止 Android 17 SurfaceView 脱离 VRI-MiStepHost）。
  MiStepLiquidGlass.currentTier = LiquidGlassSpec.TIER_BLUR;
  h = new WorkspaceRegression();
  h.workspaceAnimatingEnter = true;
  h.sideViewport = new SurfaceControl();
  h.slots[1].sideViewportParent = h.sideViewport;
  h.slots[1].sideViewportSurface = h.slots[1].controller.surface;
  h.slots[2].controller.surface.relativeParent = h.hostRootSurface;
  h.setWorkspaceAlpha(.58f);
  check(h.workspaceCubeApplied && h.topBar.animationMatrix != null && h.sideViewport.layer == 1
      && h.slots[2].controller.surface.layer == 1
      && h.slots[2].controller.surface.relativeParent == h.hostRootSurface
      && h.slots[1].hint.scaleX < 1f,
      "both viewport-owned and direct side surfaces animate together while preserving host relative parent");
  h.resetWorkspaceCubeVisuals();
  check(!h.workspaceCubeApplied && !h.workspaceTopLayerHeld && !h.workspaceTopClipApplied
      && h.topBar.layerType == View.LAYER_TYPE_NONE && h.topStripBacking.clipBounds == null
      && h.topBar.animationMatrix == null && h.sideViewport.layer == -2
      && h.sideViewport.sx == 1f && h.sideViewport.sy == 1f
      && h.slots[2].controller.surface.layer == -2
      && h.slots[2].controller.surface.relativeParent == h.hostRootSurface
      && h.slots[2].controller.surface.x == 813f && h.slots[2].controller.surface.y == 622f
      && h.slots[1].hint.scaleX == 1f && h.slots[1].hint.scaleY == 1f,
      "forced reset restores cube matrices, hardware layer, clipBounds, viewport and Android 17 relative Z-order");
  // 验证手机竖屏有底层物理壁纸时（非原生档 TIER_BLUR）：第 1 拍 topBar 启用硬件层、topStripBacking 按 mainTop GPU 裁剪保持 alpha=1 供玻璃采样、空格子面板隐藏；第 2 拍释放并展开；端点彻底复位且保留相对父层。
  h = new WorkspaceRegression();
  h.workspaceBackdrop = new Object();
  h.workspaceAnimatingEnter = true;
  h.sideBackingViews[1].left = 807; h.sideBackingViews[1].top = 622;
  h.slots[1].controller.surface.relativeParent = h.hostRootSurface;
  h.setWorkspaceAlpha(.30f);
  check(h.topBar.layerType == View.LAYER_TYPE_HARDWARE && h.topBar.invalidates == 0
      && h.topLiveClip.invalidates == 1 && h.topStripBacking.alpha == 1f
      && h.topStripBacking.clipBounds != null && h.topStripBacking.clipBounds.bottom > 0
      && h.topStripBacking.clipBounds.bottom < h.layout.topStrip
      && h.sideBackingViews[1].alpha == 0f && ((WallpaperCropDrawable)h.sideBackingViews[1].background).hole == null,
      "beat 1 caches non-native topBar, GPU-clips bright topStripBacking to mainTop, and hides empty cell backing");
  h.setWorkspaceAlpha(.75f);
  check(h.topBar.layerType == View.LAYER_TYPE_HARDWARE && h.topBar.animationMatrix == null
      && h.topStripBacking.alpha == 1f && h.topStripBacking.clipBounds == null
      && h.sideBackingViews[1].alpha > 0f && h.sideBackingViews[1].scaleX < 1f
      && h.slots[1].controller.surface.relativeParent == h.hostRootSurface
      && ((WallpaperCropDrawable)h.sideBackingViews[1].background).hole == null,
      "beat 2 keeps the cached hardware layer until animation end, swings empty cell backing door out, keeps relative parent");
  h.setWorkspaceAlpha(1f);
  check(h.topBar.layerType == View.LAYER_TYPE_NONE && h.topStripBacking.clipBounds == null
      && h.sideBackingViews[1].scaleX == 1f && h.sideBackingViews[1].scaleY == 1f
      && h.sideBackingViews[1].translationX == 0f && h.sideBackingViews[1].translationY == 0f
      && h.sideBackingViews[1].alpha == 1f
      && h.slots[1].controller.surface.layer == -2
      && h.slots[1].controller.surface.relativeParent == h.hostRootSurface,
      "settled state restores empty cell backing transform and preserves VRI-MiStepHost relativeParent");
  // 验证 OS4 原生玻璃档（TIER_NATIVE）：第 1 拍禁止开启 LAYER_TYPE_HARDWARE（防止 setMiGlass 在 FBO 中灰黑），且 topStripBacking 保持明亮裁剪。
  MiStepLiquidGlass.currentTier = LiquidGlassSpec.TIER_NATIVE;
  h = new WorkspaceRegression();
  h.workspaceBackdrop = new Object();
  h.workspaceAnimatingEnter = true;
  h.setWorkspaceAlpha(.30f);
  check(h.topBar.layerType == View.LAYER_TYPE_NONE && !h.workspaceTopLayerHeld
      && h.topBar.animationMatrix != null && h.topStripBacking.alpha == 1f
      && h.topStripBacking.clipBounds != null && h.topStripBacking.clipBounds.bottom > 0,
      "OS4 TIER_NATIVE skips hardware layer FBO and keeps clipped bright topStripBacking for live setMiGlass");
  h.setWorkspaceAlpha(1f);
  check(h.topBar.layerType == View.LAYER_TYPE_NONE && h.topStripBacking.clipBounds == null
      && h.topStripBacking.alpha == 1f,
      "OS4 TIER_NATIVE settles cleanly without brightness snap");
  MiStepLiquidGlass.currentTier = LiquidGlassSpec.TIER_BLUR;
  System.out.println("actual workspace entry/exit/real-surface/late-frame checks="+checks+" passed");
 }
}'''.replace('__METHODS__',methods)
}
# Java closures in the fixture must capture an immutable owner, just as production does.
files['com/jiusis/mistep/TopControlsCreationRegression.java']=r'''package com.jiusis.mistep;
import java.util.function.Consumer;
public class TopControlsCreationRegression {
 static class View {float alpha=1f;boolean visible;void setAlpha(float a){alpha=a;}void setOnClickListener(Consumer<View> c){}void bringToFront(){}}
 static class FrameLayout extends View {float attachedAlpha=-1;View child;static class LayoutParams{LayoutParams(int w,int h){}}void addView(View v,LayoutParams p){child=v;attachedAlpha=v.alpha;}}
 static class MiStepTopTaskPane extends View {View hint;MiStepTopTaskPane(Object c,View h){hint=h;}}
 static class MiStepTopRoll extends View {MiStepTopRoll(Object c,Runnable settled,Consumer<Float> render){}}
 static class Slot {View hint,view=new View();Object controller=new Object(),taskToken=new Object();}
 static class Layout {boolean tabletLandscape;int topStrip=450;}
 static final int SLOT_TOP=5;Slot[] slots={new Slot(),new Slot(),new Slot(),new Slot(),new Slot(),new Slot()};
 Object ctx=new Object();float workspaceAlpha;FrameLayout root=new FrameLayout(),topLiveClip=new FrameLayout();View topBar=new View();
 MiStepTopTaskPane topTaskPane;MiStepTopRoll topRoll;Layout layout=new Layout();boolean topFace;
 View makeEmptyHint(){return new View();}void captureMainIntoTop(){}void topRollSettled(){}void renderTopRollFrame(float p){}
 void updateTopTaskGeometry(){topTaskPane.visible=true;}
 __CREATE__
 public static void main(String[] args){int checks=0;for(boolean tablet:new boolean[]{true,false})for(float alpha:new float[]{0f,.4f,1f}){
  var h=new TopControlsCreationRegression();h.layout.tabletLandscape=tablet;h.workspaceAlpha=alpha;
  Slot upper=h.slots[SLOT_TOP];View liveView=upper.view;Object controller=upper.controller,token=upper.taskToken;
  h.createTopTaskControls();FrameLayout parent=tablet?h.root:h.topLiveClip;
  // Portrait subsequently attaches the roll to the same parent; capture at pane attachment separately.
  if(h.topTaskPane.alpha!=alpha)throw new AssertionError("late-created pane exposes white hint before workspace entry: "+alpha);checks++;
  if(tablet&&parent.attachedAlpha!=alpha)throw new AssertionError("pane must inherit opacity before attachment");checks++;
  if(!h.topTaskPane.visible||h.topTaskPane.hint!=upper.hint)throw new AssertionError("created pane keeps its live empty hint while visible");checks++;
  if(upper.view!=liveView||upper.controller!=controller||upper.taskToken!=token)throw new AssertionError("creation changes the real task owner");checks++;
 }System.out.println("actual asynchronous TOP controls creation checks="+checks+" passed");}
}'''.replace('__CREATE__',member('    private void createTopTaskControls()'))
files['com/jiusis/mistep/WorkspaceRegression.java']=files['com/jiusis/mistep/WorkspaceRegression.java'].replace('h.beginWorkspaceEntry(()->h.ready++);','WorkspaceRegression initial=h;h.beginWorkspaceEntry(()->initial.ready++);')
for name,text in files.items():
 p=out/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(text,encoding='utf-8')
jdk=Path(os.environ["MISTEP_JAVA_BIN"])
subprocess.run([str(jdk/'javac.exe'),'-encoding','UTF-8','--release','17','-d',str(out)]+[str(out/n)for n in files]+[str(src/'WorkspaceEntryCubeGeometry.java')],check=True)
subprocess.run([str(jdk/'java.exe'),'-cp',str(out),'com.jiusis.mistep.WorkspaceRegression'],check=True)
subprocess.run([str(jdk/'java.exe'),'-cp',str(out),'com.jiusis.mistep.TopControlsCreationRegression'],check=True)

