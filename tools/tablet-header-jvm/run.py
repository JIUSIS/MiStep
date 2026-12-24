"""Exercise the production header layout, actions, options and Host tool lifecycle."""
from pathlib import Path
import os
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
src = root / "module/src/main/java/com/jiusis/mistep"
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
bar = (src / "MiStepTopBar.java").read_text(encoding="utf-8-sig")
host = (src / "MiStepHost.java").read_text(encoding="utf-8-sig")
clipboard = (src / "MiStepClipboard.java").read_text(encoding="utf-8-sig")


def member(source, signature):
    start = source.index(signature)
    end = source.index("{", start) + 1
    depth = 1
    while depth:
        depth += (source[end] == "{") - (source[end] == "}")
        end += 1
    return source[start:end]


header_methods = "\n".join(member(bar, signature) for signature in (
    "    void setMainOnRight(", "    void applyOptions(",
    "    private void applyHeaderOptions(", "    FrameLayout createTabletHeader(",
    "    void clearTabletHeader(", "    private void cancelTabletToolsAnimation(",
    "    void setTabletToolsExpanded(", "    private void renderTabletTools(",
    "    void setWallpaperBackdrop(", "    private Drawable backdropFor(", "    private void refreshInk(",
    "    @Override public boolean dispatchTouchEvent(", "    void setDragHint(",
    "    private final class ControlsHeader "))
host_methods = "\n".join(member(host, signature) for signature in (
    "    private void configureTabletTools(", "    private void setTabletToolsOpen(",
    "    private void resetTopForSuspend(", "    private boolean canMoveSideRows(",
    "                @Override public void onOpenClipboard("))
# Widen fixture access only; the extracted method bodies remain production code.
header_methods = header_methods.replace("private final class ControlsHeader", "final class ControlsHeader")
host_methods = host_methods.replace("private void configureTabletTools(", "void configureTabletTools(")
host_methods = host_methods.replace("private void resetTopForSuspend(", "void resetTopForSuspend(")
host_methods = host_methods.replace("@Override public void onOpenClipboard(", "public void onOpenClipboard(")
host_methods = host_methods.replace("private boolean canMoveSideRows(", "boolean canMoveSideRows(")
clipboard_methods = "\n".join(member(clipboard, signature) for signature in (
    "    private void keepForDrag(", "    private void pasteHistoryText(", "    private void awaitPasteFocus("))
