package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.Route;
import java.net.InetSocketAddress;
import java.util.Objects;

/**
 * A device to talk to.
 *
 * @param address IP address and TCP port
 * @param route   hops from that device to the node that executes the request
 */
public record EthipTarget(InetSocketAddress address, Route route) {

    /** The EtherNet/IP port. */
    public static final int DEFAULT_PORT = 44_818;

    /** Checks the fields. */
    public EthipTarget {
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(route, "route");
        if (address.isUnresolved()) {
            throw new IllegalArgumentException("unresolved address: " + address);
        }
    }

    /**
     * A device on the default port, without route.
     *
     * @param host host name or address
     * @return the target
     */
    public static EthipTarget of(String host) {
        return new EthipTarget(new InetSocketAddress(host, DEFAULT_PORT), Route.none());
    }

    /**
     * A controller behind a backplane, for example a ControlLogix in a slot.
     *
     * @param host host name or address of the communication module
     * @param slot controller slot
     * @return the target
     */
    public static EthipTarget logix(String host, int slot) {
        return new EthipTarget(new InetSocketAddress(host, DEFAULT_PORT), Route.backplane(slot));
    }
}
