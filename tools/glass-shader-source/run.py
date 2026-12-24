"""Static guard for the MIUI14 TIER_SHADER-only AGSL redesign."""
from pathlib import Path
import sys

root = Path(__file__).resolve().parents[2]
src = root / "module/src/main/java/com/jiusis/mistep"
out = Path(sys.argv[1]) if len(sys.argv) > 1 else root / "build/tests/glass-shader-source"
out.mkdir(parents=True, exist_ok=True)

glass = (src / "MiStepLiquidGlass.java").read_text(encoding="utf-8")
surface = (src / "MiStepControlSurface.java").read_text(encoding="utf-8")
host = (src / "MiStepHost.java").read_text(encoding="utf-8")
spec = (src / "LiquidGlassSpec.java").read_text(encoding="utf-8")

checks = 0


def check(value, why):
    global checks
    checks += 1
    if not value:
        raise AssertionError(why)


start = glass.index('private static final String SHADER = """')
end = glass.index('""";', start)
shader = glass[start:end]
check(shader.count("content.eval") == 1, "shader keeps exactly one wallpaper sample")
check("if (rimOnly > 0.5)" in shader and "0.72 * fade" in shader,
      "BLUR rim branch keeps the legacy coverage formula")
check("float hairline" in shader and "float crown" in shader and "float topness" in shader
      and "float3(1.0)" in shader,
      "pure-white hairline, top highlight and Fresnel terms exist")
check("1.20" in shader and "1.08" in shader and "mix(float3(luma), rgb" in shader,
      "saturation/contrast purification exists")
check("0.32" in shader and "crown * 0.025" in shader,
      "hairline and crown weights stay subtle")
check("rimDepth > 0f ? .42f : LiquidGlassSpec.SHADER_HAZE" in glass,
      "BLUR rim tint weight stays .42 while SHADER uses the low haze constant")
check("static final float SHADER_HAZE = .16f;" in spec, "SHADER haze constant is .16")
check("shaderFace ? shaderWash(tone, dark, accentColor) : color" in surface,
      "only sampled shader faces use the low wash")
check("case NEUTRAL -> darkBackground ? 0x8c222630 : 0x24f5f8fc;" in surface,
      "NEUTRAL shader wash is low-weight in both themes")
check("case MENU -> darkBackground ? 0xa621252d : 0x3df5f8fc;" in surface,
      "MENU shader wash is low-weight in both themes")
check("private static int fill(Tone tone, boolean darkBackground, int accent)" in surface
      and "0xa8f5f8fc" in surface and "0xd9f5f8fc" in surface,
      "flat/fallback/BLUR/NATIVE fill table is preserved")
check("MiStepLiquidGlass.tier() == LiquidGlassSpec.TIER_SHADER" in host
      and "topBar.controlBackdrop().set(sample, screenW, screenH)" in host,
      "moderate-blur backdrop sampling is gated to TIER_SHADER only")
check("setWallpaperBackdrop(drop, strip, screenW, screenH);" in host,
      "WallpaperInk still samples the original drop before the shader override")
check("windowBlur" not in surface, "control surface never requests window blur")

print(f"TIER_SHADER single-pass AGSL source checks={checks} passed")
