package com.example.cotalkproject.net;

/** 每次 JOIN 独占一个游标，旧连接的回调只能结束自己的同步。 */
final class SyncCursor {
    final long sessionId;
    private volatile long afterSeq;
    private volatile boolean running = true;

    SyncCursor(long sessionId) {
        this.sessionId = sessionId;
    }

    long afterSeq() {
        return afterSeq;
    }

    boolean isRunning() {
        return running;
    }

    void stop() {
        running = false;
    }

    // 仅由数据库串行线程在整页落库后调用。
    boolean advance(boolean hasMore, long lastSeq) {
        if (!running || !hasMore || lastSeq <= afterSeq) {
            stop();
            return false;
        }
        afterSeq = lastSeq;
        return true;
    }
}
