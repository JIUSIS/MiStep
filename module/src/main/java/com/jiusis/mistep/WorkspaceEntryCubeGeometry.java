package com.jiusis.mistep;

/**
 * 手机竖屏「两拍微叠（82% 起翻）· 全直角直边」启动与对称倒放退出动画的纯几何计算（零 Android 依赖）。
 *
 * 与用户定稿原型（mistep_two_beat_demo：微叠丝滑 82% 起翻 + 立体长方体下翻 + 整条贴主屏直棱翻开
 * + 真机 1:1 正交 + 对称倒放退出）保持像素级一致：
 * 1. 总时长 440ms（线性时间轴 u ∈ [0, 1]）：
 *    - 第 1 拍 u ∈ [0.00, 0.64]（282ms）：主屏缩放 + 控制中心整体立体长方体下翻；
 *    - 第 2 拍 u ∈ [0.50, 1.00]（220ms，主屏约 82% 处微叠起翻）：副窗三格整条贴主屏直棱像直门翻开；
 *    - 退场对称倒放（u: 1 -> 0）：先用 220ms 把小窗沿主屏直棱折回主屏背后，158ms 处微叠触发主屏放大与控制中心反向滚回。
 * 2. 仅作用于手机竖屏（!tabletLandscape）且动画中间帧（0 < u < 1）；端点（0 / 1）与平板横排保持原生稳态。
 * 3. 全程驱动真实 View 与真实 TaskView SurfaceControl，零截图替身、零圆角拼缝。
 */
final class WorkspaceEntryCubeGeometry {
    /** 手机竖屏两拍总时长（ms）。 */
    static final long TOTAL_DURATION_MS = 440L;
    /** 第 1 拍（主屏缩放 + 控制中心立体下翻）占比：0.00 -> 0.64（约 282ms）。 */
    static final float BEAT1_END = 0.64f;
    /** 第 2 拍（副窗贴主屏直棱翻开）起始点：0.50（主屏已缩约 82%，时长 220ms）。 */
    static final float BEAT2_START = 0.50f;
    /** 第 1 拍传给服务端 WMS 主屏缩放的精确时长（ms）= round(440 * 0.64)。 */
    static final long BEAT1_DURATION_MS = 282L;
    /** 退场对称倒放时，服务端主屏放大的延迟（ms）= round(440 * (1 - 0.64))。 */
    static final long EXIT_MAIN_DELAY_MS = 158L;
    /** 手机竖屏跨进程管线相位补偿（ms）：抵消 WMS traversal + SF 合成延迟。 */
    static final long PHONE_HOST_PHASE_OFFSET_MS = 28L;

    /** 副窗直门翻开最小有效进度，低于此值隐藏避免零厚度竖线。 */
    static final float MIN_SIDE_PROGRESS = 0.015f;
    /** 副窗水平最小正缩放值，避免仿射矩阵奇异。 */
    static final float MIN_SIDE_SCALE_X = 0.002f;
    /** 长方体顶栏厚度相对顶栏高度的比例（与原型 58 / 186.6 一致）。 */
    private static final double TOP_DEPTH_RATIO = 58d / 186.6d;
    /** 顶栏下翻时垂直位移随主屏下沉的跟随系数。 */
    private static final double TOP_SLIDE_RATIO = 0.35d;

    private WorkspaceEntryCubeGeometry() {}

