package com.monindo.protocol.ethip.client;

import java.net.InetSocketAddress;

/** Lets the documentation examples run I/O connections on one host, where both sides cannot use port 2222. */
public final class ExampleSupport {

    private ExampleSupport() {
    }

    /** A connected client that sends I/O data to {@code devicePort} and receives it on a free port. */
    public static EthipClient ioClient(int devicePort) {
        EthipClient client = EthipClient.builder().originator(0xFFFF, 1).ioPorts(0, devicePort).build();
        client.connect();
        return client;
    }

    /** The port on which the client receives I/O data, after the first connection. */
    public static int ioPort(EthipClient client) {
        return client.ioAddress().getPort();
    }
}
