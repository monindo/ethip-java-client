package com.monindo.protocol.ethip.client.internal;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.transport.EventLoop;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** A request that waits to be sent or answered. Loop thread only, except the future. */
final class Pending<T> {

    /** Turns a reply into a result. */
    @FunctionalInterface
    interface Matcher<T> {
        /** The result, or {@code null} when the reply does not answer this request. */
        T match(Encapsulation reply, long context);
    }

    final int command;
    final Supplier<CipData> data;
    final Matcher<T> matcher;
    final CompletableFuture<T> future = new CompletableFuture<>();
    long context;
    EventLoop.Timer timer;

    Pending(int command, Supplier<CipData> data, Matcher<T> matcher) {
        this.command = command;
        this.data = data;
        this.matcher = matcher;
    }
}
