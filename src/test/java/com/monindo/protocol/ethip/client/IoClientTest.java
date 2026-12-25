package com.monindo.protocol.ethip.client;

import static com.monindo.protocol.ethip.client.EthipClientTest.failure;
import static com.monindo.protocol.ethip.client.EthipClientTest.get;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipException;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipStatus;
import com.monindo.protocol.ethip.ConnectionClosedException;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.Route;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.EPath;
import com.monindo.protocol.ethip.codec.IoDatagram;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.kb.Requirement;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.net.StandardSocketOptions;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The I/O scanner against a scripted device on the loopback. */
class IoClientTest {

    private static final Duration RPI = Duration.ofMillis(20);
    private static final long PRODUCED = 0x0BADF00DL;

    private final LinkedBlockingQueue<String> events = new LinkedBlockingQueue<>();
    private final IoListener listener = new IoListener() {
        @Override
        public void inputChanged(CipData data, boolean run) {
            events.add("input " + data.hex() + (run ? "" : " idle"));
        }

        @Override
        public void ended(String reason) {
            events.add("ended " + reason);
        }
    };

    private FakeDevice device;
    private DatagramSocket io;
    private EthipClient client;
    private EthipTarget target;

    @BeforeEach
    void start() throws IOException {
        device = new FakeDevice();
        io = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        io.setSoTimeout(3_000);
        client = client(0, io.getLocalPort());
        target = new EthipTarget(device.address(), Route.none());
    }

    private static EthipClient client(int local, int remote) {
        EthipClient c = EthipClient.builder().originator(0xFFFF, 1).ioPorts(local, remote).build();
        c.connect();
        return c;
    }

    @AfterEach
    void stop() throws IOException {
        client.close();
        device.close();
        io.close();
    }

    private static IoOptions.Builder owner() {
        return IoOptions.exclusiveOwner(150, 4, 100, 8).intervals(RPI, RPI).timeoutMultiplier(7);
    }

    private IoConnection open(IoOptions options) throws Exception {
        return get(client.openIo(target, options, listener));
    }

    private IoDatagram sent() throws IOException {
        DatagramPacket p = new DatagramPacket(new byte[2_000], 2_000);
        io.receive(p);
        return IoDatagram.decode(Arrays.copyOf(p.getData(), p.getLength()));
    }

    /** The next datagram of the client with this body; earlier ones may still be in the socket buffer. */
    private IoDatagram sentBody(String hex) throws IOException {
        for (int i = 0; i < 500; i++) {
            IoDatagram d = sent();
            if (d.body().hex().equals(hex)) {
                return d;
            }
        }
        throw new AssertionError("no datagram with " + hex);
    }

    private void silence() throws IOException {
        io.setSoTimeout(200);
        assertThatThrownBy(() -> {
            for (int i = 0; i < 100; i++) {
                sent();
            }
        }).isInstanceOf(SocketTimeoutException.class);
        io.setSoTimeout(3_000);
    }

