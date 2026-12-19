package com.monindo.protocol.ethip.client;

import java.time.Duration;
import java.util.Objects;

/**
 * The bounds of one client. Every bound protects the application from a slow, faulty or hostile device: the client
 * refuses what goes over a bound, and never makes a buffer larger because a device asks.
 *
 * <p>To change one bound, copy the defaults and give the result to {@link EthipClient.Builder#limits Builder.limits}:
 * {@snippet class=JavadocSnippetsTest region=limits}
 *
 * @param requestsInFlightPerConnection requests sent and not yet answered on one TCP connection; default 1
 * @param queuedRequestsPerConnection   requests that wait behind them; more fail with
 *                                      {@link com.monindo.protocol.ethip.OverloadException}; default 64
 * @param requestTimeout                deadline of one request, from the call, set-up and queue included; when it
 *                                      passes, the request fails with
 *                                      {@link com.monindo.protocol.ethip.EthipTimeoutException}; default 3 seconds
 * @param reassemblyOctets              largest value that the client rebuilds from fragments; default 1 MiB
 * @param tagsPerBrowse                 largest tag list accepted from one controller; default 10000
 * @param cachedTemplates               largest number of structure templates that one tag client keeps; default 1000
 * @param discoveryEntries              largest number of devices kept by one discovery; default 1024
 */
public record ClientLimits(int requestsInFlightPerConnection, int queuedRequestsPerConnection,
        Duration requestTimeout, int reassemblyOctets, int tagsPerBrowse, int cachedTemplates, int discoveryEntries) {

    /**
     * Checks that every bound is positive.
     *
     * @throws IllegalArgumentException if a bound is 0 or less
     * @throws NullPointerException     if {@code requestTimeout} is {@code null}
     */
    public ClientLimits {
        positive(requestsInFlightPerConnection, "requestsInFlightPerConnection");
        positive(queuedRequestsPerConnection, "queuedRequestsPerConnection");
        Objects.requireNonNull(requestTimeout, "requestTimeout");
        if (requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("requestTimeout must be positive");
        }
        positive(reassemblyOctets, "reassemblyOctets");
        positive(tagsPerBrowse, "tagsPerBrowse");
        positive(cachedTemplates, "cachedTemplates");
        positive(discoveryEntries, "discoveryEntries");
    }

    /**
     * Returns the default bounds, which the parameters list. One request is in flight per connection because some
     * devices fail when a second request arrives before the first reply.
     *
     * @return the defaults
     */
    public static ClientLimits defaults() {
        return new ClientLimits(1, 64, Duration.ofSeconds(3), 1 << 20, 10_000, 1_000, 1_024);
    }

    private static void positive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
