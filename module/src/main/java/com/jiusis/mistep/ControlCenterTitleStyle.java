package com.jiusis.mistep;

/** The clock leads the row; the model name keeps its hue at 62%–66% opacity. */
final class ControlCenterTitleStyle {
    private ControlCenterTitleStyle() {}

    static final float CLOCK_LETTER_SPACING = -.02f;
    /** 0xA4 sits in the requested 0xA0–0xA8 band. */
    static final int MODEL_ALPHA = 0xa4;

    static int modelTint(int primary) {
        return (primary & 0x00ffffff) | (MODEL_ALPHA << 24);
    }
}
