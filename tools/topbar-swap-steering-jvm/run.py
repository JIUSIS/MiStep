"""Compile fresh TopBarSwapAnimation with its steering state-machine regression."""
from pathlib import Path
import os
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
out = Path(sys.argv[1]) if len(sys.argv) > 1 else root / "build/tests/topbar-swap-steering-jvm"
out.mkdir(parents=True, exist_ok=True)
jdk = Path(os.environ["MISTEP_JAVA_BIN"])
src = root / "module/src/main/java/com/jiusis/mistep/TopBarSwapAnimation.java"
test = root / "tests/TopBarSwapSteeringTest.java"
subprocess.run([str(jdk / "javac.exe"), "-encoding", "UTF-8", "--release", "17",
                "-d", str(out), str(src), str(test)], check=True)
subprocess.run([str(jdk / "java.exe"), "-cp", str(out),
                "com.jiusis.mistep.TopBarSwapSteeringTest"], check=True)