    static float clamp(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    /** 是否处于手机竖屏两拍长方体动画中间态。 */
    static boolean isCoupledCubeActive(boolean tabletLandscape, float timeline) {
        return !tabletLandscape && timeline > 0f && timeline < 1f;
    }

    /** 第 1 拍缓动：与服务端 WMS 缩放完全同源的 cubic-bezier(0.34, 0.69, 0.10, 1.00)。 */
    static float easeBeat1(float x) {
        return cubicBezier(x, 0.34d, 0.69d, 0.10d, 1.00d);
    }

    /** 第 2 拍缓动：小窗利落翻平曲线 cubic-bezier(0.22, 0.84, 0.24, 1.00)。 */
    static float easeBeat2(float x) {
        return cubicBezier(x, 0.22d, 0.84d, 0.24d, 1.00d);
    }

    private static float cubicBezier(float x, double p1x, double p1y, double p2x, double p2y) {
        if (x <= 0f) return 0f;
        if (x >= 1f) return 1f;
        double target = x;
        double t = target;
        for (int i = 0; i < 6; i++) {
            double sx = (((1d - 3d * p2x + 3d * p1x) * t + (3d * p2x - 6d * p1x)) * t + 3d * p1x) * t;
            double d = (3d * (1d - 3d * p2x + 3d * p1x) * t + 2d * (3d * p2x - 6d * p1x)) * t + 3d * p1x;
            double err = sx - target;
            if (Math.abs(err) < 1e-5d || Math.abs(d) < 1e-6d) break;
            t -= err / d;
        }
        t = Math.max(0d, Math.min(1d, t));
        double sy = (((1d - 3d * p2y + 3d * p1y) * t + (3d * p2y - 6d * p1y)) * t + 3d * p1y) * t;
        return (float) Math.max(0d, Math.min(1d, sy));
    }

    /**
     * 计算第 1 拍进度 p1 ∈ [0, 1]（控制主屏实时挖孔坐标与顶栏立体下翻）：
     * - 进场：u ∈ [0, 0.64] 映射为 easeBeat1(u / 0.64)，与 WMS 282ms 缩小严格同曲线；
     * - 退场：u 从 0.64 -> 0 对应 WMS 从 0.747 -> 1.0 的正向 easeBeat1(1 - r1)，
     *   故主屏缩进比例 p1 = 1 - easeBeat1(1 - r1)，与 WMS 退场放大曲线逐帧严格吻合。
     */
    static float beat1Progress(float timeline, boolean entering) {
        float u = clamp(timeline);
        if (u <= 0f) return 0f;
        if (u >= BEAT1_END) return 1f;
        float r1 = u / BEAT1_END;
        return entering ? easeBeat1(r1) : (1f - easeBeat1(1f - r1));
    }

    /**
     * 计算第 2 拍进度 p2 ∈ [0, 1]（控制副窗三格贴主屏直棱翻开 / 对称先折回）：
     * - u <= 0.50 时为 0（第 1 拍前半段副窗保持隐藏，主次分明）；
     * - 进场 u ∈ [0.50, 1.00] 按 easeBeat2 干脆甩平；
     * - 退场 u 从 1.00 -> 0.50 按 1 - easeBeat2(1 - r2) 先利落折回主屏背后。
     */
    static float beat2Progress(float timeline, boolean entering) {
        float u = clamp(timeline);
        if (u <= BEAT2_START) return 0f;
        if (u >= 1f) return 1f;
        float r2 = (u - BEAT2_START) / (1f - BEAT2_START);
        return entering ? easeBeat2(r2) : (1f - easeBeat2(1f - r2));
    }

    /** 顶栏透明度：从刚翻入正面起快速升至完全实心。 */
    static float topAlpha(float p1) {
        float p = clamp(p1);
        if (p < 0.04f) return 0f;
        return Math.min(1f, (p - 0.04f) * 5.5f);
    }

    /** 副窗透明度：低于起翻阈值隐身，起翻后迅速实心展现完整翻门。 */
    static float sideAlpha(float p2) {
        float p = clamp(p2);
        if (p < MIN_SIDE_PROGRESS) return 0f;
        return Math.min(1f, p * 6f);
    }

    /** 实时主屏顶边纵坐标 my(p1)。 */
    static float mainTop(float p1, int mainOffsetY) {
        return mainOffsetY * clamp(p1);
    }

    /** 实时主屏与副栏的共享垂直直棱横坐标 hingeX(p1)。 */
    static float mainHingeX(float p1, int screenW, boolean mainOnRight,
            float mainScale, int mainOffsetX) {
        float p = clamp(p1);
        float scale = 1f + (mainScale - 1f) * p;
        float mx = mainOffsetX * p;
        return mainOnRight ? mx : (mx + screenW * scale);
    }

    /**
     * 顶部控制中心「立体长方体下翻」（cube-3d-down）的 4 点透视投影（视图本地坐标：左上、右上、右下、左下）。
     * 复刻原型 transform: translate3d(0, (my - H) * 0.35, -halfD) rotateX(+deg) translateZ(+halfD)，
     * 其中 deg = (1 - p1) * 90°：控制中心绕长方体水平中心轴从顶部迎面下翻压平，底棱朝观众微凸、顶棱向深处收敛。
     * 当处于背面（botY <= topY + 2）或尺寸无效时返回 false，调用方应隐藏并清除投影矩阵。
     */
    static boolean topQuad(float[] out, float p1, int width, int height, int mainOffsetY) {
        if (out == null || out.length < 8 || width <= 0 || height <= 0) return false;
        float p = clamp(p1);
        if (p < 0.04f) return false;
        if (p >= 1f) {
            out[0] = 0f;
            out[1] = 0f;
            out[2] = width;
            out[3] = 0f;
            out[4] = width;
            out[5] = height;
            out[6] = 0f;
            out[7] = height;
            return true;
        }
        double angle = (1d - p) * (Math.PI * 0.5d);
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        double halfW = width * 0.5d;
        double halfH = height * 0.5d;
        double halfD = height * TOP_DEPTH_RATIO * 0.5d;
        double slideY = (mainOffsetY * (double) p - height) * TOP_SLIDE_RATIO;
        double camera = Math.max(width * 2.9d, height * 5.0d);

        // 顶边原始点 y0 = -halfH, z0 = +halfD
        double yTopRot = (-halfH) * cos - halfD * sin + slideY;
        double zTopRot = (-halfH) * sin + halfD * cos - halfD;
        double sTop = camera / Math.max(1d, camera - zTopRot);

        // 底边原始点 y0 = +halfH, z0 = +halfD（绕 X 轴正转时底边迎面凸向观察者）
        double yBotRot = halfH * cos - halfD * sin + slideY;
        double zBotRot = halfH * sin + halfD * cos - halfD;
        double sBot = camera / Math.max(1d, camera - zBotRot);

        double topY = halfH + yTopRot * sTop;
        double botY = halfH + yBotRot * sBot;
        // 背面剔除与非退化保护：未翻出正面时不绘制倒置背面。
        if (botY <= topY + 2d) return false;

        out[0] = (float) (halfW - halfW * sTop);
        out[1] = (float) topY;
        out[2] = (float) (halfW + halfW * sTop);
        out[3] = (float) topY;
        out[4] = (float) (halfW + halfW * sBot);
        out[5] = (float) botY;
        out[6] = (float) (halfW - halfW * sBot);
        out[7] = (float) botY;
        return true;
    }

    /**
     * 计算第 2 拍「整条贴主屏直棱翻开（真机 1:1 正交）」的屏幕坐标 2D 仿射变换 out = {sx, sy, tx, ty}：
     *   x' = sx * x + tx
     *   y' = sy * y + ty
     * 规则：
     * - 竖向：与主屏此刻实时高度 [my(p1), my(p1) + mh(p1)] 严格齐平（u >= 0.64 主屏停稳后即为 [topStrip, screenH]）；
     * - 横向：内侧直边死死钉在主屏侧棱 hingeX(p1) 上，水平宽度按 cos((1 - p2) * π/2) 从主屏侧棱向外甩开翻平，
     *   左主时从 hingeX 向右展开至 screenW，右主时从 hingeX 向左展开至 0。
     */
    static void sideTransform(float[] out, float p1, float p2, int screenW, int screenH,
            int topStrip, int mainWidth, int sideWidth, boolean mainOnRight,
            float mainScale, int mainOffsetX, int mainOffsetY) {
        if (out == null || out.length < 4) return;
        float q1 = clamp(p1);
        float q2 = clamp(p2);
        if ((q1 >= 1f && q2 >= 1f) || screenW <= 0 || screenH <= 0 || sideWidth <= 0) {
            out[0] = 1f;
            out[1] = 1f;
            out[2] = 0f;
            out[3] = 0f;
            return;
        }
        float scale = 1f + (mainScale - 1f) * q1;
        float my = mainOffsetY * q1;
        float mh = screenH * scale;
        float sideH = Math.max(1f, screenH - topStrip);
        float sy = mh / sideH;
        float ty = my - sy * topStrip;

        float hingeX = mainHingeX(q1, screenW, mainOnRight, mainScale, mainOffsetX);
        float gap = mainOnRight ? hingeX : (screenW - hingeX);
        float cosFlip = (float) Math.cos((1d - q2) * (Math.PI * 0.5d));
        float sx = Math.max(MIN_SIDE_SCALE_X, (gap / Math.max(1f, sideWidth)) * cosFlip);
        // 内直边锚死在 hingeX：左主内边为 mainWidth，右主内边为 sideWidth。
        float innerEdge = mainOnRight ? sideWidth : mainWidth;
        float tx = hingeX - sx * innerEdge;

        out[0] = sx;
        out[1] = sy;
        out[2] = tx;
        out[3] = ty;
    }

    /**
     * 计算副栏当前帧实时屏幕裁剪区 out = {left, top, right, bottom}，
     * 保证微叠段高于 topStrip 的内容不被 sideInputViewport 截断，且绝不穿透主屏。
     */
    static void sideClipBounds(int[] out, float p1, int screenW, int screenH,
            boolean mainOnRight, float mainScale, int mainOffsetX, int mainOffsetY) {
        if (out == null || out.length < 4) return;
        float q1 = clamp(p1);
        float scale = 1f + (mainScale - 1f) * q1;
        float my = mainOffsetY * q1;
        float mh = screenH * scale;
        float hingeX = mainHingeX(q1, screenW, mainOnRight, mainScale, mainOffsetX);
        int left = mainOnRight ? 0 : Math.max(0, Math.min(screenW, Math.round(hingeX)));
        int right = mainOnRight ? Math.max(0, Math.min(screenW, Math.round(hingeX))) : screenW;
        int top = Math.max(0, Math.min(screenH, Math.round(my)));
        int bottom = Math.max(top, Math.min(screenH, Math.round(my + mh)));
        out[0] = left;
        out[1] = top;
        out[2] = right;
        out[3] = bottom;
    }

    /** 计算稳态位于 (rectLeft, rectTop) 的单个副槽在当前帧的左上角坐标。 */
    static void slotOrigin(float[] outXY, float[] sideTransform, int rectLeft, int rectTop) {
        if (outXY == null || outXY.length < 2 || sideTransform == null || sideTransform.length < 4) return;
        outXY[0] = sideTransform[0] * rectLeft + sideTransform[2];
        outXY[1] = sideTransform[1] * rectTop + sideTransform[3];
    }
}
