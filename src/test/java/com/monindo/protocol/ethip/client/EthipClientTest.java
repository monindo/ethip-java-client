package com.monindo.protocol.ethip.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.ethip.AttributeId;
import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipException;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipStatus;
import com.monindo.protocol.ethip.ClassId;
import com.monindo.protocol.ethip.ConnectionClosedException;
import com.monindo.protocol.ethip.EncapsulationException;
import com.monindo.protocol.ethip.EthipException;
import com.monindo.protocol.ethip.EthipTimeoutException;
import com.monindo.protocol.ethip.InstanceId;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.OverloadException;
import com.monindo.protocol.ethip.Route;
import com.monindo.protocol.ethip.ServiceCode;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.kb.Requirement;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EthipClientTest {

    private static final ClassId IDENTITY = new ClassId(1);
    private static final InstanceId ONE = new InstanceId(1);
    private static final AttributeId VENDOR = new AttributeId(1);

    private FakeDevice device;
    private EthipClient client;
    private EthipTarget target;

    static EthipClient client(ClientLimits limits, int retries) {
        EthipClient c = EthipClient.builder().originator(0xFFFF, 1).limits(limits).retries(retries).build();
        c.connect();
        return c;
    }

    static ClientLimits limits(Duration timeout) {
        return new ClientLimits(1, 8, timeout, 1 << 16, 100, 4, 4);
    }

    @BeforeEach
    void start() throws IOException {
        device = new FakeDevice();
        client = client(limits(Duration.ofSeconds(2)), 0);
        target = new EthipTarget(device.address(), Route.none());
    }

    @AfterEach
    void stop() throws IOException {
        client.close();
        device.close();
    }

    static <T> T get(CompletionStage<T> stage) throws Exception {
        return stage.toCompletableFuture().get(20, TimeUnit.SECONDS);
    }

    static Throwable failure(CompletionStage<?> stage) throws Exception {
        try {
            get(stage);
        } catch (ExecutionException e) {
            return e.getCause();
        }
        throw new AssertionError("no failure");
    }

    private CompletionStage<CipData> vendor() {
        return client.getAttribute(target, IDENTITY, ONE, VENDOR);
    }

    @Test
    @Requirement({"REQ-SESS-001", "REQ-UCMM-001"})
    void oneSessionCarriesTheRequests() throws Exception {
        assertThat(get(vendor()).unsigned(0, 2)).isEqualTo(1);
        get(vendor());
        assertThat(device.received).extracting(Encapsulation::command)
                .containsExactly(Encapsulation.REGISTER_SESSION, Encapsulation.SEND_RR_DATA,
                        Encapsulation.SEND_RR_DATA);
        assertThat(client.statistics().count(DiagnosticEvent.Type.SUCCESS)).isEqualTo(2);
        assertThat(get(client.identify(target))).isEqualTo(FakeDevice.IDENTITY);
    }

    @Test
    @Requirement("REQ-DISC-001")
    void listIdentityNeedsNoSessionHandleInTheReply() throws Exception {
        device.tamper = m -> m.command() == Encapsulation.LIST_IDENTITY ? m.reply(0, 0, m.data()) : m;
        assertThat(get(client.identify(target))).isEqualTo(FakeDevice.IDENTITY);
    }

    @Test
    @Requirement({"REQ-MR-003", "REQ-UCMM-002", "REQ-LGX-011"})
    void otherServices() throws Exception {
        get(client.setAttribute(target, IDENTITY, ONE, VENDOR, CipData.of(new byte[2])));
        assertThat(get(client.getAllAttributes(target, IDENTITY, ONE)).length()).isEqualTo(2);
        device.objects = (r, p) -> FakeDevice.reply(r.service(), 0, new byte[] {2, 0, 1, 0, 0, 0, 7, 0,
            2, 0, 0x14, 0});
        var list = get(client.getAttributeList(target, IDENTITY, ONE,
                List.of(new AttributeSpec(VENDOR, 2), new AttributeSpec(new AttributeId(2), 2))));
        assertThat(list).extracting(AttributeResult::status).containsExactly(0, 0x14);
        assertThat(list.get(0).value().unsigned(0, 2)).isEqualTo(7);
        assertThat(failure(client.getAttributeList(target, IDENTITY, ONE,
                List.of(new AttributeSpec(VENDOR, 2))))).isInstanceOf(MalformedMessageException.class);
        var routed = new EthipTarget(device.address(), Route.backplane(0));
        assertThat(get(client.getAttribute(routed, IDENTITY, ONE, VENDOR)).length()).isEqualTo(12);
        assertThat(client.channel(routed).maxRequestOctets()).isLessThan(client.channel(target).maxRequestOctets());
    }

    @Test
    @Requirement("REQ-MR-004")
    void severalRequestsInOnePacket() throws Exception {
        var request = new ServiceRequest(com.monindo.protocol.ethip.ServiceCode.GET_ATTRIBUTE_SINGLE,
                com.monindo.protocol.ethip.CipPath.of(IDENTITY, ONE, VENDOR), CipData.empty());
        assertThat(get(client.channel(target).sendAll(List.of(request, request)))).hasSize(2)
                .allSatisfy(r -> assertThat(r.status().isSuccess()).isTrue());
        device.objects = (r, p) -> FakeDevice.reply(r.service(), 0x14, new byte[0]);
        var replies = get(client.channel(target).sendAll(List.of(request)));
        assertThatThrownBy(() -> replies.get(0).requireSuccess()).isInstanceOf(CipException.class);
    }

    @Test
    @Requirement("REQ-ENCAP-007")
    void errorsReachTheCaller() throws Exception {
        device.objects = (r, p) -> FakeDevice.reply(r.service(), 0x14, new byte[0]);
        assertThat(failure(vendor())).isInstanceOfSatisfying(CipException.class,
                e -> assertThat(e.status().general()).isEqualTo(0x14));
        device.tamper = m -> m.command() == Encapsulation.SEND_RR_DATA
                ? new Encapsulation(m.command(), m.session(), 0x1234, m.senderContext(), 0, CipData.empty()) : m;
        assertThat(failure(vendor())).isInstanceOfSatisfying(EncapsulationException.class,
                e -> assertThat(e.status()).isEqualTo(0x1234));
        device.tamper = m -> m.command() == Encapsulation.SEND_RR_DATA
                ? m.reply(m.session(), Encapsulation.INVALID_SESSION, CipData.empty()) : m;
        assertThat(failure(vendor())).isInstanceOf(EncapsulationException.class);
        device.tamper = m -> m;
        device.objects = (r, p) -> FakeDevice.reply(r.service(), 0, new byte[0]);
        get(vendor());
        assertThat(device.received.stream().filter(m -> m.command() == Encapsulation.REGISTER_SESSION)).hasSize(2);
    }

    @Test
    @Requirement("SEC-REPLY-001")
    void repliesThatDoNotMatchAreIgnored() throws Exception {
        client.close();
        client = client(limits(Duration.ofMillis(300)), 0);
        for (java.util.function.UnaryOperator<Encapsulation> forged : List
                .<java.util.function.UnaryOperator<Encapsulation>>of(
                        m -> new Encapsulation(m.command(), m.session() + 1, 0, m.senderContext(), 0, m.data()),
                        m -> new Encapsulation(m.command(), m.session(), 0, m.senderContext() + 1, 0, m.data()),
                        m -> new Encapsulation(Encapsulation.LIST_SERVICES, m.session(), 0, m.senderContext(), 0,
                                m.data()))) {
            device.tamper = m -> m.command() == Encapsulation.SEND_RR_DATA ? forged.apply(m) : m;
            assertThat(failure(vendor())).isInstanceOf(EthipTimeoutException.class);
        }
        assertThat(client.statistics().count(DiagnosticEvent.Type.SECURITY_UNMATCHED)).isPositive();
        device.tamper = m -> m;
        device.objects = (r, p) -> FakeDevice.reply(r.service() + 1, 0, new byte[0]);
        assertThat(failure(vendor())).isInstanceOf(EthipTimeoutException.class);
    }

    @Test
    @Requirement({"REQ-ROB-006", "SEC-INPUT-001", "SEC-INPUT-002"})
    void malformedRepliesFailTheRequest() throws Exception {
        device.tamper = m -> m.command() == Encapsulation.SEND_RR_DATA
                ? new Encapsulation(m.command(), m.session(), 0, m.senderContext(), 1, CipData.of(new byte[3])) : m;
        assertThat(failure(vendor())).isInstanceOf(MalformedMessageException.class);
        assertThat(client.statistics().count(DiagnosticEvent.Type.SECURITY_MALFORMED)).isOne();
        assertThat(client.statistics().count(DiagnosticEvent.Type.SECURITY_UNEXPECTED)).isOne();
        device.tamper = m -> m.command() == Encapsulation.LIST_IDENTITY
                ? m.reply(m.session(), 0, CipData.of(new byte[2])) : m;
        assertThat(failure(client.identify(target))).isInstanceOf(MalformedMessageException.class);
    }

    @Test
    @Requirement("SEC-RES-002")
    void everyRequestEndsInTime() throws Exception {
        client.close();
        client = client(limits(Duration.ofMillis(200)), 2);
        device.tamper = m -> m.command() == Encapsulation.SEND_RR_DATA ? null : m;
        assertThat(failure(vendor())).isInstanceOf(EthipTimeoutException.class);
        // Two more attempts for a read, none for a write.
        assertThat(device.received.stream().filter(m -> m.command() == Encapsulation.SEND_RR_DATA)).hasSize(3);
        device.received.clear();
        assertThat(failure(client.setAttribute(target, IDENTITY, ONE, VENDOR, CipData.empty())))
                .isInstanceOf(EthipTimeoutException.class);
        assertThat(device.received.stream().filter(m -> m.command() == Encapsulation.SEND_RR_DATA)).hasSize(1);
        device.tamper = m -> null;
        assertThat(failure(vendor())).isInstanceOf(EthipTimeoutException.class);
        device.tamper = m -> m.command() == Encapsulation.REGISTER_SESSION
                ? m.reply(0, Encapsulation.UNSUPPORTED_PROTOCOL, CipData.empty()) : m;
        assertThat(failure(client.setAttribute(target, IDENTITY, ONE, VENDOR, CipData.empty())))
                .isInstanceOfAny(EncapsulationException.class, ConnectionClosedException.class);
    }

    @Test
    @Requirement({"REQ-SESS-001", "REQ-ROB-006"})
    void aSessionReplyWithoutAHandleIsMalformed() throws Exception {
        // Status 0 says that the session is open, but the handle is 0.
        device.tamper = m -> m.command() == Encapsulation.REGISTER_SESSION
                ? m.reply(0, Encapsulation.SUCCESS, m.data()) : m;
        assertThat(failure(vendor())).isInstanceOf(MalformedMessageException.class)
                .hasMessage("session reply without a session handle");
    }

    @Test
    @Requirement("SEC-DANGER-002")
    void aTagServiceCodeIsSentAgainOnlyWhereItReads() throws Exception {
        client.close();
        client = client(limits(Duration.ofMillis(200)), 2);
        device.tamper = m -> m.command() == Encapsulation.SEND_RR_DATA ? null : m;
        CipData one = CipData.of(new byte[] {1, 0});
        // Read Tag of a tag, of the Symbol object and of the Template object: two more attempts.
        for (CipPath path : List.of(new CipPath(new TagName("Counter").segments()),
                CipPath.of(new ClassId(0x6B), new InstanceId(7)), CipPath.of(new ClassId(0x6C), new InstanceId(7)))) {
            device.received.clear();
            assertThat(failure(client.send(target, new ServiceRequest(new ServiceCode(0x4C), path, one))))
                    .isInstanceOf(EthipTimeoutException.class);
            assertThat(device.received.stream().filter(m -> m.command() == Encapsulation.SEND_RR_DATA)).hasSize(3);
        }
        // On another object the same codes are other services, which can change the device: one attempt.
        for (int service : new int[] {0x4C, 0x52, 0x55}) {
            device.received.clear();
            assertThat(failure(client.send(target, new ServiceRequest(new ServiceCode(service),
                    CipPath.of(new ClassId(0x37), ONE), one)))).isInstanceOf(EthipTimeoutException.class);
            assertThat(device.received.stream().filter(m -> m.command() == Encapsulation.SEND_RR_DATA)).hasSize(1);
        }
    }

    @Test
    @Requirement("SEC-RES-001")
    void theQueueIsBounded() throws Exception {
        client.close();
        client = client(limits(Duration.ofMillis(500)), 0);
        device.tamper = m -> m.command() == Encapsulation.SEND_RR_DATA ? null : m;
        List<CompletionStage<CipData>> all = java.util.stream.IntStream.range(0, 20).mapToObj(i -> vendor()).toList();
        int overloaded = 0;
        for (var s : all) {
            Throwable f = failure(s);
            assertThat(f).isInstanceOf(EthipException.class);
            overloaded += f instanceof OverloadException ? 1 : 0;
        }
        assertThat(overloaded).isPositive();
    }

    @Test
    void lostConnectionsFailAndRecover() throws Exception {
        device.closeOnRequest = true;
        assertThat(failure(vendor())).isInstanceOf(ConnectionClosedException.class);
        device.closeOnRequest = false;
        get(vendor());
        var unreachable = new EthipTarget(new InetSocketAddress("127.0.0.1", 1), Route.none());
        assertThat(failure(client.getAttribute(unreachable, IDENTITY, ONE, VENDOR)))
                .isInstanceOf(ConnectionClosedException.class);
    }

    @Test
    @Requirement("SEC-LIFE-001")
    void closeEndsEverything() throws Exception {
        device.tamper = m -> m.command() == Encapsulation.SEND_RR_DATA ? null : m;
        var waiting = vendor();
        var queued = vendor();
        Thread.sleep(200);
        client.close();
        assertThat(failure(waiting)).isInstanceOf(ConnectionClosedException.class);
        assertThat(failure(queued)).isInstanceOf(ConnectionClosedException.class);
        assertThatThrownBy(client::connect).isInstanceOf(IllegalStateException.class);
        client.close();
        EthipClient unused = EthipClient.builder().callbackExecutor(Runnable::run).diagnostics(e -> {
        }).build();
        assertThat(unused.statistics().counts()).isEmpty();
        assertThatThrownBy(() -> unused.getAttribute(target, IDENTITY, ONE, VENDOR))
                .isInstanceOf(IllegalStateException.class);
        unused.connect();
        unused.connect();
        assertThatThrownBy(() -> unused.openConnection(target, ConnectionOptions.defaults()))
                .isInstanceOf(IllegalStateException.class);
        for (int i = 1; i <= EthipClient.MAX_TARGETS; i++) {
            unused.logix(new EthipTarget(new InetSocketAddress("127.0.0.1", i), Route.none()));
        }
        assertThatThrownBy(() -> unused.logix(target)).isInstanceOf(OverloadException.class);
        unused.close();
    }

    @Test
    @Requirement({"REQ-CM-008", "REQ-CM-001", "REQ-CM-005"})
    void classThreeConnection() throws Exception {
        CipConnection c = get(client.openConnection(target, ConnectionOptions.defaults()));
        assertThat(c.size()).isEqualTo(500);
        var request = new ServiceRequest(com.monindo.protocol.ethip.ServiceCode.GET_ATTRIBUTE_SINGLE,
                com.monindo.protocol.ethip.CipPath.of(IDENTITY, ONE, VENDOR), CipData.empty());
        assertThat(get(c.send(request)).data().length()).isEqualTo(2);
        get(c.send(request));
        assertThat(failure(c.send(new ServiceRequest(request.service(), request.path(), CipData.of(new byte[600])))))
                .isInstanceOf(IllegalArgumentException.class);
        get(c.closeAsync());
        get(c.closeAsync());
        assertThat(failure(c.send(request))).isInstanceOf(ConnectionClosedException.class);
        CipConnection second = get(client.openConnection(target, ConnectionOptions.defaults()));
        device.drop();
        Thread.sleep(200);
        assertThat(failure(second.send(request))).isInstanceOf(ConnectionClosedException.class);
        second.close();
    }

    @Test
    @Requirement("SEC-REPLY-001")
    void repliesWithoutTheReplyBitNeedTheSetting() throws Exception {
        device.omitReplyBit = true;
        assertThat(failure(vendor())).isInstanceOf(MalformedMessageException.class)
                .hasMessageContaining("acceptRepliesWithoutReplyBit(true)");
        var request = new ServiceRequest(com.monindo.protocol.ethip.ServiceCode.GET_ATTRIBUTE_SINGLE,
                com.monindo.protocol.ethip.CipPath.of(IDENTITY, ONE, VENDOR), CipData.empty());
        try (EthipClient lenient = EthipClient.builder().originator(0xFFFF, 2).limits(limits(Duration.ofSeconds(2)))
                .acceptRepliesWithoutReplyBit(true).build()) {
            lenient.connect();
            assertThat(get(lenient.getAttribute(target, IDENTITY, ONE, VENDOR)).length()).isEqualTo(2);
            assertThat(get(lenient.channel(target).sendAll(List.of(request, request)))).hasSize(2);
            CipConnection c = get(lenient.openConnection(target, ConnectionOptions.defaults()));
            assertThat(get(c.send(request)).data().length()).isEqualTo(2);
            assertThat(get(c.sendAll(List.of(request)))).hasSize(1);
            get(c.closeAsync());
        }
    }

    @Test
    @Requirement("REQ-CM-002")
    void refusedConnections() throws Exception {
        device.openStatus.add(CipStatus.of(0x08));
        CipConnection fallback = get(client.openConnection(target, ConnectionOptions.defaults().withSize(4_000)));
        assertThat(fallback.size()).isEqualTo(504);
        assertThat(device.opens).extracting(o -> o.large()).containsExactly(true, false);
        device.openStatus.add(CipStatus.of(1, 0x100));
        get(client.openConnection(target, ConnectionOptions.defaults()));
        assertThat(device.opens).hasSize(4);
        device.openStatus.add(CipStatus.of(1, 0x100));
        var fixed = new ConnectionOptions(500, Duration.ofSeconds(2), 3, OptionalInt.of(5));
        assertThat(failure(client.openConnection(target, fixed))).isInstanceOf(CipException.class);
        assertThatThrownBy(() -> ConnectionOptions.defaults().withSize(5_000))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement("REQ-CM-005")
    void anAcceptedConnectionThatTheClientCannotUseIsClosed() throws Exception {
        // The device accepts the connection, but its reply gives another T->O connection id.
        device.producedId = 0x1234;
        assertThat(failure(client.openConnection(target, ConnectionOptions.defaults())))
                .isInstanceOf(MalformedMessageException.class);
        long end = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (device.closes.isEmpty() && System.nanoTime() < end) {
            Thread.sleep(10);
        }
        assertThat(device.closes).hasSize(1);
        assertThat(ConnectionManager.decodeForwardClose(device.closes.get(0)))
                .isEqualTo(device.opens.get(0).triad());
    }

    @Test
    @Requirement("REQ-DISC-006")
    void discoveryCollectsDevices() throws Exception {
        var found = get(client.discover(device.udpAddress(), Duration.ofMillis(500)));
        assertThat(found).extracting(DiscoveredDevice::identity).containsExactly(FakeDevice.IDENTITY);
        assertThat(client.statistics().count(DiagnosticEvent.Type.SECURITY_MALFORMED)).isOne();
        device.tamper = m -> m.reply(0, 1, CipData.empty());
        assertThat(get(client.discover(device.udpAddress(), Duration.ofMillis(300)))).isEmpty();
        assertThatThrownBy(() -> client.discover(device.udpAddress(), Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement("REQ-DISC-006")
    void closeFailsADiscoveryThatStillCollects() {
        EthipClient other = EthipClient.builder().build();
        other.connect();
        var waiting = other.discover(device.udpAddress(), Duration.ofSeconds(30)).toCompletableFuture();
        other.close();
        assertThatThrownBy(() -> waiting.get(5, java.util.concurrent.TimeUnit.SECONDS))
                .hasCauseInstanceOf(ConnectionClosedException.class);
    }

    @Test
    void argumentsAreChecked() {
        EthipClient.Builder b = EthipClient.builder();
        for (org.assertj.core.api.ThrowableAssert.ThrowingCallable bad : List
                .<org.assertj.core.api.ThrowableAssert.ThrowingCallable>of(() -> b.originator(-1, 0),
                        () -> b.originator(0x10000, 0), () -> b.originator(0, -1),
                        () -> b.originator(0, 0x1_0000_0000L), () -> b.retries(-1), () -> b.retries(6),
                        () -> ConnectionOptions.defaults().withSize(15),
                        () -> new ConnectionOptions(500, Duration.ofSeconds(1), -1, OptionalInt.empty()),
                        () -> new ConnectionOptions(500, Duration.ofSeconds(1), 8, OptionalInt.empty()),
                        () -> new ConnectionOptions(500, Duration.ZERO, 1, OptionalInt.empty()),
                        () -> new ConnectionOptions(500, Duration.ofHours(2), 1, OptionalInt.empty()),
                        () -> new ConnectionOptions(500, Duration.ofSeconds(1), 1, OptionalInt.of(-1)),
                        () -> new ConnectionOptions(500, Duration.ofSeconds(1), 1, OptionalInt.of(0x10000)),
                        () -> new AttributeSpec(VENDOR, 0), () -> new AttributeSpec(VENDOR, 5_000),
                        () -> client.discover(device.udpAddress(), Duration.ofMinutes(2)),
                        () -> client.discover(device.udpAddress(), Duration.ofMillis(-1)),
                        () -> new EthipTarget(InetSocketAddress.createUnresolved("nowhere", 1), Route.none()))) {
            assertThatThrownBy(bad).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(EthipTarget.of("127.0.0.1").address().getPort()).isEqualTo(EthipTarget.DEFAULT_PORT);
        assertThat(EthipTarget.logix("127.0.0.1", 2).route()).isEqualTo(Route.backplane(2));
    }

    @Test
    @Requirement("SEC-RES-003")
    void aSilentDeviceDoesNotDelayAnother() throws Exception {
        try (FakeDevice silent = new FakeDevice()) {
            silent.tamper = m -> null;
            var waiting = client.identify(new EthipTarget(silent.address(), Route.none()));
            assertThat(get(vendor()).unsigned(0, 2)).isEqualTo(1);
            assertThat(waiting.toCompletableFuture()).isNotDone();
        }
    }

    @Test
    @Requirement("SEC-RES-002")
    void aConnectionThatIsNeverSetUpIsReplacedUnderLoad() throws Exception {
        client.close();
        client = client(limits(Duration.ofMillis(200)), 0);
        // The device accepts and stays silent on its first connection only.
        var silent = new java.util.concurrent.atomic.AtomicBoolean(true);
        device.tamper = m -> m.command() == Encapsulation.REGISTER_SESSION && silent.getAndSet(false) ? null : m;
        long end = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        List<CompletionStage<CipData>> calls = new java.util.ArrayList<>();
        // A new request before the last one expires: the queue is never empty.
        while (calls.stream().noneMatch(c -> c.toCompletableFuture().isDone()
                && !c.toCompletableFuture().isCompletedExceptionally())) {
            assertThat(System.nanoTime()).as("the client recovers").isLessThan(end);
            calls.add(vendor());
            Thread.sleep(50);
        }
    }

    @Test
    @Requirement("SEC-LIFE-001")
    void closeDoesNotWaitForACallbackThatAsksTheClient() throws Exception {
        // The callbacks run on the I/O thread: close waits for that thread, so they must not wait for close.
        EthipClient direct = EthipClient.builder().limits(limits(Duration.ofSeconds(20))).retries(2)
                .callbackExecutor(Runnable::run).build();
        direct.connect();
        device.tamper = m -> m.command() == Encapsulation.SEND_RR_DATA ? null : m;
        CompletionStage<Long> closed = direct.getAttribute(target, IDENTITY, ONE, VENDOR)
                .handle((value, error) -> direct.statistics().count(DiagnosticEvent.Type.REQUEST));
        Thread.sleep(200);
        long start = System.nanoTime();
        direct.close();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        assertThat(get(closed)).isOne();
    }
}
