package com.jiusis.mistep;

/**
 * 应用直接打开到副格时的中心放大几何（纯 Java，供 JVM 单测直接覆盖）。
 * 真实任务 leash 从副格中心的 65% 放大到 100%，同格雾面底板（cellBackground）同帧同步。
 */
final class SideLaunchZoomGeometry {
    private SideLaunchZoomGeometry() {}

    static final long DURATION_MS = 240L;
    static final long START_DELAY_MS = 16L;
    static final float START_SCALE = 0.65f;
    static final float ALPHA_FULL_PROGRESS = 0.45f;

    static final class Frame {
        final float factor, alpha, leashScale, leashX, leashY, bgScale, bgX, bgY;

        Frame(float factor, float alpha, float leashScale, float leashX, float leashY,
                float bgScale, float bgX, float bgY) {
            this.factor = factor; this.alpha = alpha;
            this.leashScale = leashScale; this.leashX = leashX; this.leashY = leashY;
            this.bgScale = bgScale; this.bgX = bgX; this.bgY = bgY;
        }
    }

    static boolean shouldAnimate(int slotIndex, int slotMain, int slotTop,
            boolean collectFromMain, boolean active, boolean animatorsEnabled) {
        return active && animatorsEnabled && !collectFromMain
                && slotIndex > slotMain && slotIndex != slotTop;
    }

    static Frame sample(float rawProgress, float easedProgress, float baseScale,
            int logicalW, int logicalH, int slotW, int slotH) {
        float raw = clamp(rawProgress);
        float eased = clamp(easedProgress);
        float factor = (raw >= 1f || eased >= 1f)
                ? 1f : START_SCALE + (1f - START_SCALE) * eased;
        float alpha = raw >= ALPHA_FULL_PROGRESS ? 1f : clamp(raw / ALPHA_FULL_PROGRESS);
        float renderedW = logicalW * baseScale;
        float renderedH = logicalH * baseScale;
        float leashScale = baseScale * factor;
        float leashX = renderedW * (1f - factor) * 0.5f;
        float leashY = renderedH * (1f - factor) * 0.5f;
        float bgScale = factor;
        float bgX = slotW * (1f - factor) * 0.5f;
        float bgY = slotH * (1f - factor) * 0.5f;
        return new Frame(factor, alpha, leashScale, leashX, leashY, bgScale, bgX, bgY);
    }

    private static float clamp(float value) {
        return Float.isNaN(value) ? 0f : Math.max(0f, Math.min(1f, value));
    }
}
