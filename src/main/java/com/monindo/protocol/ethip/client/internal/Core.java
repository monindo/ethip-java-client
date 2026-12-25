package com.monindo.protocol.ethip.client.internal;

import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.support.AnomalyReports;
import com.monindo.protocol.ethip.support.Diagnostics;
import com.monindo.protocol.ethip.support.MessageRedaction;
import com.monindo.protocol.ethip.transport.EventLoop;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

/**
 * What the sessions of one client share.
 *
 * @param loop           the event loop of the client
 * @param diagnostics    the diagnostics of the client
 * @param callbacks      the executor that completes the stages
 * @param requestTimeout the time limit of one request
 * @param inFlight       the most requests in flight on one session
 * @param queued         the most requests that wait on one session
 * @param anomalies      the anomaly reports, or null when they are off
 */
public record Core(EventLoop loop, Diagnostics diagnostics, Executor callbacks, Duration requestTimeout,
        int inFlight, int queued, AnomalyReports anomalies) {

    /**
     * Handles one received message. With anomaly reports on, a malformed message that the handling finds gives a
     * report.
     *
     * @param unmatched true when a reply that matches no request is an anomaly too
     */
    void receive(InetSocketAddress from, Supplier<byte[]> octets, MessageRedaction.Layer layer, String transport,
            boolean unmatched, Runnable handling) {
        if (anomalies == null) {
            handling.run();
        } else {
            anomalies.receive(from, octets, layer, transport, unmatched, handling);
        }
    }

    <T> void succeed(CompletableFuture<T> future, T value) {
        complete(() -> future.complete(value));
    }

    /** Completes on the callback executor, or here when it no longer accepts work. */
    void fail(CompletableFuture<?> future, Throwable failure) {
        complete(() -> future.completeExceptionally(failure));
    }

    /** Runs code of the application on the callback executor. Its exceptions are reported and go no further. */
    void complete(Runnable completion) {
        Runnable guarded = () -> guard(completion);
        try {
            callbacks.execute(guarded);
        } catch (RejectedExecutionException e) {
            guarded.run();
        }
    }

    /** Runs code of the application here. Its exceptions are reported and go no further. */
    void guard(Runnable call) {
        try {
            call.run();
        } catch (RuntimeException e) {
            diagnostics.emit(DiagnosticEvent.Type.HANDLER_ERROR, "", "callback failed: " + e);
        }
    }
}