    private void produce(long id, long sequence, String body) throws IOException {
        byte[] octets = new IoDatagram(id, sequence, (int) sequence, CipData.of(HexFormat.of().parseHex(body)))
                .encode();
        io.send(new DatagramPacket(octets, octets.length,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), client.ioAddress().getPort())));
    }

    private String event() throws InterruptedException {
        return events.poll(5, TimeUnit.SECONDS);
    }

    @Test
    @Requirement({"REQ-IO-001", "REQ-IO-002", "REQ-IO-003", "REQ-IO-004", "REQ-IO-007", "REQ-CM-001", "REQ-CM-005"})
    void anExclusiveOwnerExchangesData() throws Exception {
        IoConnection c = open(owner().build());
        ConnectionManager.ForwardOpen request = device.opens.get(0);
        assertThat(request.large()).isFalse();
        assertThat(request.transportTrigger()).isEqualTo(1);
        assertThat(request.otSize()).isEqualTo(10);
        assertThat(request.toSize()).isEqualTo(10);
        assertThat(request.otType()).isEqualTo(ConnectionManager.POINT_TO_POINT);
        assertThat(request.connectionPath().hex()).isEqualTo("200424002c962c64");
        assertThat(c.outputInterval()).isEqualTo(RPI);
        assertThat(c.inputInterval()).isEqualTo(RPI);
        assertThat(c.multicast()).isFalse();
        assertThat(c.input()).isEmpty();

        // Idle until the application says run.
        IoDatagram first = sentBody("0000000000000000");
        assertThat(first.connectionId()).isEqualTo(77);
        assertThat(sent().sequence()).isEqualTo(first.sequence() + 1);
        c.output(CipData.of(new byte[] {1, 2, 3, 4}));
        c.run(true);
        sentBody("0100000001020304");
        assertThatIllegalArgumentException().isThrownBy(() -> c.output(CipData.of(new byte[5])));

        long id = request.toConnectionId();
        produce(id, 1, "0102030405060708");
        assertThat(event()).isEqualTo("input 0102030405060708");
        assertThat(c.input()).map(CipData::hex).contains("0102030405060708");
        // Unchanged data, an old sequence number, another size, another connection and junk tell nothing.
        produce(id, 2, "0102030405060708");
        produce(id, 2, "ffffffffffffffff");
        produce(id, 3, "ff");
        produce(id + 1, 3, "ffffffffffffffff");
        io.send(new DatagramPacket(new byte[] {1, 2, 3}, 3,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), client.ioAddress().getPort())));
        produce(id, 3, "1111111111111111");
        assertThat(event()).isEqualTo("input 1111111111111111");

        get(c.closeAsync());
        assertThat(event()).isEqualTo("ended closed");
        assertThat(device.closes).hasSize(1);
        silence();
        get(c.closeAsync());
        c.close();
        assertThat(device.closes).hasSize(1);
        assertThat(client.statistics().count(DiagnosticEvent.Type.SECURITY_UNEXPECTED)).isEqualTo(1);
        assertThat(client.statistics().count(DiagnosticEvent.Type.SECURITY_UNMATCHED)).isEqualTo(1);
        assertThat(client.statistics().count(DiagnosticEvent.Type.SECURITY_MALFORMED)).isEqualTo(2);
    }

    @Test
    @Requirement({"REQ-IO-004", "REQ-CM-002"})
    void inputOnlyRunIdleInputAndLargeConnections() throws Exception {
        IoConnection c = open(IoOptions.inputOnly(152, 100, 600).intervals(RPI, RPI).runIdleHeader(false, true)
                .timeoutMultiplier(7).build());
        ConnectionManager.ForwardOpen request = device.opens.get(0);
        assertThat(request.large()).isTrue();
        assertThat(request.otSize()).isEqualTo(2);
        assertThat(request.toSize()).isEqualTo(606);
        assertThat(sent().body().length()).isZero();
        String data = "ab".repeat(600);
        produce(request.toConnectionId(), 1, "00000000" + data);
        assertThat(event()).isEqualTo("input " + data + " idle");
        produce(request.toConnectionId(), 2, "01000000" + data);
        assertThat(event()).isEqualTo("input " + data);
        client.close();
        assertThat(event()).isEqualTo("ended client closed");
    }

    @Test
    void configurationRouteAndPriorityAreInTheRequest() throws Exception {
        target = new EthipTarget(device.address(), Route.backplane(2));
        open(owner().configuration(151, CipData.of(new byte[] {9, 8})).priority(IoOptions.Priority.LOW).build());
        ConnectionManager.ForwardOpen request = device.opens.get(0);
        assertThat(request.connectionPath().hex()).isEqualTo("0102200424972c962c6480010908");
        assertThat(EPath.decode(request.connectionPath().bytes())).isNotNull();
        assertThat(request.otParameters()).isEqualTo(0x400AL);
    }

    @Test
    @Requirement("REQ-IO-005")
    void silenceEndsTheConnectionAndAsksTheDeviceToClose() throws Exception {
        IoConnection c = open(owner().timeoutMultiplier(0).build());
        long begin = System.nanoTime();
        produce(device.opens.get(0).toConnectionId(), 1, "0000000000000000");
        assertThat(event()).isEqualTo("input 0000000000000000");
        assertThat(event()).isEqualTo("ended timed out");
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isGreaterThanOrEqualTo(Duration.ofMillis(80));
        silence();
        get(c.closeAsync());
        for (int i = 0; i < 100 && device.closes.isEmpty(); i++) {
            Thread.sleep(20);
        }
        assertThat(device.closes).hasSize(1);
    }

    @Test
    void aDeviceThatNeverSendsIsGivenOneSecond() throws Exception {
        long begin = System.nanoTime();
        open(owner().timeoutMultiplier(0).build());
        assertThat(event()).isEqualTo("ended timed out");
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isGreaterThanOrEqualTo(Duration.ofSeconds(1));
    }

    @Test
    void anAbsurdGrantIsKeptInBounds() throws Exception {
        device.grantMicros = 1;
        assertThat(open(owner().build()).outputInterval()).isEqualTo(Duration.ofMillis(1));
        device.grantMicros = 0;
        assertThat(open(owner().build()).outputInterval()).isEqualTo(RPI);
        device.grantMicros = 0xFFFF_FFFFL;
        assertThat(open(owner().build()).inputInterval()).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void refusalsAndRepliesForAnotherConnection() throws Exception {
        device.openStatus.add(CipStatus.of(1, 0x0106));
        assertThat(failure(client.openIo(target, owner().build(), listener)))
                .isInstanceOfSatisfying(CipException.class,
                        e -> assertThat(e.status().extended()).containsExactly(0x0106));
        device.producedId = PRODUCED;
        assertThat(failure(client.openIo(target, owner().build(), listener)))
                .isInstanceOf(MalformedMessageException.class);
        // With multicast the device chooses the id, and the group must be an administratively scoped one.
        device.group = InetAddress.getByName("224.0.0.1");
        assertThat(failure(client.openIo(target, owner().multicast(true).build(), listener)))
                .isInstanceOf(MalformedMessageException.class);
        device.group = null;
        IoConnection unicast = open(owner().multicast(true).build());
        assertThat(unicast.multicast()).isFalse();
        assertThat(client.statistics().count(DiagnosticEvent.Type.CONNECTION_CLOSED)).isZero();
    }

    @Test
    @Requirement("REQ-IO-006")
    void multicastInputArrivesFromTheGroup() throws Exception {
        NetworkInterface loopback = NetworkInterface.getByInetAddress(InetAddress.getLoopbackAddress());
        assumeTrue(loopback.supportsMulticast(), "no multicast on the loopback interface of this host");
        InetAddress group = InetAddress.getByName("239.192.7.7");
        device.group = group;
        device.producedId = PRODUCED;
        IoConnection first = open(IoOptions.listenOnly(153, 100, 8).intervals(RPI, RPI).timeoutMultiplier(7).build());
        IoConnection second = open(owner().multicast(true).build());
        assertThat(first.multicast()).isTrue();
        try (var sender = java.nio.channels.DatagramChannel.open(java.net.StandardProtocolFamily.INET)) {
            sender.setOption(StandardSocketOptions.IP_MULTICAST_IF, loopback);
            byte[] octets = new IoDatagram(PRODUCED, 1, 1, CipData.of(new byte[8])).encode();
            sender.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            sender.send(java.nio.ByteBuffer.wrap(octets),
                    new InetSocketAddress(group, client.ioAddress().getPort()));
        }
        assertThat(event()).isEqualTo("input 0000000000000000");
        assertThat(event()).isEqualTo("input 0000000000000000");
        get(first.closeAsync());
        get(second.closeAsync());
        assertThat(event()).isEqualTo("ended closed");
        assertThat(event()).isEqualTo("ended closed");
    }

    @Test
    void aBusyPortFailsTheOpen() throws Exception {
        try (DatagramSocket taken = new DatagramSocket(0);
                EthipClient other = client(taken.getLocalPort(), io.getLocalPort())) {
            assertThat(failure(other.openIo(target, owner().build(), listener)))
                    .isInstanceOf(ConnectionClosedException.class);
        }
    }

    @Test
    void optionsAreChecked() {
        assertThatThrownBy(() -> EthipClient.builder().build().openIo(target, owner().build(), listener))
                .isInstanceOf(IllegalStateException.class);
        assertThatIllegalArgumentException().isThrownBy(() -> IoOptions.exclusiveOwner(0, 1, 1, 1));
        assertThatIllegalArgumentException().isThrownBy(() -> IoOptions.exclusiveOwner(1, 1_401, 1, 1));
        assertThatIllegalArgumentException().isThrownBy(() -> IoOptions.inputOnly(1, 0x10000, 1));
        assertThatIllegalArgumentException().isThrownBy(() -> IoOptions.listenOnly(1, 1, 1).multicast(false));
        assertThatIllegalArgumentException().isThrownBy(() -> owner().intervals(Duration.ofNanos(999_999), RPI));
        assertThatIllegalArgumentException().isThrownBy(() -> owner().intervals(RPI, Duration.ofSeconds(11)));
        assertThatIllegalArgumentException().isThrownBy(() -> owner().timeoutMultiplier(8));
        assertThatIllegalArgumentException().isThrownBy(() -> owner().configuration(1, CipData.of(new byte[1])));
        IoOptions o = owner().build();
        assertThat(o.type()).isEqualTo(IoOptions.Type.EXCLUSIVE_OWNER);
        assertThat(o.outputRunIdleHeader()).isTrue();
        assertThat(o.inputRunIdleHeader()).isFalse();
        assertThat(o.priority()).isEqualTo(IoOptions.Priority.SCHEDULED);
    }

    @Test
    @Requirement("REQ-CM-010")
    void sendsTheElectronicKeyBeforeTheApplicationPath() throws Exception {
        CipPath.ElectronicKey key = new CipPath.ElectronicKey(1, 12, 7, 2, 3, true);
        try (IoConnection c = open(owner().electronicKey(key).build())) {
            var segments = EPath.decode(device.opens.getLast().connectionPath().bytes()).segments();
            assertThat(segments.getFirst()).isEqualTo(key);
        }
        try (IoConnection c = open(owner().build())) {
            var segments = EPath.decode(device.opens.getLast().connectionPath().bytes()).segments();
            assertThat(segments).noneMatch(CipPath.ElectronicKey.class::isInstance);
        }
    }

    @Test
    void aRefusedKeySaysWhatToChange() throws Exception {
        LinkedBlockingQueue<DiagnosticEvent> diagnostics = new LinkedBlockingQueue<>();
        client.close();
        client = EthipClient.builder().originator(0xFFFF, 1).ioPorts(0, io.getLocalPort())
                .diagnostics(diagnostics::add).build();
        client.connect();
        CipPath.ElectronicKey key = new CipPath.ElectronicKey(65_535, 65_535, 65_535, 127, 255, true);
        device.openStatus.add(CipStatus.of(1, 0x0116));
        Throwable refused = failure(client.openIo(target, owner().electronicKey(key).build(), listener));
        assertThat(refused).isInstanceOf(CipException.class).hasMessageContaining("wrong revision")
                .hasMessageContaining("revision 127.255 compatible")
                .hasMessageContaining("IoOptions.Builder.electronicKey").hasMessageContaining("identify");
        DiagnosticEvent e;
        do {
            e = diagnostics.poll(5, TimeUnit.SECONDS);
        } while (e != null && e.type() != DiagnosticEvent.Type.SECURITY_REFUSED);
        assertThat(e).isNotNull();
        assertThat(e.detail()).contains("wrong revision").endsWith("or remove the key");

        device.openStatus.add(CipStatus.of(1, 0x0315));
        assertThat(failure(client.openConnection(target, ConnectionOptions.defaults().withKey(key))))
                .hasMessageContaining("does not read keys").hasMessageContaining("ConnectionOptions.withKey");
        // Without a key, and for another cause, the message stays as it was.
        device.openStatus.add(CipStatus.of(1, 0x0116));
        assertThat(failure(client.openConnection(target, ConnectionOptions.defaults())))
                .hasMessage("CIP general status 0x1");
        device.openStatus.add(CipStatus.of(1, 0x0113));
        assertThat(failure(client.openConnection(target, ConnectionOptions.defaults().withKey(key))))
                .hasMessage("CIP general status 0x1");
    }

    @Test
    @Requirement("SEC-RES-003")
    void aFailingListenerDoesNotStopTheConnection() throws Exception {
        LinkedBlockingQueue<String> reported = new LinkedBlockingQueue<>();
        client.close();
        // Runs the callbacks on the thread of the client, where an exception does the most harm.
        client = EthipClient.builder().originator(0xFFFF, 1).ioPorts(0, io.getLocalPort())
                .callbackExecutor(Runnable::run).diagnostics(e -> {
                    if (e.type() == DiagnosticEvent.Type.HANDLER_ERROR) {
                        reported.add(e.detail());
                    }
                }).build();
        client.connect();
        IoConnection connection = get(client.openIo(target, owner().build(), new IoListener() {
            @Override
            public void inputChanged(CipData data, boolean run) {
                throw new IllegalStateException("application");
            }

            @Override
            public void ended(String reason) {
                events.add("ended");
                throw new IllegalStateException("application");
            }
        }));
        connection.close();
        assertThat(events.poll(5, TimeUnit.SECONDS)).isEqualTo("ended");
        assertThat(reported.poll(5, TimeUnit.SECONDS)).contains("callback failed");
    }

    @Test
    void theCallsOfOneConnectionComeInOrderOnManyThreads() throws Exception {
        client.close();
        java.util.concurrent.CountDownLatch running = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        try (var workers = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            client = EthipClient.builder().originator(0xFFFF, 1).ioPorts(0, io.getLocalPort())
                    .callbackExecutor(workers).build();
            client.connect();
            IoConnection connection = get(client.openIo(target, owner().build(), new IoListener() {
                @Override
                public void inputChanged(CipData data, boolean run) {
                    running.countDown();
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    events.add("input " + data.hex());
                }

                @Override
                public void ended(String reason) {
                    events.add("ended " + reason);
                }
            }));
            long id = device.opens.getLast().toConnectionId();
            produce(id, 1, "0000000000000001");
            assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();
            produce(id, 2, "0000000000000002");
            produce(id, 3, "0000000000000003");
            long end = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (connection.datagramsReceived() < 3 && System.nanoTime() < end) {
                Thread.sleep(10);
            }
            get(connection.closeAsync());
            // Time for a call that overlaps, which must not come.
            assertThat(events.poll(200, TimeUnit.MILLISECONDS)).isNull();
            release.countDown();
            assertThat(event()).isEqualTo("input 0000000000000001");
            assertThat(event()).isEqualTo("input 0000000000000003");
            assertThat(event()).isEqualTo("ended closed");
            assertThat(events).isEmpty();
        }
    }

    @Test
    void aConnectionThatTheClientCannotUseIsClosed() throws Exception {
        device.group = InetAddress.getByName("224.0.0.1");
        assertThat(failure(client.openIo(target, owner().multicast(true).build(), listener)))
                .isInstanceOf(MalformedMessageException.class);
        long end = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (device.closes.isEmpty() && System.nanoTime() < end) {
            Thread.sleep(10);
        }
        assertThat(device.closes).hasSize(1);
        assertThat(ConnectionManager.decodeForwardClose(device.closes.get(0)))
                .isEqualTo(device.opens.getLast().triad());
    }
}
