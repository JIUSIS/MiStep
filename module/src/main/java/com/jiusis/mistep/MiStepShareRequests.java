package com.jiusis.mistep;

import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ResultReceiver;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 一次性投递请求：SystemUI 交给模块进程，代理页消费即删，60 秒自动过期。 */
final class MiStepShareRequests {
    private static final long TTL_MS = 60_000L;
    private static final int MAX_PENDING = 8;
    private static final Map<String, Request> PENDING = new ConcurrentHashMap<>();

    record Request(Intent intent, IBinder grant, ResultReceiver receipt, long createdAt) {}

    private MiStepShareRequests() {}

    static String enqueue(Intent intent, IBinder grant, ResultReceiver receipt) {
        long now = System.currentTimeMillis();
        PENDING.entrySet().removeIf(entry -> now - entry.getValue().createdAt() > TTL_MS);
        if (PENDING.size() >= MAX_PENDING) return null;
        String token = UUID.randomUUID().toString();
        PENDING.put(token, new Request(intent, grant, receipt, now));
        return token;
    }

    /** 消费一次；过期或不存在返回 null。 */
    static Request take(String token) {
        if (token == null) return null;
        Request request = PENDING.remove(token);
        if (request == null) return null;
        if (System.currentTimeMillis() - request.createdAt() > TTL_MS) {
            MiStepDropPermissionContract.release(request.grant());
            return null;
        }
        return request;
    }

    static void clear() {
        for (Request request : PENDING.values()) MiStepDropPermissionContract.release(request.grant());
        PENDING.clear();
    }
}
