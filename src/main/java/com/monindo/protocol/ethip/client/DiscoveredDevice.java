package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.DeviceIdentity;
import java.net.InetSocketAddress;
import java.util.Objects;

/**
 * A device that answered a discovery. Every field comes from the network and is not authenticated.
 *
 * @param source   address the reply came from
 * @param identity identity that the device announces
 */
public record DiscoveredDevice(InetSocketAddress source, DeviceIdentity identity) {

    /** Checks the fields. */
    public DiscoveredDevice {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(identity, "identity");
    }
}
