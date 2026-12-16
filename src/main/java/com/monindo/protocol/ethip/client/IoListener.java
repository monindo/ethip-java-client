package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipData;

/**
 * Tells the application about one I/O connection. The calls run on the callback executor, never on the I/O thread.
 * A slow listener gets the latest input data, not every change.
 */
public interface IoListener {

    /**
     * The input data or the run state of the device changed. The first data that arrives is a change.
     *
     * @param data the input data
     * @param run  {@code false} only when the input has a run/idle header that says idle
     */
    default void inputChanged(CipData data, boolean run) {
    }

    /**
     * The connection ended: closed, timed out or client closed. The input data is no longer current.
     *
     * @param reason why it ended
     */
    default void ended(String reason) {
    }
}
