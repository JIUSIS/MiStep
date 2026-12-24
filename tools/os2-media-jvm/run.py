"""Verify three generations of native media lookup, ownership and dimensions."""
from pathlib import Path
import os
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
src = root / "module/src/main/java/com/jiusis/mistep/MiStepLegacyMedia.java"
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
source = src.read_text(encoding="utf-8-sig")


def member(signature):
    start = source.index(signature)
    end = source.index("{", start) + 1
    depth = 1
    while depth:
        depth += (source[end] == "{") - (source[end] == "}")
        end += 1
    return source[start:end]


methods = "\n".join(member(s) for s in ("    static Class<?> resolveScrollClass(", "    static Class<?> resolveUiClass(", "    static Object[] selected(",
                                         "    private static Object[] selectVisibleChild(",
                                         "    static Object create(", "    private static Object createViewController(",
                                         "    private static boolean compactView(", "    static void measure(",
                                         "    static void release(", "    private static void destroyView(",
                                         "    private static void releaseTransferView(",
                                         "    private static void configurePlaceholderVisibility(",
                                         "    private static void setPlaceholderVisibility(",
                                         "    static void preparePlaceholderProgress(",
                                         "    private static boolean hasPositiveWaveLength(",
                                         "    private static void applyPlaceholderState("))
