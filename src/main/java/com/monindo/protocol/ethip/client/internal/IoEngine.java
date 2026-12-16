package com.monindo.protocol.ethip.client.internal;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.ConnectionClosedException;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.codec.IoDatagram;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.transport.Cycle;
import com.monindo.protocol.ethip.transport.UdpSocket;
import com.monindo.protocol.ethip.transport.Watchdog;
import java.io.IOException;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.nio.channels.MembershipKey;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The class 1 traffic of one client: one UDP socket for all I/O connections. Loop thread only, except the setters and
 * getters of {@link Link}.
 */
public final class IoEngine {

    private static final Duration FIRST_DATAGRAM = Duration.ofSeconds(1);

    /**
     * What one connection needs.
     *
     * @param target        address of the device; the port is not used. Input data from another address is dropped
     * @param otId          connection id of the data that the client sends
     * @param toId          connection id of the data that the device sends
     * @param interval      time between two output datagrams
     * @param timeout       longest silence of the device
     * @param outputSize    octets of output data
     * @param outputRunIdle whether the output has a run/idle header
     * @param inputSize     octets of input data
     * @param inputRunIdle  whether the input has a run/idle header
     * @param group         multicast group of the input, or {@code null}; the port is not used
     * @param onInput       receives new input data, on the callback executor
     * @param onEnded       receives the reason of the end once, on the callback executor
     * @param onTimeout     runs on the loop thread when the device is silent too long
     */
    public record Setup(InetSocketAddress target, long otId, long toId, Duration interval, Duration timeout,
            int outputSize, boolean outputRunIdle, int inputSize, boolean inputRunIdle, InetSocketAddress group,
            BiConsumer<CipData, Boolean> onInput, Consumer<String> onEnded, Runnable onTimeout) {
    }

    /** One running connection. */
    public final class Link {

        private final Setup setup;
        private volatile CipData output;
        private volatile boolean run;
        private volatile CipData input;
        private final AtomicLong accepted = new AtomicLong();
        private volatile boolean inputRun;
        private volatile boolean notificationPending;
        private Cycle cycle;
        private Watchdog watchdog;
        private long sent;
        private long sequence;
        private boolean received;
        private volatile boolean ended;
        // Read on the callback executor.
        private CipData delivered;
        private boolean deliveredRun;

        private Link(Setup setup) {
            this.setup = setup;
            this.output = CipData.of(new byte[setup.outputSize()]);
        }

        /** Any thread. */
        public void output(CipData data) {
            if (data.length() != setup.outputSize()) {
                throw new IllegalArgumentException("output holds " + setup.outputSize() + " octets");
            }
            this.output = data;
        }

        /** Any thread. */
        public void run(boolean value) {
            this.run = value;
        }

        /** Datagrams of this connection that were accepted. Any thread. */
        public long accepted() {
            return accepted.get();
        }

        /** The last input data, or {@code null} before the first. Any thread. */
        public CipData input() {
            return input;
        }

        /** Whether the traffic has stopped. Any thread. */
        public boolean ended() {
            return ended;
        }

        /** Stops the traffic and tells the application. Calls after the first do nothing. */
        public void stop(String reason) {
            if (ended) {
                return;
            }
            ended = true;
            cycle.cancel();
            watchdog.cancel();
            forget(this);
            core.diagnostics().emit(DiagnosticEvent.Type.CONNECTION_CLOSED, setup.target().getAddress().getHostAddress(),
                    "class 1 " + reason);
            core.complete(() -> setup.onEnded().accept(reason));
        }

        private void produce() {
            Octets.Writer w = new Octets.Writer();
            if (setup.outputRunIdle()) {
                w.u32(run ? 1 : 0);
            }
            sent = sent + 1 & 0xFFFF_FFFFL;
            byte[] octets = new IoDatagram(setup.otId(), sent, (int) (sent & 0xFFFF), w.data(output).toData())
                    .encode();
            try {
                open().send(octets, new InetSocketAddress(setup.target().getAddress(), remotePort));
            } catch (IOException e) {
                core.diagnostics().count(DiagnosticEvent.Type.NETWORK_ERROR);
            }
        }

        private void consume(IoDatagram d) {
            int header = setup.inputRunIdle() ? IoDatagram.RUN_IDLE_OCTETS : 0;
            if (d.body().length() != header + setup.inputSize()) {
                core.diagnostics().emit(DiagnosticEvent.Type.SECURITY_MALFORMED, setup.target().getAddress().getHostAddress(),
                        "I/O data size");
                return;
            }
            if (received && !IoDatagram.isAfter(d.sequence(), sequence)) {
                core.diagnostics().count(DiagnosticEvent.Type.SECURITY_UNEXPECTED);
                return;
            }
            boolean first = !received;
            received = true;
            accepted.incrementAndGet();
            sequence = d.sequence();
            watchdog.kick();
            boolean running = header == 0 || (d.body().unsigned(0, 4) & 1) != 0;
            Octets.Reader r = Octets.Reader.of(d.body());
            r.skip(header);
            CipData data = r.rest();
            if (first || running != inputRun || !data.equals(input)) {
                inputRun = running;
                input = data;
                if (!notificationPending) {
                    notificationPending = true;
                    core.complete(this::deliver);
                }
            }
        }

