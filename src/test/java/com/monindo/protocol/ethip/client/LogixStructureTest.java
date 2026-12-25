package com.monindo.protocol.ethip.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipStatus;
import com.monindo.protocol.ethip.CipValue;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.Route;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.client.logix.LogixClient;
import com.monindo.protocol.ethip.client.logix.LogixStructure;
import com.monindo.protocol.ethip.client.logix.TagListener;
import com.monindo.protocol.ethip.client.logix.TagResult;
import com.monindo.protocol.ethip.client.logix.TagSubscription;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.kb.Requirement;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Structures by member name and tag subscriptions, against scripted tag and template objects. */
class LogixStructureTest {

    private static final int LINE = 0x101;
    private static final int STRING = 0xFCE;
    private static final int MOTOR = 0x102;
    private static final int WIDE = 0x103;
    private static final int LINE_HANDLE = 0x1111;
    private static final int LINE_SIZE = 44;

    private FakeDevice device;
    private EthipClient client;
    private LogixClient logix;

    /** The octets of the tag Line. */
    private volatile byte[] line = line();
    private volatile long counter = 10;
    private volatile float level = 1f;
    private volatile int motorTemplate = MOTOR;
    private volatile int lineType = 0x8000 | LINE;
    private volatile int lineStatus;
    private volatile boolean overlapping;
    private final List<byte[]> writes = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws IOException {
        device = new FakeDevice();
        device.objects = this::answer;
        client = EthipClient.builder().originator(0xFFFF, 1)
                .limits(new ClientLimits(1, 64, Duration.ofSeconds(2), 1 << 20, 100, 10, 10)).build();
        client.connect();
        logix = client.logix(new EthipTarget(device.address(), Route.none()));
    }

    @AfterEach
    void stop() throws IOException {
        client.close();
        device.close();
    }

    private static <T> T get(CompletionStage<T> stage)
            throws InterruptedException, ExecutionException, TimeoutException {
        return stage.toCompletableFuture().get(20, TimeUnit.SECONDS);
    }

    /*
     * Line: flags host (0), Running bit 0 and Fault bit 3, Count DINT (4), Levels INT[3] (8), Ratio REAL (16),
     * Name STRING[1] of 8 characters (20), Motor (32, 8 octets: Speed DINT, Trim SINT), Flags DWORD (40).
     */
    private static byte[] line() {
        byte[] out = new Octets.Writer()
                .u8(0b0001).zeros(3)
                .u32(42)
                .u16(1).u16(0xFFFF).u16(3).zeros(2)
                .u32(Float.floatToRawIntBits(2.5f))
                .u32(4).latin1("Pump").zeros(4)
                .u32(1_500).u8(0xFF).zeros(3)
                .u32(0x8000_0001L)
                .toBytes();
        assertThat(out).hasSize(LINE_SIZE);
        return out;
    }

    private record Member(String name, int type, int info, int offset) {
    }

    private List<Member> members(int template) {
        if (overlapping && template != STRING) {
            // Each level names the next one 60 times at the same place.
            int next = template == LINE ? 0x201 : template + 1;
            return java.util.stream.IntStream.range(0, 60).mapToObj(i -> new Member("M" + i,
                    template == 0x204 ? 0x00C2 : 0x8000 | next, 0, 0)).toList();
        }
        return switch (template) {
            case LINE -> List.of(new Member("ZZZZZZZZZZLine0", 0x00C2, 0, 0), new Member("Running", 0x00C1, 0, 0),
                    new Member("Fault", 0x00C1, 3, 0), new Member("Count", 0x00C4, 0, 4),
                    new Member("Levels", 0x20C3, 3, 8), new Member("Ratio", 0x00CA, 0, 16),
                    new Member("Name", 0x8000 | STRING, 0, 20),
                    new Member("Motor", 0x8000 | motorTemplate, 0, 32), new Member("Flags", 0x00D3, 0, 40));
            case STRING -> List.of(new Member("LEN", 0x00C4, 0, 0), new Member("DATA", 0x00C2, 8, 4));
            case MOTOR -> List.of(new Member("Speed", 0x00C4, 0, 0), new Member("Trim", 0x00C2, 0, 4));
            case WIDE -> List.of(new Member("Total", 0x00CB, 0, 0));
            default -> List.of();
        };
    }