clipboard_methods = clipboard_methods.replace("private void keepForDrag(", "void keepForDrag(")
clipboard_methods = clipboard_methods.replace("private void pasteHistoryText(", "void pasteHistoryText(")
files = {
    "android/animation/Animator.java": "package android.animation;public class Animator {}",
    "android/animation/AnimatorListenerAdapter.java": """package android.animation;
public class AnimatorListenerAdapter {public void onAnimationEnd(Animator a){}}""",
    "android/animation/ValueAnimator.java": r"""package android.animation;
import java.util.*;import java.util.function.*;
public class ValueAnimator extends Animator {
 float from,to,value;List<Consumer<ValueAnimator>>updates=new ArrayList<>();List<AnimatorListenerAdapter>listeners=new ArrayList<>();
 public static boolean areAnimatorsEnabled(){return true;}
 public static ValueAnimator ofFloat(float...f){var v=new ValueAnimator();v.from=f[0];v.to=f[1];v.value=v.from;return v;}
 public void setDuration(long d){}public void setInterpolator(Object i){}
 public void addUpdateListener(Consumer<ValueAnimator>u){updates.add(u);}public void addListener(AnimatorListenerAdapter l){listeners.add(l);}
 public Object getAnimatedValue(){return value;}public void tick(float p){value=from+(to-from)*p;for(var u:updates)u.accept(this);}
 public void start(){tick(0);}public void cancel(){for(var l:listeners)l.onAnimationEnd(this);}
 public void end(){tick(1);for(var l:listeners)l.onAnimationEnd(this);}
}""",
    "android/view/animation/DecelerateInterpolator.java": """package android.view.animation;
public class DecelerateInterpolator {}""",
    "android/graphics/Rect.java": """package android.graphics;
public class Rect {public int left,top,right,bottom;
 public Rect(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;}}""",
    "android/graphics/RectF.java": """package android.graphics;
public class RectF {public float left,top,right,bottom;
 public void set(float l,float t,float r,float b){left=l;top=t;right=r;bottom=b;}
 public float height(){return bottom-top;} public boolean isEmpty(){return left>=right||top>=bottom;}}""",
    "android/graphics/Shader.java": """package android.graphics;
public class Shader {public enum TileMode { CLAMP }}""",
    "android/graphics/LinearGradient.java": """package android.graphics;
public class LinearGradient extends Shader {
 public LinearGradient(float x,float top,float y,float bottom,int[] colors,float[] stops,TileMode mode){}
}""",
    "android/graphics/PorterDuff.java": """package android.graphics;
public class PorterDuff {public enum Mode { DST_IN }}""",
    "android/graphics/ComposeShader.java": """package android.graphics;
public class ComposeShader extends Shader {
 public ComposeShader(Shader base,Shader mask,PorterDuff.Mode mode){}
}""",
    "android/graphics/Canvas.java": """package android.graphics;
public class Canvas {
 public Rect drawn; public float radius, lineY; public boolean bar;
 public void drawRoundRect(RectF bounds,float x,float y,Paint paint){}
 public void drawLine(float x,float y,float x2,float y2,Paint paint){lineY=y;}
}""",
    "android/graphics/Paint.java": """package android.graphics;
public class Paint {
 public static final int ANTI_ALIAS_FLAG=1;
 public Paint(){} public Paint(int flags){}
 public void setShader(Shader shader){}
 float size=20;
 public static class FontMetrics {public float descent=4,ascent=-16;}
 public void setTextSize(float value){size=value;}
 public float getTextSize(){return size;}
 public float measureText(String text){return text.length()*size*.55f;}
 public FontMetrics getFontMetrics(){return new FontMetrics();}
}""",
    "android/content/res/Configuration.java": """package android.content.res;public class Configuration {}""",
    "android/text/TextUtils.java": """package android.text;
public class TextUtils {public enum TruncateAt { END }}""",
    "android/view/Gravity.java": """package android.view;
public class Gravity {public static final int CENTER=17;}""",
    "android/util/TypedValue.java": """package android.util;
public class TypedValue {public static final int COMPLEX_UNIT_PX=0;}""",
    "com/jiusis/mistep/TabletHeaderRegression.java": r"""
package com.jiusis.mistep;
import java.util.*;import android.graphics.*;import android.text.TextUtils;

class MotionEvent {}

class Context {
 final Resources resources=new Resources();
}
class Resources {
 final Metrics metrics=new Metrics();
 Metrics getDisplayMetrics(){return metrics;}
}
class Metrics {float density=2.5f,scaledDensity=2.5f;}
class View {
 static final int VISIBLE=0,INVISIBLE=4,GONE=8;
 static final int IMPORTANT_FOR_ACCESSIBILITY_NO=2,IMPORTANT_FOR_ACCESSIBILITY_YES=1;
 interface OnClickListener {void onClick(View view);}
 interface OnLongClickListener {boolean onLongClick(View view);}
 final Context context;int visibility=VISIBLE,left,top,right,bottom,width,height,raises,requests;
 boolean enabled=true,attached;float alpha=1f,scaleY=1f,translationY;OnClickListener click;OnLongClickListener longClick;Object params;Rect clip;int dispatches;
 final Animator animator=new Animator(this);
 View(Context context){this.context=context;}
 Context getContext(){return context;}Resources getResources(){return context.resources;}
 void setVisibility(int value){visibility=value;}int getVisibility(){return visibility;}
 void setOnClickListener(OnClickListener value){click=value;}
 void setOnLongClickListener(OnLongClickListener value){longClick=value;}
 void performClick(){if(enabled&&visibility==VISIBLE&&click!=null)click.onClick(this);}
 void setContentDescription(String value){}void setTooltipText(String value){}
 void setWillNotDraw(boolean value){}void invalidate(){}
 protected void onDraw(Canvas canvas){}
 protected void onConfigurationChanged(android.content.res.Configuration config){}
 protected void onSizeChanged(int width,int height,int oldWidth,int oldHeight){}
 void setImportantForAccessibility(int value){}void setEnabled(boolean value){enabled=value;}
 void setAlpha(float value){alpha=value;}void setScaleX(float value){}void setScaleY(float value){scaleY=value;}
 void setTranslationY(float value){translationY=value;}
 void requestLayout(){requests++;}void bringToFront(){raises++;}
 boolean isAttachedToWindow(){return attached;}boolean isLaidOut(){return true;}
 int getWidth(){return width;}int getHeight(){return height;}void setClipBounds(Rect value){clip=value;}
 boolean dispatchTouchEvent(MotionEvent event){dispatches++;return false;}
 Object background;void setBackground(Object value){background=value;}void setBackgroundColor(int value){}
 Animator animate(){return animator;}
 void measure(int w,int h){onMeasure(w,h);}
 protected void onMeasure(int w,int h){setMeasuredDimension(w,h);}
 void setMeasuredDimension(int w,int h){width=w;height=h;}
 void layout(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;onLayout(true,l,t,r,b);}
 protected void onLayout(boolean changed,int l,int t,int r,int b){}
 static class MeasureSpec {static final int EXACTLY=1;
  static int getSize(int spec){return spec;}static int makeMeasureSpec(int size,int mode){return size;}}
 static class Animator {static final List<Animator> pending=new ArrayList<>();
  final View owner;Runnable end;float target;
  Animator(View owner){this.owner=owner;}
  void cancel(){pending.remove(this);end=null;}Animator alpha(float value){target=value;return this;}Animator setStartDelay(long value){return this;}
  Animator setDuration(long value){return this;}Animator withEndAction(Runnable value){end=value;return this;}
  void start(){pending.remove(this);pending.add(this);}
  static void finishAll(){for(Animator value:new ArrayList<>(pending)){
   pending.remove(value);value.owner.setAlpha(value.target);Runnable done=value.end;value.end=null;
   if(done!=null)done.run();
  }}}
}
class FrameLayout extends View {
 final List<View> children=new ArrayList<>();
 FrameLayout(Context c){super(c);}
 void setClipChildren(boolean value){}void setClipToPadding(boolean value){}
 void setOnDragListener(java.util.function.BiPredicate<View,DragEvent> listener){}
 void addView(View view){children.add(view);}void addView(View view,LayoutParams p){view.params=p;addView(view);}
 void removeView(View view){children.remove(view);}
 static class LayoutParams {int width,height,topMargin;
  LayoutParams(int w,int h){width=w;height=h;}}
}
class TextView extends View {
 final android.graphics.Paint paint=new android.graphics.Paint();
 String text;
 TextView(Context c){super(c);}void setText(String value){text=value;}void setTextColor(int color){}
 void setGravity(int value){}void setSingleLine(boolean value){}void setIncludeFontPadding(boolean value){}
 void setTypeface(Object value){}android.graphics.Paint getPaint(){return paint;}
 void setLetterSpacing(float value){}void setEllipsize(TextUtils.TruncateAt where){}
 void setTextSize(int unit,float value){paint.setTextSize(value);}
}
class CapsuleLabel extends TextView {CapsuleLabel(Context c,float radius,float clearance){super(c);}}
class Typeface {static final Object DEFAULT=new Object();
 static Object create(Object typeface,int weight,boolean italic){return new Object();}}
class Bitmap {
 int width=1080,height=2460,reads,color=0xff000000;
 boolean isRecycled(){return false;}
 int getWidth(){return width;}int getHeight(){return height;}
 int getPixel(int x,int y){
  if(x<0||x>=width||y<0||y>=height)throw new AssertionError("sample outside bitmap");
  reads++;return color;
 }
}
class Drawable {}
class LayerDrawable extends Drawable {LayerDrawable(Drawable[] d){}}
class WallpaperCropDrawable extends Drawable {
 final Bitmap bitmap;
 WallpaperCropDrawable(Bitmap b,int w,int h,int x,int y,int t){bitmap=b;}
}
class HyperOsStyle {static int textPrimary(Context c){return 0;}static int page(Context c){return 0;}
 static float dp(Context context,float value){return value*context.resources.metrics.density;}
 static boolean dark(Context context){return false;}
 static Drawable topBackground(Context c){return new Drawable();}static int topWallpaperTint(Context c){return 0;}
 static Drawable topWallpaperWash(Context c){return new Drawable();}}
class ControlCenterPalette {static int surfaceInk(Context c){return HyperOsStyle.textPrimary(c);}}
class MiStepIconButton extends View {
 static final int SETTINGS=0,EXIT=1,MAIN_LEFT=2,MAIN_RIGHT=3,CLIPBOARD=4,TORCH=5,
  SCREENSHOT=6,RECORD=7,TOOLS=11,PORTRAIT_TASK=12;
 final int icon;boolean exitLeft;MiStepIconButton(Context c,int i,String label,boolean toolbar){super(c);icon=i;}
 void setExitLeft(boolean value){exitLeft=value;}
 void setTint(int value){}
 void setCapsuleEdge(int value){}
}
class MiStepControlSurface {
 static class Backdrop {void set(Bitmap bitmap,int width,int height){}}
 enum Tone { NEUTRAL, INACTIVE, CODE, ACTIVE, MENU }
 final View owner;final Backdrop backdrop;
 Rect bounds;float radius=-1f;
 MiStepControlSurface(View owner,Backdrop backdrop){this.owner=owner;this.backdrop=backdrop;}
 void setTone(Tone value){}void setAccent(int color){}void setGlassButton(boolean button){}
 void setRadiusPx(float value){radius=value;}
 void attach(){}
 void setBounds(int l,int t,int r,int b){bounds=new Rect(l,t,r,b);if(radius<0f)radius=(b-t)/2f;}
 void draw(Canvas canvas){if(bounds==null)return;canvas.drawn=bounds;canvas.radius=radius;}
}
class LiquidGlassSpec {static final int TIER_NATIVE=1;}
class MiStepLiquidGlass {static boolean live(){return false;} static int tier(){return 0;}}
class MiStepScanner {static void refreshAppearance(TestBar bar){}}
class DragEvent {
 static final int ACTION_DRAG_ENDED=4,ACTION_DROP=3;
 int getAction(){return ACTION_DRAG_ENDED;}
}
class WindowManager {static class LayoutParams {static final int FLAG_DIM_BEHIND=2;}}
class MiStepWindowLayers {static int passthroughFlags(){return 24;}}
class SystemClock {static long now;static long uptimeMillis(){return now;}}
class Toast {
 static final int LENGTH_SHORT=0;
 static int shown;
 static Toast makeText(Context c,String s,int duration){return new Toast();}
 void show(){shown++;}
}
class MiStepEditorPaste {
 static class Target {}
 enum Result { FOCUS_PENDING, COPIED_ONLY, PASTED }
 static Result result=Result.FOCUS_PENDING;
 static int reads;
 static Result pasteTo(Context c,Target target,String text){reads++;return result;}
}
class ClipboardFixture {
 static final long PASTE_FOCUS_TIMEOUT_MS=450L,PASTE_FOCUS_RETRY_MS=45L;
 static class Window {
  int flags=WindowManager.LayoutParams.FLAG_DIM_BEHIND;
  void clearFlags(int removed){flags&=~removed;}
  void addFlags(int added){flags|=added;}
 }
 static class Dialog {Window window=new Window();Window getWindow(){return window;}}
 static class Handler {
  final java.util.List<Runnable> queue=new java.util.ArrayList<>();
  void removeCallbacks(Runnable task){queue.remove(task);}
  void postDelayed(Runnable task,long delay){queue.add(task);}
  void tick(){queue.remove(0).run();}
 }
 final Context context=new Context();
 FrameLayout popup=new FrameLayout(context);
 Dialog popupDialog=new Dialog();
 Handler main=new Handler();
 Runnable onDragStarted,dragTimeout=()->{};
 MiStepEditorPaste.Target pasteTarget=new MiStepEditorPaste.Target();
 long popupGeneration;
 int copied;
 boolean locked;
 boolean locked(){return locked;}
 void close(){popup=null;popupGeneration++;}
 void copyText(String value,boolean dismiss){copied++;}
 __CLIPBOARD_METHODS__
}
class TestBar extends FrameLayout {
 boolean mainOnRight;WorkspaceOptions options=WorkspaceOptions.DEFAULT;
 Bitmap glassWallpaper,backgroundWallpaper;int glassWidth,glassHeight;
 float wallpaperLuma=.5f;
 final View dockBase=new View(getContext());
 final MiStepControlSurface.Backdrop controlBackdrop=new MiStepControlSurface.Backdrop();
 int tabletHeaderHeight;float tabletToolsProgress=1f;boolean tabletToolsExpanded,taskCellsCovered;
 android.animation.ValueAnimator tabletToolsAnimator;
 final View quickRail=new View(getContext());
 ControlsHeader header,tabletHeader;TopBarGeometry geometry=new TopBarGeometry(1200,600,0,2.5f);
 final Map<String,Integer> actions=new HashMap<>();
 final Listener listener=new Listener();
 final Center controlCenter=new Center(getContext());
 int clipboardOpens;Runnable clipboardDrag;
 MiStepControlSurface.Backdrop controlBackdrop(){return controlBackdrop;}
 void toggleClipboard(boolean allowDrag,Runnable onDragStarted){
  clipboardOpens++;clipboardDrag=onDragStarted;
 }
 class Center extends View {Center(Context c){super(c);}void applyOptions(WorkspaceOptions value){}void setWallpaper(Bitmap b,int w,int h){}void onWallpaperBackdropChanged(){}void applyInk(){}}
 class Listener {
  void onCropMain(){hit("cropMain");}
  void hit(String name){actions.merge(name,1,Integer::sum);}
  void onOpenLandscape(){hit("taskTitle");}void onExit(){hit("exit");}
  boolean covered;int coverageChanges;void onTaskCellsCovered(boolean value){covered=value;coverageChanges++;}
  void onOpenSettings(){hit("settings");}void onOpenClipboard(){hit("clipboard");}
  void onMoveMain(boolean right){hit(right?"moveRight":"moveLeft");}
  void onToggleTorch(){hit("torch");}void onScreenshot(){hit("shot");}
  void onScreenRecord(){hit("record");}
 }
 TestBar(Context c){super(c);header=new ControlsHeader(c);addView(header);}
 void closeQuickAppPicker(){HostFixture.pickerCloses++;}
 __HEADER_METHODS__
}
class HostFixture {
 WorkspaceOptions workspaceOptions=WorkspaceOptions.DEFAULT;
 Object tabletCoveredMain,tabletReturnedTop;
 Context ctx=new Context();FrameLayout root=new FrameLayout(ctx),topLiveClip=new FrameLayout(ctx),tabletTools;
 TestBar topBar=new TestBar(ctx);MiStepLayout layout=MiStepLayout.of(3048,2032,false,2.5f,true);
 boolean tabletToolsOpen,topFace;static final int SLOT_TOP=0;
 boolean screenOn=true,keyguardLocked,workspaceEntering,taskCellsCovered;
 int carrierSlotIndex=-1;
 Object sideDismiss,cellMotion;
 float workspaceAlpha=1f;
 static final int ACTIVE=1;int scene=ACTIVE,screenW=3048,screenH=2032;
 Object promotion,wallpaperBackdrop;boolean transferBusy;
 static class Slot {boolean occupied;}Slot[] slots={new Slot()};
 int captures,releases,updates;static int clipboardCloses,scannerCloses,pickerCloses;
 long topFaceGeneration;boolean topSelectionPending;View topTaskPane=new View(ctx);
 static class Roll {void reset(boolean b){}}Roll topRoll=new Roll();
 static class State {void sceneChanged(){}}State topTaskState=new State();
 void cancelTopTaskTransition(){}
 static class MiStepClipboard {
  static MiStepClipboard get(Context c){return new MiStepClipboard();}
  void close(){clipboardCloses++;}
 }
 static class MiStepScanner {static void closeImmediately(){scannerCloses++;}}
 void releaseTopTask(boolean front,boolean dismissed,Runnable after){releases++;}
 void captureMainIntoTop(){captures++;}void updateTopTaskGeometry(){updates++;}
 __HOST_METHODS__
}
public class TabletHeaderRegression {
 static int checks;
 static void check(boolean value,String reason){checks++;if(!value)throw new AssertionError(reason);}
 static void layout(TestBar bar,FrameLayout header,int width,int height){
  header.measure(width,height);header.layout(0,0,width,height);
  var h=(TestBar.ControlsHeader)header;
  check(h.title.left+h.title.right==width,"title remains centered");
  h.onSizeChanged(width,height,0,0);
  Canvas well=new Canvas();
  h.onDraw(well);
  check(well.drawn!=null&&well.drawn.left==width-well.drawn.right
    &&well.drawn.top==0&&well.drawn.bottom==height,
   "toolbar glass spans edge-to-edge and fills the whole row");
  check(Math.abs(well.radius-(well.drawn.bottom-well.drawn.top)/2f)<.01f,
   "capsule corner radius is half of its painted height");
  check(h.title.left==width-h.title.right,"the title slot stays centered");
  check(h.title.right-h.title.left>0&&h.title.right-h.title.left<=width-2*bar.geometry.edge,
   "the centered Mi Step text slot stays inside the toolbar glass");
  List<View> visible=new ArrayList<>();
  for(View child:h.children)if(child.getVisibility()==View.VISIBLE){
   check(child.left>=0&&child.top==0&&child.right<=width&&child.bottom==height,
    "every visible title control fits the physical toolbar");
   visible.add(child);
  }
  visible.sort(Comparator.comparingInt(v->v.left));
  for(int i=1;i<visible.size();i++)check(visible.get(i-1).right<=visible.get(i).left,
    "title controls and centered title never overlap");
 }
 static void side(TestBar.ControlsHeader h,boolean mainRight){
  check(h.exit.exitLeft==mainRight,"exit arrow follows the main side");
  for(View control:new View[]{h.exit,h.settings,h.clipboard,h.shot})
   if(control.getVisibility()==View.VISIBLE)
    check(mainRight?control.right<=h.title.left:control.left>=h.title.right,
     "exit/settings/clipboard/screenshot group follows the main side");
  for(View control:new View[]{h.tools,h.moveLeft,h.moveRight,h.torch,h.record})
   if(control.getVisibility()==View.VISIBLE)
    check(mainRight?control.left>=h.title.right:control.right<=h.title.left,
     "move main/tools group mirrors to the opposite side");
 }
 static void controls(TestBar.ControlsHeader h,float alpha,boolean enabled){
  for(View control:h.children)if(control instanceof MiStepIconButton&&control.getVisibility()==View.VISIBLE){
   check(control.alpha==alpha,"every visible button participates in the swap opacity");
   check(control.enabled==enabled,"every visible button participates in swap input blocking");
  }
  check(h.title.alpha==1f,"centered title stays stable during button exchange");
 }
 public static void main(String[] args){
  for(int[] screen:new int[][]{{3048,2032},{2560,1600},{1280,800}})
   for(float density:new float[]{1,1.5f,2.5f}){
    Context c=new Context();c.resources.metrics.density=density;c.resources.metrics.scaledDensity=density*1.6f;
    TestBar bar=new TestBar(c);int[] extras={0,0};
    var h=(TestBar.ControlsHeader)bar.createTabletHeader(Math.round(36*density),()->extras[0]++);
    check(h.buttons.length==8&&h.children.size()==10,"eight original actions plus tools and title; no extra collect button");
    check(bar.header.getVisibility()==View.GONE,"drawer cannot duplicate the permanent header");
    layout(bar,h,screen[0],Math.round(36*density));
    for(var button:h.buttons)button.performClick();
    for(String action:new String[]{"exit","settings","clipboard","moveLeft","moveRight","torch","shot","record"})
     check(bar.actions.getOrDefault(action,0)==1,"toolbar action connected: "+action);
    h.tools.performClick();
    check(extras[0]==1,"tool expansion entry works");
    for(boolean mainRight:new boolean[]{false,true})for(int mask=0;mask<256;mask++){
     int hidden=0;for(int i=0;i<8;i++)if((mask&(1<<i))!=0)hidden|=1<<WorkspaceOptions.HEADER_IDS[i];
     bar.setMainOnRight(mainRight);
     bar.applyOptions(new WorkspaceOptions(hidden,0));layout(bar,h,screen[0],Math.round(36*density));
     side(h,mainRight);
     for(int i=0;i<8;i++)check((h.buttons[i].getVisibility()==View.GONE)==((mask&(1<<i))!=0),
      "tablet header follows live user visibility choices");
    }
    bar.clearTabletHeader();
    check(bar.tabletHeader==null&&bar.header.getVisibility()==View.VISIBLE,"portrait header restored");
   }
  Context c=new Context();TestBar bar=new TestBar(c);
  bar.setScaleY(.0001f);bar.setTranslationY(606f);
  var animated=(TestBar.ControlsHeader)bar.createTabletHeader(90,()->{});
  check(bar.scaleY==1f&&bar.translationY==0f,"portrait TOP face cannot collapse the landscape tool drawer");
  layout(bar,animated,3048,90);animated.attached=true;
  int originalExit=animated.exit.left,originalTools=animated.tools.left;
  bar.setMainOnRight(true);
  for(View control:animated.children)if(control instanceof MiStepIconButton)
   check(!control.enabled,"all nine tablet controls block input during fade-out");
  check(animated.exit.left==originalExit&&animated.tools.left==originalTools,
   "buttons retain old positions until fade-out completes");
  View.Animator.finishAll();controls(animated,0f,false);
  check(animated.exit.left==originalExit&&animated.tools.left==originalTools,
   "layout waits for the transparent frame");
  layout(bar,animated,3048,90);side(animated,true);controls(animated,0f,false);
  check(animated.exit.left!=originalExit&&animated.tools.left!=originalTools,
   "both original and added button groups exchange positions while hidden");
  View.Animator.finishAll();controls(animated,1f,true);
  bar.setMainOnRight(false);View.Animator.finishAll();controls(animated,0f,false);
  bar.applyOptions(WorkspaceOptions.DEFAULT);
  layout(bar,animated,3048,90);side(animated,false);controls(animated,1f,true);
  View.Animator.finishAll();controls(animated,1f,true);
  bar.setMainOnRight(true);View.Animator.finishAll();layout(bar,animated,3048,90);
  bar.setMainOnRight(false);View.Animator.finishAll();layout(bar,animated,3048,90);
  View.Animator.finishAll();side(animated,false);controls(animated,1f,true);
  bar.measure(3048,606);bar.layout(0,0,3048,606);bar.attached=true;
  bar.setTabletToolsExpanded(false,false);
  check(!bar.listener.covered,"collapsed drawer releases the shared cell presentation gate");
  check(bar.getVisibility()==View.INVISIBLE&&bar.clip.top==90&&bar.clip.bottom==90,
   "collapsed drawer hides all content and preserves the independent title area");
  bar.setTabletToolsExpanded(true,true);
  check(bar.listener.covered,"opening covers real tasks before the first drawer frame");
  check(bar.getVisibility()==View.VISIBLE&&bar.clip.bottom==90&&bar.tabletToolsAnimator!=null,
   "opening starts with a clipped live drawer instead of a visibility jump");
  check(bar.dispatchTouchEvent(new MotionEvent())&&bar.dispatches==0,"opening drawer blocks content actions");
  var opening=bar.tabletToolsAnimator;opening.tick(.5f);
  check(bar.clip.top==90&&bar.clip.bottom==348&&bar.controlCenter.alpha==.5f&&bar.quickRail.alpha==.5f,
   "half-open controls and app rail reveal below the title without changing parent workspace opacity");
  bar.setTabletToolsExpanded(false,true);var closing=bar.tabletToolsAnimator;
  check(bar.listener.covered,"closing holds cells until the final drawer frame");
  opening.end();check(bar.tabletToolsAnimator==closing&&bar.clip.bottom==348,
   "cancelled opening callbacks cannot reopen a closing drawer");
  closing.end();check(bar.getVisibility()==View.INVISIBLE&&bar.clip.bottom==90,"close hides only after its final frame");
  check(!bar.listener.covered,"only final collapse restores the original live cells");
  bar.setTabletToolsExpanded(true,true);bar.tabletToolsAnimator.end();
  check(bar.clip.bottom==606&&bar.controlCenter.alpha==1f&&!bar.dispatchTouchEvent(new MotionEvent())
    &&bar.dispatches==1,"fully expanded drawer restores content interaction");
  bar.clearTabletHeader();
  check(!bar.listener.covered,"rotation to phone-style layout clears the old coverage lease");
  check(bar.clip==null&&bar.controlCenter.alpha==1f&&bar.quickRail.alpha==1f,
   "portrait restoration clears tablet reveal clipping and child opacity");
  HostFixture host=new HostFixture();host.configureTabletTools();
  check(host.root.children.size()==1&&host.tabletTools==host.topBar.tabletHeader,"Host installs the complete header");
  FrameLayout first=host.tabletTools;host.configureTabletTools();
  check(host.root.children.size()==1&&!host.root.children.contains(first),"reconfigure replaces only the old toolbar");
  for(float opacity:new float[]{0f,.5f,1f}){
   host.workspaceAlpha=opacity;host.configureTabletTools();
   check(host.tabletTools.alpha==opacity,"rebuilt tablet title inherits the current workspace opacity");
  }
  var h=host.topBar.tabletHeader;h.tools.performClick();
  check(host.tabletToolsOpen&&host.topBar.getVisibility()==View.VISIBLE&&host.tabletTools.raises>0,
    "tools open above real task panes while permanent header stays on top");
  h.tools.performClick();
  check(!host.tabletToolsOpen&&host.topBar.getVisibility()==View.INVISIBLE
    &&HostFixture.clipboardCloses==1&&HostFixture.scannerCloses==1,"tool close also closes transient panels");
  host.onOpenClipboard();
  check(!host.tabletToolsOpen&&host.topBar.clipboardOpens==1,"the compact header opens clipboard without expanding the drawer");
  host.transferBusy=true;host.onOpenClipboard();
  check(host.topBar.clipboardOpens==1,"clipboard cannot bypass an active task transfer");
  host.transferBusy=false;
  h.tools.performClick();host.onOpenClipboard();
  host.taskCellsCovered=host.topBar.listener.covered;
  check(host.tabletToolsOpen&&!host.canMoveSideRows(),"expanded drawer covers side cells");
  var drag=new ClipboardFixture();
  drag.onDragStarted=host.topBar.clipboardDrag;
  drag.keepForDrag();
  host.taskCellsCovered=host.topBar.listener.covered;
  check(drag.popup.getVisibility()==View.INVISIBLE&&drag.popupDialog.window.flags==MiStepWindowLayers.passthroughFlags(),
    "native drag preserves the source window with passthrough flags");
  check(!host.tabletToolsOpen&&host.canMoveSideRows()&&HostFixture.clipboardCloses==1,
    "successful start immediately releases side drops without destroying their source");
  host.topBar.setDragHint("Drop into app");
  check("Drop into app".equals(h.title.text),"the visible compact header shows the drop hint");
  host.configureTabletTools();
  check("Drop into app".equals(host.topBar.tabletHeader.title.text),"rebuilt header carries the current hint");
  host.topBar.setDragHint(null);
  check("Mi Step".equals(host.topBar.tabletHeader.title.text),"ending the drag restores the visible title");
  var paste=new ClipboardFixture();
  paste.pasteHistoryText("sample");
  check(paste.popup==null&&paste.copied==0&&MiStepEditorPaste.reads==1&&paste.main.queue.size()==1,
    "close the popup and retry while its original editor is regaining focus");
  MiStepEditorPaste.result=MiStepEditorPaste.Result.PASTED;paste.main.tick();
  check(paste.copied==0&&paste.main.queue.isEmpty()&&Toast.shown==1,"paste once after focus returns");
  MiStepEditorPaste.result=MiStepEditorPaste.Result.FOCUS_PENDING;
  paste=new ClipboardFixture();paste.pasteHistoryText("sample");paste.close();paste.main.tick();
  check(paste.main.queue.isEmpty()&&paste.copied==0&&MiStepEditorPaste.reads==3,
    "a newer popup or exit cancels a pending paste");
  paste=new ClipboardFixture();paste.pasteHistoryText("sample");SystemClock.now=500L;paste.main.tick();
  check(paste.main.queue.isEmpty()&&paste.copied==1,"bounded focus wait falls back to copying");
  host.topBar.attached=true;host.topBar.measure(3048,606);
  Bitmap oldSize=new Bitmap(),soft=new Bitmap();
  host.topBar.setWallpaperBackdrop(oldSize,soft,3048,2032);
  check(oldSize.reads==64&&ControlCenterInk.light(),"larger display uses the cached bitmap's own bounds");
  host.topBar.setWallpaperBackdrop(oldSize,soft,1200,2608);
  check(oldSize.reads==64,"geometry change does not re-sample the same wallpaper");
  Bitmap bright=new Bitmap();bright.color=0xffffffff;
  host.topBar.setWallpaperBackdrop(bright,soft,1200,2608);
  check(bright.reads==64&&!ControlCenterInk.light(),"switching bitmaps updates the ink");
  check(host.topBar.background==null,"wallpaper refresh cannot reintroduce the tablet drawer white wash");
  host.topBar.setTabletToolsExpanded(true,true);var pending=host.topBar.tabletToolsAnimator;
  host.resetTopForSuspend();pending.end();
  check(!host.tabletToolsOpen&&host.topBar.getVisibility()==View.INVISIBLE&&host.topBar.tabletToolsAnimator==null,
   "exit cancels stale drawer frames and closes the real drawer");
  host.configureTabletTools();check(!host.tabletToolsOpen&&host.topBar.getVisibility()==View.INVISIBLE,
   "next workspace entry starts collapsed");
  host.layout=MiStepLayout.of(2032,3048,false,2.5f,true);host.topFace=false;host.configureTabletTools();
  check(host.tabletTools==null&&host.topBar.tabletHeader==null&&host.topBar.header.getVisibility()==View.VISIBLE,
    "portrait transition restores the original header without stale toolbar");
  check(host.topBar.background instanceof WallpaperCropDrawable
   &&((WallpaperCropDrawable)host.topBar.background).bitmap==soft,
   "portrait restores the soft wallpaper, not the glass source");
  host.topBar.header.moveLeft.performClick();host.topBar.header.moveRight.performClick();
  check(host.topBar.actions.getOrDefault("moveLeft",0)==1
   &&host.topBar.actions.getOrDefault("moveRight",0)==1,"phone buttons route their own directions");
  System.out.println("Production tablet header layout/actions/options/lifecycle checks="+checks+" passed (fake UI)");
 }
}
""".replace("__HEADER_METHODS__", header_methods).replace("__HOST_METHODS__", host_methods)
   .replace("__CLIPBOARD_METHODS__", clipboard_methods)
}
paths = []
for relative, content in files.items():
    path = out / relative
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")
    paths.append(str(path))
jdk = Path(os.environ["MISTEP_JAVA_BIN"])
subprocess.run([str(jdk / "javac.exe"), "-encoding", "UTF-8", "--release", "17", "-d", str(out),
                *(str(src / name) for name in (
                    "MiStepLayout.java", "WorkspaceOptions.java", "TopBarGeometry.java",
                    "TopBarSwapAnimation.java", "ControlCenterCapsule.java", "ControlCenterInk.java",
                    "WallpaperInk.java")), *paths], check=True)
subprocess.run([str(jdk / "java.exe"), "-cp", str(out),
                "com.jiusis.mistep.TabletHeaderRegression"], check=True)
