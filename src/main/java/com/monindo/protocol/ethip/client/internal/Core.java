package com.monindo.protocol.ethip.client.internal;

import com.monindo.protocol.ethip.support.Diagnostics;
import com.monindo.protocol.ethip.transport.EventLoop;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/** What the sessions of one client share. */
public record Core(EventLoop loop, Diagnostics diagnostics, Executor callbacks, Duration requestTimeout,
        int inFlight, int queued) {

    <T> void succeed(CompletableFuture<T> future, T value) {
        complete(() -> future.complete(value));
    }

    /** Completes on the callback executor, or here when it no longer accepts work. */
    void fail(CompletableFuture<?> future, Throwable failure) {
        complete(() -> future.completeExceptionally(failure));
    }

    void complete(Runnable completion) {
        try {
            callbacks.execute(completion);
        } catch (RejectedExecutionException e) {
            completion.run();
        }
    }
}
