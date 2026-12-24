package com.jiusis.mistep;

/** Geometry for the projected top edge, using the native listener's pixel thresholds. */
final class MainStatusBarSwipe {
    private MainStatusBarSwipe() {}

    static boolean startsAboveMain(float top, int physicalStartThreshold, float downY) {
        return physicalStartThreshold > 0 && downY >= 0 && downY <= physicalStartThreshold && downY < top;
    }

    static boolean matches(float left, float top, float scale, int displayWidth,
            int startThreshold, int distanceThreshold, float downX, float downY,
            float x, float y, long elapsed, long timeout) {
        if (!(scale > 0f && scale < 1f) || top <= 0f || displayWidth <= 0
                || startThreshold <= 0 || distanceThreshold <= 0
                || elapsed < 0 || elapsed >= timeout) return false;
        float right = left + displayWidth * scale;
        float dy = y - downY;
        return downX >= left && downX < right && x >= left && x < right
                && downY >= top && downY <= top + startThreshold * scale
                && dy > distanceThreshold * scale && dy >= Math.abs(x - downX);
    }
}
