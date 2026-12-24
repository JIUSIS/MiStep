package com.jiusis.mistep;

/** One leased request shared by file, broadcast and Settings transports. */
final class ZoomChannelState {
    private static final long CLOCK_JUMP_MS = 500L;
    static final class Request {
        final String command;
        final long modified;
        final String animationKey;

        Request(String command, long modified, long generation) {
            this.command = command;
            this.modified = modified;
            this.animationKey = command + "@" + generation;
        }
    }

    private long started;
    private long startedElapsed;
    private long wallOffset;
    private Request latest;
    private long latestElapsed;
    private long generation;

    ZoomChannelState(long started) {
        this.started = started;
    }

    ZoomChannelState(long wall, long elapsed) {
        this(wall);
        startClock(wall, elapsed);
    }

    synchronized void startClock(long wall, long elapsed) {
        started = wall;
        startedElapsed = elapsed;
        wallOffset = wall - elapsed;
    }

    /** 时钟跳变后拒绝旧写入，但让已接受的租约按单调时钟走完剩余时长。 */
    synchronized boolean sampleClock(long wall, long elapsed) {
        long offset = wall - elapsed;
        if (Math.abs(offset - wallOffset) < CLOCK_JUMP_MS) return false;
        started = wall;
        wallOffset = offset;
        long age = elapsed - latestElapsed;
        if (latest != null && age >= 0 && age <= ZoomCommand.ACTIVE_TIMEOUT_MS)
            latest = new Request(latest.command, wall - age, generation);
        else latest = null;
        return true;
    }

    synchronized boolean inCurrentClock(long modified, long now) {
        return modified >= started && modified <= now;
    }

    static String encode(String command, long modified) {
        return modified + "|" + command;
    }

    synchronized boolean offerEncoded(String encoded, long now) {
        if (encoded == null) return false;
        int separator = encoded.indexOf('|');
        if (separator < 1) return false; // A persistent value without a lease is unsafe to replay.
        try {
            return offer(encoded.substring(separator + 1),
                    Long.parseLong(encoded.substring(0, separator)), now);
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    synchronized boolean offer(String command, long modified, long now) {
        if (command == null || !inCurrentClock(modified, now)
                || now - modified > ZoomCommand.ACTIVE_TIMEOUT_MS) return false;
        return accept(command, modified, now, modified - wallOffset);
    }

    /** 新宿主广播带单调时间，可立即处理时钟刚变动后的第一条命令。 */
    synchronized boolean offerBroadcast(String encoded, long elapsed, long wall, long nowElapsed) {
        if (encoded == null || elapsed < startedElapsed || elapsed > nowElapsed
                || nowElapsed - elapsed > ZoomCommand.ACTIVE_TIMEOUT_MS) return false;
        int separator = encoded.indexOf('|');
        if (separator < 1) return false;
        long modified = wall - (nowElapsed - elapsed);
        try {
            long sentWall = Long.parseLong(encoded.substring(0, separator));
            if (Math.abs(sentWall - modified) >= CLOCK_JUMP_MS) return false;
        } catch (NumberFormatException invalid) {
            return false;
        }
        return accept(encoded.substring(separator + 1), modified, wall, elapsed);
    }

    private boolean accept(String command, long modified, long now, long elapsed) {
        String value = command.trim();
        if (!valid(value, modified, now)) return false;
        if (latest != null && elapsed <= latestElapsed) return false;
        if (latest == null || !latest.command.equals(value)
                || now - latest.modified > ZoomCommand.ACTIVE_TIMEOUT_MS) generation++;
        latest = new Request(value, modified, generation);
        latestElapsed = elapsed;
        return true;
    }

    synchronized Request current(long now) {
        if (!hasCurrentRequest(now)) {
            return new Request("1 0 0", now, generation);
        }
        return latest;
    }

    synchronized long expiryDelayMillis(long now) {
        if (!hasCurrentRequest(now)
                || !(latest.command.startsWith("anim") || ZoomCommand.isZoomed(latest.command))) {
            return 0L;
        }
        return ZoomCommand.ACTIVE_TIMEOUT_MS - (now - latest.modified) + 1L;
    }

    private boolean hasCurrentRequest(long now) {
        return latest != null && now >= latest.modified
                && now - latest.modified <= ZoomCommand.ACTIVE_TIMEOUT_MS;
    }

    private boolean valid(String value, long modified, long now) {
        if (value.startsWith("anim")) {
            return ZoomAnimCommand.parse(value, modified, 0L, now) != null;
        }
        String[] parts = value.split("\\s+");
        if (parts.length < 1 || parts.length > 3) return false;
        try {
            float scale = Float.parseFloat(parts[0]);
            float y = parts.length > 1 ? Float.parseFloat(parts[1]) : 0f;
            float x = parts.length > 2 ? Float.parseFloat(parts[2]) : 0f;
            return Float.isFinite(scale) && scale > 0f && scale <= 1f
                    && Float.isFinite(y) && y >= 0f && y <= 10000f
                    && Float.isFinite(x) && x >= 0f && x <= 10000f;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }
}
