package com.monindo.protocol.ethip.client.logix;

import com.monindo.protocol.ethip.CipValue;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.TagValue;
import java.lang.System.Logger.Level;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * A running tag subscription: the client reads the tags again and again and tells a {@link TagListener} what
 * changed. {@link LogixClient#subscribe(java.util.List, java.time.Duration, TagListener)} gives it. The reads never
 * change the controller.
 *
 * <p>A read starts one period after the start of the one before. When a read takes longer than the period, the next
 * one starts at once; two reads of one subscription never overlap. It is safe for use by many threads.
 */
public final class TagSubscription implements AutoCloseable {

    private static final Duration LONGEST_BACKOFF = Duration.ofSeconds(30);

    private final Function<List<TagName>, CompletionStage<List<TagResult>>> read;
    private final BooleanSupplier ended;
    private final List<TagName> tags;
    private final long periodNanos;
    private final double deadband;
    private final TagListener listener;
    private volatile boolean closed;
    // The fields below belong to the cycle: one runs at a time.
    private TagResult[] reported;
    private int failures;

    TagSubscription(Function<List<TagName>, CompletionStage<List<TagResult>>> read, BooleanSupplier ended,
            List<TagName> tags, Duration period, double deadband, TagListener listener) {
        this.read = read;
        this.ended = ended;
        this.tags = tags;
        this.periodNanos = period.toNanos();
        this.deadband = deadband;
        this.listener = listener;
        this.reported = new TagResult[tags.size()];
    }

    /**
     * Returns whether the subscription still reads.
     *
     * @return {@code false} after {@link #close()} or after the client is closed
     */
    public boolean isActive() {
        return !closed && !ended.getAsBoolean();
    }

    /** Stops the reads. No new listener call starts after this; a call that runs now can finish. */
    @Override
    public void close() {
        closed = true;
    }

    void schedule(long delayNanos) {
        CompletableFuture.delayedExecutor(delayNanos, TimeUnit.NANOSECONDS).execute(this::cycle);
    }

    private void cycle() {
        if (!isActive()) {
            return;
        }
        long start = System.nanoTime();
        CompletionStage<List<TagResult>> stage;
        try {
            stage = read.apply(tags);
        } catch (RuntimeException e) {
            stage = CompletableFuture.failedFuture(e);
        }
        stage.whenComplete((results, failure) -> {
            if (!isActive()) {
                return;
            }
            if (failure == null) {
                deliver(results);
                schedule(Math.max(0, periodNanos - (System.nanoTime() - start)));
            } else {
                failed(failure instanceof CompletionException && failure.getCause() != null
                        ? failure.getCause() : failure);
                long longest = Math.max(periodNanos, LONGEST_BACKOFF.toNanos());
                long backoff = periodNanos << Math.min(failures, 10);
                schedule(backoff <= 0 ? longest : Math.min(backoff, longest));
            }
        });
    }

    private void failed(Throwable cause) {
        if (failures++ == 0) {
            tell(() -> listener.failed(cause));
        }
    }

    private void deliver(List<TagResult> results) {
        if (failures > 0) {
            failures = 0;
            reported = new TagResult[tags.size()];
            tell(listener::recovered);
        }
        List<TagResult> changes = new ArrayList<>();
        for (int i = 0; i < results.size(); i++) {
            if (reported[i] == null || differs(reported[i], results.get(i))) {
                reported[i] = results.get(i);
                changes.add(results.get(i));
            }
        }
        if (!changes.isEmpty()) {
            tell(() -> listener.changed(List.copyOf(changes)));
        }
    }

    private void tell(Runnable call) {
        if (closed) {
            return;
        }
        try {
            call.run();
        } catch (RuntimeException e) {
            // The message can quote data of the device: log the class only.
            System.getLogger("com.monindo.protocol.ethip.client")
                    .log(Level.WARNING, "tag listener failed: {0}", e.getClass().getName());
        }
    }

    private boolean differs(TagResult before, TagResult now) {
        if (!before.status().equals(now.status()) || before.value().isPresent() != now.value().isPresent()) {
            return true;
        }
        if (before.value().isEmpty() || before.value().equals(now.value())) {
            return false;
        }
        TagValue a = before.value().get();
        TagValue b = now.value().get();
        if (a.elements().size() != b.elements().size()) {
            return true;
        }
        for (int i = 0; i < a.elements().size(); i++) {
            if (differs(a.elements().get(i), b.elements().get(i))) {
                return true;
            }
        }
        return false;
    }

    private boolean differs(CipValue a, CipValue b) {
        if (a.equals(b)) {
            return false;
        }
        // A comparison with NaN is false, so a change to or from NaN is a change.
        if (a instanceof CipValue.Integral x && b instanceof CipValue.Integral y && x.type() == y.type()) {
            return !(Math.abs((double) x.value() - (double) y.value()) <= deadband);
        }
        if (a instanceof CipValue.Floating x && b instanceof CipValue.Floating y && x.type() == y.type()) {
            return !(Math.abs(x.value() - y.value()) <= deadband);
        }
        return true;
    }
}