        /** Callback executor. */
        private void deliver() {
            notificationPending = false;
            CipData data = input;
            boolean running = inputRun;
            if (running != deliveredRun || !data.equals(delivered)) {
                delivered = data;
                deliveredRun = running;
                setup.onInput().accept(data, running);
            }
        }
    }

    private static final class Membership {

        private final MembershipKey key;
        private int users;

        private Membership(MembershipKey key) {
            this.key = key;
        }
    }

    private final Core core;
    private final int localPort;
    private final int remotePort;
    private final Map<Long, List<Link>> byId = new HashMap<>();
    private final Map<InetAddress, Membership> groups = new HashMap<>();
    private UdpSocket socket;

    public IoEngine(Core core, int localPort, int remotePort) {
        this.core = core;
        this.localPort = localPort;
        this.remotePort = remotePort;
    }

    /** Opens the socket when it is not open yet. */
    public void prepare() {
        if (socket != null) {
            return;
        }
        try {
            // The wildcard address: a socket bound to one address does not receive multicast groups.
            socket = UdpSocket.open(core.loop(), new InetSocketAddress(InetAddress.getByAddress(new byte[4]),
                    localPort), false, this::datagram);
        } catch (IOException e) {
            throw new ConnectionClosedException("cannot open UDP port " + localPort + ": " + e.getMessage());
        }
    }

    private UdpSocket open() {
        UdpSocket s = socket;
        if (s == null) {
            throw new ConnectionClosedException("the I/O socket is closed");
        }
        return s;
    }

    /** The address of the I/O socket, for tests. */
    public InetSocketAddress localAddress() {
        return socket == null ? null : socket.localAddress();
    }

    /** Starts the traffic of a connection that the device has opened. */
    public Link start(Setup setup) {
        prepare();
        Link link = new Link(setup);
        if (setup.group() != null) {
            join(setup.group().getAddress(), setup.target().getAddress());
        }
        byId.computeIfAbsent(setup.toId(), id -> new ArrayList<>(1)).add(link);
        Duration first = setup.timeout().compareTo(FIRST_DATAGRAM) > 0 ? setup.timeout() : FIRST_DATAGRAM;
        link.watchdog = Watchdog.start(core.loop(), first, setup.timeout(), () -> {
            link.stop("timed out");
            setup.onTimeout().run();
        });
        link.cycle = Cycle.start(core.loop(), setup.interval(), link::produce);
        return link;
    }

    /** Joins the group on the interface that reaches the device. */
    private void join(InetAddress group, InetAddress target) {
        Membership m = groups.get(group);
        if (m == null) {
            try (DatagramSocket probe = new DatagramSocket()) {
                // Connecting a datagram socket sends nothing.
                probe.connect(new InetSocketAddress(target, remotePort));
                NetworkInterface on = NetworkInterface.getByInetAddress(probe.getLocalAddress());
                if (!(group instanceof Inet4Address) || on == null) {
                    throw new ConnectionClosedException("no interface for the multicast group");
                }
                m = new Membership(open().join(group, on));
            } catch (IOException | IllegalArgumentException | UnsupportedOperationException e) {
                throw new ConnectionClosedException("cannot join the multicast group: " + e.getMessage());
            }
            groups.put(group, m);
        }
        m.users++;
    }

    private void forget(Link link) {
        List<Link> links = byId.get(link.setup.toId());
        if (links != null) {
            links.remove(link);
            if (links.isEmpty()) {
                byId.remove(link.setup.toId());
            }
        }
        InetSocketAddress destination = link.setup.group();
        if (destination != null) {
            InetAddress group = destination.getAddress();
            Membership m = groups.get(group);
            if (m != null && --m.users == 0) {
                m.key.drop();
                groups.remove(group);
            }
        }
    }

    private void datagram(InetSocketAddress from, byte[] octets) {
        IoDatagram d;
        try {
            d = IoDatagram.decode(octets);
        } catch (MalformedMessageException e) {
            core.diagnostics().emit(DiagnosticEvent.Type.SECURITY_MALFORMED, from.toString(), "I/O datagram");
            return;
        }
        boolean matched = false;
        for (Link link : byId.getOrDefault(d.connectionId(), List.of())) {
            if (link.setup.target().getAddress().equals(from.getAddress())) {
                link.consume(d);
                matched = true;
            }
        }
        if (!matched) {
            core.diagnostics().emit(DiagnosticEvent.Type.SECURITY_UNMATCHED, from.toString(),
                    "I/O datagram of no connection");
        }
    }

    /** Ends every connection and closes the socket. */
    public void close() {
        List.copyOf(byId.values()).forEach(links -> List.copyOf(links).forEach(l -> l.stop("client closed")));
        UdpSocket s = socket;
        if (s != null) {
            s.close();
            socket = null;
        }
    }
}
