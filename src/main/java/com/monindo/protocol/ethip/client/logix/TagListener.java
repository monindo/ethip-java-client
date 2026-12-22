package com.monindo.protocol.ethip.client.logix;

import java.util.List;

/**
 * Receives what a tag subscription reads. Start one with
 * {@link LogixClient#subscribe(java.util.List, java.time.Duration, TagListener)}.
 *
 * <p>The calls of one subscription never run at the same time. They run on the thread that completes the read,
 * normally the callback executor of the client. Return soon, and never wait there for another request: the reply
 * of that request can need the same thread. A listener that throws does not stop the subscription: the client logs
 * the class of the exception on the {@code System.Logger} {@code com.monindo.protocol.ethip.client}.
 */
@FunctionalInterface
public interface TagListener {

    /**
     * Reports the tags that changed. The first call, and the first call after {@link #recovered()}, has all the
     * tags of the subscription. A tag changes when its status changes or when its value changes by more than the
     * deadband.
     *
     * @param changes the changed tags, in the order of the subscription; never empty; immutable
     */
    void changed(List<TagResult> changes);

    /**
     * Reports that the tags cannot be read, for example after a lost connection or a timeout. The client calls it
     * once, then tries again with a growing delay. A tag that the controller refuses is not a failure: it arrives
     * in {@link #changed(List)} with its status. The default does nothing.
     *
     * @param cause why the read failed
     */
    default void failed(Throwable cause) {
    }

    /** Reports that the tags can be read again after {@link #failed(Throwable)}. The default does nothing. */
    default void recovered() {
    }
}
