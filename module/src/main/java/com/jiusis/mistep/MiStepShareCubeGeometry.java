package com.jiusis.mistep;

/**
 * 分享栏 90° 长方体翻转的纯几何：应用快捷栏（正面，share=false）与分享栏（相邻顶面，share=true）
 * 绕同一条水平中心轴旋转 90°，两面共享一条棱边并带真实透视。
 */
final class MiStepShareCubeGeometry {
    private MiStepShareCubeGeometry() {}

    private static float clamp(float progress) {
        return Math.max(0f, Math.min(1f, progress));
    }

    /** 该面在 progress 处是否朝向观察者；share=false 为应用快捷栏，share=true 为分享栏。 */
    static boolean visible(float progress, float height, float camera, boolean share) {
        if (height <= 0f || camera <= 0f) return false;
        double angle = clamp(progress) * (Math.PI * 0.5d);
        double sin = Math.sin(angle);
        double cos = Math.cos(angle);
        double half = height * 0.5d;
        return share
                ? sin * (camera + half) - cos * half > 0d
                : cos * (camera + half) - sin * half > 0d;
    }

    /** 等宽两面的便捷入口。 */
    static void project(float[] out, float progress, float width, float height, float camera,
            boolean share) {
        project(out, progress, width, height, camera, share, 0f, width);
    }

    /**
     * 把长方体该面的四角投影到视图局部坐标，写入 out（左上、右上、右下、左下）。
     * progress=0 时快捷栏正面完整贴合 (0,0)-(faceWidth,height)；
     * progress=1 时分享栏顶面转至正面完整贴合 (0,0)-(faceWidth,height)。
     */
    static void project(float[] out, float progress, float width, float height, float camera,
            boolean share, float left, float faceWidth) {
        if (out == null || out.length < 8) return;
        double angle = clamp(progress) * (Math.PI * 0.5d);
        double sin = Math.sin(angle);
        double cos = Math.cos(angle);
        double half = height * 0.5d;
        double distance = Math.max(1d, camera);
        for (int i = 0; i < 4; i++) {
            double x = (i == 1 || i == 2 ? faceWidth : 0d) + left - width * 0.5d;
            double vertical = i >= 2 ? half : -half;
            double y = share ? -half : vertical;
            double z = share ? vertical : half;
            double rotatedY = y * cos + z * sin;
            double rotatedZ = -y * sin + z * cos - half;
            double scale = distance / Math.max(1d, distance - rotatedZ);
            out[2 * i] = (float) (width * 0.5d + x * scale - left);
            out[2 * i + 1] = (float) (half + rotatedY * scale);
        }
    }
}
