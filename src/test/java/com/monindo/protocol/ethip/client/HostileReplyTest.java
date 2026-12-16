package com.monindo.protocol.ethip.client;

import static com.monindo.protocol.ethip.client.EthipClientTest.failure;
import static com.monindo.protocol.ethip.client.EthipClientTest.get;
import static com.monindo.protocol.ethip.client.EthipClientTest.limits;
import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.ethip.AttributeId;
import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipException;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipStatus;
import com.monindo.protocol.ethip.ClassId;
import com.monindo.protocol.ethip.ConnectionClosedException;
import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.EncapsulationException;
import com.monindo.protocol.ethip.EthipTimeoutException;
import com.monindo.protocol.ethip.InstanceId;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.Route;
import com.monindo.protocol.ethip.ServiceCode;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.IdentityItem;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.kb.Requirement;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What a hostile device can make the client do, say and allocate. */
class HostileReplyTest {

    private static final ClassId IDENTITY = new ClassId(1);
    private static final InstanceId ONE = new InstanceId(1);
    private static final AttributeId VENDOR = new AttributeId(1);
    /** Text that would forge log lines. It must not come back in a failure or a diagnostic. */
    private static final String MARK = "\u001b[31m\r\nPEERMARKé";
    private static final byte[] MARK_OCTETS = MARK.getBytes(StandardCharsets.ISO_8859_1);
    private static final String MARK_HEX = HexFormat.of().formatHex("PEERMARK".getBytes(StandardCharsets.US_ASCII));
    /** Above the longest text of the library: a refused electronic key, with the setting to change. */
    private static final int LONGEST_MESSAGE = 600;
    /** The bound of the sink: 160 characters, plus the last escape. */
    private static final int LONGEST_DETAIL = 165;

    private final List<DiagnosticEvent> events = new CopyOnWriteArrayList<>();
    private FakeDevice device;
    private EthipClient client;
    private EthipTarget target;

    @BeforeEach
    void start() throws IOException {
        device = new FakeDevice();
        client = EthipClient.builder().originator(0xFFFF, 1).limits(limits(Duration.ofSeconds(1)))
                .diagnostics(events::add).build();
        client.connect();
        target = new EthipTarget(device.address(), Route.none());
    }

    @AfterEach
    void stop() throws IOException {
        client.close();
        device.close();
    }

    private CompletionStage<CipData> vendor() {
        return client.getAttribute(target, IDENTITY, ONE, VENDOR);
    }

    private static CipData mark() {
        return CipData.of(MARK_OCTETS);
    }

    /** Changes the replies to one command. */
    private void tamper(int command, UnaryOperator<Encapsulation> change) {
        device.tamper = m -> m.command() == command ? change.apply(m) : m;
    }

    private static void clean(String text, int bound) {
        assertThat(text.length()).isLessThanOrEqualTo(bound);
        assertThat(text).matches("[ -~]*").doesNotContain("PEERMARK");
        assertThat(text.toLowerCase(java.util.Locale.ROOT)).doesNotContain(MARK_HEX);
    }

    private static <T extends Throwable> void refused(CompletionStage<?> stage, Class<T> type) throws Exception {
        Throwable f = failure(stage);
        assertThat(f).isInstanceOf(type);
        for (Throwable t = f; t != null; t = t.getCause()) {
            clean(String.valueOf(t.getMessage()), LONGEST_MESSAGE);
            clean(t.toString(), LONGEST_MESSAGE);
            assertThat(t.getSuppressed()).isEmpty();
        }
    }

    private long count(int command) {
        return device.received.stream().filter(m -> m.command() == command).count();
    }

    private static MessageRouter.Reply reply(int service, int status, Octets.Writer data) {
        return FakeDevice.reply(service, status, data.toBytes());
    }

