"""Exercise OEM quick-settings host selection across ROM versions."""
from pathlib import Path
import os
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
src = root / "module/src/main/java/com/jiusis/mistep"
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)


def member(text, signature):
    start = text.index(signature)
    end = text.index("{", start) + 1
    depth = 1
    while depth:
        depth += (text[end] == "{") - (text[end] == "}")
        end += 1
    return text[start:end]


actions = (src / "MiStepSystemActions.java").read_text(encoding="utf-8-sig")
methods = member(actions, "    private static Class<?> hostType(")
files = {
    "OemControlsTest.java": r'''
import java.util.*;
public class OemControlsTest {
 static int checks;
 static final String HOST="modern";
 static void check(boolean b){checks++;if(!b)throw new AssertionError("check "+checks);}
 static void rejects(Runnable r){try{r.run();throw new AssertionError("accepted");}
  catch(IllegalStateException|IllegalArgumentException expected){checks++;}}
 public static class ModernHost {public Collection<Object> getTiles(){return List.of();}
  public Object createTile(String spec){return new Object();}}
 public static class IncompleteHost {public Object createTile(String spec){return null;}}
 public static class LegacyHost extends ModernHost {}
 static class XposedHelpers {
  static final Map<String,Class<?>> types=new HashMap<>();
  static Class<?> findClassIfExists(String s,ClassLoader l){return types.get(s);}
 }
 __METHODS__
 public static void main(String[] args){
  String adapter="com.android.systemui.qs.QSHostAdapter",legacy="com.android.systemui.qs.QSTileHost";
  XposedHelpers.types.put(HOST,ModernHost.class);XposedHelpers.types.put(adapter,LegacyHost.class);
  check(hostType(OemControlsTest.class.getClassLoader())==ModernHost.class);
  XposedHelpers.types.put(HOST,IncompleteHost.class);
  check(hostType(OemControlsTest.class.getClassLoader())==LegacyHost.class);
  XposedHelpers.types.remove(adapter);XposedHelpers.types.put(legacy,LegacyHost.class);
  check(hostType(OemControlsTest.class.getClassLoader())==LegacyHost.class);
  XposedHelpers.types.clear();rejects(()->hostType(OemControlsTest.class.getClassLoader()));
  System.out.println("OEM quick-settings host compatibility checks="+checks+" passed");
 }
}
'''.replace("__METHODS__", methods),
}
paths = []
for name, value in files.items():
    p = out / name
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(value, encoding="utf-8")
    paths.append(str(p))
jdk = Path(os.environ["MISTEP_JAVA_BIN"])
subprocess.run([str(jdk / "javac.exe"), "-encoding", "UTF-8", "--release", "17", "-d", str(out)] + paths, check=True)
subprocess.run([str(jdk / "java.exe"), "-cp", str(out), "OemControlsTest"], check=True)
