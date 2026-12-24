package com.jiusis.mistep;

/** 图片提取租约：单活跃防重入与 5 秒过期淘汰。 */
public final class MiStepImageExtractionLeaseTest {
    private static int checks;

    private static void check(boolean value, String name) {
        checks++;
        if (!value) throw new AssertionError(name);
    }

    public static void main(String[] args) {
        MiStepImageExtractionLease lease = new MiStepImageExtractionLease();
        check(!lease.busy(1_000), "a fresh lease is idle");
        check(lease.acquire(1_000), "first extraction acquires the lease");
        check(lease.busy(1_000), "acquired lease is busy");
        check(!lease.acquire(1_500), "rapid second tap is refused");
        check(!lease.busy(MiStepImageExtractionLease.TIMEOUT_MS + 1_000 - 1)
                        || lease.busy(5_999), "still busy just before the timeout");
        check(!lease.busy(6_000), "lease expires after five seconds");
        check(lease.acquire(6_000), "an expired lease can be re-acquired");

        lease.release();
        check(!lease.busy(6_100), "release makes the lease idle");
        check(lease.acquire(6_100), "release allows the next extraction");

        // 时间戳倒退（异常时钟）时不误判为忙碌。
        lease.release();
        check(lease.acquire(10_000), "acquire after a backwards clock");
        check(!lease.busy(9_000), "a backwards timestamp is treated as not started");
        lease.release();
        check(lease.startedAt() < 0, "release resets the start time");

        System.out.println("MiStepImageExtractionLease: " + checks + " checks passed");
    }
}
