package com.monindo.protocol.ethip.client.internal;

import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.client.MessageChannel;
import com.monindo.protocol.ethip.client.ServiceReply;
import com.monindo.protocol.ethip.client.ServiceRequest;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.support.AnomalyReports;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * The channel that the Logix and PCCC clients of an {@code EthipClient} use. It tells when the client is closed. Those
 * clients decode the service data of a reply after the channel gives it; with anomaly reports on, a reply that does
 * not decode gives a report too.
 */
public final class ReportingChannel implements EndableChannel {

    private final MessageChannel channel;
    private final AnomalyReports reports;
    private final InetSocketAddress peer;
    private final BooleanSupplier closed;

    /**
     * A channel of a client.
     *
     * @param channel the channel that sends the requests
     * @param reports the anomaly reports, or null when they are off
     * @param peer the device, or null when the channel does not tell it
     * @param closed whether the client is closed
     */
    public ReportingChannel(MessageChannel channel, AnomalyReports reports, InetSocketAddress peer,
            BooleanSupplier closed) {
        this.channel = Objects.requireNonNull(channel, "channel");
        this.reports = reports;
        this.peer = peer;
        this.closed = Objects.requireNonNull(closed, "closed");
    }

    @Override
    public CompletionStage<ServiceReply> send(ServiceRequest request) {
        return channel.send(request);
    }

    @Override
    public CompletionStage<List<ServiceReply>> sendAll(List<ServiceRequest> requests) {
        return channel.sendAll(requests);
    }

    @Override
    public boolean ended() {
        return closed.getAsBoolean();
    }

    @Override
    public int maxRequestOctets() {
        return channel.maxRequestOctets();
    }

    /**
     * Decodes the service data of one reply. Through a reporting channel, a reply that does not decode is reported,
     * and the failure names the report. Through any other channel, this only runs the decoder.
     *
     * @param channel the channel that gave the reply
     * @param service the service code of the request
     * @param reply   the reply
     * @param decoder the decoder; it throws {@link MalformedMessageException} when the reply does not decode
     * @return what the decoder returns
     * @param <R> the type of the result
     */
    public static <R> R decode(MessageChannel channel, int service, ServiceReply reply,
            Function<ServiceReply, R> decoder) {
        return channel instanceof ReportingChannel r ? decode(r.reports, r.peer, service, reply, decoder)
                : decoder.apply(reply);
    }

    /**
     * Decodes the service data of one reply. With reports, a reply that does not decode is reported, and the failure
     * names the report.
     *
     * @param reports the anomaly reports, or null when they are off
     * @param peer    the device, or null
     * @param service the service code of the request
     * @param reply   the reply
     * @param decoder the decoder; it throws {@link MalformedMessageException} when the reply does not decode
     * @return what the decoder returns
     * @param <R> the type of the result
     */
    public static <R> R decode(AnomalyReports reports, InetSocketAddress peer, int service, ServiceReply reply,
            Function<ServiceReply, R> decoder) {
        try {
            return decoder.apply(reply);
        } catch (MalformedMessageException e) {
            if (reports == null) {
                throw e;
            }
            byte[] message = MessageRouter.reply(new MessageRouter.Reply(service, reply.status(), reply.data()))
                    .bytes();
            String detail = reports.reportMessage(peer, "tcp", message, String.valueOf(e.getMessage()));
            if (detail.equals(e.getMessage())) {
                throw e;
            }
            MalformedMessageException named = new MalformedMessageException(detail);
            named.setStackTrace(e.getStackTrace());
            throw named;
        }
    }
}