bench = r'''
import java.util.*;
import java.lang.reflect.*;
public class LegacyMediaTest {
 static final String UI="ui.";
 static final String MEDIA="media.";
 static final String MIUI_SCROLL=
  "com.android.systemui.statusbar.notification.mediacontrol.MiuiMediaCarouselScrollHandler";
 static final ThreadLocal<Boolean> creating=new ThreadLocal<>();
 static final Set<Object> owned=Collections.newSetFromMap(new IdentityHashMap<>());
 static Object[] arguments;static Class<?> panelType,playerData;static int checks;
 static int viewIndex=-1,seekIndex=-1,carouselIndex=-1;
 static boolean oldMediaPackage;
 // 构造函数参数映射由 MediaConstructorArgsTest 覆盖；这里回放显式字段兜底路径。
 static class MediaConstructorArgs {
  static Object[] mapConstructorArgs(Class<?> type,Object shared){
   if(shared instanceof CompactModel m)return new Object[]{m.context,m.configurationController,m.mediaHostStatesManager,m.logger,m.mediaFlags};
   return null;
  }
  static int indexOfClass(Object[] args,String name){for(int i=0;i<args.length;i++)if(args[i]!=null&&args[i].getClass().getSimpleName().equals(name))return i;return -1;}
 }
 static void check(boolean b){checks++;if(!b)throw new AssertionError("check="+checks);}
 static void rejects(Runnable r){try{r.run();throw new AssertionError("accepted");}
  catch(IllegalStateException expected){checks++;}}
 static class View {
  static final int VISIBLE=0,GONE=8;
  final Map<String,Integer> resources=new HashMap<>();
  final Map<Integer,View> descendants=new HashMap<>();
  int visibility;
  View getResources(){return this;}
  int getIdentifier(String name,String type,String pkg){return resources.getOrDefault(name,0);}
  View findViewById(int id){return descendants.get(id);}
  void setVisibility(int value){visibility=value;}
  static class MeasureSpec {
   static final int EXACTLY=0x40000000,UNSPECIFIED=0;
   static int makeMeasureSpec(int size,int mode){return size|mode;}}
 }
 public static class ViewGroup extends View {
  final List<View> children=new ArrayList<>();
  public int getChildCount(){return children.size();}
  public View getChildAt(int index){return children.get(index);}
 }
 public static class Unit {public static final Unit INSTANCE=new Unit();}
 public static class Seek {public final Object bgExecutor,falsingManager;
  public Seek(Object executor,Object falsing){bgExecutor=executor;falsingManager=falsing;}}
 public static class ModernScroll {public void updatePlayerVisibilities(){}}
 public static class LegacyScroll {public void updatePlayerVisibilities(){}}
 public static class UnhookableScroll {}
 public static class PropertySet {public int visibility=8;}
 public static class Constraint {public final PropertySet propertySet=new PropertySet();}
 public static class CompactConstraints {
  final Map<Integer,Constraint> byId=new HashMap<>();
  public Constraint get(int id){return byId.computeIfAbsent(id,k->new Constraint());}
 }
 public static class LegacyConstraints extends CompactConstraints {
  int setterCalls;
  public void setVisibility(int id,int visibility){get(id).propertySet.visibility=visibility;setterCalls++;}
 }
 public static class Manager {public final Map<Object,Object> mediaHostStates=new HashMap<>();
  public final Set<Object> controllers=new HashSet<>();}
 public static class State {public boolean visible;public float expansion,squishFraction;
  public Input input;public void setExpansion(float value){expansion=value;}
  public void setMeasurementInput(Input value){input=value;}}
 public static class CompactState extends State {public Input measurementInput;}
 public static class MediaHostStatesManager extends Manager {
  int measurements;
  public void updateCarouselDimensions(int location,CompactState state){
   check(location==0&&state.measurementInput!=null);measurements++;
  }
 }
 public static class Config {Object callback;public void removeCallback(Object c){check(callback==c);callback=null;}}
 public static class CompactModel {
  public final Object context,logger,mediaFlags,configurationListener=new Object();
  public final Config configurationController;
  public final MediaHostStatesManager mediaHostStatesManager;
  public Object sizeChangedListener;
  int sets;
  public CompactModel(Object context,Config config,MediaHostStatesManager manager,Object logger,Object flags) {
   this.context=context;configurationController=config;mediaHostStatesManager=manager;this.logger=logger;mediaFlags=flags;
   config.callback=configurationListener;manager.controllers.add(this);
  }
  public void setCurrentState(float progress,int start,int end,boolean immediate){
   check(progress==1f&&start==0&&end==0&&immediate);sets++;
  }
 }
 public static class Input {final int width,height;public Input(int w,int h){width=w;height=h;}}
 public static class Model {
  public final Object context,configurationController,logger,mainExecutor,mediaFlags,globalSettings;
  public final Manager mediaHostStatesManager;public final Seek seek;public Object sizeChangedListener;
  public int destroyed,sets;static Model last;
  public Model(Object c,Object config,Manager manager,Object log,Seek s,Object exec,Object flags,Object global){
   context=c;configurationController=config;mediaHostStatesManager=manager;logger=log;seek=s;
   mainExecutor=exec;mediaFlags=flags;globalSettings=global;manager.controllers.add(this);last=this;}
  public void onDestroy(){destroyed++;mediaHostStatesManager.controllers.remove(this);}
  public void setCurrentState(int a,int b,float f,boolean immediate,boolean skip){
   check(a==0&&b==0&&f==1f&&immediate&&!skip);sets++;}
 }
 public static class Panel {
  public Model mMediaViewController;public Seek mSeekBarViewModel;public Object mMediaData;
  public final Object[] args;public int destroyed;
  Panel(Object[] a){args=a.clone();mMediaViewController=(Model)a[5];mSeekBarViewModel=(Seek)a[6];}
  public void onDestroy(){destroyed++;mMediaViewController.onDestroy();}
 }
 public static class CompactPanel {
  public final CompactModel mMediaViewController;
  public final Seek mSeekBarViewModel;
  public final Object mSeekBarObserver=null,mMediaViewHolder=null;
  CompactPanel(Object[] a){mMediaViewController=(CompactModel)a[5];mSeekBarViewModel=(Seek)a[6];}
 }
 public static class OldSeek {
  public final Object bgExecutor;
  public OldSeek(Object executor){bgExecutor=executor;}
 }
 public static class OldState {
  public boolean visible;
  public float expansion;
  public Input input;
  public void setExpansion(float value){expansion=value;}
  public void setMeasurementInput(Input value){input=value;}
 }
 public static class OldManager extends Manager {
  int measurements;
  public void updateCarouselDimensions(int location,OldState state){
   check(location==0&&state==mediaHostStates.get(0)&&state.input!=null);
   measurements++;
  }
 }
 public static class OldModel {
  public final Object context,configurationController,logger;
  public final OldManager mediaHostStatesManager;
  public Object sizeChangedListener;
  int destroyed,sets;
  static OldModel last;
  public OldModel(Object context,Object config,OldManager manager,Object logger){
   this.context=context;configurationController=config;mediaHostStatesManager=manager;this.logger=logger;
   manager.controllers.add(this);last=this;
  }
  public void setCurrentState(int start,int end,float progress,boolean immediate){
   check(start==0&&end==0&&progress==1f&&immediate);
   sets++;
  }
  public void onDestroy(){destroyed++;mediaHostStatesManager.controllers.remove(this);}
 }
 public static class OldHolder {
  public final View player=new View();
 }
 public static class OldBasePanel {
  public final OldModel mMediaViewController;
  public final OldSeek mSeekBarViewModel;
  public final OldHolder mMediaViewHolder=new OldHolder();
  public Object mMediaData;
  OldBasePanel(Object[] a){mMediaViewController=(OldModel)a[5];mSeekBarViewModel=(OldSeek)a[6];}
 }
 public static class OldPanel extends OldBasePanel {
  int destroyed;
  OldPanel(Object[] a){super(a);}
  public void onDestroy(){destroyed++;mMediaViewController.onDestroy();}
 }
 public static class Seek$onDestroy$1 implements Runnable {
  public Seek$onDestroy$1(Seek seek,int kind){check(kind==0);}
  public void run(){cleanupCalls++;}
 }
 static int cleanupCalls;
 public static class Handler {
  public int visibleMediaIndex;
  public final ViewGroup mediaContent=new ViewGroup();
 }
 public static class Carousel {public Handler mediaCarouselScrollHandler=new Handler();}
 public static class Key {public String key;Key(String s){key=s;}}
 public static class Data {
  public static Map<Object,Object> visibleMediaPlayers=new LinkedHashMap<>();
  public static Map<Object,Object> mediaPlayers=new HashMap<>();
 }
 public static class OldData {
  public static final Map<String,Object> mediaData=new LinkedHashMap<>();
  public static final Map<Object,Object> mediaPlayers=new LinkedHashMap<>();
 }
 public static class Root {
  final Object nativeState=new Object();Object measureState,currentState;
  int step;
  public Object calculateViewState(Object input,Object constraints,Object state){check(step++==0);return nativeState;}
  public void setMeasureState(Object state){check(step++==1&&state==nativeState);measureState=state;}
  public void setState(Object state){check(step++==2&&state==nativeState);currentState=state;}
 }
 static class ShellCompat {
  static boolean hasMethod(Class<?> type,String name,int count){
   for(Class<?> c=type;c!=null;c=c.getSuperclass())
    for(Method method:c.getDeclaredMethods())
     if(method.getName().equals(name)&&method.getParameterCount()==count)return true;
   return false;
  }
  static boolean hasMethod(Class<?> type,String name,Class<?>...args){
   try{type.getMethod(name,args);return true;}catch(NoSuchMethodException e){return false;}
  }
 }
 static class XposedHelpers {
  static boolean failPanel,compact,oldPackage,miuiScroll,customMediaArt;
  static int scrollMode;
  static Class<?> findClassIfExists(String s,ClassLoader loader){
   try{return findClass(s,loader);}catch(IllegalArgumentException absent){return null;}
  }
  static Class<?> findClass(String s,ClassLoader loader){
   return switch(s){
    case "com.modcollection.mediaartview.MediaArtViewController"->{
     if(!customMediaArt)throw new IllegalArgumentException(s);yield Unit.class;}
    case "ui.SeekBarObserver","media.SeekBarObserver"->{
     try{yield Class.forName(s,false,loader);}catch(ClassNotFoundException e){throw new IllegalArgumentException(s,e);}}
    case "ui.view.MediaCarouselScrollHandler"->{
     if(scrollMode==1)yield ModernScroll.class;
     if(scrollMode==2)yield UnhookableScroll.class;
     throw new IllegalArgumentException(s);}
    case "com.android.systemui.statusbar.notification.mediacontrol.MiuiMediaCarouselScrollHandler"->{
     if(miuiScroll)yield LegacyScroll.class;
     throw new IllegalArgumentException(s);}
    case "ui.controller.MediaHostStatesManager"->{if(compact||oldPackage)throw new IllegalArgumentException(s);yield Manager.class;}
    case "ui.view.MediaHost$MediaHostStateHolder"->{if(compact||oldPackage)throw new IllegalArgumentException(s);yield State.class;}
    case "ui.MediaHostStatesManager"->{if(oldPackage)throw new IllegalArgumentException(s);yield MediaHostStatesManager.class;}
    case "ui.MediaHost$MediaHostStateHolder"->{if(oldPackage)throw new IllegalArgumentException(s);yield CompactState.class;}
    case "media.MediaHostStatesManager"->OldManager.class;
    case "media.MediaHost$MediaHostStateHolder"->OldState.class;
    case "media.MediaPlayerData"->OldData.class;
    case "com.android.systemui.util.animation.MeasurementInput"->Input.class;
    case "kotlin.jvm.functions.Function0"->kotlin.jvm.functions.Function0.class;
    case "kotlin.Unit"->Unit.class;
    default->{try{yield Class.forName(s,false,loader);}catch(ClassNotFoundException e){throw new IllegalArgumentException(s,e);}}};
  }
  static Object newInstance(Class<?> c,Object...a){
   if(c==Panel.class){if(failPanel)throw new IllegalStateException("panel failed");return new Panel(a);}
   if(c==CompactPanel.class)return new CompactPanel(a);
   if(c==OldPanel.class){if(failPanel)throw new IllegalStateException("old panel failed");return new OldPanel(a);}
   try{for(Constructor<?> ctor:c.getDeclaredConstructors())if(ctor.getParameterCount()==a.length){
    ctor.setAccessible(true);return ctor.newInstance(a);}
    throw new IllegalStateException("ctor "+c);
   }catch(ReflectiveOperationException e){throw new IllegalStateException(e);}
  }
  static Object getObjectField(Object o,String s){try{return o.getClass().getField(s).get(o);}
   catch(Exception e){throw new IllegalStateException(e);}}
  static int getIntField(Object o,String s){return (Integer)getObjectField(o,s);}
  static float getFloatField(Object o,String s){return (Float)getObjectField(o,s);}
  static Object getStaticObjectField(Class<?> c,String s){try{return c.getField(s).get(null);}
   catch(Exception e){throw new IllegalStateException(e);}}
  static Object callStaticMethod(Class<?> c,String s,Object...a){throw new AssertionError("unexpected shared teardown");}
  static void setObjectField(Object o,String s,Object v){try{o.getClass().getField(s).set(o,v);}
   catch(Exception e){throw new IllegalStateException(e);}}
  static void setBooleanField(Object o,String s,boolean v){setObjectField(o,s,v);}
  static void setIntField(Object o,String s,int v){setObjectField(o,s,v);}
  static void setFloatField(Object o,String s,float v){setObjectField(o,s,v);}
  static Object callMethod(Object o,String s,Object...a){try{
   for(Method m:o.getClass().getMethods())if(m.getName().equals(s)&&m.getParameterCount()==a.length)return m.invoke(o,a);
   throw new IllegalStateException(s);
  }catch(ReflectiveOperationException e){throw new IllegalStateException(e);}}
 }
 __METHODS__
 public static void main(String[] ignored){
  panelType=Panel.class;playerData=Data.class;check(selected()==null);rejects(()->create());
  Manager nativeManager=new Manager();Seek nativeSeek=new Seek(new Object(),new Object());
  Model nativeView=new Model(new Object(),new Object(),nativeManager,new Object(),nativeSeek,
   new Object(),new Object(),new Object());
  Object[] a=new Object[23];for(int i=0;i<a.length;i++)a[i]=new Object();
  Carousel carousel=new Carousel();a[5]=nativeView;a[6]=nativeSeek;a[9]=carousel;arguments=a;
  viewIndex=5;seekIndex=6;carouselIndex=9;
  Panel original=new Panel(a);original.mMediaData="native-data-a";
  Panel other=new Panel(a);other.mMediaData="native-data-b";
  Key first=new Key("a"),second=new Key("b");
  Data.visibleMediaPlayers.put("native-position-a",first);Data.visibleMediaPlayers.put("native-position-b",second);
  Data.mediaPlayers.put(first,original);Data.mediaPlayers.put(second,other);
  Object[] selection=selected();check(selection[0]==original.mMediaData&&selection[1].equals("a"));
  carousel.mediaCarouselScrollHandler.visibleMediaIndex=1;
  selection=selected();check(selection[0]==other.mMediaData&&selection[1].equals("b"));
  carousel.mediaCarouselScrollHandler.visibleMediaIndex=2;check(selected()==null);
  carousel.mediaCarouselScrollHandler.visibleMediaIndex=-1;check(selected()==null);
  carousel.mediaCarouselScrollHandler.visibleMediaIndex=1;other.mMediaData=null;check(selected()==null);
  other.mMediaData="native-data-b";
  Panel own=(Panel)create();Model model=own.mMediaViewController;Manager manager=model.mediaHostStatesManager;
  check(own!=original&&owned.contains(own)&&model!=nativeView&&own.mSeekBarViewModel!=nativeSeek);
  check(manager!=nativeManager&&manager.controllers.contains(model)&&nativeManager.controllers.size()==1);
  check(model.seek==own.mSeekBarViewModel&&model.seek.bgExecutor==nativeSeek.bgExecutor);
  check(model.seek.falsingManager==nativeSeek.falsingManager&&model.configurationController==nativeView.configurationController);
  for(int i=0;i<a.length;i++)if(i!=5&&i!=6)check(own.args[i]==a[i]);
  check(arguments[5]==nativeView&&arguments[6]==nativeSeek&&!Boolean.TRUE.equals(creating.get()));
  check(((kotlin.jvm.functions.Function0<?>)model.sizeChangedListener).invoke()==Unit.INSTANCE);
  measure(own,900);State state=(State)manager.mediaHostStates.get(0);
  check(state.visible&&state.expansion==1&&state.squishFraction==1);
  check(state.input.width==(900|View.MeasureSpec.EXACTLY)&&state.input.height==0);
  measure(own,1200);check(manager.mediaHostStates.get(0)==state&&state.input.width==(1200|View.MeasureSpec.EXACTLY));
  check(nativeManager.mediaHostStates.isEmpty()&&nativeView.sets==0);
  rejects(()->measure(original,100));release(original);check(original.destroyed==0&&nativeView.destroyed==0);
  release(own);release(own);check(own.destroyed==1&&model.destroyed==1&&!owned.contains(own));
  check(manager.controllers.isEmpty()&&nativeManager.controllers.contains(nativeView));
  rejects(()->measure(own,100));
  XposedHelpers.failPanel=true;rejects(()->create());
  check(Model.last!=nativeView&&Model.last.destroyed==1&&Model.last.mediaHostStatesManager.controllers.isEmpty());
  check(owned.isEmpty()&&!Boolean.TRUE.equals(creating.get())&&nativeView.destroyed==0);
  Root root=new Root();applyPlaceholderState(root,new Object(),new Object(),new Object());
  check(root.step==3&&root.measureState==root.nativeState&&root.currentState==root.nativeState);
  ClassLoader loader=LegacyMediaTest.class.getClassLoader();
  XposedHelpers.scrollMode=1;
  check(resolveScrollClass(loader)==ModernScroll.class);
  XposedHelpers.scrollMode=2;XposedHelpers.miuiScroll=true;
  check(resolveScrollClass(loader)==LegacyScroll.class);
  XposedHelpers.scrollMode=0;
  check(resolveScrollClass(loader)==LegacyScroll.class);
  XposedHelpers.miuiScroll=false;
  check(resolveScrollClass(loader)==null);
  check(resolveUiClass(loader,"controller","MediaHostStatesManager")==Manager.class);
  check(resolveUiClass(loader,"view","MediaHost$MediaHostStateHolder")==State.class);
  XposedHelpers.compact=true;XposedHelpers.failPanel=false;
  check(resolveUiClass(loader,"controller","MediaHostStatesManager")==MediaHostStatesManager.class);
  check(resolveUiClass(loader,"view","MediaHost$MediaHostStateHolder")==CompactState.class);
  var sharedManager=new MediaHostStatesManager();
  var oldView=new CompactModel(new Object(),new Config(),sharedManager,new Object(),new Object());
  arguments[5]=oldView;arguments[6]=new Seek((java.util.concurrent.Executor)Runnable::run,new Object());
  panelType=CompactPanel.class;
  CompactPanel compact=(CompactPanel)create();
  var compactView=compact.mMediaViewController;var compactManager=compactView.mediaHostStatesManager;
  check(compactView!=oldView&&compactManager!=sharedManager&&compact.mSeekBarViewModel!=arguments[6]);
  measure(compact,760);
  var compactState=(CompactState)compactManager.mediaHostStates.get(0);
  check(compactManager.measurements==1&&compactView.sets==1&&compactState.measurementInput.width==(760|View.MeasureSpec.EXACTLY));
  check(sharedManager.mediaHostStates.isEmpty()&&oldView.sets==0);
  release(compact);release(compact);
  check(cleanupCalls==1&&compactManager.controllers.isEmpty()&&sharedManager.controllers.contains(oldView));

  XposedHelpers.oldPackage=true;oldMediaPackage=true;
  check(resolveUiClass(loader,"controller","MediaHostStatesManager")==OldManager.class);
  check(resolveUiClass(loader,"view","MediaHost$MediaHostStateHolder")==OldState.class);
  playerData=resolveUiClass(loader,"controller","MediaPlayerData");
  check(playerData==OldData.class);
  OldManager oldManager=new OldManager();
  OldModel oldModel=new OldModel(new Object(),new Object(),oldManager,new Object());
  OldSeek oldSeek=new OldSeek(new Object());
  arguments[5]=oldModel;arguments[6]=oldSeek;panelType=OldPanel.class;
  OldPanel firstPanel=new OldPanel(arguments),secondPanel=new OldPanel(arguments);
  firstPanel.mMediaData="first";secondPanel.mMediaData="second";
  // 原生数据的排序与刚显示的子 View 顺序不同。按子 View 的对象身份选卡。
  OldData.mediaData.put("second-key",second);
  OldData.mediaData.put("first-key",first);
  OldData.mediaPlayers.put(second,secondPanel);
  OldData.mediaPlayers.put(first,firstPanel);
  Handler handler=carousel.mediaCarouselScrollHandler;
  handler.mediaContent.children.add(firstPanel.mMediaViewHolder.player);
  handler.mediaContent.children.add(secondPanel.mMediaViewHolder.player);
  handler.visibleMediaIndex=0;
  selection=selected();check(selection[0]==firstPanel.mMediaData&&selection[1].equals("first-key"));
  handler.visibleMediaIndex=1;
  selection=selected();check(selection[0]==secondPanel.mMediaData&&selection[1].equals("second-key"));
  OldData.mediaData.put("stale-alias",second);
  check(selected()==null);
  OldData.mediaData.remove("stale-alias");
  handler.visibleMediaIndex=2;check(selected()==null);
  handler.mediaContent.children.add(new View());check(selected()==null);
  handler.visibleMediaIndex=-1;check(selected()==null);

  OldPanel ownedOldPanel=(OldPanel)create();
  OldModel ownedOldModel=ownedOldPanel.mMediaViewController;
  OldManager ownedOldManager=ownedOldModel.mediaHostStatesManager;
  check(ownedOldModel!=oldModel&&ownedOldManager!=oldManager&&ownedOldPanel.mSeekBarViewModel!=oldSeek);
  check(ownedOldPanel.mSeekBarViewModel.bgExecutor==oldSeek.bgExecutor);
  measure(ownedOldPanel,725);
  OldState oldState=(OldState)ownedOldManager.mediaHostStates.get(0);
  check(oldState.visible&&oldState.expansion==1&&oldState.input.width==(725|View.MeasureSpec.EXACTLY));
  measure(ownedOldPanel,800);
  check(ownedOldManager.mediaHostStates.get(0)==oldState&&oldState.input.width==(800|View.MeasureSpec.EXACTLY));
  check(ownedOldManager.measurements==2&&ownedOldModel.sets==2&&oldManager.mediaHostStates.isEmpty());
  release(firstPanel);release(ownedOldPanel);release(ownedOldPanel);
  check(ownedOldPanel.destroyed==1&&ownedOldModel.destroyed==1&&ownedOldManager.controllers.isEmpty());
  check(firstPanel.destroyed==0&&oldModel.destroyed==0&&oldManager.controllers.contains(oldModel));
  XposedHelpers.failPanel=true;rejects(()->create());
  check(OldModel.last!=oldModel&&OldModel.last.destroyed==1&&OldModel.last.mediaHostStatesManager.controllers.isEmpty());
  check(owned.isEmpty());
  CompactConstraints compactConstraints=new CompactConstraints();
  setPlaceholderVisibility(compactConstraints,false,10,0);
  check(compactConstraints.get(10).propertySet.visibility==0&&compactConstraints.get(11).propertySet.visibility==8);
  LegacyConstraints legacyConstraints=new LegacyConstraints();
  setPlaceholderVisibility(legacyConstraints,true,10,0);
  check(legacyConstraints.setterCalls==1&&legacyConstraints.get(10).propertySet.visibility==0);
  View placeholder=new View();
  placeholder.resources.putAll(Map.of("header_title",12,"remove_text",13,"settings",14,"dismiss",15,"cancel",16));
  for(int id=13;id<16;id++)placeholder.descendants.put(id,new View());
  configurePlaceholderVisibility(placeholder,compactConstraints);
  check(compactConstraints.get(12).propertySet.visibility==View.VISIBLE);
  for(int id=13;id<16;id++)check(placeholder.findViewById(id).visibility==View.GONE
    &&compactConstraints.get(id).propertySet.visibility==View.GONE);
  check(!compactConstraints.byId.containsKey(16));
  configurePlaceholderVisibility(placeholder,legacyConstraints);
  check(legacyConstraints.setterCalls==5);
  placeholder.resources.put("media_bg",17);
  View background=new View();
  placeholder.descendants.put(17,background);
  configurePlaceholderVisibility(placeholder,compactConstraints);
  check(background.visibility==View.VISIBLE&&!compactConstraints.byId.containsKey(17));
  XposedHelpers.customMediaArt=true;
  configurePlaceholderVisibility(placeholder,compactConstraints);
  check(background.visibility==View.GONE&&compactConstraints.get(17).propertySet.visibility==View.GONE);
  background.setVisibility(View.VISIBLE);
  configurePlaceholderVisibility(placeholder,legacyConstraints);
  check(background.visibility==View.GONE&&legacyConstraints.get(17).propertySet.visibility==View.GONE);
  XposedHelpers.customMediaArt=false;
  ui.SquigglyProgress os1Progress=new ui.SquigglyProgress();
  preparePlaceholderProgress(os1Progress,os1Progress);
  check(os1Progress.waveLength==8&&ui.SeekBarObserver.created==1);
  preparePlaceholderProgress(os1Progress,os1Progress);
  check(ui.SeekBarObserver.created==1);
  media.SquigglyProgress a13Progress=new media.SquigglyProgress();
  a13Progress.waveLength=Float.NaN;
  preparePlaceholderProgress(a13Progress,a13Progress);
  check(a13Progress.waveLength==8&&media.SeekBarObserver.created==1);
  a13Progress.waveLength=0;
  media.SeekBarObserver.initialize=false;
  rejects(()->preparePlaceholderProgress(a13Progress,a13Progress));
  preparePlaceholderProgress(new Object(),null);
  preparePlaceholderProgress(new Object(),new Object());
  System.out.println("Android 13 and OS1/OS2 native media ownership checks="+checks+" passed; rendering needs device");
 }
}
'''.replace("__METHODS__", methods)
test = out / "LegacyMediaTest.java"
test.write_text(bench, encoding="utf-8")
function = out / "kotlin/jvm/functions/Function0.java"
function.parent.mkdir(parents=True, exist_ok=True)
function.write_text("package kotlin.jvm.functions; public interface Function0<T> { T invoke(); }", encoding="utf-8")
jdk = Path(os.environ["MISTEP_JAVA_BIN"])
progress_sources = []
for package in ("ui", "media"):
    fixtures = {
        "SquigglyProgress": "public float waveLength;",
        "SeekBarObserver": """public static int created; public static boolean initialize=true;
        public SeekBarObserver(SquigglyProgress progress) {
            created++; if(initialize) progress.waveLength=8;
        }""",
    }
    for name, body in fixtures.items():
        fixture = out / package / f"{name}.java"
        fixture.parent.mkdir(parents=True, exist_ok=True)
        fixture.write_text(f"package {package}; public class {name} {{ {body} }}", encoding="utf-8")
        progress_sources.append(str(fixture))
subprocess.run([str(jdk / "javac.exe"), "-encoding", "UTF-8", "--release", "17", "-d", str(out),
                str(test), str(function), *progress_sources], check=True)
subprocess.run([str(jdk / "java.exe"), "-cp", str(out), "LegacyMediaTest"], check=True)
