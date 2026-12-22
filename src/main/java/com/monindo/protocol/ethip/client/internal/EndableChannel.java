package com.monindo.protocol.ethip.client.internal;

import com.monindo.protocol.ethip.client.MessageChannel;

/** A channel of the client that can tell that the client is closed. Tag subscriptions stop then. */
public interface EndableChannel extends MessageChannel {

    /**
     * Returns whether the client of the channel is closed.
     *
     * @return {@code true} when no request can succeed any more
     */
    boolean ended();
}