    private MessageRouter.Reply answer(MessageRouter.Request request, CipPath path) {
        int service = request.service();
        if (path.segments().get(0) instanceof CipPath.Symbol symbol) {
            return tag(request, symbol.name(), path);
        }
        int cls = (int) ((CipPath.Logical) path.segments().get(0)).value();
        if (cls == 0x6B) {
            Octets.Writer w = new Octets.Writer();
            symbol(w, 1, "Counter", 0x00C4);
            symbol(w, 2, "Line", lineType);
            symbol(w, 3, "Lines", 0xA000 | LINE);
            return FakeDevice.reply(service, 0, w.toBytes());
        }
        int id = (int) ((CipPath.Logical) path.segments().get(1)).value();
        List<Member> members = members(id);
        Octets.Writer definition = new Octets.Writer();
        members.forEach(m -> definition.u16(m.info()).u16(m.type()).u32(m.offset()));
        definition.latin1("T" + id + ";x").u8(0);
        members.forEach(m -> definition.latin1(m.name()).u8(0));
        if (service == 0x03) {
            int size = id == LINE ? LINE_SIZE : id == STRING ? 12 : 8;
            return FakeDevice.reply(service, 0, new Octets.Writer().u16(4)
                    .u16(1).u16(0).u16(id == LINE ? LINE_HANDLE : id)
                    .u16(2).u16(0).u16(members.size())
                    .u16(4).u16(0).u32((definition.size() + 23 + 3) / 4)
                    .u16(5).u16(0).u32(size).toBytes());
        }
        return FakeDevice.reply(service, 0, definition.toBytes());
    }

    private static void symbol(Octets.Writer w, long instance, String name, int type) {
        w.u32(instance).u16(name.length()).latin1(name).u16(type);
    }

    private MessageRouter.Reply tag(MessageRouter.Request request, String name, CipPath path) {
        int service = request.service();
        if (service == 0x4D) {
            writes.add(request.data().bytes());
            return FakeDevice.reply(service, 0, new byte[0]);
        }
        Octets.Writer w = new Octets.Writer();
        if (name.equals("Counter")) {
            w.u16(0xC4).u32(counter);
        } else if (name.equals("Level")) {
            w.u16(0xCA).u32(Float.floatToRawIntBits(level));
        } else if (path.segments().size() > 1 && path.segments().get(1) instanceof CipPath.Symbol member
                && member.name().equals("Name")) {
            w.u16(0x02A0).u16(STRING).bytes(java.util.Arrays.copyOfRange(line, 20, 32));
        } else if (name.startsWith("Line")) {
            if (lineStatus != 0) {
                return new MessageRouter.Reply(service, CipStatus.of(lineStatus), CipData.empty());
            }
            int count = Octets.Reader.of(request.data()).u16();
            w.u16(0x02A0).u16(LINE_HANDLE);
            for (int i = 0; i < count; i++) {
                w.bytes(line);
            }
        } else {
            return new MessageRouter.Reply(service, CipStatus.of(5), CipData.empty());
        }
        return FakeDevice.reply(service, 0, w.toBytes());
    }

    @Test
    @Requirement({"REQ-LGX-016", "REQ-LGX-025"})
    void membersAreReadByName() throws Exception {
        LogixStructure s = get(logix.readStructure(new TagName("Line")));
        assertThat(s.typeName()).isEqualTo("T" + LINE);
        assertThat(s.memberNames()).containsExactly("Running", "Fault", "Count", "Levels", "Ratio", "Name", "Motor",
                "Flags");
        assertThat(s.bool("Running")).isTrue();
        assertThat(s.bool("fault")).isFalse();
        assertThat(s.integer("Count")).isEqualTo(42);
        assertThat(s.get("Levels")).isEqualTo(List.of(1L, -1L, 3L));
        assertThat(s.integer("Levels[1]")).isEqualTo(-1);
        assertThat(s.real("Ratio")).isEqualTo(2.5);
        assertThat(s.text("Name")).isEqualTo("Pump");
        assertThat(s.integer("Motor.Speed")).isEqualTo(1_500);
        assertThat(s.structure("Motor").integer("Trim")).isEqualTo(-1);
        assertThat(s.integer("Flags")).isEqualTo(0x8000_0001L);
        assertThat(s.asText()).isEmpty();
        assertThat(s.toMap()).containsEntry("Name", "Pump")
                .containsEntry("Motor", java.util.Map.of("Speed", 1_500L, "Trim", -1L));
        assertThat(get(logix.readStructure(new TagName("Line.Name"))).asText()).contains("Pump");
    }