    @Test
    @Requirement("SEC-ERR-001")
    void failuresAndDiagnosticsCarryNoPeerOctets() throws Exception {
        // Encapsulation layer.
        tamper(Encapsulation.REGISTER_SESSION, m -> m.reply(0, 0x69, mark()));
        refused(vendor(), EncapsulationException.class);
        tamper(Encapsulation.SEND_RR_DATA, m -> m.reply(m.session(), 1, mark()));
        refused(vendor(), EncapsulationException.class);
        tamper(Encapsulation.SEND_RR_DATA, m -> m.reply(m.session(), 0, mark()));
        refused(vendor(), MalformedMessageException.class);
        tamper(Encapsulation.SEND_RR_DATA, m -> m.reply(m.session() + 1, 0, mark()));
        refused(vendor(), EthipTimeoutException.class);
        device.tamper = m -> m;

        // Message Router.
        device.objects = (r, p) -> new MessageRouter.Reply(r.service(),
                new CipStatus(0x1F, List.of(0x4550, 0x5245)), mark());
        refused(vendor(), CipException.class);
        device.omitReplyBit = true;
        refused(vendor(), MalformedMessageException.class);
        device.omitReplyBit = false;
        ServiceRequest request = new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
                CipPath.of(IDENTITY, ONE, VENDOR), CipData.empty());
        device.objects = (r, p) -> FakeDevice.reply(r.service(), 0, MARK_OCTETS);
        assertThat(get(vendor())).isEqualTo(mark());

        // Connected messages.
        CipConnection connection = get(client.openConnection(target, ConnectionOptions.defaults()));
        tamper(Encapsulation.SEND_UNIT_DATA, m -> m.reply(m.session(), 0, mark()));
        refused(connection.send(request), MalformedMessageException.class);
        device.tamper = m -> m;

        // A refused electronic key: the text names the key that was sent, not what the device said.
        device.openStatus.add(new CipStatus(0x01, List.of(0x0114, 0x4550)));
        refused(client.openConnection(target, ConnectionOptions.defaults()
                .withKey(new CipPath.ElectronicKey(0xFFFF, 0xFFFF, 0xFFFF, 127, 255, true))), CipException.class);

        // Tag services.
        device.objects = (r, p) -> reply(r.service(), 0, new Octets.Writer().u16(0x4550).bytes(MARK_OCTETS));
        refused(client.logix(target).readTag("Tag"), MalformedMessageException.class);
        device.objects = (r, p) -> reply(r.service(), 6, new Octets.Writer().u32(1).u16(MARK_OCTETS.length)
                .bytes(MARK_OCTETS).u16(0xC4));
        refused(client.logix(target).listTags(), MalformedMessageException.class);
        device.objects = (r, p) -> FakeDevice.reply(r.service(), 0, MARK_OCTETS);
        refused(client.logix(target).readTemplate(1), MalformedMessageException.class);
        // The fake device answers a Multiple Service Packet itself, so the reply is replaced.
        CipData packet = MessageRouter.reply(FakeDevice.reply(0x0A, 0, MARK_OCTETS));
        tamper(Encapsulation.SEND_RR_DATA, m -> m.reply(m.session(), 0, Cpf.unconnected(0, packet)));
        refused(client.channel(target).sendAll(List.of(request)), MalformedMessageException.class);
        device.tamper = m -> m;

        // Identity: a name that does not fit, then a good item whose name is hostile but is only data.
        DeviceIdentity hostile = new DeviceIdentity(1, 2, 3, 4, 5, 6, 7, MARK, 3);
        CipData item = IdentityItem.encode(device.address(), hostile);
        CipData cut = CipData.of(Arrays.copyOf(item.bytes(), item.length() - 5));
        tamper(Encapsulation.LIST_IDENTITY, m -> m.reply(m.session(), 0,
                Cpf.encode(List.of(new Cpf.Item(Cpf.LIST_IDENTITY, cut)))));
        refused(client.identify(target), MalformedMessageException.class);
        tamper(Encapsulation.LIST_IDENTITY, m -> m.reply(m.session(), 0,
                Cpf.encode(List.of(new Cpf.Item(Cpf.LIST_IDENTITY, item)))));
        assertThat(get(client.identify(target))).isEqualTo(hostile);
        device.tamper = m -> m.reply(0, 0, mark());
        assertThat(get(client.discover(device.udpAddress(), Duration.ofMillis(300)))).isEmpty();

