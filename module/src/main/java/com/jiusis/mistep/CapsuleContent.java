package com.jiusis.mistep;

/** Shared optical coordinates, in pixels, independent of the hit rectangle. */
final class CapsuleContent {
    private CapsuleContent() {}

    static float center(float target, float first, float last) {
        return target - (first + last) * .5f;
    }

    // Intersect the content band with a concentric inset of the rounded surface.
    static float inset(float width, float height, float radius, float clearance, float halfBand) {
        float halfSide = Math.max(0f, Math.min(width, height) * .5f);
        float gap = Math.min(Math.max(0f, clearance), halfSide);
        float outer = Math.min(Math.max(0f, radius), halfSide);
        float inner = Math.max(0f, outer - gap);
        float rise = Math.max(0f, halfBand - (height * .5f - outer));
        if (rise == 0f) return gap;
        if (rise >= inner) return Math.max(gap, outer);
        return Math.max(gap, outer - (float) Math.sqrt(inner * inner - rise * rise));
    }

    static float gap(float density, float inkHeight) {
        return Math.max(3f * density, Math.min(8f * density, inkHeight * .34f));
    }

    static float fitCenter(float target, float start, float end, float halfInk) {
        if (end - start <= 2f * halfInk) return (start + end) * .5f;
        return Math.max(start + halfInk, Math.min(end - halfInk, target));
    }

    static float boundedShift(float target, float first, float last, float min, float max,
            float limit) {
        if (last - first > max - min) return 0f;
        float delta = center(target, first, last);
        return Math.max(min - first, Math.min(max - last, Math.max(-limit, Math.min(limit, delta))));
    }
}
