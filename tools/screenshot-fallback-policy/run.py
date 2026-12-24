"""Policy: a real task surface only. Screenshot/Bitmap bridges must not return."""
from pathlib import Path
import sys

root = Path(__file__).resolve().parents[2]
source = root / "module/src/main/java/com/jiusis/mistep"
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)

checks = 0


def check(value, message):
    global checks
    if not value:
        raise AssertionError(message)
    checks += 1


preview = (source / "SwapPreview.java").read_text(encoding="utf-8-sig")
for forbidden in ("ScreenCaptureInternal", "captureDisplay", "captureRegion", "static Bitmap capture",
                  "class CaptureArgs"):
    check(forbidden not in preview, "SwapPreview must not capture the display: " + forbidden)
check("DURATION_MS" in preview, "SwapPreview keeps the timing constant used by the live transitions")

for path in source.glob("*.java"):
    text = path.read_text(encoding="utf-8-sig")
    check("SwapPreview.capture" not in text, path.name + " must not call the removed capture bridge")

print("ScreenshotFallbackPolicy: " + str(checks) + " checks passed")
