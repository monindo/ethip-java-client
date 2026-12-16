package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.codec.MessageRouter;
import java.util.List;
import java.util.concurrent.CompletionStage;

/** A way to send CIP requests to one device: unconnected messages, or one CIP connection. */
public interface MessageChannel {

    /**
     * Sends one request.
     *
     * @param request the request
     * @return the reply, whatever its CIP status; fails for transport and encapsulation errors
     */
    CompletionStage<ServiceReply> send(ServiceRequest request);

    /**
     * Returns the largest Message Router request that fits in one message.
     *
     * @return the size in octets
     */
    int maxRequestOctets();

    /**
     * Sends several requests in one Multiple Service Packet. The device runs them in order.
     *
     * @param requests the requests; together they must fit in one message
     * @return one reply for each request, in order
     */
    default CompletionStage<List<ServiceReply>> sendAll(List<ServiceRequest> requests) {
        return Replies.sendAll(this, requests, MessageRouter::parseReply);
    }
}
