package com.jiusis.mistep;

/** beta53：副格中心放大纯几何/门禁的 JVM 覆盖。 */
public final class SideLaunchZoomGeometryTest {
    private static int checks;

    private static void check(boolean value, String why) {
        checks++;
        if (!value) throw new AssertionError(why);
    }

    private static boolean near(float a, float b) {
        return Math.abs(a - b) <= 1e-4f;
    }

    public static void main(String[] args) {
        // 常量与门禁
        check(SideLaunchZoomGeometry.DURATION_MS == 240L, "duration must stay 240ms");
        check(SideLaunchZoomGeometry.START_DELAY_MS == 16L, "start delay must stay 16ms");
        check(SideLaunchZoomGeometry.START_SCALE == 0.65f, "start scale must stay 0.65");
        check(SideLaunchZoomGeometry.ALPHA_FULL_PROGRESS == 0.45f, "alpha full progress must stay 0.45");

        final int main = 0, top = 5;
        for (int slot = 1; slot <= 4; slot++)
            check(SideLaunchZoomGeometry.shouldAnimate(slot, main, top, false, true, true),
                    "ordinary side slot must animate: " + slot);
        check(!SideLaunchZoomGeometry.shouldAnimate(main, main, top, false, true, true),
                "main slot must never animate");
        check(!SideLaunchZoomGeometry.shouldAnimate(top, main, top, false, true, true),
                "tablet landscape top slot must never animate");
        check(!SideLaunchZoomGeometry.shouldAnimate(1, main, top, true, true, true),
                "collectFromMain must keep the existing flight, never the pop");
        check(!SideLaunchZoomGeometry.shouldAnimate(1, main, top, false, false, true),
                "inactive scene must not animate");
        check(!SideLaunchZoomGeometry.shouldAnimate(1, main, top, false, true, false),
                "system animations disabled must not animate");
        for (int slot = 0; slot <= 6; slot++) {
            for (boolean collect : new boolean[]{false, true})
                for (boolean active : new boolean[]{false, true})
                    for (boolean enabled : new boolean[]{false, true}) {
                        boolean expected = active && enabled && !collect && slot > main && slot != top;
                        check(SideLaunchZoomGeometry.shouldAnimate(slot, main, top, collect, active, enabled)
                                        == expected,
                                "shouldAnimate must equal the exact gate expression");
                    }
        }

        // 起始帧：0.65x、alpha=0，leash 与底板严格以几何中心为锚点。
        float base = 0.7471545f;
        int lw = 1080, lh = 2460, sw = 250, sh = 440;
        SideLaunchZoomGeometry.Frame start = SideLaunchZoomGeometry.sample(0f, 0f, base, lw, lh, sw, sh);
        float renderedW = lw * base, renderedH = lh * base;
        check(near(start.factor, 0.65f), "start factor must be 0.65");
        check(start.alpha == 0f, "start alpha must be 0");
        check(near(start.leashScale, base * 0.65f), "start leash scale must be base*0.65");
        check(near(start.leashX + renderedW * start.factor / 2f, renderedW / 2f),
                "leash must stay centered horizontally");
        check(near(start.leashY + renderedH * start.factor / 2f, renderedH / 2f),
                "leash must stay centered vertically");
        check(near(start.bgScale, 0.65f), "background must start at 0.65");
        check(near(start.bgX + sw * start.factor / 2f, sw / 2f), "background centered horizontally");
        check(near(start.bgY + sh * start.factor / 2f, sh / 2f), "background centered vertically");
        check(near(start.leashX, renderedW * 0.35f / 2f) && near(start.bgX, sw * 0.35f / 2f),
                "start offsets must equal half of the uncovered margin");

        // alpha：前 45% 线性淡入，之后保持 1.0。
        check(near(SideLaunchZoomGeometry.sample(0.225f, 0f, base, lw, lh, sw, sh).alpha, 0.5f),
                "half way through the fade must be alpha 0.5");
        check(near(SideLaunchZoomGeometry.sample(0.45f, 0f, base, lw, lh, sw, sh).alpha, 1f),
                "alpha must reach full at 0.45 raw progress");
        check(near(SideLaunchZoomGeometry.sample(0.8f, 0f, base, lw, lh, sw, sh).alpha, 1f),
                "alpha must remain 1 after 45% progress");
        check(near(SideLaunchZoomGeometry.sample(0.44f, 0f, base, lw, lh, sw, sh).alpha, 0.44f / 0.45f),
                "alpha must be linear before full progress");
        check(SideLaunchZoomGeometry.sample(0.1f, 0.1f, base, lw, lh, sw, sh).factor
                        > SideLaunchZoomGeometry.sample(0f, 0f, base, lw, lh, sw, sh).factor,
                "scale must advance with eased progress");

        // 终帧：与静止态 applyScaleTransform/ensureCellBackground 零误差重合。
        SideLaunchZoomGeometry.Frame end = SideLaunchZoomGeometry.sample(1f, 1f, base, lw, lh, sw, sh);
        check(end.factor == 1f && end.alpha == 1f, "end factor/alpha must be exactly 1");
        check(end.leashScale == base, "end leash scale must equal base scale");
        check(end.leashX == 0f && end.leashY == 0f, "end leash offset must be zero");
        check(end.bgScale == 1f && end.bgX == 0f && end.bgY == 0f,
                "end background must be identity");
        SideLaunchZoomGeometry.Frame endByRaw = SideLaunchZoomGeometry.sample(1f, 0f, base, lw, lh, sw, sh);
        check(endByRaw.factor == 1f && endByRaw.alpha == 1f,
                "raw progress 1 must snap to the fully settled frame");
        SideLaunchZoomGeometry.Frame endByEased = SideLaunchZoomGeometry.sample(0.3f, 1f, base, lw, lh, sw, sh);
        check(endByEased.factor == 1f, "eased progress 1 must snap the factor to 1.0");

        // 越界输入 clamp。
        SideLaunchZoomGeometry.Frame low = SideLaunchZoomGeometry.sample(-9f, -9f, base, lw, lh, sw, sh);
        SideLaunchZoomGeometry.Frame high = SideLaunchZoomGeometry.sample(9f, 9f, base, lw, lh, sw, sh);
        check(low.factor == start.factor && low.alpha == start.alpha
                && low.leashX == start.leashX && low.bgX == start.bgX, "negative input must clamp to the start frame");
        check(high.factor == 1f && high.alpha == 1f && high.leashX == 0f && high.bgX == 0f,
                "oversized input must clamp to the settled frame");

        // 多种分辨率（含平板竖屏）：全进度严格居中、不越出格。
        float[][] cases = {
                {1080f, 2460f, 0.7471545f, 250f, 440f},
                {1200f, 2670f, 0.8f, 280f, 520f},
                {1600f, 2560f, 0.62f, 300f, 600f},
                {1440f, 3200f, 0.9f, 320f, 700f},
        };
        for (float[] c : cases) {
            int w = (int) c[0], h = (int) c[1], slotW = (int) c[3], slotH = (int) c[4];
            float b = c[2];
            for (float eased : new float[]{0f, 0.1f, 0.3f, 0.6f, 0.85f, 1f}) {
                float raw = Math.min(1f, eased * 1.2f);
                SideLaunchZoomGeometry.Frame f = SideLaunchZoomGeometry.sample(raw, eased, b, w, h, slotW, slotH);
                check(near(f.leashX + w * f.leashScale / 2f, w * b / 2f),
                        "leash center must stay invariant at every progress/resolution");
                check(near(f.leashY + h * f.leashScale / 2f, h * b / 2f),
                        "leash vertical center must stay invariant");
                check(f.leashX >= 0f && f.leashY >= 0f
                                && f.leashX + w * f.leashScale <= w * b + 1e-3f
                                && f.leashY + h * f.leashScale <= h * b + 1e-3f,
                        "scaled leash must stay within its rendered bounds");
                check(f.factor >= 0.65f && f.factor <= 1f && f.alpha >= 0f && f.alpha <= 1f,
                        "factor/alpha must never overshoot");
                check(near(f.bgX + slotW * f.bgScale / 2f, slotW / 2f)
                                && near(f.bgY + slotH * f.bgScale / 2f, slotH / 2f)
                                && f.bgX >= 0f && f.bgY >= 0f
                                && f.bgX + slotW * f.bgScale <= slotW + 1e-3f
                                && f.bgY + slotH * f.bgScale <= slotH + 1e-3f,
                        "background must stay centered and inside the cell");
            }
        }

        System.out.println("SideLaunchZoomGeometry checks=" + checks + " passed");
    }
}
