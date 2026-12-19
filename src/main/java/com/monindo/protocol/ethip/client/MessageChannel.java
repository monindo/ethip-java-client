package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.codec.MessageRouter;
import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * A way to send CIP requests to one device: its unconnected messages ({@link EthipClient#channel(EthipTarget)}), or
 * one {@link CipConnection}. The tag clients work over any channel, so the same code runs with or without a
 * connection.
 *
 * <p>The methods return at once. The stages fail as the class description of {@link EthipClient} says.
 */
public interface MessageChannel {

    /**
     * Sends one request.
     *
     * @param request the request; its service decides whether it changes the device
     * @return the reply, whatever its CIP status; fails for transport and encapsulation errors, not for a refusal
     */
    CompletionStage<ServiceReply> send(ServiceRequest request);

    /**
     * Returns the largest Message Router request that fits in one message on this channel: service, path and data.
     * It is smaller for unconnected messages than for a large connection, and smaller with a route.
     *
     * @return the size in octets
     */
    int maxRequestOctets();

    /**
     * Sends several requests in one Multiple Service Packet. The device runs them in order, and one reply holds the
     * reply of each request.
     * {@snippet class=JavadocSnippetsTest region=send-all}
     *
     * @param requests the requests; together they must fit in {@link #maxRequestOctets()}
     * @return one reply for each request, in order, each with its own status. The stage fails with
     *         {@link com.monindo.protocol.ethip.CipException} when the device refuses the packet itself, and with
     *         {@link com.monindo.protocol.ethip.MalformedMessageException} when the number of replies differs.
     */
    default CompletionStage<List<ServiceReply>> sendAll(List<ServiceRequest> requests) {
        return Replies.sendAll(this, requests, MessageRouter::parseReply);
    }
}
