"""Replay production control observers across Android 13 visibility and modern detach."""
import os
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
src = root / "module/src/main/java/com/jiusis/mistep/MiStepControlCenter.java"
source = src.read_text(encoding="utf-8")
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)


def member(signature):
    start = source.index(signature)
    end = source.index("{", start) + 1
    depth = 1
    while depth:
        depth += (source[end] == "{") - (source[end] == "}")
        end += 1
    return source[start:end]


methods = member("    private final Runnable observeVisibleControls") + ";\n"
methods += "\n".join(member(signature) for signature in (
    "    @Override protected void onAttachedToWindow(",
    "    @Override public void onVisibilityAggregated(",
    "    private void startObservingControls(",
    "    @Override protected void onDetachedFromWindow(",
    "    private void stopObservingControls(",
))

java = r'''
import java.util.*;
import java.util.function.IntConsumer;

class Build { static class VERSION { static int SDK_INT=33; } }
class Handler {
 final List<Runnable> pending=new ArrayList<>();
 void post(Runnable r){pending.add(r);}
 void removeCallbacks(Runnable r){pending.removeIf(r::equals);}
 void drain(){var work=new ArrayList<>(pending);pending.clear();work.forEach(Runnable::run);}
}
class View {
 static final int VISIBLE=0;
 boolean attached,shown; int windowVisibility;
 boolean isAttachedToWindow(){return attached;} boolean isShown(){return shown;}
 int getWindowVisibility(){return windowVisibility;}
 protected void onAttachedToWindow(){attached=true;}
 protected void onDetachedFromWindow(){attached=false;}
 public void onVisibilityAggregated(boolean shown){this.shown=shown;}
}
class IntentFilter { IntentFilter(String action){} }
class ContentResolver {
 int registered;
 void registerContentObserver(String name,boolean descendants,Object target){registered++;}
 void unregisterContentObserver(Object target){registered=0;}
}
class Settings {
 static class System {
  static final String SCREEN_BRIGHTNESS="brightness",SCREEN_BRIGHTNESS_MODE="mode";
  static String getUriFor(String name){return name;}
 }
}
class Context {
 static final String DISPLAY_SERVICE="display",CONNECTIVITY_SERVICE="net";
 static final int RECEIVER_EXPORTED=2;
 final ContentResolver resolver=new ContentResolver();
 final DisplayManager displays=new DisplayManager();
 final ConnectivityManager networks=new ConnectivityManager();
 int receivers;
 ContentResolver getContentResolver(){return resolver;}
 Object getSystemService(String s){return DISPLAY_SERVICE.equals(s)?displays:networks;}
 void registerReceiver(Object r,IntentFilter f,int flags){if(++receivers!=1)throw new AssertionError("duplicate volume receiver");}
 void unregisterReceiver(Object r){receivers--;}
}
class DisplayManager {int listeners; void unregisterDisplayListener(Object target){listeners--;}}
class XposedHelpers {
 static java.lang.reflect.Field findFieldIfExists(Class<?> owner,String name){return null;}
 static void callMethod(Object owner,String name,Object... args){((DisplayManager)owner).listeners++;}
}
class NetworkRequest {
 static class Builder {
  Builder removeCapability(int n){return this;} Builder addTransportType(int n){return this;}
  NetworkRequest build(){return new NetworkRequest();}
 }
}
class NetworkCapabilities {static final int NET_CAPABILITY_NOT_VPN=1,TRANSPORT_VPN=2;}
class ConnectivityManager {
 int callbacks;
 void registerNetworkCallback(NetworkRequest r,Object target,Handler h){callbacks++;}
 void unregisterNetworkCallback(Object target){callbacks--;}
}
class MiStepSystemActions {
 static int observers;
 static Runnable observeQuickSetting(String spec,IntConsumer next){observers++;return ()->observers--;}
 static Runnable observeDnd(Context c,IntConsumer next){return observeQuickSetting("dnd",next);}
}
class MiStepOs4Controls {
 static void failed(String name,Throwable error){throw new AssertionError(name,error);}
 static class Tile {void setControlState(int state){}}
 static class Slider {final Object slider=new Object();}
}
class VelocityTracker {void recycle(){}}
class Media {void setActive(boolean active){}}
class de {static class robv {static class android {static class xposed {
 static class XposedBridge {static void log(String s){}}
}}}}
class Panel extends View {
 static final String[] NETWORK_SPECS={"wifi","cell","bt"};
 final MiStepOs4Controls.Tile[] networkTiles={
  new MiStepOs4Controls.Tile(),new MiStepOs4Controls.Tile(),new MiStepOs4Controls.Tile()};
 final MiStepOs4Controls.Tile rotationTile=new MiStepOs4Controls.Tile(),dndTile=new MiStepOs4Controls.Tile();
 final MiStepOs4Controls.Slider volume=null,brightness=null;
 final Handler main=new Handler();
 final Context context=new Context();
 final List<Runnable> releases=new ArrayList<>();
 final Media musicPage=new Media();
 final Object volumeReceiver=new Object(),brightnessObserver=new Object(),
  brightnessDisplayListener=new Object(),vpnCallback=new Object();
 final Runnable brightnessSettled=()->{throw new AssertionError("late brightness settle");};
 boolean listening,brightnessTracking,brightnessCommitPending,volumeTracking;
 int brightnessRevision,reads,gestureFinishes,page;
 float pageOffset;
 VelocityTracker pageVelocity;
 ConnectivityManager networks;
 void finishPage(){} void syncNativeBindings(){} void closeNativeBindings(){}
 void refreshVpn(){} void refreshValues(){reads++;}
 String deviceName(){return "fixture";}
 void closeTilePicker(){} void cancelPageAnimation(){} int pageSpan(){return 1;}
 void finishBrightnessGesture(){brightnessTracking=false;gestureFinishes++;}
 __METHODS__
}
public final class ControlLifecycleReplay {
 static int checks;
 static void check(boolean pass,String why){checks++;if(!pass)throw new AssertionError(why);}
 static void registered(Panel p,boolean yes){
  int n=yes?1:0;
  check(p.listening==yes,"listening state");
  check(p.context.receivers==n,"one volume receiver");
  check(p.context.resolver.registered==4*n,"four brightness content registrations");
  check(p.context.displays.listeners==n,"one display listener");
  check(p.context.networks.callbacks==n,"one network callback");
  check(MiStepSystemActions.observers==5*n,"five tile observers");
 }
 public static void main(String[] args){
  Panel p=new Panel();
  p.onAttachedToWindow();registered(p,false);
  p.onVisibilityAggregated(true);p.onVisibilityAggregated(true);p.main.drain();registered(p,true);
  check(p.reads==1,"duplicates coalesce and opening refreshes controls");
  p.brightnessTracking=p.volumeTracking=p.brightnessCommitPending=true;
  p.main.post(p.brightnessSettled);
  p.onVisibilityAggregated(false);p.main.drain();registered(p,false);
  check(p.attached&&!p.volumeTracking&&!p.brightnessCommitPending&&p.gestureFinishes==1
   &&p.brightnessRevision==1,"hide settles a user adjustment, invalidates old reads, and keeps the view attached");
  p.onVisibilityAggregated(true);p.onVisibilityAggregated(false);p.main.drain();registered(p,false);
  p.windowVisibility=View.VISIBLE;
  p.onVisibilityAggregated(true);p.main.drain();registered(p,true);
  check(p.reads==2,"reentry refreshes once");
  p.onVisibilityAggregated(false);p.onVisibilityAggregated(true);
  p.onDetachedFromWindow();p.main.drain();registered(p,false);
  check(!p.attached&&p.reads==2,"detach cancels a queued rebind");
  for(int sdk=34;sdk<=37;sdk++){
   Build.VERSION.SDK_INT=sdk;
   Panel modern=new Panel();
   modern.onAttachedToWindow();registered(modern,true);
   modern.onVisibilityAggregated(false);modern.main.drain();registered(modern,true);
   modern.onDetachedFromWindow();registered(modern,false);
  }
  System.out.println("Actual control observer lifecycle checks="+checks+" passed");
 }
}
'''

fixture = out / "ControlLifecycleReplay.java"
fixture.write_text(java.replace("__METHODS__", methods), encoding="utf-8")
jdk = Path(os.environ["MISTEP_JAVA_BIN"])
subprocess.run([str(jdk / "javac.exe"), "-encoding", "UTF-8", "--release", "17",
                "-d", str(out), str(fixture)], check=True)
subprocess.run([str(jdk / "java.exe"), "-cp", str(out), "ControlLifecycleReplay"], check=True)
