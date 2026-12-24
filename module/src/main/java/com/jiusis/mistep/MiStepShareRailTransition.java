package com.jiusis.mistep;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Matrix;
import android.provider.Settings;
import android.view.View;

/** 分享栏原地 90° 长方体翻转：应用快捷栏与分享栏共用同一条棱边与背景，可取消且永不把快捷栏留在隐身态。 */
final class MiStepShareRailTransition {
    private static final long DURATION = 240L;
    private static final float MIN_CAMERA = 480f;
    private final View normal;
    private final View share;
    private ValueAnimator animator;
    private int generation;

    MiStepShareRailTransition(View normal, View share) {
        this.normal = normal;
        this.share = share;
    }

    /** visible=true 翻到分享栏，false 翻回快捷栏；动画结束（或被取消）后回调。 */
    void show(boolean visible, Runnable onFinished) {
        int token = ++generation;
        if (animator != null) animator.cancel();
        if (normal == null || share == null) {
            if (onFinished != null) onFinished.run();
            return;
        }
        if (animationsDisabled()) {
            apply(visible ? 1f : 0f, token, null);
            if (onFinished != null) onFinished.run();
            return;
        }
        animator = ValueAnimator.ofFloat(visible ? 0f : 1f, visible ? 1f : 0f);
        animator.setDuration(DURATION);
        animator.setInterpolator(new android.view.animation.DecelerateInterpolator(1.2f));
        animator.addUpdateListener(a -> apply((Float) a.getAnimatedValue(), token, null));
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (token != generation) return;
                apply(visible ? 1f : 0f, token, null);
                if (onFinished != null) onFinished.run();
            }
        });
        animator.start();
    }

    /** 立即复位：取消动画、清矩阵、快捷栏恢复可见。 */
    void reset() {
        ++generation;
        if (animator != null) animator.cancel();
        animator = null;
        restore(normal, true);
        restore(share, false);
    }

    private void apply(float progress, int token, Runnable onFinished) {
        if (token != generation || normal == null || share == null) return;
        int normalW = Math.max(1, normal.getWidth());
        int shareW = Math.max(1, share.getWidth());
        int width = Math.max(normalW, shareW);
        int height = Math.max(1, Math.max(normal.getHeight(), share.getHeight()));
        float camera = Math.max(MIN_CAMERA, height * 6f);
        if (progress <= 0f || progress >= 1f) {
            // 端点只设可见性，避免把 0/1 的投影矩阵残留在视图上。
            normal.setAnimationMatrix(null);
            share.setAnimationMatrix(null);
            normal.setVisibility(progress <= 0f ? View.VISIBLE : View.INVISIBLE);
            share.setVisibility(progress <= 0f ? View.INVISIBLE : View.VISIBLE);
            if (onFinished != null) onFinished.run();
            return;
        }
        boolean showNormal = MiStepShareCubeGeometry.visible(progress, height, camera, false);
        boolean showShare = MiStepShareCubeGeometry.visible(progress, height, camera, true);
        normal.setVisibility(showNormal ? View.VISIBLE : View.INVISIBLE);
        share.setVisibility(showShare ? View.VISIBLE : View.INVISIBLE);
        if (showNormal) {
            float[] quad = new float[8];
            float normalLeft = Math.max(0f, (width - normalW) * 0.5f);
            MiStepShareCubeGeometry.project(quad, progress, width, height, camera,
                    false, normalLeft, normalW);
            setMatrix(normal, quad);
        } else {
            normal.setAnimationMatrix(null);
        }
        if (showShare) {
            float[] quad = new float[8];
            float shareLeft = Math.max(0f, (width - shareW) * 0.5f);
            MiStepShareCubeGeometry.project(quad, progress, width, height, camera,
                    true, shareLeft, shareW);
            setMatrix(share, quad);
        } else {
            share.setAnimationMatrix(null);
        }
        if (onFinished != null) onFinished.run();
    }

    private static void setMatrix(View view, float[] quad) {
        if (view == null) return;
        int width = view.getWidth();
        int height = view.getHeight();
        if (width <= 0 || height <= 0) {
            view.setAnimationMatrix(null);
            return;
        }
        float[] source = {0, 0, width, 0, width, height, 0, height};
        Matrix matrix = new Matrix();
        matrix.setPolyToPoly(source, 0, quad, 0, 4);
        view.setAnimationMatrix(matrix);
    }

    private static void restore(View view, boolean visible) {
        if (view == null) return;
        view.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
        view.setAnimationMatrix(null);
        view.setAlpha(1f);
        view.setScaleX(1f);
        view.setScaleY(1f);
    }

    private boolean animationsDisabled() {
        try {
            return Settings.Global.getFloat(normal.getContext().getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
        } catch (RuntimeException unavailable) {
            return true; // 取不到设置时直接到位，避免卡在中间态。
        }
    }
}
