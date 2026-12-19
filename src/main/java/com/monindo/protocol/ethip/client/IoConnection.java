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
 * An open I/O (class 1) connection. {@link EthipClient#openIo EthipClient.openIo} opens it. The client sends the
 * output data at the granted interval, on its own thread, until the connection ends. The {@link IoListener}
 * receives the input data.
 * {@snippet class=JavadocSnippetsTest region=io}
 *
 * <p>A connection starts in <b>idle</b>, with outputs of zeros: the device does not apply the outputs until
 * {@link #run(boolean) run(true)}. Set the first outputs with {@link #output(CipData)} before you switch to run.
 *
 * <p>The connection ends when the application closes it, when the device stops sending for its timeout, or when the
 * client closes. The listener then receives {@link IoListener#ended(String)}. After the end, the methods that set
 * data have no effect.
 *
 * <p>It is safe for use by many threads.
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
     * Sets the data that the next datagrams carry. <b>This changes the outputs of the device</b> when the connection
     * is in run. The client keeps sending the same data at each interval until the next call.
     *
     * @param data exactly as many octets as the output size of the options, without the run/idle header
     * @throws IllegalArgumentException if the size of {@code data} is not the output size
     */
    public void output(CipData data) {
        link.output(data);
    }

    /**
     * Sets run or idle, in the run/idle header of the next datagrams. In run, the device applies the outputs. In
     * idle, it keeps them in their idle state, as its configuration defines. It has an effect only when the output
     * has a run/idle header.
     *
     * @param run {@code true} for run, {@code false} for idle
     */
    public void run(boolean run) {
        link.run(run);
    }

    /**
     * Returns the last input data that the device sent, without the run/idle header. Use it to poll; the listener
     * tells about changes.
     *
     * @return the data, or empty before the first datagram
     */
    public Optional<CipData> input() {
        return Optional.ofNullable(link.input());
    }

    /**
     * Returns the interval at which the client sends, as the device granted it. It can differ from the interval of
     * the options.
     *
     * @return the interval
     */
    public Duration outputInterval() {
        return outputInterval;
    }

    /**
     * Returns the interval at which the device sends, as it granted it. It can differ from the interval of the
     * options.
     *
     * @return the interval
     */
    public Duration inputInterval() {
        return inputInterval;
    }

    /**
     * Returns whether the device sends its input data to a multicast group. A device can answer a request for
     * multicast with a point-to-point connection without an error: check this value when it matters.
     *
     * @return {@code true} for multicast
     */
    public boolean multicast() {
        return multicast;
    }

    /**
     * Closes the connection with Forward_Close and stops the traffic. The client keeps sending the outputs until the
     * device answers, so that the device does not see a timeout first. A second call does nothing.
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

    /** Starts {@link #closeAsync()} and does not wait for the answer of the device. */
    @Override
    public void close() {
        closeAsync();
    }
}
