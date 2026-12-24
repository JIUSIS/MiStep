import os
"""Exercise the actual Host display refresh gate with controlled display samples."""
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
source = (root / 'module/src/main/java/com/jiusis/mistep/MiStepHost.java').read_text(encoding='utf-8-sig')
out = Path(sys.argv[1]) if len(sys.argv) > 1 else root / 'build/tests/standalone'
out.mkdir(parents=True, exist_ok=True)
def member(signature):
    start = source.index(signature)
    end = source.index('{', start) + 1
    depth = 1
    while depth:
        depth += (source[end] == '{') - (source[end] == '}')
        end += 1
    return source[start:end]

methods = '\n'.join(member(signature) for signature in (
    '    private void refreshDisplayGeometry()',
    '    private void scheduleDisplayGeometryRefresh()',
    '    private void parkNext(',
    '    private void resumeNext(',
    '    private void revealRestoredTop(',
    '    private boolean fixedCellOutsideLayout(',
    '    private boolean isActive(',
    '    private boolean canRender(',
    '    private boolean presentsSlot(',
    '    private boolean returnTicketCurrent(',
))

body = r'''
import java.util.*;
import java.util.function.Consumer;
public class DisplayRefreshRegression {
 static int checks;
 static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
 static class View {
  static final int VISIBLE=0,INVISIBLE=4,GONE=8;
  int visibility=VISIBLE,frontCalls;
  void setVisibility(int v){visibility=v;}void bringToFront(){frontCalls++;}
  void setLayoutParams(Object p){} void setClipBounds(Rect r){} void requestLayout(){} void invalidate(){}
  int getVisibility(){return visibility;}
 }
 static class Rect {Rect(int a,int b,int c,int d){}}
 static class FrameLayout {static class LayoutParams {int leftMargin,topMargin;LayoutParams(int w,int h){}}}
 static class Bar extends View {void setStatusBarInset(int value){}}
 static class Roll {int resets;boolean task;void reset(boolean task){resets++;this.task=task;}}
 static class Promotion {boolean nativeSwap=true;Slot slot;Object token;int taskId;long sceneEpoch,bindingEpoch;}
 static class CellMotion {int finishes;void finish(){finishes++;}}
 static class ContentDrag {int closes;void close(){closes++;}}
 ContentDrag contentDrag=new ContentDrag();
 ContentDrag portalSource=new ContentDrag();
 CellMotion cellMotion;
  void cancelAllSideLaunchPops(){}
 void cancelSideLaunchPop(Slot slot,boolean restoreSurface){}
 void beginSideLaunchPopBackdrop(Slot slot){}
static class Slot {boolean launchPopPending;boolean launchPopDeferCompact;long launchPopGeneration;Object launchPopAnimator;float launchPopFactor=1f;float launchPopAlpha=1f;Object launchPopBackdrop;Object launchPopLease;
  int index,taskId,sideRow=-1;long taskEpoch;Object taskToken;int[] rect;
  boolean carrier,promoting,launching,occupied,parked,sidePrepared,sideShown;
  View carrierTapView;
 }
 record LiveTask(int id,Object token){LiveTask(Slot slot){this(slot.taskId,slot.taskToken);}}
 static class MiStepLayout {
  static final int MAX_CELL_COUNT=4;
  int topStrip,sideWidth,mainWidth,mainDispWidth,mainDispHeight,mainOffsetX,mainOffsetY;
  int cellCount=3;boolean mainOnRight,tabletLandscape;int[] cellBounds(int i){return new int[4];}String describe(){return "layout";}
 }
 static class Queue {List<Runnable> tasks=new ArrayList<>();void postDelayed(Runnable r,long delay){tasks.add(r);}}
 static class Manager {void updateViewLayout(Object r,Object p){}}
 static class FullscreenRotationPolicy {static int portraitDisplayRotation(){return 0;}}
 static class DeviceProfile {static boolean tablet;static boolean isTablet(Object c){return tablet;}static int statusBarHeightPx(Object c){return 0;}}
 static class ZoomLifecyclePolicy {static boolean shouldReassertGeometry(boolean a,boolean b,boolean c){return a&&b&&c;}}
 static class NativeLandscapePolicy {static boolean shouldRestoreFromDisplay(boolean landscape,boolean suspended,int rotation){return landscape&&suspended&&(rotation==0||rotation==2);}}
 static class MiStepClipboard {static MiStepClipboard get(Object c){return new MiStepClipboard();}void close(){}}
 static final int SLOT_COUNT=6,SLOT_MAIN=0,SLOT_TOP=5,ACTIVE=0,RESUMING=2,SUSPENDING=3,SUSPENDED=4;
 int CELL_SLOT_COUNT=4,suspends,keyguardResumeIndex;long sceneEpoch;
 boolean geometryRefreshQueued,resumeAfterTabletResize,retainedForLock,suspendRequested;
 String suspendReason;
 void suspendSession(String reason){suspends++;suspendReason=reason;scene=SUSPENDED;}
 static class TopTaskState {
  record Key(int taskId,Object token){}
  Key owner;Key owner(){return owner;}
  void sceneChanged(){}
 }
 TopTaskState topTaskState=new TopTaskState();
 final List<Integer> returned=new ArrayList<>(),adopted=new ArrayList<>();
 int completed,prepared;
 Runnable deferredTop;
 void returnToSystem(Slot slot,boolean front,Runnable success,Consumer<String> failure){
  Promotion ticket=new Promotion();ticket.slot=slot;ticket.token=slot.taskToken;ticket.taskId=slot.taskId;
  ticket.sceneEpoch=sceneEpoch;ticket.bindingEpoch=slot.taskEpoch;
  check(returnTicketCurrent(ticket)&&!front,"handback uses the exact retained task and keeps it in the background");
  returned.add(slot.taskId);slot.parked=true;success.run();
 }
 void prepareTopViewport(TopTaskState.Key owner,Runnable ready,Consumer<String> failure){
  check(topTaskState.owner==owner,"prepare the original TOP task");
  prepared++;deferredTop=ready;
 }
 void adoptExisting(Slot slot,LiveTask task,Runnable next,Consumer<String> failure){
  check(task.id==slot.taskId&&task.token==slot.taskToken,"restore the original task ID and token");
  adopted.add(slot.taskId);slot.parked=false;next.run();
 }
 void releaseWorkspaceBackdrop(){}void setMirrorLayerVisible(boolean visible){}
 void publishDesktopSideTasks(){}String describeTasks(){return "task identities";}
 void setWorkspaceAlpha(float a){}void setZoomState(boolean on){}
 void completeWorkspaceResume(long epoch,boolean retained){completed++;scene=ACTIVE;}
 void clearSlot(Slot s){s.parked=false;s.occupied=false;}void configureTabletTools(){}void updateTopTaskGeometry(){}
 final java.util.List<Slot> sideOrder=new java.util.ArrayList<>();boolean ensureSideViewport(){return true;}
 boolean sideScrolling;float sideOffset;int mapped=-1;
 int maxSideOffset(){return Math.max(0,sideOrder.size()-layout.cellCount);}
 void mapSideSlots(int row){mapped=row;}
 void updateSideInputViewportBounds(){}
 int screenW=1200,screenH=2608,displayRotation=0;
 int sampleW=screenW,sampleH=screenH,sampleRotation=displayRotation,reads,cancels,rebuilds,writes;
  int geometryRefreshDeferrals,scene,carrierSlotIndex=-1,resumes;boolean geometryRefreshAfterLive,landscapeSuspended,transferBusy,mainOnRight,keyguardLocked,screenOn=true;
 View root=new View(),topStripBacking,carrierBackdrop,topLiveClip,topTaskPane;Object displayManager=new Object(),swapPreview,cellMovePreview,ctx,lp;
 boolean topFace;Roll topRoll;Bar topBar;Manager wm;MiStepLayout layout=new MiStepLayout();Queue main=new Queue();
 Slot[] slots={new Slot(),new Slot(),new Slot(),new Slot(),new Slot(),new Slot()};View[] sideBackingViews=new View[SLOT_COUNT];
 Promotion promotion=new Promotion();String cancelReason;
 void readDisplayGeometry(){reads++;screenW=sampleW;screenH=sampleH;displayRotation=sampleRotation;}
 void failPromotion(Promotion p,String reason){cancels++;cancelReason=reason;}
 static DisplayRefreshRegression sInstance;
 void resumeSession(){resumes++;}
 void log(String value){}
 MiStepLayout makeAdaptiveLayout(boolean right){
  rebuilds++;
  MiStepLayout result=new MiStepLayout();
  result.tabletLandscape=DeviceProfile.tablet&&screenW>screenH;
  if(result.tabletLandscape)result.cellCount=4;
  return result;
 }
 void applyRect(Slot s){}void updateTouchRegion(Slot s){}void updateHint(Slot s){}
 android.animation.ValueAnimator workspaceAnimator;long workspaceGeneration;int cubeResets;
 void resetWorkspaceCubeVisuals(){cubeResets++;}
 FrameLayout.LayoutParams sideBackingParams(int i){return new FrameLayout.LayoutParams(0,0);}
 void applyWallpaperBackdrops(){}void reassertCarrier(){}void writeZoom(boolean value){writes++;}
 boolean executeOnShell(Runnable r){return true;}void applyFullscreenBounds(Slot s){}void reapplyScale(Slot s){}
 int[] slotBounds(Slot slot){return layout.cellBounds(slot.index-1);}
 __METHOD__
 static DisplayRefreshRegression live(){
  var host=new DisplayRefreshRegression();
  for(int i=0;i<SLOT_COUNT;i++)host.slots[i].index=i;
  sInstance=host;
  return host;
 }
 static DisplayRefreshRegression landscapeWithFourth(boolean parked){
  var host=live();host.promotion=null;host.scene=SUSPENDED;
  host.screenW=3048;host.screenH=2032;host.displayRotation=1;
  host.layout.tabletLandscape=true;host.layout.cellCount=4;host.CELL_SLOT_COUNT=5;
  host.sampleW=2032;host.sampleH=3048;host.sampleRotation=0;
  Slot fourth=host.slots[4];fourth.occupied=true;fourth.parked=parked;
  fourth.taskId=47;fourth.taskToken=new Object();
  return host;
 }
 public static void main(String[] args){
  DisplayRefreshRegression same=live();same.refreshDisplayGeometry();
  check(same.reads==1,"sample real geometry before deciding to cancel");
  check(same.cancels==0&&!same.geometryRefreshAfterLive,"same-size display notifications must not cancel a live swap");
  check(same.contentDrag.closes==0,"unchanged geometry must keep the content drag");
  check(same.portalSource.closes==0,"unchanged geometry must keep the portal gesture");
  check(same.rebuilds==0&&same.writes==0,"no layout or zoom mutation during live swap");
  check(same.screenW==1200&&same.screenH==2608&&same.displayRotation==0,"current live geometry retained");
  for(int change=0;change<3;change++){
   DisplayRefreshRegression h=live();if(change==0)h.sampleW=1080;else if(change==1)h.sampleH=2400;else h.sampleRotation=1;
   h.refreshDisplayGeometry();check(h.cancels==1&&h.geometryRefreshAfterLive,"real size/rotation change cancels and defers refresh");
   check(h.contentDrag.closes==1,"real size/rotation changes invalidate the drag");
   check(h.portalSource.closes==1,"real size/rotation changes invalidate the portal gesture");
   check(h.screenW==1200&&h.screenH==2608&&h.displayRotation==0,"rollback retains original geometry until completion");
   check(h.rebuilds==0&&h.writes==0,"changed display must not mutate live layout or write unrelated zoom");
  }
  DisplayRefreshRegression compact=live();compact.promotion=null;compact.cellMotion=new CellMotion();compact.refreshDisplayGeometry();
  check(compact.reads==1&&compact.cellMotion.finishes==0&&compact.rebuilds==0,"unchanged display notifications must preserve an active real cell motion");
  for(int change=0;change<3;change++){DisplayRefreshRegression motion=live();motion.promotion=null;motion.cellMotion=new CellMotion();if(change==0)motion.sampleW=1080;else if(change==1)motion.sampleH=2400;else motion.sampleRotation=1;motion.refreshDisplayGeometry();check(motion.cellMotion.finishes==1&&motion.rebuilds==0&&motion.screenW==1200&&motion.screenH==2608&&motion.displayRotation==0,"actual geometry change ends motion before rebuilding, retaining old coordinate space");}
  DisplayRefreshRegression normal=live();normal.promotion=null;normal.refreshDisplayGeometry();
  check(normal.reads==1&&normal.cancels==0&&normal.rebuilds==0,"ordinary unchanged geometry remains a no-op");
  check(normal.contentDrag.closes==0,"steady geometry notification keeps the content drag");
  check(normal.portalSource.closes==0,"steady geometry notification keeps the portal gesture");
  DisplayRefreshRegression resize=live();resize.promotion=null;resize.sampleH=2400;resize.refreshDisplayGeometry();
  check(resize.screenH==2608&&resize.rebuilds==0&&resize.writes==0&&resize.suspends==1,"geometry change returns real tasks before replacing their coordinate space");
  resize.refreshDisplayGeometry();check(resize.screenH==2400&&resize.rebuilds==1&&resize.writes==0,"suspended layout refresh does not zoom");
  DisplayRefreshRegression detached=live();detached.root=null;detached.refreshDisplayGeometry();
  check(detached.reads==0&&detached.cancels==0,"detached Host does not read or cancel");
  DisplayRefreshRegression entering=live();entering.promotion=null;entering.scene=RESUMING;
  entering.workspaceAnimator=new android.animation.ValueAnimator();entering.sampleH=2400;
  entering.refreshDisplayGeometry();entering.refreshDisplayGeometry();
  check(entering.workspaceAnimator.cancels==0&&entering.cubeResets==0
      &&entering.reads==0&&entering.main.tasks.size()==1,"geometry waits for entering animation once");
  entering.workspaceAnimator=null;
  entering.main.tasks.remove(0).run();
  check(entering.rebuilds==1&&entering.screenH==2400,"queued geometry uses dimensions after animation");
  DisplayRefreshRegression exiting=live();exiting.promotion=null;exiting.scene=SUSPENDING;
  exiting.sampleH=2400;exiting.workspaceAnimator=new android.animation.ValueAnimator();
  exiting.refreshDisplayGeometry();
  check(exiting.reads==0&&exiting.workspaceAnimator.cancels==0&&exiting.cubeResets==0,
      "phone exit retains original slot mapping until handback");
  exiting.workspaceAnimator=null;exiting.parkNext(SLOT_TOP+1,false);
  exiting.main.tasks.remove(0).run();
  check(exiting.scene==SUSPENDED&&exiting.screenH==2400&&exiting.rebuilds==1,
      "phone applies pending geometry after native handback");
   DisplayRefreshRegression restored=live();restored.promotion=null;restored.displayRotation=1;restored.sampleRotation=0;restored.landscapeSuspended=true;restored.scene=SUSPENDED;restored.refreshDisplayGeometry();
   check(restored.resumes==1&&restored.rebuilds==0,"portrait return restores landscape-suspended workspace before rebuilding");
   DisplayRefreshRegression fullscreen=live();fullscreen.promotion=null;fullscreen.displayRotation=0;fullscreen.sampleRotation=1;fullscreen.landscapeSuspended=true;fullscreen.scene=SUSPENDED;fullscreen.refreshDisplayGeometry();
   check(fullscreen.resumes==0&&fullscreen.rebuilds==0,"landscape display does not restore workspace early");
  DeviceProfile.tablet=true;
  DisplayRefreshRegression tablet=live();tablet.promotion=null;tablet.sampleW=3048;tablet.sampleH=2032;tablet.sampleRotation=1;tablet.refreshDisplayGeometry();
  check(tablet.screenW==1200&&tablet.screenH==2608&&tablet.suspends==1,"tablet direction change exits before changing capacity");
  tablet.refreshDisplayGeometry();check(tablet.screenW==3048&&tablet.screenH==2032&&tablet.rebuilds==1&&tablet.writes==0,"tablet suspended geometry can be rebuilt before explicit entry");
  tablet.sideOrder.addAll(java.util.List.of(tablet.slots[1],tablet.slots[2],tablet.slots[3],tablet.slots[4]));
  tablet.sideScrolling=true;tablet.sideOffset=3;tablet.scene=SUSPENDING;
  tablet.topFace=true;tablet.topRoll=new Roll();tablet.topBar=new Bar();tablet.topTaskPane=new View();
  tablet.sampleW=2032;tablet.sampleH=3048;tablet.sampleRotation=0;
  tablet.refreshDisplayGeometry();
  check(tablet.rebuilds==1&&tablet.mapped==-1,"array traversal must finish handback before rotation remaps owners");
  tablet.scene=SUSPENDED;tablet.refreshDisplayGeometry();
  check(tablet.CELL_SLOT_COUNT==4&&tablet.sideOffset==1&&tablet.mapped==1,
        "new portrait capacity clamps the existing offset before mapping");
  check(!tablet.topFace&&tablet.topRoll.resets==1&&!tablet.topRoll.task
        &&tablet.topTaskPane.visibility==View.INVISIBLE&&tablet.topBar.frontCalls==1,
        "landscape empty TOP yields to the controls and their touch target in portrait");
  tablet.sampleH=3040;tablet.refreshDisplayGeometry();
  check(tablet.topRoll.resets==1,"a portrait-only resize leaves the selected top face alone");
  DisplayRefreshRegression occupied=live();occupied.promotion=null;occupied.scene=SUSPENDED;
  occupied.layout.tabletLandscape=true;occupied.screenW=3048;occupied.screenH=2032;occupied.displayRotation=1;
  occupied.sampleW=2032;occupied.sampleH=3048;occupied.sampleRotation=0;
  occupied.slots[SLOT_TOP].occupied=true;occupied.topRoll=new Roll();occupied.topBar=new Bar();occupied.topTaskPane=new View();
  occupied.refreshDisplayGeometry();
  check(occupied.topFace&&occupied.topRoll.resets==1&&occupied.topRoll.task
        &&occupied.topTaskPane.visibility==View.VISIBLE&&occupied.topBar.frontCalls==0,
        "a live TOP task remains the visible face when rotating to portrait");
  var bound=landscapeWithFourth(false);
  Slot hidden=bound.slots[4];
  bound.refreshDisplayGeometry();
  bound.scene=RESUMING;
  check(bound.isActive(hidden)&&!bound.presentsSlot(hidden)&&!bound.canRender(hidden),
        "a bound fourth cell participates in ownership checks without rendering in portrait");
  bound.scene=SUSPENDING;
  bound.parkNext(1,false);
  check(bound.scene==SUSPENDED&&bound.returned.equals(List.of(47))&&hidden.parked,
        "handback can finish even when a live fourth cell has no display position");
  var parked=landscapeWithFourth(true);
  Slot fourth=parked.slots[4];
  Object identity=fourth.taskToken;
  parked.refreshDisplayGeometry();parked.scene=RESUMING;parked.resumeNext(1,parked.sceneEpoch);
  check(parked.completed==1&&parked.adopted.isEmpty()&&fourth.parked&&fourth.taskToken==identity,
        "portrait resume skips a parked fourth cell and preserves its identity");
  parked.scene=SUSPENDED;parked.sampleW=3048;parked.sampleH=2032;parked.sampleRotation=1;
  parked.refreshDisplayGeometry();parked.scene=RESUMING;parked.resumeNext(1,parked.sceneEpoch);
  check(parked.adopted.equals(List.of(47))&&parked.presentsSlot(fourth)
      &&parked.canRender(fourth)&&fourth.taskToken==identity,"landscape restores the same fourth task");
  var active=landscapeWithFourth(false);
  active.scene=ACTIVE;
  active.topRoll=new Roll();active.topBar=new Bar();active.topTaskPane=new View();
  Slot independent=active.slots[SLOT_TOP];
  independent.occupied=true;independent.taskId=52;independent.taskToken=new Object();
  var topOwner=new TopTaskState.Key(52,independent.taskToken);
  active.topTaskState.owner=topOwner;
  active.refreshDisplayGeometry();
  check("display-layout-change".equals(active.suspendReason)&&active.rebuilds==0,
        "an active resize hands tasks back before rebuilding geometry");
  active.scene=SUSPENDING;active.resumeAfterTabletResize=true;active.parkNext(1,true);
  check(active.returned.equals(List.of(47,52))&&independent.parked&&active.topTaskState.owner==topOwner,
        "tablet resize parks TOP under its original owner");
  active.main.tasks.remove(0).run();
  check(active.resumes==1&&!active.resumeAfterTabletResize&&active.CELL_SLOT_COUNT==4,
        "resize resumes once after rebuilding portrait geometry");
  active.scene=RESUMING;active.resumeNext(1,active.sceneEpoch);
  check(active.prepared==1&&active.adopted.isEmpty()&&!active.topFace,
        "TOP remains hidden until the viewport is prepared and the real task is ready");
  active.deferredTop.run();
  check(active.adopted.equals(List.of(52))&&active.topFace&&active.topRoll.task
      &&active.topTaskPane.visibility==View.VISIBLE&&active.topBar.visibility==View.INVISIBLE,
        "restore the same TOP task and reveal the portrait task face");
  var manualExit=landscapeWithFourth(false);
  Slot upper=manualExit.slots[SLOT_TOP];upper.occupied=true;upper.taskId=53;upper.taskToken=new Object();
  manualExit.parkNext(SLOT_TOP,false);
  check(!upper.occupied,"an ordinary native handback still releases the TOP slot");
  var stale=landscapeWithFourth(true);
  stale.scene=RESUMING;Slot staleTop=stale.slots[SLOT_TOP];
  staleTop.occupied=staleTop.parked=true;staleTop.taskId=54;staleTop.taskToken=new Object();
  stale.topTaskState.owner=new TopTaskState.Key(54,staleTop.taskToken);
  stale.resumeNext(SLOT_TOP,stale.sceneEpoch);
  staleTop.taskEpoch++;stale.deferredTop.run();
  check(stale.adopted.isEmpty()&&stale.completed==1,"late viewport callbacks cannot overwrite a new binding");
  DeviceProfile.tablet=false;
  System.out.println("actual Host display refresh checks="+checks+" passed");
 }
}
'''.replace('__METHOD__', methods)
java = out / 'DisplayRefreshRegression.java'
java.write_text(body, encoding='utf8')
anim_stub = out / 'android/animation/ValueAnimator.java'
anim_stub.parent.mkdir(parents=True, exist_ok=True)
anim_stub.write_text('package android.animation;public class ValueAnimator{public int cancels;public void cancel(){cancels++;}}', encoding='utf8')
jdk = Path(os.environ["MISTEP_JAVA_BIN"])
subprocess.run([str(jdk/'javac.exe'), '-encoding', 'UTF-8', '--release', '17', '-d', str(out), str(anim_stub), str(java)], check=True)
subprocess.run([str(jdk/'java.exe'), '-cp', str(out), 'DisplayRefreshRegression'], check=True)
