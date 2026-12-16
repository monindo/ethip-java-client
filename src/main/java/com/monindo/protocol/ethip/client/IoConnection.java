package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.client.internal.IoEngine;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * An open I/O (class 1) connection. The client sends the output data at the granted interval until the connection
 * ends. A connection starts in <b>idle</b>: the device does not apply the output until {@link #run(boolean)} is
 * {@code true}. It is safe for use by many threads.
 */
public final class IoConnection implements AutoCloseable {

    private final IoEngine.Link link;
    private final Supplier<CompletionStage<Void>> closer;
    private final Duration outputInterval;
    private final Duration inputInterval;
    private final boolean multicast;
    private final AtomicBoolean closed = new AtomicBoolean();

    IoConnection(IoEngine.Link link, Supplier<CompletionStage<Void>> closer, Duration outputInterval,
            Duration inputInterval, boolean multicast) {
        this.link = link;
        this.closer = closer;
        this.outputInterval = outputInterval;
        this.inputInterval = inputInterval;
        this.multicast = multicast;
    }

    /**
     * Sets the data that the next datagrams carry. This changes the outputs of the device when the connection is in
     * run.
     *
     * @param data as many octets as the output size of the options
     */
    public void output(CipData data) {
        link.output(data);
    }

    /**
     * Sets run or idle. It only has an effect when the output has a run/idle header.
     *
     * @param run {@code true} for run
     */
    public void run(boolean run) {
        link.run(run);
    }

    /**
     * Returns the last input data.
     *
     * @return the data, empty before the first datagram
     */
    public Optional<CipData> input() {
        return Optional.ofNullable(link.input());
    }

    /**
     * Returns the interval at which the client sends, as the device granted it.
     *
     * @return the interval
     */
    public Duration outputInterval() {
        return outputInterval;
    }

    /**
     * Returns the interval at which the device sends, as it granted it.
     *
     * @return the interval
     */
    public Duration inputInterval() {
        return inputInterval;
    }

    /**
     * Returns whether the device sends to a multicast group. A device can refuse multicast without saying so.
     *
     * @return true for multicast
     */
    public boolean multicast() {
        return multicast;
    }

    /**
     * Closes the connection with Forward_Close and stops the traffic.
     *
     * @return completes when the device has answered; the traffic stops also when it does not
     */
    public CompletionStage<Void> closeAsync() {
        if (!closed.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(null);
        }
        return closer.get();
    }

    /** For the lab driver: an application sees changes of the input only. */
    long datagramsReceived() {
        return link.accepted();
    }

    /** Starts {@link #closeAsync()} and does not wait. */
    @Override
    public void close() {
        closeAsync();
    }
}
