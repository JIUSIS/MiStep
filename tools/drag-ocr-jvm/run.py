"""Replay the OEM OCR parcel readers with recorded legacy/V2 structures."""
import os
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
out = Path(sys.argv[1]).resolve()
jdk = Path(os.environ["MISTEP_JAVA_BIN"])
source = (root / "module/src/main/java/com/jiusis/mistep/MiStepDragOcr.java").read_text(
    encoding="utf-8-sig"
)
readers = source[source.index("    private static String readResult("):
                 source.index("    private void finish(")]
messages = source[source.index("    static String failureMessage("):
                  source.index("    static boolean unlocked(")]
test = r"""
import java.util.Objects;

public final class DragOcrParcelTest {
    private static final String ENGINE = "com.xiaomi.aicr";
    private static final String LOC = ENGINE + ".vision.ocr.OCRRes$Location";
    private static final String LEGACY_LOC = "com.xiaomi.ocr.sdk_ocr.OCRData$Location";
    private static class MiStepAppContentSource { static final int MAX_TEXT = 64; }
    private static class BadParcelableException extends RuntimeException {
        BadParcelableException(String error) { super(error); }
    }
    private static class Parcel {
        final Object[] values;
        int i;
        Parcel(Object... values) { this.values = values; }
        int dataAvail() { return 4 * (values.length - i); }
        int readInt() { return (Integer) values[i++]; }
        float readFloat() { return (Float) values[i++]; }
        String readString() { return (String) values[i++]; }
    }

    PRIVATE_METHODS

    private static int checks;
    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual))
            throw new AssertionError("Expected " + expected + ", got " + actual);
        checks++;
    }
    private static void rejects(Runnable action) {
        try {
            action.run();
        } catch (BadParcelableException expected) {
            checks++;
            return;
        }
        throw new AssertionError("Malformed OCR response accepted");
    }
    public static void main(String[] args) {
        equal("a b", readResult(new Parcel(1, 1, 1, 1, 1,
                LEGACY_LOC, 2, 1f, 2f, 1, 3f, "a b", 5, 1, 1, LEGACY_LOC, 0, 0, "a",
                1f, .9f, "a b", "a b"), false));
        equal("v2", readResult(new Parcel(1, 0, "v2", 1, 1, LOC, 1, 1f, 0, "entity",
                2, 3, 4, 5), true));
        rejects(() -> readResult(new Parcel(1, 0, "v2", 1, 1, LEGACY_LOC), true));
        equal("", readResult(new Parcel(1, 0, " "), false));
        equal(null, readResult(new Parcel(0), false));
        equal(null, readResult(new Parcel(1, 0, "x".repeat(65)), false));
        rejects(() -> readResult(new Parcel(1, 0), false));
        rejects(() -> readResult(new Parcel(1, 0, "unexpected tail", 0), false));
        rejects(() -> readResult(new Parcel(1, 0, "truncated v2"), true));
        if (failureMessage(null).equals(failureMessage("")))
            throw new AssertionError("Missing service shown as empty text");
        checks++;
        System.out.println("MiStepDragOcr: " + checks + " legacy/V2 parcel and result checks passed");
    }
}
"""
out.mkdir(parents=True, exist_ok=True)
java = out / "DragOcrParcelTest.java"
java.write_text(test.replace("PRIVATE_METHODS", readers + messages), encoding="utf-8")
subprocess.run([str(jdk / "javac.exe"), "-encoding", "UTF-8", "--release", "17",
                "-d", str(out), str(java)], check=True)
subprocess.run([str(jdk / "java.exe"), "-cp", str(out), "DragOcrParcelTest"], check=True)
