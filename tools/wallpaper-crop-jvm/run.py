import os
"""Exercise production wallpaper projection across independently clipped segments."""
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
src = root / 'module/src/main/java/com/jiusis/mistep'
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
files = {
'android/graphics/Bitmap.java': 'package android.graphics; public class Bitmap { public int getWidth(){return 360;} public int getHeight(){return 782;} public boolean isRecycled(){return false;} }',
'android/graphics/ColorFilter.java': 'package android.graphics; public class ColorFilter {}',
'android/graphics/Paint.java': 'package android.graphics; public class Paint {public int color,alpha=255;public Paint(){}public Paint(int f){}public void setColor(int c){color=c;}public void setAlpha(int a){alpha=a;}public void setColorFilter(ColorFilter f){} }',
'android/graphics/Rect.java': 'package android.graphics; public class Rect { public int left,top,right,bottom;public Rect(){}public Rect(int a,int b,int c,int d){set(a,b,c,d);}public void set(int a,int b,int c,int d){left=a;top=b;right=c;bottom=d;}public int width(){return right-left;}public int height(){return bottom-top;}public boolean isEmpty(){return width()<=0||height()<=0;} }',
'android/graphics/RectF.java': 'package android.graphics; public class RectF {public float left,top,right,bottom;public RectF(Rect r){this(r.left,r.top,r.right,r.bottom);}public RectF(RectF r){this(r.left,r.top,r.right,r.bottom);}public RectF(float a,float b,float c,float d){left=a;top=b;right=c;bottom=d;} }',
'android/graphics/Canvas.java': r'''package android.graphics;
public class Canvas {
 public Rect source,destination,clip;public RectF excluded;public int depth,tint,alpha;
 public int save(){return ++depth;}
 public void restoreToCount(int v){depth=v-1;}
 public boolean clipRect(Rect r){clip=new Rect(r.left,r.top,r.right,r.bottom);return true;}
 public boolean clipOutRect(float a,float b,float c,float d){excluded=new RectF(a,b,c,d);return true;}
 public void drawBitmap(Bitmap b,Rect r,Rect d,Paint p){
  source=r;destination=new Rect(d.left,d.top,d.right,d.bottom);alpha=p.alpha;
 }
 public void drawRect(Rect r,Paint p){tint=p.color;}
}''',
'android/graphics/drawable/Drawable.java': 'package android.graphics.drawable; import android.graphics.*;public abstract class Drawable {private Rect bounds=new Rect();public int invalidations;public Rect getBounds(){return bounds;}public void setBounds(int a,int b,int c,int d){bounds.set(a,b,c,d);}public void invalidateSelf(){invalidations++;}public abstract void draw(Canvas c);public abstract void setAlpha(int a);public abstract void setColorFilter(ColorFilter f);public abstract int getOpacity(); }',
'WallpaperCropRegression.java': r'''package com.jiusis.mistep;
import android.graphics.*;
public class WallpaperCropRegression {
 static int checks;static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
 static void segment(Bitmap bitmap,int screenW,int screenH,int left,int top,int w,int h,int tint){
  WallpaperCropDrawable drawable=new WallpaperCropDrawable(bitmap,screenW,screenH,left,top,tint);
  drawable.setBounds(7,11,w+7,h+11);
  Canvas canvas=new Canvas();drawable.draw(canvas);
  check(canvas.clip.left==7&&canvas.clip.top==11&&canvas.clip.width()==w&&canvas.clip.height()==h,
    "each segment clips to its own drawable bounds");
  Rect dest=canvas.destination;
  check(canvas.source==null&&dest.left+left==7&&dest.top+top==11
    &&dest.width()==screenW&&dest.height()==screenH,
    "each clip shares the exact full-screen wallpaper transform");
  check(canvas.tint==tint&&canvas.alpha==255&&canvas.depth==0,"tint and canvas state are preserved");
  drawable.setScreenOrigin(left+3,top+5);
  Canvas moved=new Canvas();drawable.draw(moved);
  check(moved.destination.left==dest.left-3&&moved.destination.top==dest.top-5
    &&drawable.invalidations==1,"moving a View updates the shared projection");
 }
 public static void main(String[]args){
  for(int tint:new int[]{0x1fffffff,0x26000000}){
   Bitmap bitmap=new Bitmap();
   segment(bitmap,3048,2032,0,90,763,516,tint);
   segment(bitmap,3048,2032,763,90,762,516,tint);
   segment(bitmap,1200,2608,897,655,303,650,tint);
   segment(bitmap,1200,2608,897,1305,303,653,tint);
  }
  var d=new WallpaperCropDrawable(new Bitmap(),3048,2032,2144,606,0x1fffffff);
  d.setBounds(0,0,904,1426);var hole=new RectF(1000,300,3048,2032);d.setMainHole(hole);hole.left=0;
  Canvas c=new Canvas();d.draw(c);
  check(c.excluded.left==-1144&&c.excluded.top==-306,"physical moving-main hole converts to local wallpaper origin and owns its copy");
  check(c.depth==0&&c.alpha==255,"background exclusion preserves opaque wallpaper and restores canvas state");
  d.setMainHole(null);c=new Canvas();d.draw(c);check(c.excluded==null,"portrait clears moving-main exclusion");
  System.out.println("actual wallpaper sampling checks="+checks+" passed");
 }
}'''
}
paths = []
for name, text in files.items():
    path = out / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding='utf8')
    paths.append(str(path))
jdk = Path(os.environ["MISTEP_JAVA_BIN"])
subprocess.run([str(jdk/'javac.exe'), '-encoding', 'UTF-8', '--release', '17', '-d', str(out),
                str(src/'WallpaperCropDrawable.java'), str(src/'MiStepLayout.java'), *paths], check=True)
subprocess.run([str(jdk/'java.exe'), '-cp', str(out), 'com.jiusis.mistep.WallpaperCropRegression'], check=True)
