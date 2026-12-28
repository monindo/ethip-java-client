package com.monindo.protocol.ethip.client.internal;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.ConnectionClosedException;
import com.monindo.protocol.ethip.EncapsulationException;
import com.monindo.protocol.ethip.EthipException;
import com.monindo.protocol.ethip.EthipTimeoutException;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.OverloadException;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.support.MessageRedaction;
import com.monindo.protocol.ethip.transport.EventLoop;
import com.monindo.protocol.ethip.transport.FramedTcp;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

/**
 * One TCP connection and encapsulation session to one address. It connects when a request waits and keeps the
 * connection until a failure. All state is confined to the loop thread.
 */
public final class Session {

    private static final long REGISTER_CONTEXT = 0;
    private static final String QUEUE_FULL = "request queue full; see ClientLimits queuedRequestsPerConnection";
    /** Request timeouts that a new connection has to become ready, also while requests keep coming. */
    private static final int SET_UP_TIMEOUTS = 3;
    private static final String SET_UP_TIMED_OUT = "set-up timed out";
    private static final FramedTcp.Bounds BOUNDS =
            new FramedTcp.Bounds(Encapsulation.MAX_DATA_OCTETS, 1 << 18, Duration.ofSeconds(10));

    private final Core core;
    private final InetSocketAddress address;
    private final String peer;
    private final ArrayDeque<Pending<?>> queue = new ArrayDeque<>();
    private final List<Pending<?>> flying = new ArrayList<>();
    private FramedTcp tcp;
    private EventLoop.Timer setUp;
    private long handle;
    private boolean ready;
    private long contexts;
    private int generation;

    /**
     * A session that is not connected yet.
     *
     * @param core    the shared state of the client
     * @param address the address of the device
     */
    public Session(Core core, InetSocketAddress address) {
        this.core = core;
        this.address = address;
        this.peer = address.toString();
    }

    /**
     * Changes each time the TCP connection is lost. A CIP connection does not outlive its generation.
     *
     * @return the generation, from 0
     */
    public int generation() {
        return generation;
    }

    /**
     * Sends a request. The deadline starts now and covers connection set-up and queueing.
     *
     * @param command encapsulation command
     * @param data    builds the command data when the request is sent, on the loop thread
     * @param matcher reads the reply; {@code null} means that the reply is for another request
     * @param <T> the type of the result
     * @return the result; it fails with the exceptions of the client
     */
    public <T> CompletableFuture<T> submit(int command, Supplier<CipData> data, Matcher<T> matcher) {
        Pending<T> p = new Pending<>(command, data, matcher::match);
        try {
            core.loop().execute(() -> enqueue(p));
        } catch (RejectedExecutionException e) {
            p.future.completeExceptionally(new ConnectionClosedException("client closed"));
        }
        return p.future;
    }

    /**
     * Reads a reply.
     *
     * @param <T> the type of the result
     */
    @FunctionalInterface
    public interface Matcher<T> {
        /**
         * The result, or {@code null} when the reply does not answer this request.
         *
         * @param reply   a reply of the session
         * @param context the sender context of the request
         * @return the result, or {@code null}
         */
        T match(Encapsulation reply, long context);
    }

    /**
     * The peer address, for diagnostics.
     *
     * @return the address as text
     */
    public String peer() {
        return peer;
    }

    /**
     * The peer address.
     *
     * @return the address
     */
    public InetSocketAddress address() {
        return address;
    }

    private void enqueue(Pending<?> p) {
        if (queue.size() >= core.queued()) {
            core.diagnostics().emit(DiagnosticEvent.Type.SECURITY_OVERLOAD, peer, QUEUE_FULL);
            core.fail(p.future, new OverloadException(QUEUE_FULL));
            return;
        }
        queue.add(p);
        p.timer = core.loop().schedule(core.requestTimeout(), () -> expire(p));
        core.diagnostics().count(DiagnosticEvent.Type.REQUEST);
        pump();
    }