        assertThat(events).extracting(DiagnosticEvent::type).contains(DiagnosticEvent.Type.FAILURE,
                DiagnosticEvent.Type.SECURITY_MALFORMED, DiagnosticEvent.Type.SECURITY_UNMATCHED,
                DiagnosticEvent.Type.SECURITY_REFUSED, DiagnosticEvent.Type.TIMEOUT)
                .doesNotContain(DiagnosticEvent.Type.HANDLER_ERROR);
        events.forEach(e -> {
            clean(e.peer(), LONGEST_DETAIL);
            clean(e.detail(), LONGEST_DETAIL);
        });
    }

    @Test
    @Requirement("SEC-PKT-001")
    void aLengthOverTheCapEndsTheSessionAtTheHeader() throws Exception {
        for (int length : new int[] {Encapsulation.MAX_DATA_OCTETS + 1, 0xFFFF}) {
            events.clear();
            // Only the header is sent: the client must refuse it without waiting for, or holding, the data.
            device.wire = octets -> {
                if (octets[0] != Encapsulation.SEND_RR_DATA) {
                    return octets;
                }
                byte[] header = Arrays.copyOf(octets, Encapsulation.HEADER_OCTETS);
                header[2] = (byte) length;
                header[3] = (byte) (length >>> 8);
                return header;
            };
            refused(vendor(), ConnectionClosedException.class);
            assertThat(events).filteredOn(e -> e.type() == DiagnosticEvent.Type.SESSION_CLOSED)
                    .extracting(DiagnosticEvent::detail).containsExactly("message longer than the limit");
        }
        device.wire = octets -> octets;
        assertThat(get(vendor()).length()).isEqualTo(2);
        assertThat(count(Encapsulation.REGISTER_SESSION)).isEqualTo(3);
    }

    @Test
    @Requirement("SEC-PKT-001")
    void aMessageOfTheCapIsAccepted() throws Exception {
        CipData item = IdentityItem.encode(device.address(), FakeDevice.IDENTITY);
        // Item count, then two items with their 4-octet headers.
        int padding = Encapsulation.MAX_DATA_OCTETS - 2 - 4 - item.length() - 4;
        CipData data = Cpf.encode(List.of(new Cpf.Item(Cpf.LIST_IDENTITY, item),
                new Cpf.Item(0x7777, CipData.of(new byte[padding]))));
        assertThat(data.length()).isEqualTo(Encapsulation.MAX_DATA_OCTETS);
        tamper(Encapsulation.LIST_IDENTITY, m -> m.reply(m.session(), 0, data));
        assertThat(get(client.identify(target))).isEqualTo(FakeDevice.IDENTITY);
    }

    @Test
    @Requirement("SEC-PKT-001")
    void aLengthThatDoesNotMatchFailsTheRequestAndNoLaterAnswerIsMisread() throws Exception {
        // The device announces more than it sends: the request times out and the session is dropped.
        device.wire = once(10);
        refused(vendor(), EthipTimeoutException.class);
        assertThat(get(vendor()).length()).isEqualTo(2);
        assertThat(count(Encapsulation.REGISTER_SESSION)).isEqualTo(2);

        // The device announces less: the reply does not decode, and the octets that are left shift the stream.
        // The session ends at once. A request that waits uses a new one.
        device.wire = once(-2);
        events.clear();
        CompletionStage<CipData> first = vendor();
        CompletionStage<CipData> waiting = vendor();
        refused(first, MalformedMessageException.class);
        assertThat(get(waiting).length()).isEqualTo(2);
        assertThat(count(Encapsulation.REGISTER_SESSION)).isEqualTo(3);
        assertThat(events).filteredOn(e -> e.type() == DiagnosticEvent.Type.SESSION_CLOSED)
                .extracting(DiagnosticEvent::detail).containsExactly("reply items do not decode");
    }

    @Test
    @Requirement("SEC-PKT-001")
    void itemsThatDoNotDecodeEndTheSession() throws Exception {
        // A wrong length of the second item: interface handle, timeout, count, null item, type.
        assertEndsSession(Encapsulation.SEND_RR_DATA, data -> {
            data[14]++;
            return data;
        }, this::vendor);
        // An octet left over after the last item.
        assertEndsSession(Encapsulation.SEND_RR_DATA, data -> Arrays.copyOf(data, data.length + 1), this::vendor);
        assertEndsSession(Encapsulation.LIST_IDENTITY, data -> Arrays.copyOf(data, data.length + 1),
                () -> client.identify(target));
        assertThat(get(vendor()).length()).isEqualTo(2);
        assertThat(count(Encapsulation.REGISTER_SESSION)).isEqualTo(4);

        // A connected reply: the CIP connection ends with its session.
        CipConnection connection = get(client.openConnection(target, ConnectionOptions.defaults()));
        ServiceRequest request = new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
                CipPath.of(IDENTITY, ONE, VENDOR), CipData.empty());
        assertEndsSession(Encapsulation.SEND_UNIT_DATA, data -> Arrays.copyOf(data, data.length - 1),
                () -> connection.send(request));
        refused(connection.send(request), ConnectionClosedException.class);
    }

    private void assertEndsSession(int command, UnaryOperator<byte[]> change,
            Supplier<CompletionStage<?>> call) throws Exception {
        tamper(command, m -> m.reply(m.session(), 0, CipData.of(change.apply(m.data().bytes()))));
        events.clear();
        refused(call.get(), MalformedMessageException.class);
        device.tamper = m -> m;
        // A round trip on the loop thread: the session has ended when its result is here.
        assertThat(get(client.identify(target))).isEqualTo(FakeDevice.IDENTITY);
        assertThat(events).filteredOn(e -> e.type() == DiagnosticEvent.Type.SESSION_CLOSED)
                .extracting(DiagnosticEvent::detail).containsExactly("reply items do not decode");
    }

    @Test
    @Requirement("SEC-PKT-001")
    void aCipDecodeFailureKeepsTheSession() throws Exception {
        CipConnection connection = get(client.openConnection(target, ConnectionOptions.defaults()));
        ServiceRequest request = new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
                CipPath.of(IDENTITY, ONE, VENDOR), CipData.empty());
        device.omitReplyBit = true;
        refused(vendor(), MalformedMessageException.class);
        refused(connection.send(request), MalformedMessageException.class);
        device.omitReplyBit = false;
        // A tag value that does not decode.
        device.objects = (r, p) -> FakeDevice.reply(r.service(), 0, new byte[] {1});
        refused(client.logix(target).readTag("Tag"), MalformedMessageException.class);
        device.objects = (r, p) -> FakeDevice.reply(r.service(), 0, new byte[] {1, 0});
        assertThat(get(vendor()).length()).isEqualTo(2);
        assertThat(get(connection.send(request)).status().isSuccess()).isTrue();
        assertThat(count(Encapsulation.REGISTER_SESSION)).isEqualTo(1);
        assertThat(events).extracting(DiagnosticEvent::type).doesNotContain(DiagnosticEvent.Type.SESSION_CLOSED);
    }

    /** Adds to the length field of the next reply to SendRRData. */
    private static UnaryOperator<byte[]> once(int delta) {
        AtomicBoolean done = new AtomicBoolean();
        return octets -> {
            if (octets[0] == Encapsulation.SEND_RR_DATA && done.compareAndSet(false, true)) {
                int length = ((octets[2] & 0xFF) | (octets[3] & 0xFF) << 8) + delta;
                octets[2] = (byte) length;
                octets[3] = (byte) (length >>> 8);
            }
            return octets;
        };
    }

    @Test
    @Requirement("SEC-PKT-001")
    void aForeignSessionHandleIsNotAnAnswer() throws Exception {
        get(vendor());
        tamper(Encapsulation.SEND_RR_DATA, m -> m.reply(m.session() ^ 1, 0, m.data()));
        refused(vendor(), EthipTimeoutException.class);
        device.tamper = m -> m;
        assertThat(get(vendor()).length()).isEqualTo(2);
        assertThat(count(Encapsulation.REGISTER_SESSION)).isEqualTo(2);
        assertThat(events).filteredOn(e -> e.type() == DiagnosticEvent.Type.SECURITY_UNMATCHED).hasSize(1);
        assertThat(events).filteredOn(e -> e.type() == DiagnosticEvent.Type.SESSION_CLOSED)
                .extracting(DiagnosticEvent::detail).containsExactly("request timed out");
    }

    @Test
    @Requirement("SEC-PKT-001")
    void ownAndOverlongDatagramsAreNotDevices() throws Exception {
        // The request of the client comes back to it. FakeDevice sends one junk datagram before each answer.
        device.tamper = m -> Encapsulation.request(Encapsulation.LIST_IDENTITY, 0, m.senderContext(),
                CipData.empty());
        assertThat(get(client.discover(device.udpAddress(), Duration.ofMillis(300)))).isEmpty();
        assertThat(client.statistics().count(DiagnosticEvent.Type.SECURITY_MALFORMED)).isEqualTo(2);
        // A datagram longer than the receive buffer is cut, so its length field does not match.
        device.tamper = m -> m.reply(0, 0, CipData.of(new byte[3_000]));
        assertThat(get(client.discover(device.udpAddress(), Duration.ofMillis(300)))).isEmpty();
        assertThat(client.statistics().count(DiagnosticEvent.Type.SECURITY_MALFORMED)).isEqualTo(4);
        assertThat(client.statistics().count(DiagnosticEvent.Type.HANDLER_ERROR)).isZero();
    }
}
