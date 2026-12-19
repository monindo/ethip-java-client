package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.DeviceIdentity;
import java.net.InetSocketAddress;
import java.util.Objects;

/**
 * A device that answered a discovery. Every field comes from the network and is not authenticated.
 *
 * @param source   address and port that the reply came from; use its address in {@link EthipTarget}
 * @param identity identity that the device announces
 */
public record DiscoveredDevice(InetSocketAddress source, DeviceIdentity identity) {

    /**
     * Checks the fields.
     *
     * @throws NullPointerException if a field is {@code null}
     */
    public DiscoveredDevice {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(identity, "identity");
    }
}