    private void expire(Pending<?> p) {
        core.diagnostics().emit(DiagnosticEvent.Type.TIMEOUT, peer, "request timed out");
        EthipTimeoutException failure = new EthipTimeoutException("no reply in time");
        if (queue.remove(p)) {
            core.fail(p.future, failure);
            // A connection that is still not ready is abandoned, so that the next request starts again.
            if (!ready && queue.isEmpty()) {
                drop(SET_UP_TIMED_OUT);
            }
        } else if (flying.remove(p)) {
            core.fail(p.future, failure);
            // A late reply would be ambiguous: the connection is not used again.
            drop("request timed out");
        }
    }

    private void pump() {
        if (queue.isEmpty()) {
            return;
        }
        if (tcp == null) {
            connect();
            return;
        }
        while (ready && flying.size() < core.inFlight() && !queue.isEmpty()) {
            Pending<?> p = queue.poll();
            p.context = ++contexts;
            flying.add(p);
            try {
                tcp.send(Encapsulation.request(p.command, handle, p.context, p.data.get()));
            } catch (EthipException | IllegalArgumentException e) {
                flying.remove(p);
                p.timer.cancel();
                core.fail(p.future, e);
            }
        }
    }

    private void connect() {
        try {
            tcp = FramedTcp.connect(core.loop(), address, BOUNDS, new FramedTcp.Listener() {
                private final int mine = generation;

                @Override
                public void connected() {
                    if (mine == generation && tcp != null) {
                        tcp.send(Encapsulation.request(Encapsulation.REGISTER_SESSION, 0, REGISTER_CONTEXT,
                                new Octets.Writer().u16(1).u16(0).toData()));
                    }
                }

                @Override
                public void message(Encapsulation message) {
                    if (mine == generation) {
                        core.receive(address, message::encode, MessageRedaction.Layer.ENCAPSULATION, "tcp", true,
                                () -> received(message));
                    }
                }

                @Override
                public void closed(String reason) {
                    if (mine == generation) {
                        lost(reason);
                    }
                }
            });
            setUp = core.loop().schedule(core.requestTimeout().multipliedBy(SET_UP_TIMEOUTS),
                    () -> drop(SET_UP_TIMED_OUT));
        } catch (IOException | RuntimeException e) {
            core.diagnostics().emit(DiagnosticEvent.Type.NETWORK_ERROR, peer, "connect failed: " + e.getMessage());
            failAll(new ConnectionClosedException("connect failed: " + e.getMessage()));
        }
    }

    private void received(Encapsulation m) {
        if (m.options() != 0) {
            core.diagnostics().emit(DiagnosticEvent.Type.SECURITY_UNEXPECTED, peer, "non-zero options");
        }
        if (!ready) {
            register(m);
            return;
        }
        for (Pending<?> p : List.copyOf(flying)) {
            if (p.command == m.command() && answer(p, m)) {
                pump();
                return;
            }
        }
        core.diagnostics().emit(DiagnosticEvent.Type.SECURITY_UNMATCHED, peer, "reply matches no request");
    }

    private <T> boolean answer(Pending<T> p, Encapsulation m) {
        T result;
        try {
            if (m.status() != 0) {
                if (m.senderContext() != p.context) {
                    return false;
                }
                finish(p);
                core.diagnostics().emit(DiagnosticEvent.Type.FAILURE, peer, "encapsulation status " + m.status());
                core.fail(p.future, new EncapsulationException(m.status()));
                if (m.status() == Encapsulation.INVALID_SESSION) {
                    drop("session lost");
                }
                return true;
            }
            // ListIdentity needs no session: some devices answer it with session handle 0.
            boolean sessionless = m.command() == Encapsulation.LIST_IDENTITY && m.session() == 0;
            if (m.session() != handle && !sessionless) {
                return false;
            }
            result = p.matcher.match(m, p.context);
        } catch (EthipException e) {
            finish(p);
            core.diagnostics().emit(DiagnosticEvent.Type.SECURITY_MALFORMED, peer, "reply does not decode");
            core.fail(p.future, e);
            // The length field may be wrong: the next message would then start at the wrong octet.
            if (!itemsDecode(m)) {
                drop("reply items do not decode");
            }
            return true;
        }
        if (result == null) {
            return false;
        }
        finish(p);
        core.diagnostics().count(DiagnosticEvent.Type.SUCCESS);
        core.succeed(p.future, result);
        return true;
    }

