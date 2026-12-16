package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.ConnectionClosedException;
import com.monindo.protocol.ethip.client.internal.Session;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.MessageRouter;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * An open class 3 connection to the Message Router of a device. It ends when it is closed, when its TCP
 * connection is lost, or when the device times it out after a period without request.
 */
public final class CipConnection implements MessageChannel, AutoCloseable {

    private final Session session;
    private final int generation;
    private final ConnectionManager.Opened opened;
    private final CipData closePath;
    private final int size;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final EthipClient client;
    private int sequence;

    CipConnection(EthipClient client, Session session, int generation, ConnectionManager.Opened opened,
            CipData closePath, int size) {
        this.client = client;
        this.session = session;
        this.generation = generation;
        this.opened = opened;
        this.closePath = closePath;
        this.size = size;
    }

    /**
     * Returns the connection size that was opened.
     *
     * @return the size in octets
     */
    public int size() {
        return size;
    }

    @Override
    public int maxRequestOctets() {
        return size - 2;
    }

    @Override
    public CompletionStage<ServiceReply> send(ServiceRequest request) {
        CipData message = MessageRouter.request(request.service().value(), request.path(), request.data());
        if (message.length() > maxRequestOctets()) {
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("request larger than the connection size"));
        }
        if (closed.get()) {
            return CompletableFuture.failedFuture(new ConnectionClosedException("CIP connection closed"));
        }
        // Set when the request is sent, on the loop thread, which also runs the matcher.
        int[] sent = new int[1];
        return session.submit(Encapsulation.SEND_UNIT_DATA, () -> {
            if (session.generation() != generation) {
                throw new ConnectionClosedException("CIP connection lost with its TCP connection");
            }
            sequence = sequence + 1 & 0xFFFF;
            sent[0] = sequence;
            return Cpf.connected(opened.otConnectionId(), sent[0], message);
        }, (reply, context) -> {
            Cpf.Connected c = Cpf.connectedData(Cpf.parseMessage(reply.data()));
            if (c.connectionId() != opened.toConnectionId() || c.sequence() != sent[0]) {
                return null;
            }
            MessageRouter.Reply r = client.parseReply(c.messageRouter(), session.peer());
            return r.service() == request.service().value() ? new ServiceReply(r.status(), r.data()) : null;
        });
    }

    @Override
    public CompletionStage<List<ServiceReply>> sendAll(List<ServiceRequest> requests) {
        return Replies.sendAll(this, requests, r -> client.parseReply(r, session.peer()));
    }

    /**
     * Closes the connection with Forward_Close.
     *
     * @return completes when the device has answered
     */
    public CompletionStage<Void> closeAsync() {
        if (!closed.compareAndSet(false, true) || session.generation() != generation) {
            return CompletableFuture.completedFuture(null);
        }
        return client.forwardClose(session, opened.triad(), closePath);
    }

    /** Starts {@link #closeAsync()} and does not wait. */
    @Override
    public void close() {
        closeAsync();
    }
}
