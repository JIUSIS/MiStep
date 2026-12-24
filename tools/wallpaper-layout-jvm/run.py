"""Run actual Host wallpaper refresh across display capacity changes."""
from pathlib import Path
import os
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
src = root / 'module/src/main/java/com/jiusis/mistep'
source = (src / 'MiStepHost.java').read_text(encoding='utf-8-sig')


def method(signature):
    start = source.find(signature)
    if start < 0:
        return ''
    brace = source.index('{', start)
    depth, end = 1, brace + 1
    while depth:
        depth += (source[end] == '{') - (source[end] == '}')
        end += 1
    return source[start:end]


out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
body = r'''
package com.jiusis.mistep;
public class WallpaperLayoutRegression {
 static int checks;
 static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
 static class Bitmap{boolean recycled;boolean isRecycled(){return recycled;}}
 static class View{
  static final int VISIBLE=0,GONE=8,IMPORTANT_FOR_ACCESSIBILITY_NO=2;
  Object background,params;float alpha;int visibility;
  View(){}View(Object ctx){}
  Object getBackground(){return background;}
  void setBackground(Object b){background=b;}
  void setImportantForAccessibility(int n){}
  void setLayoutParams(Object p){params=p;}
  void setAlpha(float a){alpha=a;}
  void setVisibility(int v){visibility=v;}
  void setContentDescription(String desc){}
 }
 static class TextView extends View{void setText(String s){}void setTextSize(int units,float size){}void setTextColor(int c){}}
 static class FrameLayout extends View{
  void addView(View v){}void addView(View v,int at){}void removeView(View v){}
  static class LayoutParams{
   int leftMargin,topMargin,width,height;
   LayoutParams(int w,int h){width=w;height=h;}
  }
 }
 static class WallpaperCropDrawable{
  Bitmap wallpaper;
  int width,height,x,y,tint;
  WallpaperCropDrawable(Bitmap b,int w,int h,int x,int y,int t){wallpaper=b;width=w;height=h;this.x=x;this.y=y;tint=t;}
  boolean matchesWallpaper(Bitmap b,int w,int h,int t){return wallpaper==b&&width==w&&height==h&&tint==t;}
  void setScreenOrigin(int x,int y){this.x=x;this.y=y;}
  void setMainHole(Object hole){}
 }
 static class HyperOsStyle{
  static Object topBackground(Object c){return new Object();}
  static int topWallpaperTint(Object c){return 0x1fffffff;}
  static int accent(Object c){return 0;}static int textSecondary(Object c){return 0;}
 }
 static class LiquidGlassSpec{static final int TIER_SHADER=1;}
 static class MiStepLiquidGlass{static boolean live(){return false;}static int tier(){return 0;}}
 static class Backdrop{Bitmap wallpaper;int width,height;void set(Bitmap b,int w,int h){wallpaper=b;width=w;height=h;}}
 static class Bar extends View{
  Bitmap glass,strip;
  Backdrop backdrop=new Backdrop();
  void setWallpaperBackdrop(Bitmap glass,Bitmap strip,int w,int h){this.glass=glass;this.strip=strip;}
  Backdrop controlBackdrop(){return backdrop;}
 }
 static class Slot{
  final int index;int sideRow=-1;boolean occupied,parked,sideShown;
  View hint=new TextView();int[]rect;
  Slot(int index){this.index=index;}
 }
 static class LiveSwapVisualLease{static void writeAlpha(View view,float alpha){if(view!=null)view.setAlpha(alpha);}}
 static class TopTaskPane{void occupied(boolean value){}}
 static final int SLOT_MAIN=0,SLOT_TOP=5;
 int screenW,screenH,CELL_SLOT_COUNT;
 Object ctx=new Object();FrameLayout root=new FrameLayout();MiStepLayout layout;
 View mainGapBacking,topStripBacking=new View();View[]sideBackingViews=new View[6];
 Bitmap clearWallpaperBackdrop,softWallpaperBackdrop;
 Slot[]slots=new Slot[8];Bar topBar=new Bar();Bitmap wallpaperBackdrop=new Bitmap();
 TopTaskPane topTaskPane;boolean taskCellsCovered,sideCompacting;float workspaceAlpha=1f;
 void geometry(int w,int h){
  screenW=w;screenH=h;layout=MiStepLayout.of(w,h,false,2.5f,true);CELL_SLOT_COUNT=1+layout.cellCount;
  for(int i=1;i<CELL_SLOT_COUNT;i++)slots[i].rect=layout.cellBounds(i-1);
  slots[SLOT_TOP].rect=layout.tabletLandscape?layout.interactiveBounds():new int[]{0,0,w,layout.topStrip};
 }
 WallpaperLayoutRegression(){for(int i=1;i<6;i++)slots[i]=new Slot(i);}
 void updateWorkspaceBackdropVisibility(){}
 Object workspaceMainHole(){return null;}
 void updateCellSurfaceVisibility(Slot slot){}void ensureCellBackground(Slot slot){}
 __METHOD__
 static void crop(View view,int w,int h,int[]rect,String why){
  check(view.background instanceof WallpaperCropDrawable,why+" has wallpaper");
  WallpaperCropDrawable b=(WallpaperCropDrawable)view.background;
  check(b.width==w&&b.height==h&&b.x==rect[0]&&b.y==rect[1],why+" uses current display coordinates");
 }
 static void style(View view,Bitmap blur,int tint,String why){
  check(view.background instanceof WallpaperCropDrawable,why+" has a wallpaper crop");
  WallpaperCropDrawable b=(WallpaperCropDrawable)view.background;
  check(b.wallpaper==blur&&b.tint==tint,why+" uses the shared blur and tint");
 }
 void checkSideStrip() {
  int edge=layout.tabletLandscape ? 0 : layout.topStrip;
  for(int i=1;i<CELL_SLOT_COUNT;i++){
   var p=sideBackingParams(i);
   if(layout.tabletLandscape){
    check(p.leftMargin==edge&&p.topMargin==layout.toolHeight
       &&p.topMargin+p.height==layout.topStrip,"landscape backing spans the row including gaps");
    edge+=p.width;
   } else {
    int left=layout.mainOnRight ? 0 : layout.mainWidth;
    check(p.leftMargin==left&&p.topMargin==edge&&p.width==layout.sideWidth,
       "portrait backing spans the column including gaps");
    edge+=p.height;
   }
   if(sideBackingViews[i]!=null){
    crop(sideBackingViews[i],screenW,screenH,
       new int[]{p.leftMargin,p.topMargin},"side wallpaper follows its actual View origin");
   }
  }
  check(edge==(layout.tabletLandscape ? layout.width : layout.height),"segments cover the entire strip");
 }
 public static void main(String[]args){
  WallpaperLayoutRegression h=new WallpaperLayoutRegression();h.geometry(2032,3048);
  for(int i=1;i<5;i++)h.sideBackingViews[i]=new View();
  h.clearWallpaperBackdrop=new Bitmap();h.softWallpaperBackdrop=new Bitmap();
  h.geometry(3048,2032);h.applyWallpaperBackdrops();
  check(h.topBar.glass==h.clearWallpaperBackdrop,"glass keeps the clear source");
  check(h.topBar.strip==h.softWallpaperBackdrop
   &&((WallpaperCropDrawable)h.topStripBacking.background).wallpaper==h.softWallpaperBackdrop,
   "strip and fallback toolbar paint the same soft wallpaper");
  int tint=HyperOsStyle.topWallpaperTint(h.ctx);
  for(int i=1;i<5;i++){
   style(h.sideBackingViews[i],h.wallpaperBackdrop,tint,"side backing "+i);
   check(h.slots[i].hint.background==null,"empty landscape hint is transparent slot "+i);
  }
  h.checkSideStrip();
  style(h.mainGapBacking,h.wallpaperBackdrop,tint,"tablet main gap");
  style(h.sideBackingViews[SLOT_TOP],h.wallpaperBackdrop,tint,"tablet upper backing");
  crop(h.slots[SLOT_TOP].hint,3048,2032,h.slots[SLOT_TOP].rect,"tablet empty upper task");
  style(h.slots[SLOT_TOP].hint,h.wallpaperBackdrop,tint,"tablet empty upper task");
  h.softWallpaperBackdrop=null;h.applyWallpaperBackdrops();
  check(h.topBar.strip==h.wallpaperBackdrop
   &&((WallpaperCropDrawable)h.topStripBacking.background).wallpaper==h.wallpaperBackdrop,
   "strip still blurs if the light blur cannot be generated");
  check(h.slots[4].hint.background==null,"fallback blur is never added to the fourth hint");
  h.slots[2].occupied=true;
  h.sideBackingViews[1]=null;h.geometry(2032,3048);h.applyWallpaperBackdrops();
  h.checkSideStrip();
  check(h.slots[1].hint.background==null,"portrait hint stays transparent without a backing");
  crop(h.slots[SLOT_TOP].hint,2032,3048,h.slots[SLOT_TOP].rect,"phone empty upper task");
  style(h.slots[SLOT_TOP].hint,h.wallpaperBackdrop,tint,"phone empty upper task");
  h.updateHint(h.slots[2]);
  check(h.slots[2].hint.visibility==View.GONE,"occupied small window hides the add affordance");
  check(((WallpaperCropDrawable)h.sideBackingViews[2].background).wallpaper==h.wallpaperBackdrop,
    "occupied side backing uses the shared blur fallback");
  h.geometry(3048,2032);h.slots[2].occupied=false;h.slots[3].hint=null;h.applyWallpaperBackdrops();
  h.updateHint(h.slots[2]);
  check(h.slots[2].hint.visibility==View.VISIBLE&&h.slots[2].hint.background==null,
    "retired task immediately shows a transparent add affordance");
  h.slots[4].occupied=true;h.slots[4].parked=true;h.applyWallpaperBackdrops();
  h.updateHint(h.slots[4]);
  check(h.slots[4].hint.visibility==View.VISIBLE&&h.slots[4].hint.background==null,
    "parked task keeps its restore action without a placeholder card");
  h.clearWallpaperBackdrop=null;h.applyWallpaperBackdrops();
  check(h.slots[4].hint.background==null,"wallpaper refresh never adds a parked card");

  h.geometry(1200,2608);h.wallpaperBackdrop.recycled=true;
  h.clearWallpaperBackdrop=new Bitmap();h.softWallpaperBackdrop=new Bitmap();
  Slot promoted=new Slot(6);
  h.slots[6]=promoted;
  promoted.sideRow=4;promoted.sideShown=true;promoted.rect=h.layout.cellBounds(2);
  promoted.occupied=true;
  h.applyWallpaperBackdrops();
  promoted.occupied=false;
  h.updateHint(promoted);
  check(promoted.hint.visibility==View.VISIBLE,"promoting a task exposes its add hint");
  check(promoted.hint.background==null,"first empty frame has no per-slot wallpaper");
  style(h.sideBackingViews[2],h.softWallpaperBackdrop,tint,"side backing with only the light blur available");
  promoted.rect=h.layout.cellBounds(1);
  h.applyWallpaperBackdrops();
  check(promoted.hint.background==null,"visible scrolling rows share the fixed background");
  h.softWallpaperBackdrop.recycled=true;h.applyWallpaperBackdrops();
  check(promoted.hint.background==null&&h.sideBackingViews[2].background==null,
    "clear wallpaper is never substituted for the blur in empty slots or gaps");
  h.wallpaperBackdrop=new Bitmap();h.slots[SLOT_TOP].occupied=true;h.applyWallpaperBackdrops();
  check(h.slots[SLOT_TOP].hint.background==null,"an occupied upper task retains its hidden hint");
  h.slots[SLOT_TOP].occupied=false;h.updateHint(h.slots[SLOT_TOP]);
  style(h.slots[SLOT_TOP].hint,h.wallpaperBackdrop,tint,"upper task after returning to empty");
  System.out.println("actual Host wallpaper layout checks="+checks+" passed");
 }
}
'''.replace('__METHOD__', '\n'.join(map(method, (
    '    private Bitmap slotWallpaperBackdrop() {',
    '    private void applyWallpaperBackdrops() {',
    '    private void refreshTopHintBackdrop(Slot slot) {',
    '    private int[] sideBackingBounds(int slotIndex) {',
    '    private FrameLayout.LayoutParams sideBackingParams(int slotIndex) {',
    '    private void updateHint(Slot slot) {',
    '    private boolean presentsSlot(Slot slot) {',
))))
java = out / 'WallpaperLayoutRegression.java'
java.write_text(body, encoding='utf-8')
typed_value = out / 'android/util/TypedValue.java'
typed_value.parent.mkdir(parents=True, exist_ok=True)
typed_value.write_text(
    'package android.util; public class TypedValue {public static final int COMPLEX_UNIT_SP=2;}',
    encoding='utf-8')
jdk = Path(os.environ['MISTEP_JAVA_BIN'])
subprocess.run([str(jdk/'javac.exe'), '-encoding', 'UTF-8', '--release', '17', '-d', str(out),
                str(src/'MiStepLayout.java'), str(java), str(typed_value)], check=True)
subprocess.run([str(jdk/'java.exe'), '-cp', str(out), 'com.jiusis.mistep.WallpaperLayoutRegression'], check=True)
