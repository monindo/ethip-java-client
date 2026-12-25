package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipData;

/**
 * Tells the application about one I/O connection. Both methods have an empty default, so an implementation can
 * override one of them only.
 *
 * <p>The calls run on the callback executor, never on the network thread. A slow listener gets the latest input
 * data, not every change: do not use the calls to count datagrams. An exception that the listener throws does not
 * stop the connection.
 *
 * <p>The calls for one connection come one at a time and in order, also on an executor with many threads.
 * {@link #ended(String)} is the last one. The calls for two connections can overlap on such an executor.
 */
public interface IoListener {

    /**
     * Receives new input data: the data or the run state of the device changed. The first data that arrives is a
     * change.
     *
     * @param data the input data, without the run/idle header
     * @param run  {@code false} only when the input has a run/idle header that says idle
     */
    default void inputChanged(CipData data, boolean run) {
    }

    /**
     * Tells that the connection ended: the application closed it, the device stopped sending for the timeout of the
     * connection, or the client closed. The input data is no longer current. When the outputs drive a process, put
     * it in its safe state.
     *
     * @param reason why it ended, for example {@code closed} or {@code timed out}
     */
    default void ended(String reason) {
    }
}
