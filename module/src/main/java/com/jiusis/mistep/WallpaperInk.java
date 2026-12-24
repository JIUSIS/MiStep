package com.jiusis.mistep;

import java.util.function.IntBinaryOperator;

/**
 * 壁纸亮度判定（纯逻辑）：顶栏背后壁纸偏暗时前景反白。
 * 亮度用 Rec.601：`0.299R + 0.587G + 0.114B`，与素材处理里的常用系数一致。
 */
final class WallpaperInk {
    private WallpaperInk() {}

    /** 低于此平均亮度即视为"深色壁纸"，前景切浅白。 */
    static final float DARK_LUMA = .48f;

    static float luma(int argb) {
        float r = (argb >>> 16) & 0xff;
        float g = (argb >>> 8) & 0xff;
        float b = argb & 0xff;
        return (.299f * r + .587f * g + .114f * b) / 255f;
    }

    static float averageLuma(int[] pixels) {
        if (pixels == null || pixels.length == 0) return .5f;
        float sum = 0f;
        for (int pixel : pixels) sum += luma(pixel);
        return sum / pixels.length;
    }

    static float sampleTopBand(int bitmapWidth, int bitmapHeight, IntBinaryOperator pixelAt) {
        if (bitmapWidth <= 0 || bitmapHeight <= 0) return .5f;
        final int cols = 16, rows = 4;
        int band = Math.max(1, Math.round(bitmapHeight * .25f));
        float sum = 0f;
        try {
            for (int row = 0; row < rows; row++) {
                int y = (int) ((row + .5f) * band / rows);
                for (int col = 0; col < cols; col++) {
                    int x = (int) ((col + .5f) * bitmapWidth / cols);
                    sum += luma(pixelAt.applyAsInt(x, y));
                }
            }
        } catch (IllegalArgumentException | IllegalStateException unreadable) {
            return .5f;
        }
        return sum / (cols * rows);
    }

    /** 深色主题一律反白；浅色主题只有壁纸偏暗才反白。 */
    static boolean lightInk(boolean darkTheme, float averageLuma) {
        return darkTheme || averageLuma < DARK_LUMA;
    }
}
