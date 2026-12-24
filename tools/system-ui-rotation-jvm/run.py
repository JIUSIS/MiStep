import os
"""Exercise the actual native-token owner with independent WM fakes and real role changes."""
from pathlib import Path
import ast, subprocess, sys
ROOT=Path(__file__).resolve().parents[2]
OUT=Path(sys.argv[1]) if len(sys.argv)>1 else ROOT/'build/tests/system-ui-rotation-jvm'
JDK=Path(os.environ["MISTEP_JAVA_BIN"])
tree=ast.parse((ROOT/'tools/live-swap-jvm/run.py').read_text(encoding='utf-8-sig'))
files=next(ast.literal_eval(n.value) for n in tree.body if isinstance(n,ast.Assign) and any(isinstance(t,ast.Name) and t.id=='FILES' for t in n.targets))
fake=OUT/'de/robv/android/xposed/XposedHelpers.java';fake.parent.mkdir(parents=True,exist_ok=True)
fake.write_text(files['de/robv/android/xposed/XposedHelpers.java'],encoding='utf8')
test=OUT/'com/jiusis/mistep/SystemUiRotationRegression.java';test.parent.mkdir(parents=True,exist_ok=True)
test.write_text(r'''package com.jiusis.mistep;
public class SystemUiRotationRegression {
 static int checks;static void check(boolean v,String why){checks++;if(!v)throw new AssertionError(why);}
 static class State {
  Object mRotatedOverrideConfiguration=new Config();
  State(){}
  State(int rotation){mRotatedOverrideConfiguration=new Config(rotation);}
 }
 static class Config {Object windowConfiguration;Config(){this(1);}Config(int rotation){windowConfiguration=new WindowConfig(rotation);}}
 static class WindowConfig {int rotation;WindowConfig(int r){rotation=r;}public int getDisplayRotation(){return rotation;}}
 public static class Node {
  Object display,mFixedRotationTransformState,mLastMagnificationSpec;Node parent;Task task;Controller mTransitionController=new Controller();
  public int applies,finishes,leashes,zooms;boolean home,multi;Object info=new Object(),frames=new Object();
  public Node(Object d,Node p){display=d;parent=p;}
  public Node getParent(){return parent;}public Object getDisplayContent(){return display;}
  public Task getTask(){return task;}
  public boolean isActivityTypeHome(){return home;}public boolean inMultiWindowMode(){return multi;}
  public Object getFixedRotationTransformDisplayInfo(){return info;}
  public Object getFixedRotationTransformDisplayFrames(){return frames;}
  public void applyFixedRotationTransform(Object i,Object f,Object c){applies++;mFixedRotationTransformState=new State();}
  public void finishFixedRotationTransform(){finishes++;mFixedRotationTransformState=null;}
  public Object getPendingTransaction(){return this;}public Object getOrCreateFixedRotationLeash(Object t){leashes++;return this;}
  public boolean shouldMagnify(){return true;}
  public void applyMagnificationSpec(Object t,Object s){zooms++;mLastMagnificationSpec=s;}
 }
 static class Controller {boolean shell;public boolean useShellTransitionsRotation(){return shell;}}
 static class Display {Window target,mCurrentFocus;Node mFocusedApp;int nativeStarts,lastRotation;
  public Window getImeInputTarget(){return target;}
  public void startFixedRotationTransform(Object token,int rotation){nativeStarts++;lastRotation=rotation;((Node)token).applyFixedRotationTransform(new Object(),new Object(),new State(rotation));}
 }
 static class Task {int mode=1;boolean translucent;android.graphics.Rect bounds=new android.graphics.Rect(0,0,1080,2400);
  public int getWindowingMode(){return mode;}public boolean isForceTranslucent(){return translucent;}public android.graphics.Rect getBounds(){return bounds;}}
 static class Attrs {int type;String packageName,title;Attrs(int t,String p,String n){type=t;packageName=p;title=n;}public CharSequence getTitle(){return title;}}
 static class Window {
  Attrs mAttrs;Node mToken;Task task=new Task();Object mActivityRecord;boolean mIsImWindow;Window mParentWindow;
  Window(Node n,int t,String p,String title){mToken=n;mAttrs=new Attrs(t,p,title);mIsImWindow=t==2011||t==2012;}
  public Object getDisplayContent(){return mToken.display;}public Window getWindowState(){return this;}public Task getTask(){return task;}
 }
 static Window window(Display d,int type,String pkg,String title){return new Window(new Node(d,new Node(d,null)),type,pkg,title);}
 public static void main(String[]args){
  Display d=new Display();Node main=new Node(d,new Node(d,null));main.mFixedRotationTransformState=new State();
  MiStepSystemUiRotation owner=new MiStepSystemUiRotation();Window status=window(d,2012,"keyboard.vendor","InputMethodDialog");
  owner.update(status,d,main,false,s->{});check(status.mToken.applies==1,"main system bar did not receive rotated configuration");
  check(status.mToken.mFixedRotationTransformState!=main.mFixedRotationTransformState,"system bar shares app finish lifecycle");
  check(status.mToken.leashes==0,"legacy native token rotation received a second translation leash");
  Window shellBar=window(d,2012,"keyboard.vendor","InputMethodDialog");shellBar.mToken.mTransitionController.shell=true;
  owner.update(shellBar,d,main,false,s->{});check(shellBar.mToken.leashes==1,"Shell rotation did not acquire its native position leash");
  owner.update(status,d,main,false,s->{});check(status.mToken.applies==1,"same native state unnecessarily restarted");
  Window ime=window(d,2011,"keyboard.vendor","InputMethod");d.target=new Window(main,1,"main","main");
  owner.update(ime,d,main,false,s->{});check(ime.mToken.applies==1,"real IME direction was not configured");
  Window imeChild=window(d,1000,"keyboard.vendor","PopupWindow");
  imeChild.mIsImWindow=true;imeChild.mParentWindow=ime;imeChild.mToken=new Node(d,new Node(d,null));
  owner.update(imeChild,d,main,false,s->{});check(imeChild.mToken.applies==1,"visible IME child panel did not receive rotation");
  d.target.task.mode=5;owner.update(ime,d,main,false,s->{});check(ime.mToken.finishes==1,"native floating keyboard retained main rotation");
  d.target.task.mode=1;owner.update(ime,d,main,false,s->{});check(ime.mToken.applies==2,"return to main failed to reconfigure IME");
  Window other=window(d,2000,"foreign","StatusBar");owner.update(other,d,main,false,s->{});check(other.mToken.applies==0,"foreign overlay was changed");
  Window foreignDisplay=window(new Display(),2011,"keyboard.vendor","InputMethod");owner.update(foreignDisplay,d,main,false,s->{});check(foreignDisplay.mToken.applies==0,"foreign display was changed");
  Window nativeRotated=window(d,2011,"keyboard.vendor","InputMethod");nativeRotated.mToken.mFixedRotationTransformState=new State();
  owner.update(nativeRotated,d,main,false,s->{});check(nativeRotated.mToken.applies==0,"native rotation owner was replaced");
  Object original=status.mToken.mFixedRotationTransformState;main.mFixedRotationTransformState=new State();owner.update(status,d,main,false,s->{});
  check(status.mToken.applies==2&&status.mToken.finishes==1,"main token handoff left old system rotation");check(main.finishes==0,"system UI cleanup finished the app");
  status.mToken.mFixedRotationTransformState=new State();owner.clear(s->{});check(status.mToken.finishes==1,"exit finished a replacement native state");
  check(ime.mToken.finishes==2,"exit did not release owned keyboard rotation");
  Window side=window(d,2011,"keyboard.vendor","InputMethod");main.multi=true;owner.update(side,d,main,false,s->{});check(side.mToken.applies==0,"side app supplied system orientation");main.multi=false;
  main.home=true;owner.update(side,d,main,false,s->{});check(side.mToken.applies==0,"Home inherited previous app orientation");main.home=false;
  Window removed=window(d,2011,"keyboard.vendor","InputMethod");removed.mToken.parent=null;owner.update(removed,d,main,false,s->{});check(removed.mToken.applies==0,"detached token acquired a transform");
  Window[] nativePanels={window(d,2000,"com.android.systemui","StatusBar"),
    window(d,2019,"com.android.systemui","NavigationBar0"),
    window(d,2040,"com.android.systemui","NotificationShade"),
    window(d,2017,"com.android.systemui","NotificationModalWindowManager"),
    window(d,2017,"com.android.systemui","FlaresView"),
    window(d,2017,"com.android.systemui","OtherSystemPanel"),
    window(d,2020,"com.android.systemui","VolumeDialog"),
    window(d,2024,"com.android.systemui","NavigationBarPanel"),
    window(d,2040,"foreign","NotificationShade"),
    window(d,2038,"com.android.systemui","MiStepHost"),
    window(d,2036,"com.android.systemui","Screenshot"),
    window(d,2017,"com.android.systemui","MiStepQuickAppPicker"),
    window(d,2017,"com.android.systemui","MiStepTilePicker"),
    window(d,2017,"com.android.systemui","MiStepCodePicker"),
    window(d,2017,"com.android.systemui","MiStepClipboard")};
  for(int j=0;j<nativePanels.length;j++){Window panel=nativePanels[j];owner.update(panel,d,main,false,s->{});
    check(panel.mToken.applies==(j<8?1:0),"main native panel whitelist: "+panel.mAttrs.title);}
  Window os1Nav=window(d,2019,"com.android.systemui","NavigationBar0");
  owner.update(os1Nav,d,main,true,s->{});
  check(os1Nav.mToken.applies==0,"A14 phone navigation must stay in physical orientation");
  owner.update(os1Nav,d,main,false,s->{});
  check(os1Nav.mToken.applies==1,"other displays and versions still use the native rotation");
  owner.update(os1Nav,d,main,true,s->{});
  check(os1Nav.mToken.finishes==1&&os1Nav.mToken.mFixedRotationTransformState==null,
      "changed navigation policy did not release the previously owned rotation");
  Object nativeNavState=new State();os1Nav.mToken.mFixedRotationTransformState=nativeNavState;
  owner.update(os1Nav,d,main,true,s->{});
  check(os1Nav.mToken.mFixedRotationTransformState==nativeNavState&&os1Nav.mToken.finishes==1,
      "A14 phone policy must preserve rotation installed by the system");
  int panelApplies=nativePanels[0].mToken.applies;
  owner.update(nativePanels[0],d,main,true,s->{});
  check(nativePanels[0].mToken.applies==panelApplies&&nativePanels[0].mToken.finishes==0,
      "A14 phone navigation exception must not deconfigure the genuine status bar");
  main.home=true;owner.update(ime,d,main,false,s->{});main.home=false;owner.clear(s->{});
  for(int j=0;j<nativePanels.length;j++)check(nativePanels[j].mToken.finishes==(j<8?1:0),"native panel owned cleanup: "+nativePanels[j].mAttrs.title);
  Window privacy=window(d,2017,"com.android.systemui","FlaresView");Object spec=new Object(),tx=new Object();
  check(MiStepSystemUiRotation.magnifyPrivacy(privacy,d,spec,tx),"late permission window did not acquire native magnification");
  check(privacy.mToken.mLastMagnificationSpec==spec,"native input/exit magnification metadata was not recorded");
  privacy.mToken.parent.mLastMagnificationSpec=spec;int zooms=privacy.mToken.zooms;
  check(!MiStepSystemUiRotation.magnifyPrivacy(privacy,d,spec,tx)&&privacy.mToken.zooms==zooms,"permission window was magnified twice");
  privacy.mToken.parent.mLastMagnificationSpec=null;
  com.android.server.wm.DisplayArea.Tokens area=new com.android.server.wm.DisplayArea.Tokens(d);privacy.mToken.parent=area;
  check(MiStepSystemUiRotation.magnifyPrivacy(privacy,d,spec,tx)&&area.zooms==1,"magnification was placed inside the rotation leash");
  check(!MiStepSystemUiRotation.magnifyPrivacy(other,d,spec,tx),"foreign overlay admitted as permission UI");
  check(!MiStepSystemUiRotation.magnifyPrivacy(privacy,new Display(),spec,tx),"wrong display zoom admitted");
  check(!MiStepSystemUiRotation.magnifyPrivacy(privacy,d,null,tx),"inactive zoom admitted");
  check(!MiStepSystemUiRotation.privacyWindow(2017,"foreign","FlaresView"),"title spoof admitted");
  check(!MiStepSystemUiRotation.privacyWindow(2038,"com.android.systemui","FlaresView"),"wrong type admitted");

  MiStepSystemUiRotation phoneImeOwner=new MiStepSystemUiRotation();
  Node appToken=new Node(d,new Node(d,null));appToken.mFixedRotationTransformState=new State(1);
  Window appWindow=new Window(appToken,1,"app","editor");appWindow.mActivityRecord=appToken;
  appToken.task=appWindow.task;appWindow.task.mode=1;d.target=appWindow;d.mFocusedApp=appToken;
  Window phoneIme=window(d,2011,"keyboard.vendor","InputMethod");d.mCurrentFocus=phoneIme;
  check(MiStepImePolicy.isTopAppFocused(appWindow.task,d),"main fake focus/task identity invalid");
  java.util.function.Predicate<Object> exactActivity=value->value==appToken;
  java.util.function.Predicate<Object> exactTop=value->false;
  check(phoneImeOwner.updatePhoneIme(phoneIme,d,exactActivity,exactTop,s->{})==appToken,
      "focused main activity did not own phone IME rotation");
  check(d.nativeStarts==1&&d.lastRotation==1&&phoneIme.mToken.mFixedRotationTransformState!=appToken.mFixedRotationTransformState,
      "main IME did not use independent full-display native fixed rotation");
  check(((State)phoneIme.mToken.mFixedRotationTransformState).mRotatedOverrideConfiguration
      instanceof Config,"main IME native rotation did not install an independent configuration");
  phoneImeOwner.updatePhoneIme(phoneIme,d,exactActivity,exactTop,s->{});
  check(d.nativeStarts==1,"stable phone IME lease restarted");

  Node topToken=new Node(d,new Node(d,null));topToken.mFixedRotationTransformState=new State(3);
  Window topEditor=new Window(topToken,1,"app","top-editor");topEditor.mActivityRecord=topToken;
  topToken.task=topEditor.task;topEditor.task.mode=6;topEditor.task.translucent=true;topEditor.task.bounds=new android.graphics.Rect(0,0,2400,1080);
  d.target=topEditor;d.mFocusedApp=topToken;d.mCurrentFocus=topEditor;
  java.util.function.Predicate<Object> exactTopWindow=value->value==topEditor;
  check(phoneImeOwner.updatePhoneIme(phoneIme,d,value->value==topToken,exactTopWindow,s->{})==topToken,
      "exact focused TOP activity did not own phone IME rotation");
  check(d.nativeStarts==2&&d.lastRotation==3&&phoneIme.mToken.finishes==1,
      "TOP handoff failed to replace only the prior IME lease with native rotation");
  check(phoneImeOwner.updatePhoneIme(phoneIme,d,value->value==topToken,exactTopWindow,s->{})==topToken
      &&d.nativeStarts==2,"stable TOP lease restarted");
  d.target=appWindow;d.mFocusedApp=appToken;d.mCurrentFocus=appWindow;
  check(phoneImeOwner.updatePhoneIme(phoneIme,d,exactActivity,exactTop,s->{})==appToken
      &&d.nativeStarts==3&&phoneIme.mToken.finishes==2,
      "TOP-to-main focus transition did not restore and reconfigure the IME");
  int beforeReject=d.nativeStarts;
  d.target=topEditor;d.mFocusedApp=topToken;d.mCurrentFocus=topEditor;
  check(phoneImeOwner.updatePhoneIme(phoneIme,d,value->value==topToken,value->false,s->{})==null
      &&d.nativeStarts==beforeReject&&phoneIme.mToken.finishes==3,
      "unleased TOP focus did not release its previous IME transform");
  check(phoneImeOwner.updatePhoneIme(phoneIme,d,value->value==topToken,exactTopWindow,s->{})==topToken
      &&d.nativeStarts==beforeReject+1,"exact TOP lease did not recover");
  topEditor.task.mode=5;
  check(phoneImeOwner.updatePhoneIme(phoneIme,d,value->value==topToken,exactTopWindow,s->{})==null
      &&phoneIme.mToken.mFixedRotationTransformState==null,
      "OEM freeform focus incorrectly retained the TOP IME transform");
  topEditor.task.mode=6;
  check(phoneImeOwner.updatePhoneIme(phoneIme,d,value->value==topToken,exactTopWindow,s->{})==topToken,
      "TOP IME did not recover after OEM freeform ended");
  topToken.mFixedRotationTransformState=null;
  int startsWithoutOwner=d.nativeStarts;
  check(phoneImeOwner.updatePhoneIme(phoneIme,d,value->value==topToken,exactTopWindow,s->{})==null
      &&phoneIme.mToken.mFixedRotationTransformState==null&&d.nativeStarts==startsWithoutOwner,
      "TOP without its native fixed-rotation lease retained a stale IME transform");
  topToken.mFixedRotationTransformState=new State(3);
  check(phoneImeOwner.updatePhoneIme(phoneIme,d,value->value==topToken,exactTopWindow,s->{})==topToken,
      "TOP IME did not recover after its exact native rotation lease returned");
  phoneIme.mToken.mFixedRotationTransformState=new State();
  int foreignFinish=phoneIme.mToken.finishes;
  d.target=appWindow;d.mFocusedApp=appToken;d.mCurrentFocus=appWindow;
  phoneImeOwner.updatePhoneIme(phoneIme,d,exactActivity,exactTop,s->{});
  check(phoneIme.mToken.finishes==foreignFinish,
      "replacement native IME owner was not preserved during focus change");
  Window foreignIme=window(new Display(),2011,"keyboard.vendor","InputMethod");
  check(phoneImeOwner.updatePhoneIme(foreignIme,d,exactActivity,exactTop,s->{})==null,
      "foreign-display IME admitted");
  phoneImeOwner.clear(s->{});
  System.out.println("actual main system UI rotation/permission ownership checks="+checks+" passed");
 }
}''',encoding='utf8')
area=OUT/'com/android/server/wm/DisplayArea.java';area.parent.mkdir(parents=True,exist_ok=True)
area.write_text('''package com.android.server.wm;public class DisplayArea {public static class Tokens extends com.jiusis.mistep.SystemUiRotationRegression.Node {public Tokens(Object display){super(display,null);}}}''',encoding='utf8')
source=ROOT/'module/src/main/java/com/jiusis/mistep/MiStepSystemUiRotation.java'
rect=ROOT/'tools/test-stubs/android/graphics/Rect.java'
extra=[ROOT/f"module/src/main/java/com/jiusis/mistep/{n}.java" for n in
       ["ZoomChannelState","ZoomCommand","ZoomAnimCommand"]]
subprocess.run([str(JDK/'javac.exe'),'-encoding','UTF-8','--release','17','-d',str(OUT),str(fake),str(rect),str(test),str(area),str(source),str(ROOT/'module/src/main/java/com/jiusis/mistep/MiStepImePolicy.java'),str(ROOT/'module/src/main/java/com/jiusis/mistep/MiStepSideRoleChange.java'),*map(str,extra)],check=True)
subprocess.run([str(JDK/'java.exe'),'-cp',str(OUT),'com.jiusis.mistep.SystemUiRotationRegression'],check=True)
