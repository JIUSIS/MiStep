import os
"""Run the actual Host empty-cell painter at both layout orientations and buffer scales."""
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
src = root / 'module/src/main/java/com/jiusis/mistep'
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
source = (src / 'MiStepHost.java').read_text(encoding='utf-8-sig')
def extract(name):
    start = source.index('    private void ' + name + '(')
    brace = source.index('{', start)
    depth, end = 1, brace + 1
    while depth:
        if source[end] == '{': depth += 1
        elif source[end] == '}': depth -= 1
        end += 1
    return source[start:end]

method = extract('drawLiveEmptyHints')
canvas = r'''package android.graphics;
import java.util.*;
public class Canvas {
 public double x,y,sx=1,sy=1;public int clips,colors,lastColor,plusLines;
 public ArrayList<double[]> stack=new ArrayList<>(),lines=new ArrayList<>();
 public int save(){int n=stack.size();stack.add(new double[]{x,y,sx,sy});return n;}
 public void restoreToCount(int n){while(stack.size()>n){double[] a=stack.remove(stack.size()-1);x=a[0];y=a[1];sx=a[2];sy=a[3];}}
 public void scale(float a,float b){sx*=a;sy*=b;}
 public void translate(float a,float b){x+=a*sx;y+=b*sy;}
 public void drawColor(int color){colors++;lastColor=color;}
 public void drawLine(float a,float b,float c,float d,Paint paint){
  plusLines++;
  lines.add(new double[]{x+(a+c)*.5*sx,y+(b+d)*.5*sy});
 }
 public boolean clipRect(int a,int b,int c,int d){if(c<=0||d<=0)throw new AssertionError("invalid empty crop");clips++;return true;}
}'''
body = r'''package com.jiusis.mistep;
import android.graphics.Canvas;
public class EmptyHostRegression {
 static class LiveSwapVisualLease {static void writeAlpha(View v,float a){v.setAlpha(a);}}
 static int checks;static void check(boolean b,String s){checks++;if(!b)throw new AssertionError(s);}
 static final int SLOT_COUNT=5;
 int CELL_SLOT_COUNT=4;
 static class HyperOsStyle {static int tint=0x1fffffff;static int topWallpaperTint(Object ctx){return tint;}static int textSecondary(Object ctx){return 0xff777777;}static float dp(Object ctx,float value){return value;}}
 Object ctx=new Object();
 static class View {static final int VISIBLE=0;int visibility;float sx=1,sy=1,alpha=1;int getVisibility(){return visibility;}void setScaleX(float v){sx=v;}void setScaleY(float v){sy=v;}void setAlpha(float v){alpha=v;}}
 static class Slot {boolean occupied;View hint=new View();}
 static class Bitmap {int w,h;Bitmap(int a,int b){w=a;h=b;}int getWidth(){return w;}int getHeight(){return h;}}
 Slot[] slots=new Slot[SLOT_COUNT];Bitmap wallpaperBackdrop;
 EmptyHostRegression(int w,int h){wallpaperBackdrop=new Bitmap(w,h);for(int i=1;i<SLOT_COUNT;i++)slots[i]=new Slot();slots[1].occupied=true;}
 __METHOD__
 __HIGHLIGHT__
 __PLUS__
 void checkPlus(Canvas c,int i,MiStepLayout geometry,int slot){
  int[] r=geometry.cellBounds(slot-1);
  double x=(r[0]+r[2])*.5*wallpaperBackdrop.w/geometry.width;
  double y=(r[1]+r[3])*.5*wallpaperBackdrop.h/geometry.height;
  for(int line=i*2;line<i*2+2;line++){
   double[] center=c.lines.get(line);
   check(Math.abs(center[0]-x)<.001&&Math.abs(center[1]-y)<.001,
     "plus follows the cell center at the wallpaper buffer scale");
  }
 }
 void run(boolean right,boolean tablet){
  int w=tablet?3048:1200,h=tablet?2032:2608;
  var a=MiStepLayout.of(w,h,right,2.75f,tablet);var b=MiStepLayout.of(w,h,!right,2.75f,tablet);
  CELL_SLOT_COUNT=1+a.cellCount;
  Canvas c=new Canvas();
  drawLiveEmptyHints(c,a,b,0);
  int positions=tablet?1:2;
  int empty=(a.cellCount-1)*positions;
  check(c.plusLines==empty*2&&c.clips==empty,"only empty cells paint a plus in each visible position");
  check(c.colors==1&&c.lastColor==HyperOsStyle.tint,"temporary wallpaper gaps use the resting tint exactly once");
  for(int i=0;i<empty;i++)checkPlus(c,i,i%positions==0?a:b,2+i/positions);
  check(c.stack.isEmpty()&&c.x==0&&c.y==0&&c.sx==1&&c.sy==1,"canvas state always restored");
  slots[2].hint.visibility=8;
  for(int i=3;i<CELL_SLOT_COUNT;i++)slots[i].occupied=true;
  c=new Canvas();drawLiveEmptyHints(c,a,b,0);
  check(c.lines.isEmpty(),"hidden hints and newly occupied cells never enter background");
 }
 void reveal(boolean right){
  var geometry=MiStepLayout.of(1200,2608,right,2.75f);
  for(int selected=1;selected<CELL_SLOT_COUNT;selected++){
   for(int i=1;i<CELL_SLOT_COUNT;i++){slots[i].occupied=i==selected;slots[i].hint.visibility=i==selected?8:0;}
   Canvas c=new Canvas();drawLiveEmptyHints(c,geometry,geometry,1<<selected);
   check(c.colors==1&&c.lastColor==HyperOsStyle.tint,"collect/Home/compaction backdrop retains resting theme tint");
   check(c.plusLines==6&&c.clips==3,"revealed and empty cells paint only their pluses");
   for(int i=1;i<CELL_SLOT_COUNT;i++)checkPlus(c,i-1,geometry,i);
   check(slots[selected].hint.visibility==8&&slots[selected].occupied,"painting an empty affordance never changes real task occupancy or live visibility");
   check(c.stack.isEmpty(),"temporary painting releases its transforms");
   setDropHighlight(slots[selected],true);setDropHighlight(slots[selected],false);
   check(slots[selected].hint.alpha==1&&slots[selected].hint.sx==1&&slots[selected].hint.sy==1,"entering and leaving a drop target never pre-dims or enlarges a cell");
  }
  setDropHighlight(null,true);
 }
 public static void main(String[]args){
  for(int tint:new int[]{0x1fffffff,0x26000000}){
   HyperOsStyle.tint=tint;
   for(boolean right:new boolean[]{false,true})for(int[] wh:new int[][]{{1200,2608},{360,782}}){
    new EmptyHostRegression(wh[0],wh[1]).run(right,false);
    new EmptyHostRegression(wh[0],wh[1]).run(right,true);
    new EmptyHostRegression(wh[0],wh[1]).reveal(right);
   }
  }
  System.out.println("actual Host empty controls checks="+checks+" passed");
 }
}'''.replace('__METHOD__', method).replace('__HIGHLIGHT__', extract('setDropHighlight')).replace('__PLUS__', extract('drawEmptyCellPlus'))
cpath = out / 'android/graphics/Canvas.java'
cpath.parent.mkdir(parents=True, exist_ok=True)
cpath.write_text(canvas, encoding='utf8')
ppath = out / 'android/graphics/Paint.java'
ppath.write_text('package android.graphics; public class Paint {public static final int ANTI_ALIAS_FLAG=1;public enum Cap {ROUND}public Paint(int flags){}public void setColor(int color){}public void setStrokeWidth(float width){}public void setStrokeCap(Cap cap){}}', encoding='utf8')
hpath = out / 'EmptyHostRegression.java'
hpath.write_text(body, encoding='utf8')
jdk = Path(os.environ["MISTEP_JAVA_BIN"])
subprocess.run([str(jdk/'javac.exe'), '-encoding', 'UTF-8', '--release', '17', '-d', str(out),
                str(src/'MiStepLayout.java'), str(cpath), str(ppath), str(hpath)], check=True)
subprocess.run([str(jdk/'java.exe'), '-cp', str(out), 'com.jiusis.mistep.EmptyHostRegression'], check=True)
