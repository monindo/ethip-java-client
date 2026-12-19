package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.Route;
import java.net.InetSocketAddress;
import java.util.Objects;

/**
 * A device to talk to: the address of the device on the network, and the route from it to the device that executes
 * the request. Most devices need no route. A controller in a chassis is reached through the communication module of
 * the chassis, with a route through the backplane: {@link #logix(String, int)} builds it.
 *
 * <p>Two targets are equal when the address and the route are equal. The client opens one TCP connection for each
 * address, and shares it between the routes.
 *
 * @param address IP address and TCP port of the device on the network; it must be resolved
 * @param route   hops from that device to the device that executes the request; {@link Route#none()} for none
 */
public record EthipTarget(InetSocketAddress address, Route route) {

    /** The registered EtherNet/IP port, 44818, for TCP and UDP. */
    public static final int DEFAULT_PORT = 44_818;

    /**
     * Checks the fields.
     *
     * @throws IllegalArgumentException if {@code address} is not resolved
     * @throws NullPointerException     if a field is {@code null}
     */
    public EthipTarget {
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(route, "route");
        if (address.isUnresolved()) {
            throw new IllegalArgumentException("unresolved address: " + address);
        }
    }

    /**
     * Returns a device on the default port, without route. A host name is resolved now, so this method can block
     * on a name lookup.
     *
     * @param host host name or IP address
     * @return the target
     * @throws IllegalArgumentException if the host name cannot be resolved
     */
    public static EthipTarget of(String host) {
        return new EthipTarget(new InetSocketAddress(host, DEFAULT_PORT), Route.none());
    }

    /**
     * Returns a controller in a chassis slot, behind the communication module of the chassis, for example a
     * ControlLogix controller. A CompactLogix controller with a built-in Ethernet port usually answers with slot 0.
     *
     * @param host host name or IP address of the communication module; resolved now
     * @param slot slot of the controller, 0 to 255
     * @return the target, with the route {@link Route#backplane(int)}
     * @throws IllegalArgumentException if the host name cannot be resolved, or if {@code slot} is out of range
     */
    public static EthipTarget logix(String host, int slot) {
        return new EthipTarget(new InetSocketAddress(host, DEFAULT_PORT), Route.backplane(slot));
    }
}