    @Test
    @Requirement({"REQ-LGX-016", "REQ-LGX-025"})
    void arraysOfStructuresAndMembersOfMembers() throws Exception {
        assertThat(get(logix.readStructures(new TagName("Lines"), 3))).hasSize(3)
                .allSatisfy(s -> assertThat(s.integer("Count")).isEqualTo(42));
    }

    @Test
    @Requirement("REQ-LGX-025")
    void aChangedCopyIsWrittenWhole() throws Exception {
        LogixStructure read = get(logix.readStructure(new TagName("Line")));
        LogixStructure changed = read.with("Running", false).with("Fault", true).with("Count", -7)
                .with("Levels[2]", 9).with("Ratio", 1).with("Name", "Fan").with("Motor.Speed", 3L)
                .with("Flags", 1L);
        assertThat(read.integer("Count")).isEqualTo(42);
        assertThat(changed.bool("Fault")).isTrue();
        assertThat(changed.bool("Running")).isFalse();
        assertThat(changed.integer("Count")).isEqualTo(-7);
        assertThat(changed.get("Levels")).isEqualTo(List.of(1L, -1L, 9L));
        assertThat(changed.text("Name")).isEqualTo("Fan");
        assertThat(changed.integer("Motor.Speed")).isEqualTo(3);
        assertThat(changed.integer("Motor.Trim")).isEqualTo(-1);
        assertThat(changed.with("Levels", List.of(4, 5, 6)).get("Levels")).isEqualTo(List.of(4L, 5L, 6L));
        assertThat(changed.with("Motor", read.structure("Motor")).integer("Motor.Speed")).isEqualTo(1_500);
        get(logix.writeStructure(new TagName("Line"), changed));
        byte[] sent = writes.get(0);
        // Type, handle, element count, then the structure.
        assertThat(java.util.Arrays.copyOfRange(sent, 6, sent.length)).isEqualTo(changed.value().data().bytes());
        assertThat(changed).isNotEqualTo(read).isEqualTo(changed.with("Count", -7));
    }

    record Motor(int speed, byte trim) {
    }

    record Line(boolean running, long count, List<Short> levels, float ratio, String name, Motor motor) {
    }

    record Wrong(int nothing) {
    }

    record Narrow(boolean count) {
    }

