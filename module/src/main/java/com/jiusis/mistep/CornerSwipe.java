package com.jiusis.mistep;

/** Pure recognizer. False means no authority to cancel the original pointer stream. */
final class CornerSwipe {
    private boolean candidate;
    private int pointer, width, height, rotation, sign, sweepPx, maxVerticalDriftPx;
    private float x, y;
    private long time;
    void down(int pointer, int count, float x, float y, long time,
            int width, int height, int rotation, int regionPx, int sweepPx,
            int maxVerticalDriftPx) {
        reset();
        if (count != 1 || width < 640 || height <= 0 || x < 0 || x >= width
                || y < 0 || y >= regionPx) return;
        if (x < regionPx) sign = 1;
        else if (x >= width - regionPx) sign = -1;
        else return;
        this.pointer = pointer; this.x = x; this.y = y; this.time = time;
        this.width = width; this.height = height; this.rotation = rotation;
        this.sweepPx = sweepPx;
        this.maxVerticalDriftPx = maxVerticalDriftPx;
        candidate = true;
    }
    boolean move(int pointer, int count, float x, float y, long time,
            int width, int height, int rotation) {
        return move(pointer, count, x, y, time, width, height, rotation, true);
    }

    boolean move(int pointer, int count, float x, float y, long time,
            int width, int height, int rotation, boolean mayClaim) {
        if (!candidate) return false;
        if (pointer != this.pointer || count != 1 || width != this.width
                || height != this.height || rotation != this.rotation
                || time < this.time || time - this.time > 500) {
            reset();
            return false;
        }
        int sweep = this.sweepPx > 0 ? this.sweepPx : Math.round(58f * (this.width / 1080f));
        int maxVerticalDrift = this.maxVerticalDriftPx > 0 ? this.maxVerticalDriftPx
                : Math.round(24f * (this.width / 1080f));
        float verticalDrift = Math.abs(y - this.y);
        if (verticalDrift > maxVerticalDrift) {
            reset();
            return false;
        }
        if (!mayClaim || (x - this.x) * sign < sweep) return false;
        reset();
        return true;
    }
    boolean isCandidate() { return candidate; }

    boolean isInwardPanelMove(int pointer, int count, float x, float y,
            long downTime, long eventTime, int slop) {
        if (!candidate || sign != -1 || count != 1 || pointer != this.pointer
                || downTime != time || eventTime < time || eventTime - time > 500 || slop <= 0)
            return false;
        float inward = this.x - x;
        float drift = Math.abs(y - this.y);
        return inward >= slop && drift < slop && inward >= 2f * drift;
    }

    void reset() { candidate = false; }
    /** 起始角：1=左角，-1=右角（用于决定打开一步时主区在哪边）。 */
    int sign() { return sign; }
}
