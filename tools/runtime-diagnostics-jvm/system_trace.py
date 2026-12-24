"""Exercise legacy recording cleanup without reading its contents."""
from pathlib import Path
import subprocess
def run(root,out,jdk):
    folder=out/'native-capture-failure'
    files={
        'android/content/SharedPreferences.java':'''package android.content; public class SharedPreferences {
public String token="", sources="old";
public String getString(String k,String d){return k.equals("token")?token:d;}
public Editor edit(){return new Editor();}
public class Editor {public Editor remove(String k){
if(k.equals("token"))token="";if(k.equals("sources"))sources="";return this;}
public void apply(){}}}''',
        'android/content/Context.java':'''package android.content;public class Context {
public final SharedPreferences prefs=new SharedPreferences();
public SharedPreferences getSharedPreferences(String n,int mode){return prefs;}}''',
        'com/jiusis/mistep/RuntimeDiagnosticCollector.java':'''package com.jiusis.mistep; class RuntimeDiagnosticCollector {
static int calls;static boolean allowed;
static RuntimeDiagnosticBundle.Part command(String name,String scope,String script,int seconds) {
calls++;
if(script.contains("pkill")||script.contains("killall")||script.contains("rm -r"))throw new AssertionError("global session mutation");
if(!script.contains("/proc/$p/cmdline")||!script.contains("system-logcat.txt.3"))throw new AssertionError("stop or cleanup omitted");
if(script.contains("cat '/data/local/tmp/mistep-diagnostics-0123456789abcdef0123456789abcdef/system-logcat.txt"))throw new AssertionError("raw log read");
return new RuntimeDiagnosticBundle.Part(name,allowed?"OK":"ERROR",scope,allowed?"clean\\n":"root unavailable",allowed?0:1,1);}}''',
        'com/jiusis/mistep/NativeCaptureFailureTest.java':'''package com.jiusis.mistep;
public class NativeCaptureFailureTest {public static void main(String[] args){
var context=new android.content.Context();
context.prefs.token="../external";
RuntimeSystemTrace.discardPrevious(context);
if(RuntimeDiagnosticCollector.calls!=0)throw new AssertionError("Invalid token accepted");
context.prefs.token="0123456789abcdef0123456789abcdef";
RuntimeSystemTrace.discardPrevious(context);
if(RuntimeDiagnosticCollector.calls!=1||context.prefs.token.isEmpty())throw new AssertionError("Lost retry on denied root");
RuntimeDiagnosticCollector.allowed=true;
RuntimeSystemTrace.discardPrevious(context);
if(RuntimeDiagnosticCollector.calls!=2||!context.prefs.token.isEmpty()||!context.prefs.sources.isEmpty())
    throw new AssertionError("Session kept after success");
RuntimeSystemTrace.discardPrevious(context);
if(RuntimeDiagnosticCollector.calls!=2)throw new AssertionError("Non-idempotent cleanup");
System.out.println("Production legacy cleanup preserves retry, scopes paths and discards raw files");
}}'''
    }
    folder.mkdir(parents=True,exist_ok=True)
    for name,data in files.items():
        p=folder/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(data,encoding='utf8')
    source=root/'module/src/main/java/com/jiusis/mistep'
    subprocess.run([str(jdk/'javac.exe'),'-encoding','UTF-8','--release','17','-d',str(folder),
        *[str(folder/name)for name in files],
        *[str(source/name)for name in ['RuntimeSystemTrace.java','RuntimeTraceFormat.java','RuntimeDiagnosticBundle.java','RuntimeLogText.java']]],check=True)
    subprocess.run([str(jdk/'java.exe'),'-cp',str(folder),'com.jiusis.mistep.NativeCaptureFailureTest'],check=True)
