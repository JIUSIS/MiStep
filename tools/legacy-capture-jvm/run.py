"""Replay the production Android 13 display crop with a legacy SurfaceControl."""
from pathlib import Path
import os
import subprocess
import sys

out = Path(sys.argv[1])
root = Path(__file__).resolve().parents[2]
jdk = Path(os.environ["MISTEP_JAVA_BIN"])
deps = [os.environ["MISTEP_CLASSES"], os.environ["MISTEP_ANDROID_JAR"],
        str(root / "libs/xposed-api-82.jar")]
files = {
    "android/graphics/Rect.java": """
package android.graphics;
public record Rect(int left, int top, int right, int bottom) {
 public Rect(Rect src) { this(src.left,src.top,src.right,src.bottom); }
 public int width() {return right-left;} public int height() {return bottom-top;}
 public boolean isEmpty() {return width()<=0 || height()<=0;}
}""",
    "android/graphics/Bitmap.java": """
package android.graphics;
public class Bitmap {
 public boolean recycled;
 public enum Config {ARGB_8888}
 public Bitmap copy(Config format, boolean mutable) {return new Bitmap();}
 public void recycle() {recycled=true;}
}""",
    "android/hardware/HardwareBuffer.java": """
package android.hardware;
public record HardwareBuffer(int width,int height) implements AutoCloseable {
 public static int closed;
 public int getWidth(){return width;} public int getHeight(){return height;}
 public void close(){closed++;}
}""",
    "android/os/Build.java":
        "package android.os;public class Build{public static class VERSION{public static int SDK_INT=33;}}",
    "android/content/Context.java": """
package android.content;
public class Context {
 public final android.app.KeyguardManager guard=new android.app.KeyguardManager();
 public <T> T getSystemService(Class<T> type){return type.cast(guard);}
 public ClassLoader getClassLoader(){return getClass().getClassLoader();}
}""",
    "android/app/KeyguardManager.java":
        "package android.app;public class KeyguardManager{public boolean locked;public boolean isKeyguardLocked(){return locked;}}",
    "android/util/Log.java":
        "package android.util;public class Log{public static int w(String tag,String note){return 0;}}",
    "android/view/DisplayAddress.java": """
package android.view;
public class DisplayAddress {
 public static class Physical {public long getPhysicalDisplayId(){return 123L;}}
}""",
    "android/hardware/display/DisplayManagerGlobal.java": """
package android.hardware.display;
public class DisplayManagerGlobal {
 public static DisplayManagerGlobal getInstance() { return new DisplayManagerGlobal(); }
 public static class Info {public Object address=new android.view.DisplayAddress.Physical();}
 public Info getDisplayInfo(int id){if(id!=0)throw new AssertionError("default logical display");return new Info();}
}""",
    "android/view/SurfaceControl.java": """
package android.view;
import android.graphics.*;
import android.hardware.HardwareBuffer;
import android.os.IBinder;
public class SurfaceControl {
 public static boolean secure,wrongSize;
 public static int calls,wraps;
 public static Bitmap frame;
 public static DisplayCaptureArgs.Builder request;
 public static IBinder getPhysicalDisplayToken(long id){
  if(id!=123L)throw new AssertionError("physical display id");
  return (IBinder)java.lang.reflect.Proxy.newProxyInstance(IBinder.class.getClassLoader(),
           new Class<?>[]{IBinder.class},(p,m,a)->null);
 }
 public static class DisplayCaptureArgs {
  public static class Builder {
   public int width,height; public Rect crop; public boolean secure=true,protectedContent=true;
   public Builder(IBinder token){if(token==null)throw new AssertionError("missing token");}
   public void setSourceCrop(Rect region){crop=region;}
   public void setSize(int w,int h){width=w;height=h;}
   public void setCaptureSecureLayers(boolean value){secure=value;}
   public void setAllowProtected(boolean value){protectedContent=value;}
   public Builder build(){return this;}
  }
 }
 public static Object captureDisplay(DisplayCaptureArgs.Builder args){calls++;request=args;return new Result();}
 public static class Result {
  public boolean containsSecureLayers(){return secure;}
  public HardwareBuffer getHardwareBuffer(){
   return wrongSize || request.width==0 ? new HardwareBuffer(1080,2460)
            : new HardwareBuffer(request.width,request.height);}
  public Bitmap asBitmap(){wraps++;frame=new Bitmap();return frame;}
 }
}""",
    "de/robv/android/xposed/XposedHelpers.java": """
package de.robv.android.xposed;
import java.lang.reflect.*;
public class XposedHelpers {
 public static Class<?> findClassIfExists(String name,ClassLoader loader){
  try{return Class.forName(name,false,loader);}catch(ClassNotFoundException e){return null;}
 }
 public static Class<?> findClass(String name,ClassLoader loader){return findClassIfExists(name,loader);}
 public static Object newInstance(Class<?> type,Object...args){
  try{return type.getConstructors()[0].newInstance(args);}catch(Exception e){throw new AssertionError(e);}
 }
 public static Object getObjectField(Object o,String name){
  try{return o.getClass().getField(name).get(o);}catch(Exception e){throw new AssertionError(e);}
 }
 public static Object callStaticMethod(Class<?> type,String name,Object...args){return invoke(type,null,name,args);}
 public static Object callMethod(Object o,String name,Object...args){return invoke(o.getClass(),o,name,args);}
 private static Object invoke(Class<?> type,Object o,String name,Object[] args){
  try{for(Method m:type.getMethods())
       if(m.getName().equals(name)&&m.getParameterCount()==args.length)return m.invoke(o,args);}
  catch(ReflectiveOperationException e){throw new AssertionError(e);}
  throw new NoSuchMethodError(name);
 }
}""",
    "com/jiusis/mistep/RuntimeDiagnosticEvents.java":
        "package com.jiusis.mistep;final class RuntimeDiagnosticEvents{static void event(String note){}}",
    "com/jiusis/mistep/LegacyCaptureRegression.java": """
package com.jiusis.mistep;
import android.content.Context;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.view.SurfaceControl;
public class LegacyCaptureRegression {
 private static int checks;
 private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);checks++;}
 public static void main(String[] args){
  Context ctx=new Context();
  Rect crop=new Rect(273,622,1080,2460);
  var bitmap=MiStepDragOcr.capture(ctx,crop);
  check(bitmap!=null&&SurfaceControl.request.width==807&&SurfaceControl.request.height==1838,
        "legacy crop must set output size, not full display");
  check(crop.equals(SurfaceControl.request.crop)&&crop!=SurfaceControl.request.crop,"absolute crop copied");
  check(!SurfaceControl.request.secure&&!SurfaceControl.request.protectedContent,"capture excludes protected content");
  check(bitmap!=SurfaceControl.frame&&SurfaceControl.frame.recycled&&HardwareBuffer.closed==1,"only software copy survives");
  check(MiStepDragOcr.capture(ctx,new Rect(0,0,400,5000))!=null
        &&SurfaceControl.request.width==328&&SurfaceControl.request.height==4096,"scaled output dimensions");
  SurfaceControl.secure=true;
  check(MiStepDragOcr.capture(ctx,crop)==null&&HardwareBuffer.closed==3&&SurfaceControl.wraps==2,
        "secure result closes buffer without wrapping");
  SurfaceControl.secure=false;SurfaceControl.wrongSize=true;
  check(MiStepDragOcr.capture(ctx,crop)==null&&HardwareBuffer.closed==4&&SurfaceControl.wraps==2,
        "unexpected output size closes buffer without using pixels");
  ctx.guard.locked=true;
  check(MiStepDragOcr.capture(ctx,crop)==null&&SurfaceControl.calls==4,"lock screen aborts before capture");
  System.out.println("A13 production capture checks="+checks+" passed");
 }
}""",
}
paths = []
for name, body in files.items():
    path = out / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(body, encoding="utf-8")
    paths.append(str(path))
subprocess.run([str(jdk / "javac.exe"), "--release", "17", "-cp", os.pathsep.join(deps),
                "-d", str(out), *paths], check=True)
subprocess.run([str(jdk / "java.exe"), "-cp", os.pathsep.join([str(out), *deps]),
                "com.jiusis.mistep.LegacyCaptureRegression"], check=True)
