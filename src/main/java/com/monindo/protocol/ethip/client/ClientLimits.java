package com.monindo.protocol.ethip.client;

import java.time.Duration;
import java.util.Objects;

/**
 * The bounds of one client. Every bound protects the application from a slow, faulty or hostile device.
 *
 * @param requestsInFlightPerConnection requests sent and not yet answered on one TCP connection
 * @param queuedRequestsPerConnection   requests that wait behind them; more are refused
 * @param requestTimeout                deadline of one request
 * @param reassemblyOctets              largest value rebuilt from fragments
 * @param tagsPerBrowse                 largest tag list accepted from one device
 * @param cachedTemplates               largest number of structure templates kept
 * @param discoveryEntries              largest number of devices kept by one discovery
 */
public record ClientLimits(int requestsInFlightPerConnection, int queuedRequestsPerConnection,
        Duration requestTimeout, int reassemblyOctets, int tagsPerBrowse, int cachedTemplates, int discoveryEntries) {

    /** Checks that every bound is positive. */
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
     * Returns the default bounds. One request is in flight per connection because some devices fail on pipelined
     * requests.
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
