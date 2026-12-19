package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.ConnectionClosedException;
import com.monindo.protocol.ethip.client.internal.Session;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.MessageRouter;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * An open class 3 connection to the Message Router of a device.
 * {@link EthipClient#openConnection EthipClient.openConnection} opens it. Send
 * requests on it directly, or give it to {@link EthipClient#logix(MessageChannel)} or
 * {@link EthipClient#pccc(MessageChannel)}.
 * {@snippet class=JavadocSnippetsTest region=connection}
 *
 * <p>The connection ends when the application closes it, when its TCP connection ends, or when the device times it
 * out: send a request at least once in each timeout of the {@link ConnectionOptions}. After the end, a request fails
 * with {@link ConnectionClosedException}: open a new connection. The client never sends a request on a connection
 * again.
 *
 * <p>It is safe for use by many threads. The client sends the requests in the order of the calls.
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
     * Returns the size of the connection that the device accepted. It can be smaller than the size of the options,
     * when the device does not support large connections.
     *
     * @return the size in octets
     */
    public int size() {
        return size;
    }

    /** The device, for the anomaly reports. */
    InetSocketAddress peer() {
        return session.address();
    }

    /**
     * {@inheritDoc}
     *
     * <p>For a connection, it is the connection size minus the two octets of the sequence count.
     */
    @Override
    public int maxRequestOctets() {
        return size - 2;
    }

    /**
     * {@inheritDoc}
     *
     * <p>A request larger than {@link #maxRequestOctets()} fails with {@link IllegalArgumentException}, and a
     * request on a closed connection fails with {@link ConnectionClosedException}, both without traffic.
     */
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

    /** {@inheritDoc} */
    @Override
    public CompletionStage<List<ServiceReply>> sendAll(List<ServiceRequest> requests) {
        return Replies.sendAll(this, requests, r -> client.parseReply(r, session.peer()));
    }

    /**
     * Closes the connection with Forward_Close, so that the device frees it at once. A second call does nothing.
     *
     * @return completes when the device has answered; fails with {@link com.monindo.protocol.ethip.CipException}
     *         when the device refuses, for example because it had already closed the connection
     */
    public CompletionStage<Void> closeAsync() {
        if (!closed.compareAndSet(false, true) || session.generation() != generation) {
            return CompletableFuture.completedFuture(null);
        }
        return client.forwardClose(session, opened.triad(), closePath);
    }

    /** Starts {@link #closeAsync()} and does not wait for the answer of the device. */
    @Override
    public void close() {
        closeAsync();
    }
}