    @Test
    void recordsAreFilledAndWritten() throws Exception {
        LogixStructure s = get(logix.readStructure(new TagName("Line")));
        Line read = s.as(Line.class);
        assertThat(read).isEqualTo(new Line(true, 42, List.of((short) 1, (short) -1, (short) 3), 2.5f, "Pump",
                new Motor(1_500, (byte) -1)));
        Line wanted = new Line(false, 7, List.of((short) 4, (short) 5, (short) 6), 1f, "Fan",
                new Motor(3, (byte) 2));
        LogixStructure changed = s.with(wanted);
        assertThat(changed.as(Line.class)).isEqualTo(wanted);
        assertThat(changed.integer("Flags")).isEqualTo(s.integer("Flags"));
        assertThatThrownBy(() -> s.as(Wrong.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> s.as(Narrow.class)).isInstanceOf(IllegalArgumentException.class);
    }

    record Ratio(double ratio) {
    }

    record WideTotal(double total) {
    }

    record NarrowTotal(float total) {
    }

    private LogixStructure wide(double total) throws Exception {
        return get(logix.decodeStructures(new TagName("Line"), new CipValue.Structure(WIDE,
                CipData.of(new Octets.Writer().u64(Double.doubleToRawLongBits(total)).toBytes())))).get(0);
    }

    @Test
    void aFiniteNumberNeverBecomesInfiniteInAMember() throws Exception {
        LogixStructure s = get(logix.readStructure(new TagName("Line")));
        CipValue.Structure before = s.value();
        for (Number large : List.of(1e39, -1e39, new BigDecimal("1e39"), new BigDecimal("1e400"),
                new BigDecimal("-1e400"), BigInteger.TEN.pow(400))) {
            assertThatThrownBy(() -> s.with("Ratio", large)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("does not fit REAL");
        }
        assertThatThrownBy(() -> s.with(new Ratio(1e39))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not fit REAL");
        assertThat(s.value()).isEqualTo(before);
        for (Double accepted : new Double[] {(double) Float.MAX_VALUE, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, Double.NaN}) {
            assertThat(s.with("Ratio", accepted).real("Ratio")).isEqualTo(accepted);
            assertThat(s.with(new Ratio(accepted)).real("Ratio")).isEqualTo(accepted);
        }
    }

    @Test
    void anLrealMemberKeepsItsRange() throws Exception {
        lineType = 0x8000 | WIDE;
        LogixStructure s = wide(1e300);
        assertThat(s.as(WideTotal.class)).isEqualTo(new WideTotal(1e300));
        assertThatThrownBy(() -> s.as(NarrowTotal.class)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not fit float");
        assertThat(s.with("Total", 1e39).real("Total")).isEqualTo(1e39);
        assertThatThrownBy(() -> s.with("Total", new BigDecimal("1e400")))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Total does not fit LREAL");
        assertThat(wide(0.1).as(NarrowTotal.class)).isEqualTo(new NarrowTotal(0.1f));
        assertThat(wide(Double.NEGATIVE_INFINITY).as(NarrowTotal.class))
                .isEqualTo(new NarrowTotal(Float.NEGATIVE_INFINITY));
        assertThat(wide(Double.NaN).as(NarrowTotal.class)).isEqualTo(new NarrowTotal(Float.NaN));
    }

    @Test
    void boolArraysAreReadAndWrittenAsBits() throws Exception {
        LogixStructure s = get(logix.readStructure(new TagName("Line")));
        List<Boolean> bits = s.bools("Flags");
        assertThat(bits).hasSize(32);
        assertThat(bits.get(0)).isTrue();
        assertThat(bits.get(1)).isFalse();
        assertThat(bits.get(31)).isTrue();
        List<Boolean> changed = new java.util.ArrayList<>(bits);
        changed.set(1, true);
        assertThat(s.with("Flags", changed).integer("Flags")).isEqualTo(0x8000_0003L);
        assertThatThrownBy(() -> s.with("Flags", List.of(true))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> s.bools("Count")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement("SEC-INPUT-001")
    void wrongPathsAndValuesAreRefused() throws Exception {
        LogixStructure s = get(logix.readStructure(new TagName("Line")));
        for (String path : new String[] {"Nope", "ZZZZZZZZZZLine0", "Levels[3]", "Count[0]", "Count.X", ""}) {
            assertThatThrownBy(() -> s.get(path)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> s.bool("Count")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> s.with("Count", 1.5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> s.with("Levels[0]", 40_000)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> s.with("Levels", List.of(1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> s.with("Name", "too long for it")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> s.with("Running", 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> get(logix.readStructure(new TagName("Counter"))))
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement({"REQ-ROB-006", "SEC-INPUT-001"})
    void hostileTemplatesAndValuesFail() throws Exception {
        motorTemplate = LINE;
        assertThatThrownBy(() -> get(logix.readStructure(new TagName("Line"))))
                .hasRootCauseInstanceOf(MalformedMessageException.class);
        motorTemplate = MOTOR;
        // A new tag client: the first one keeps the templates that it read.
        logix = client.logix(client.channel(new EthipTarget(device.address(), Route.none())));
        byte[] bad = line();
        bad[20] = 9;
        line = bad;
        LogixStructure s = get(logix.readStructure(new TagName("Line")));
        assertThatThrownBy(() -> s.text("Name")).isInstanceOf(MalformedMessageException.class);
        line = new byte[LINE_SIZE - 1];
        assertThatThrownBy(() -> get(logix.readStructure(new TagName("Line"))))
                .hasRootCauseInstanceOf(MalformedMessageException.class);
        assertThatThrownBy(() -> get(logix.decodeStructures(new TagName("Line"),
                new CipValue.Structure(0x9999, CipData.of(line())))))
                .hasRootCauseInstanceOf(MalformedMessageException.class);
    }

    private static final class Recorder implements TagListener {

        private final BlockingQueue<Object> events = new LinkedBlockingQueue<>();

        @Override
        public void changed(List<TagResult> changes) {
            events.add(changes);
        }

        @Override
        public void failed(Throwable cause) {
            events.add("failed");
        }

        @Override
        public void recovered() {
            events.add("recovered");
        }

        Object next() throws InterruptedException {
            Object event = events.poll(20, TimeUnit.SECONDS);
            assertThat(event).isNotNull();
            return event;
        }

        @SuppressWarnings("unchecked")
        List<String> names() throws InterruptedException {
            return ((List<TagResult>) next()).stream().map(r -> r.name().value()).toList();
        }
    }

    @Test
    void onlyChangesBeyondTheDeadbandAreReported() throws Exception {
        Recorder recorder = new Recorder();
        List<TagName> tags = List.of(new TagName("Counter"), new TagName("Level"), new TagName("Missing"));
        try (TagSubscription subscription = logix.subscribe(tags, Duration.ofMillis(20), 2, recorder)) {
            assertThat(recorder.names()).containsExactly("Counter", "Level", "Missing");
            counter = 12;
            level = 2.5f;
            assertThat(recorder.events.poll(200, TimeUnit.MILLISECONDS)).isNull();
            counter = 13;
            assertThat(recorder.names()).containsExactly("Counter");
            level = Float.NaN;
            assertThat(recorder.names()).containsExactly("Level");
            assertThat(recorder.events.poll(200, TimeUnit.MILLISECONDS)).isNull();
        }
    }

    @Test
    void anOutageIsReportedOnceAndThenAllTagsAgain() throws Exception {
        Recorder recorder = new Recorder();
        try (TagSubscription subscription = logix.subscribe(List.of(new TagName("Counter")),
                Duration.ofMillis(20), recorder)) {
            assertThat(recorder.names()).containsExactly("Counter");
            device.closeOnRequest = true;
            assertThat(recorder.next()).isEqualTo("failed");
            device.closeOnRequest = false;
            assertThat(recorder.next()).isEqualTo("recovered");
            assertThat(recorder.names()).containsExactly("Counter");
            assertThat(subscription.isActive()).isTrue();
        }
    }

    @Test
    void closingTheClientOrTheSubscriptionStopsTheReads() throws Exception {
        List<TagName> tags = List.of(new TagName("Counter"));
        TagSubscription first = logix.subscribe(tags, Duration.ofMillis(10), changes -> {
            throw new IllegalStateException("a listener that fails does not stop the reads");
        });
        Recorder recorder = new Recorder();
        TagSubscription second = logix.subscribe(tags, Duration.ofMillis(10), recorder);
        recorder.names();
        counter = 11;
        recorder.names();
        first.close();
        TagSubscription connected = client.logix(get(client.openConnection(
                new EthipTarget(device.address(), Route.none()), ConnectionOptions.defaults())))
                .subscribe(tags, Duration.ofMillis(10), recorder);
        recorder.names();
        assertThat(first.isActive()).isFalse();
        client.close();
        assertThat(second.isActive()).isFalse();
        assertThat(connected.isActive()).isFalse();
        // The device records on its own thread: the end of the session is the last message that the client sends.
        long end = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (device.received.getLast().command() != Encapsulation.UNREGISTER_SESSION && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        int received = device.received.size();
        Thread.sleep(100);
        assertThat(device.received).hasSize(received);
    }

    @Test
    void argumentsAreChecked() {
        List<TagName> tags = List.of(new TagName("Counter"));
        TagListener listener = changes -> {
        };
        Duration period = Duration.ofSeconds(1);
        assertThatThrownBy(() -> logix.subscribe(List.of(), period, listener))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> logix.subscribe(tags, Duration.ofMillis(9), listener))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> logix.subscribe(tags, Duration.ofDays(2), listener))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> logix.subscribe(tags, period, -1, listener))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> logix.subscribe(tags, period, Double.NaN, listener))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement({"SEC-RES-001", "SEC-INPUT-001"})
    void overlappingMembersDoNotGrowWithoutBound() throws Exception {
        overlapping = true;
        LogixStructure structure = get(logix.readStructure(new TagName("Line")));
        assertThatThrownBy(structure::toMap).isInstanceOf(MalformedMessageException.class);
        assertThat(structure.memberNames()).hasSize(60);
    }

    @Test
    @Requirement("REQ-LGX-016")
    void aTagThatBecameAStructureIsReadAfterTheProgramChanged() throws Exception {
        lineType = 0x00C4;
        // Keeps the tag list, where Line is still a DINT.
        assertThat(get(logix.readStructure(new TagName("Lines"))).integer("Count")).isEqualTo(42);
        lineType = 0x8000 | LINE;
        assertThat(get(logix.readStructure(new TagName("Line"))).integer("Count")).isEqualTo(42);
    }
}