    /** Whether the command data is a complete item list, with no octet left over. */
    private static boolean itemsDecode(Encapsulation m) {
        try {
            if (m.command() == Encapsulation.LIST_IDENTITY) {
                Cpf.decode(Octets.Reader.of(m.data()));
            } else {
                Cpf.parseMessage(m.data());
            }
            return true;
        } catch (MalformedMessageException e) {
            return false;
        }
    }

    private void finish(Pending<?> p) {
        flying.remove(p);
        p.timer.cancel();
    }

    private void register(Encapsulation m) {
        if (m.command() != Encapsulation.REGISTER_SESSION || m.senderContext() != REGISTER_CONTEXT) {
            core.diagnostics().emit(DiagnosticEvent.Type.SECURITY_UNMATCHED, peer, "not a session reply");
            return;
        }
        if (m.status() != 0) {
            failAll(new EncapsulationException(m.status()));
            drop("session refused");
            return;
        }
        if (m.session() == 0) {
            // A device that accepts the session gives a handle: 0 is none.
            core.diagnostics().emit(DiagnosticEvent.Type.SECURITY_MALFORMED, peer, "session reply without a handle");
            failAll(new MalformedMessageException("session reply without a session handle"));
            drop("session reply without a handle");
            return;
        }
        handle = m.session();
        ready = true;
        setUp.cancel();
        core.diagnostics().emit(DiagnosticEvent.Type.SESSION_OPENED, peer, "");
        pump();
    }

    /** The connection ended without a decision of this class. */
    private void lost(String reason) {
        boolean wasReady = ready;
        reset();
        core.diagnostics().emit(DiagnosticEvent.Type.SESSION_CLOSED, peer, reason);
        failFlying(new ConnectionClosedException(reason));
        if (wasReady) {
            pump();
        } else {
            failAll(new ConnectionClosedException(reason));
        }
    }

    private void reset() {
        generation++;
        if (setUp != null) {
            setUp.cancel();
        }
        tcp = null;
        ready = false;
        handle = 0;
    }

    /** Closes the connection; queued requests use a new one. */
    private void drop(String reason) {
        FramedTcp old = tcp;
        if (old == null) {
            return;
        }
        reset();
        old.close(reason);
        core.diagnostics().emit(DiagnosticEvent.Type.SESSION_CLOSED, peer, reason);
        failFlying(new ConnectionClosedException(reason));
        pump();
    }

    private void abandon(Pending<?> p, EthipException failure) {
        p.timer.cancel();
        core.fail(p.future, failure);
    }

    /** Fails the requests that were sent and wait for their reply. */
    private void failFlying(EthipException failure) {
        List<Pending<?>> sent = List.copyOf(flying);
        flying.clear();
        sent.forEach(p -> abandon(p, failure));
    }

    /** Fails the requests that were not sent yet. */
    private void failAll(EthipException failure) {
        List<Pending<?>> waiting = new ArrayList<>(queue);
        queue.clear();
        waiting.forEach(p -> abandon(p, failure));
    }

    /** Ends the session: UnRegisterSession, then close. Loop thread only. */
    public void close() {
        ConnectionClosedException failure = new ConnectionClosedException("client closed");
        failAll(failure);
        if (tcp != null && ready) {
            tcp.send(Encapsulation.request(Encapsulation.UNREGISTER_SESSION, handle, 0, CipData.empty()));
        }
        FramedTcp old = tcp;
        reset();
        failFlying(failure);
        if (old != null) {
            old.close("client closed");
        }
    }
}
