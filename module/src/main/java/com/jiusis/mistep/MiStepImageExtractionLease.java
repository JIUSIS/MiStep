package com.jiusis.mistep;

/** 单活跃图片提取租约：防快速连点堆积，超时自动作废。 */
final class MiStepImageExtractionLease {
    static final long TIMEOUT_MS = 5_000L;
    private long startedAt = -1;

    /** 取租约；已有未过期租约时返回 false。 */
    boolean acquire(long now) {
        if (busy(now)) return false;
        startedAt = now;
        return true;
    }

    /** 租约是否仍被占用（超过 5 秒视为过期）。 */
    boolean busy(long now) {
        return startedAt >= 0 && now >= startedAt && now - startedAt < TIMEOUT_MS;
    }

    void release() { startedAt = -1; }

    /** 兼容乱序时间戳：负数视为未开始。 */
    long startedAt() { return startedAt; }
}
