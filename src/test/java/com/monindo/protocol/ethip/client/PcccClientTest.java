package com.monindo.protocol.ethip.client;

import static com.monindo.protocol.ethip.client.EthipClientTest.failure;
import static com.monindo.protocol.ethip.client.EthipClientTest.get;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipException;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.CipValue;
import com.monindo.protocol.ethip.ClassId;
import com.monindo.protocol.ethip.InstanceId;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.Route;
import com.monindo.protocol.ethip.TagValue;
import com.monindo.protocol.ethip.client.pccc.DataAddress;
import com.monindo.protocol.ethip.client.pccc.FileType;
import com.monindo.protocol.ethip.client.pccc.PcccClient;
import com.monindo.protocol.ethip.client.pccc.PcccException;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.kb.Kb;
import com.monindo.protocol.ethip.kb.MiniJson;
import com.monindo.protocol.ethip.kb.Requirement;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The PCCC client against a scripted device and against traffic recorded from a third-party simulator. */
class PcccClientTest {

    /** The originator of the recorded traffic. */
    private static final int VENDOR = 0xFFFF;
    private static final long SERIAL = 0x4549_5001L;
    /** Offset of the transaction number in a request and in a reply with a requestor id of 7 octets. */
    private static final int TRANSACTION = 9;

    private FakeDevice device;
    private EthipClient client;
    private PcccClient pccc;
    private final List<byte[]> requests = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws IOException {
        device = new FakeDevice();
        client = EthipClient.builder().originator(VENDOR, SERIAL)
                .limits(EthipClientTest.limits(Duration.ofSeconds(2))).build();
        client.connect();
        pccc = client.pccc(target());
    }

    @AfterEach
    void stop() throws IOException {
        client.close();
        device.close();
    }

    private EthipTarget target() {
        return new EthipTarget(device.address(), Route.none());
    }

    // ---- the scripted device

    /** Answers every Execute PCCC with what the function makes of the request data. */
    private void answer(UnaryOperator<byte[]> reply) {
        device.objects = (request, path) -> {
            assertThat(request.service()).isEqualTo(0x4B);
            assertThat(path).isEqualTo(CipPath.of(new ClassId(0x67), new InstanceId(1)));
            byte[] data = request.data().bytes();
            requests.add(data);
            return FakeDevice.reply(request.service(), 0, reply.apply(data));
        };
    }

    /** A reply of CMD 0x4F with the transaction of the request: the status, then more octets. */
    private static byte[] reply(byte[] request, int status, byte... rest) {
        return new Octets.Writer().u8(7).u16(0x1234).u32(0x5678).u8(0x4F).u8(status)
                .u8(request[TRANSACTION]).u8(request[TRANSACTION + 1]).bytes(rest).toBytes();
    }

    private void succeed(byte... data) {
        answer(request -> reply(request, 0, data));
    }

    /** The octets of the last request from the function code on. */
    private String sent() {
        byte[] last = requests.get(requests.size() - 1);
        return HexFormat.of().formatHex(last, TRANSACTION + 2, last.length);
    }

    private static byte[] hex(String text) {
        return HexFormat.of().parseHex(text.replace(" ", ""));
    }

    // ---- recorded traffic

    /** A request of the recorded traffic and its reply, as the data of the two Message Router messages. */
    private record Exchange(byte[] request, byte[] reply) {
    }

    /** The recorded request of a scenario with these octets from the function code on, whatever its reply. */
    private static byte[] request(String scenario, String function) {
        for (Map<String, Object> frame : frames(scenario)) {
            byte[] request = data(frame, "to-target");
            if (request != null && holds(request, function)) {
                return request;
            }
        }
        throw new AssertionError("no recorded request " + scenario + " " + function);
    }

    private static boolean holds(byte[] request, String function) {
        return request.length > TRANSACTION + 2
                && function.equals(HexFormat.of().formatHex(request, TRANSACTION + 2, request.length));
    }

    private static List<Map<String, Object>> frames(String scenario) {
        List<Map<String, Object>> frames = new ArrayList<>();
        for (Object o : Kb.array(Kb.object("regression/frame-vectors.json"), "vectors")) {
            var vector = MiniJson.object(o);
            if (scenario.equals(vector.get("scenario")) && "tcp".equals(vector.get("transport"))) {
                frames.add(vector);
            }
        }
        return frames;
    }

    /**
     * The exchange of a scenario whose request has these octets from the function code on. The frames are selected by
     * what they hold: their numbers change when the recorded set changes. A scenario can hold several recordings of
     * one request; they must all have the same reply.
     */
    private static Exchange recorded(String scenario, String function) {
        List<Map<String, Object>> frames = frames(scenario);
        Exchange found = null;
        for (int i = 0; i + 1 < frames.size(); i++) {
            byte[] request = data(frames.get(i), "to-target");
            if (request == null || !holds(request, function)) {
                continue;
            }
            byte[] reply = data(frames.get(i + 1), "from-target");
            assertThat(reply).as("reply to %s %s", scenario, function).isNotNull();
            assertThat(withTransaction(reply, request)).as("transaction of the reply").isEqualTo(reply);
            if (found != null) {
                assertThat(withTransaction(request, found.request())).isEqualTo(found.request());
                assertThat(withTransaction(reply, found.reply())).as("recordings differ").isEqualTo(found.reply());
            }
            found = new Exchange(request, reply);
        }
        assertThat(found).as("recorded request %s %s", scenario, function).isNotNull();
        return found;
    }

    /** The data of an unconnected Message Router message in this direction, or null for another frame. */
    private static byte[] data(Map<String, Object> vector, String direction) {
        Encapsulation frame = Encapsulation.decode(hex((String) vector.get("hex")));
        if (!direction.equals(vector.get("direction")) || frame.command() != Encapsulation.SEND_RR_DATA) {
            return null;
        }
        CipData message = Cpf.unconnectedData(Cpf.parseMessage(frame.data()));
        return "from-target".equals(direction)
                ? MessageRouter.parseReply(message).data().bytes()
                : MessageRouter.parseRequest(message).data().bytes();
    }

    private static byte[] withTransaction(byte[] message, byte[] from) {
        byte[] copy = message.clone();
        copy[TRANSACTION] = from[TRANSACTION];
        copy[TRANSACTION + 1] = from[TRANSACTION + 1];
        return copy;
    }

    /** Plays one recorded exchange: the request must be the recorded one, apart from the transaction number. */
    private void play(byte[] expected, byte[] recordedReply) {
        answer(request -> {
            assertThat(request).isEqualTo(withTransaction(expected, request));
            return withTransaction(recordedReply, request);
        });
    }

    /** Plays the recorded exchange with this request and returns it. */
    private Exchange play(String scenario, String function) {
        Exchange exchange = recorded(scenario, function);
        play(exchange.request(), exchange.reply());
        return exchange;
    }

    private static TagValue integers(CipType type, long... values) {
        return new TagValue(java.util.Arrays.stream(values)
                .mapToObj(v -> (CipValue) new CipValue.Integral(type, v)).toList());
    }

    @Test
    @Requirement({"REQ-PCCC-001", "REQ-PCCC-002", "REQ-PCCC-003", "SEC-DANGER-002"})
    void recordedIntegerAndFloatExchanges() throws Exception {
        play("PCCC-001", "aa0407890200d204fbff");
        get(pccc.write(DataAddress.parse("N7:2"), integers(CipType.INT, 1234, -5)));
        play("PCCC-001", "a20a07890000");
        assertThat(get(pccc.read(DataAddress.parse("N7:0"), 5))).isEqualTo(integers(CipType.INT, 0, 0, 1234, -5, 0));
        TagValue real = TagValue.of(new CipValue.Floating(CipType.REAL, 2.5));
        play("PCCC-002", "aa04088a000000002040");
        get(pccc.write(DataAddress.parse("F8:0"), real));
        play("PCCC-002", "a204088a0000");
        assertThat(get(pccc.read("F8:0"))).isEqualTo(real);
        assertThat(requests).hasSize(4);
    }

    @Test
    @Requirement({"REQ-PCCC-003", "REQ-PCCC-005"})
    void recordedStringExchanges() throws Exception {
        String hello = element(5, "65686c6c006f");
        // The recorded set has no reply to the string write: the recorded reply to the float write has the same form.
        play(request("PCCC-002", "aa54128d0000" + hello), recorded("PCCC-002", "aa04088a000000002040").reply());
        get(pccc.writeStrings(DataAddress.parse("ST18:0"), List.of("hello")));
        // The reply to the string read is not in the recorded set: the header of the recorded reply to the float read,
        // then 84 octets as the simulator returns them.
        byte[] request = request("PCCC-002", "a254128d0000");
        byte[] header = java.util.Arrays.copyOf(recorded("PCCC-002", "a204088a0000").reply(), TRANSACTION + 2);
        play(request, new Octets.Writer().bytes(header).bytes(hex(hello)).toBytes());
        assertThat(get(pccc.readStrings(DataAddress.parse("ST18:0"), 1))).containsExactly("hello");
    }

    @Test
    @Requirement({"REQ-PCCC-002", "REQ-PCCC-003"})
    void recordedErrors() throws Exception {
        play("PCCC-003", "a20607890900");
        assertThat(failure(pccc.read(DataAddress.parse("N7:9"), 3))).isInstanceOfSatisfying(PcccException.class, e -> {
            assertThat(e.status()).isEqualTo(0xF0);
            assertThat(e.extendedStatus()).isEqualTo(OptionalInt.of(0x07));
            assertThat(e).hasMessage("PCCC status 0xf0, extended status 0x7");
        });
        play("PCCC-003", "a20209890000");
        assertThat(failure(pccc.read("N9:0"))).isInstanceOfSatisfying(PcccException.class,
                e -> assertThat(e.extendedStatus()).isEqualTo(OptionalInt.of(0x06)));
        play("PCCC-003", "a20207890000");
        assertThat(get(pccc.read("N7:0"))).isEqualTo(integers(CipType.INT, 0));
    }

    @Test
    @Requirement({"REQ-PCCC-004", "REQ-PCCC-002", "SEC-DANGER-002"})
    void recordedPlc5Exchanges() throws Exception {
        play("PCCC-004", "00000002000607014d00feff");
        get(pccc.writePlc5Words(DataAddress.parse("N7:1"), integers(CipType.INT, 77, -2)));
        // The recorded read has no size octet. The client sends it: the number of octets to read, 8.
        Exchange read = recorded("PCCC-004", "0100000400060700");
        play(new Octets.Writer().bytes(read.request()).u8(8).toBytes(), read.reply());
        assertThat(get(pccc.readPlc5Words(DataAddress.parse("N7:0"), 4)))
                .isEqualTo(integers(CipType.INT, 0, 77, -2, 0));
    }

    @Test
    @Requirement({"REQ-PCCC-003", "REQ-PCCC-004"})
    void bitsLongsAndLargeAddressFields() throws Exception {
        succeed(hex("2080"));
        assertThat(get(pccc.read("B3:0/5"))).isEqualTo(TagValue.of(new CipValue.Bool(true)));
        assertThat(sent()).isEqualTo("a20203850000");
        assertThat(get(pccc.read("B3:0/15"))).isEqualTo(TagValue.of(new CipValue.Bool(true)));
        assertThat(get(pccc.read("N7:0/0"))).isEqualTo(TagValue.of(new CipValue.Bool(false)));
        assertThat(get(pccc.read("B3:0"))).isEqualTo(integers(CipType.UINT, 0x8020));
        succeed(hex("00000080"));
        assertThat(get(pccc.read("L19:3/31"))).isEqualTo(TagValue.of(new CipValue.Bool(true)));
        assertThat(get(pccc.read("L19:3"))).isEqualTo(integers(CipType.DINT, Integer.MIN_VALUE));
        assertThat(sent()).isEqualTo("a20413910300");
        succeed();
        get(pccc.write(new DataAddress(FileType.LONG, 254, 255, OptionalInt.empty()), integers(CipType.DINT, 1)));
        assertThat(sent()).isEqualTo("aa04" + "fe" + "91" + "ffff00" + "00" + "01000000");
        get(pccc.write(DataAddress.parse("B3:65535"), integers(CipType.UINT, 0xFFFF)));
        assertThat(sent()).isEqualTo("aa020385ffffff00ffff");
        get(pccc.writePlc5Words(DataAddress.parse("N300:255"), integers(CipType.UINT, 1)));
        assertThat(sent()).isEqualTo("00" + "0000" + "0100" + "06" + "ff2c01" + "ffff00" + "0100");
    }

    /**
     * One typed exchange recorded from the third-party simulator, from the function code on: the request must be the
     * recorded one, and the reply holds the recorded type/data parameter and data.
     */
    private <T> T typed(Supplier<CompletionStage<T>> call, String request, String reply) throws Exception {
        succeed(hex(reply));
        T result = get(call.get());
        assertThat(sent()).isEqualTo(request);
        return result;
    }

    private static TagValue reals(double... values) {
        return new TagValue(java.util.Arrays.stream(values)
                .mapToObj(v -> (CipValue) new CipValue.Floating(CipType.REAL, v)).toList());
    }

    @Test
    @Requirement({"REQ-PCCC-006", "REQ-PCCC-008", "SEC-DANGER-002"})
    void recordedTypedExchanges() throws Exception {
        DataAddress n70 = DataAddress.parse("N7:0");
        DataAddress n72 = DataAddress.parse("N7:2");
        DataAddress f80 = DataAddress.parse("F8:0");
        DataAddress f82 = DataAddress.parse("F8:2");
        // Writes use the element type, without an array.
        typed(() -> pccc.writePlc5Typed(n72, new CipValue.Integral(CipType.INT, 401)),
                "6700000100060702" + "429101", "");
        typed(() -> pccc.writePlc5Typed(DataAddress.parse("N7:3"), integers(CipType.INT, 501, 502)),
                "6700000200060703" + "42f501f601", "");
        typed(() -> pccc.writePlc5Typed(f82, reals(1.5)), "6700000100060802" + "94080000c03f", "");
        // Reads are answered with an array type, whose size counts the data only.
        assertThat(typed(() -> pccc.readPlc5Typed(n72), "68000001000607020100", "9209429101"))
                .isEqualTo(integers(CipType.INT, 401));
        assertThat(typed(() -> pccc.readPlc5Typed(n70, 3), "68000003000607000300", "960942640065006600"))
                .isEqualTo(integers(CipType.INT, 100, 101, 102));
        assertThat(typed(() -> pccc.readPlc5Typed(n70, 10), "6800000a000607000a00",
                "99091442" + "6400650066006700680069006a006b006c006d00"))
                .isEqualTo(integers(CipType.INT, 100, 101, 102, 103, 104, 105, 106, 107, 108, 109));
        assertThat(typed(() -> pccc.readPlc5Typed(f82), "68000001000608020100", "940994080000c03f"))
                .isEqualTo(reals(1.5));
        assertThat(typed(() -> pccc.readPlc5Typed(f80, 3), "68000003000608000300",
                "99090c9408" + "00002040000060c00000803e"))
                .isEqualTo(reals(2.5, -3.5, 0.25));
        assertThat(typed(() -> pccc.readPlc5Typed(DataAddress.parse("L19:0"), 2), "68000002000613000200",
                "99090844" + "70110100fbffffff"))
                .isEqualTo(integers(CipType.DINT, 70_000, -5));
    }

    @Test
    @Requirement("REQ-PCCC-008")
    void typedRepliesInEveryFormOfTheParameter() throws Exception {
        DataAddress n70 = DataAddress.parse("N7:0");
        TagValue two = integers(CipType.INT, -2, 7);
        // No array; the array size with and without the descriptor; extension octets for small values, with zero high
        // octets; an element descriptor with extension octets.
        for (String data : List.of("42 feff0700", "950942 feff0700", "940942 feff0700",
                "99 09 05 42 feff0700", "9a 09 0500 42 feff0700", "af 0900 04000000000000 42 feff0700",
                "99 09 07 99 04 02 feff0700", "92 04 feff0700")) {
            succeed(hex(data));
            assertThat(get(pccc.readPlc5Typed(n70, 2))).as(data).isEqualTo(two);
        }
        // SINT: the byte type of one octet. No simulator has shown it.
        TagValue bytes = integers(CipType.SINT, -2, 5);
        succeed();
        get(pccc.writePlc5Typed(n70, bytes));
        assertThat(sent()).isEqualTo("6700000200060700" + "31fe05");
        succeed(hex("930931fe05"));
        assertThat(get(pccc.readPlc5Typed(n70, 2))).isEqualTo(bytes);
    }

    @Test
    @Requirement({"SEC-INPUT-001", "REQ-PCCC-008"})
    void hostileTypedDataIsRefused() throws Exception {
        DataAddress n70 = DataAddress.parse("N7:0");
        List<String> hostile = List.of(
                // Nothing; no data; data for more or fewer elements than asked; half an element.
                "", "42", "42 0100", "42 010002000300", "42 0100020003",
                // Arrays: cut after each part; wrong sizes; wrong element count; an array of arrays; an empty array.
                "96", "9609", "960942", "94 09 42 0100", "96 09 42 01000200", "99 09 ff 42 01000200",
                "9a 09 ffff 42 01000200", "94 09 42 0100 0200 0300", "95 09 99 09 0400 0200",
                "90 09",
                // Types that are not supported: unknown id, sizes that no type has.
                "d2 0f 0100 0200", "94 09 21 01000200", "92 09 32 01000200", "94 09 41 01000200",
                "94 09 48 01000200", "94 09 40 01000200",
                // Unusable extension octets: none announced, missing, or a value above two octets.
                "80", "08", "9009", "8f 09", "9b 09 04 00 01 42 01000200", "b2 040001 01000200", "94", "4a 00");
        for (String data : hostile) {
            succeed(hex(data));
            assertThat(failure(pccc.readPlc5Typed(n70, 2))).as(data).isInstanceOf(MalformedMessageException.class);
        }
        // A typed write has no data in its reply.
        succeed(hex("00"));
        assertThat(failure(pccc.writePlc5Typed(n70, new CipValue.Integral(CipType.INT, 1))))
                .isInstanceOf(MalformedMessageException.class);
    }

    @Test
    @Requirement({"REQ-PCCC-006", "REQ-PCCC-008", "SEC-DANGER-002"})
    void recordedBitFileExchanges() throws Exception {
        DataAddress b30 = DataAddress.parse("B3:0");
        TagValue words = integers(CipType.UINT, 6, 7, 8);
        typed(() -> pccc.writePlc5Typed(b30, words), "67000003000603" + "0022060007000800", "");
        assertThat(typed(() -> pccc.readPlc5Typed(b30, 3), "68000003000603000300", "960922060007000800"))
                .isEqualTo(words);
        assertThat(typed(() -> pccc.readPlc5Typed(b30, 4), "68000004000603000400",
                "9909082201000080ffff3412"))
                .isEqualTo(integers(CipType.UINT, 1, 0x8000, 0xFFFF, 0x1234));
    }

    /** A string element as the recorded traffic holds it: the length, then 82 octets, zero after the given ones. */
    private static String element(int length, String octets) {
        return HexFormat.of().toHexDigits((byte) length) + "00" + octets + "00".repeat(82 - octets.length() / 2);
    }

    @Test
    @Requirement({"REQ-PCCC-009", "REQ-PCCC-005", "SEC-DANGER-002"})
    void recordedTypedStringExchanges() throws Exception {
        DataAddress st = DataAddress.parse("ST18:0");
        String plain = element(5, "6c706961006e");
        String two = element(3, "7774006f");
        typed(() -> pccc.writePlc5TypedStrings(st, List.of("plain", "two")),
                "67000002000612003954" + plain + two, "");
        assertThat(typed(() -> pccc.readPlc5TypedStrings(st, 2), "68000002000612000200",
                "9909a83954" + plain + two)).containsExactly("plain", "two");
        assertThat(typed(() -> pccc.readPlc5TypedStrings(st, 2), "68000002000612000200",
                "9909a83954" + element(5, "65686c6c006f") + element(2, "7978")))
                .containsExactly("hello", "xy");
        assertThat(typed(() -> pccc.readPlc5TypedStrings(st, 1), "68000001000612000100",
                "9909543954" + element(5, "424144430045"))).containsExactly("ABCDE");
        // No array, and an array size that counts the descriptor.
        for (String parameter : List.of("3954", "9909563954")) {
            succeed(hex(parameter + element(5, "424144430045")));
            assertThat(get(pccc.readPlc5TypedStrings(st, 1))).containsExactly("ABCDE");
        }
        // The SLC and the PLC-5 string methods put the same element on the wire.
        succeed();
        String longest = "\u00ff".repeat(82);
        get(pccc.writeStrings(st, List.of(longest)));
        String slc = sent().substring(sent().length() - 168);
        get(pccc.writePlc5TypedStrings(st, List.of(longest)));
        assertThat(sent()).endsWith("3954" + slc);
    }

    @Test
    @Requirement({"SEC-INPUT-001", "REQ-PCCC-009"})
    void hostileTypedStringsAreRefused() throws Exception {
        DataAddress st = DataAddress.parse("ST18:0");
        String good = element(1, "0041");
        for (String data : List.of("", "99", "3954", "9909543954",
                // Too short, too long and two elements for one; a length above 82 characters.
                "3954" + good.substring(2), "3954" + good + "00", "3954" + good + good, "3954" + element(83, ""),
                // Another type or element size; an array size that differs from the data.
                "3953" + good.substring(2), "4954" + good, "9909553954" + good,
                "9909029909 3954".replace(" ", "") + good)) {
            succeed(hex(data));
            assertThat(failure(pccc.readPlc5TypedStrings(st, 1))).as(data)
                    .isInstanceOf(MalformedMessageException.class);
        }
        // A number read does not take a string element.
        succeed(hex("9909543954" + good));
        assertThat(failure(pccc.readPlc5Typed(DataAddress.parse("N7:0"))))
                .isInstanceOf(MalformedMessageException.class);
        succeed(hex("00"));
        assertThat(failure(pccc.writePlc5TypedStrings(st, List.of("a"))))
                .isInstanceOf(MalformedMessageException.class);
    }

    @Test
    @Requirement("REQ-PCCC-006")
    void typedRefusalsAndTheLargestCounts() throws Exception {
        // EXT STS 0x07, as the simulator answers data that does not fit the file.
        answer(request -> reply(request, 0xF0, (byte) 0x07));
        assertThat(failure(pccc.writePlc5Typed(DataAddress.parse("N7:0"), reals(1.5))))
                .isInstanceOfSatisfying(PcccException.class,
                        e -> assertThat(e.extendedStatus()).isEqualTo(OptionalInt.of(0x07)));
        succeed();
        get(pccc.writePlc5Typed(DataAddress.parse("N7:0"), integers(CipType.INT, new long[117])));
        get(pccc.writePlc5Typed(DataAddress.parse("F8:0"), reals(new double[58])));
        // Long address fields leave less room.
        get(pccc.writePlc5Typed(DataAddress.parse("N300:300"), integers(CipType.INT, new long[115])));
        assertThat(requests).hasSize(4);
        succeed(new Octets.Writer().u8(0x99).u8(9).u8(234).u8(0x42).zeros(234).toBytes());
        assertThat(get(pccc.readPlc5Typed(DataAddress.parse("N7:0"), 117)).elements()).hasSize(117);
    }

    @Test
    @Requirement({"SEC-INPUT-001", "REQ-PCCC-002"})
    void hostileRepliesFailWithADecodeError() throws Exception {
        List<UnaryOperator<byte[]>> hostile = new ArrayList<>(List.of(
                request -> new byte[0],
                // One octet of data, as the simulator answers a command that it does not know.
                request -> new byte[] {7},
                request -> new byte[] {0},
                request -> new byte[] {(byte) 255, 1, 2},
                request -> java.util.Arrays.copyOf(reply(request, 0), 9),
                // Not a reply; another transaction; extended status missing.
                request -> change(reply(request, 0, hex("0100")), 7, 0x0F),
                request -> change(reply(request, 0, hex("0100")), TRANSACTION, request[TRANSACTION] + 1),
                request -> reply(request, 0xF0),
                // Too little and too much data.
                request -> reply(request, 0),
                request -> reply(request, 0, hex("01")),
                request -> reply(request, 0, hex("010000"))));
        for (UnaryOperator<byte[]> reply : hostile) {
            answer(reply);
            assertThat(failure(pccc.read("N7:0"))).isInstanceOf(MalformedMessageException.class);
        }
        succeed(hex("00"));
        assertThat(failure(pccc.write(DataAddress.parse("N7:0"), integers(CipType.INT, 1))))
                .isInstanceOf(MalformedMessageException.class);
        assertThat(failure(pccc.readPlc5Words(DataAddress.parse("N7:0"), 1)))
                .isInstanceOf(MalformedMessageException.class);
        byte[] longString = new byte[84];
        longString[0] = 83;
        succeed(longString);
        assertThat(failure(pccc.readStrings(DataAddress.parse("ST9:0"), 1)))
                .isInstanceOf(MalformedMessageException.class);
        assertThat(failure(pccc.readStrings(DataAddress.parse("ST9:0"), 2)))
                .isInstanceOf(MalformedMessageException.class);
    }

    private static byte[] change(byte[] octets, int at, int value) {
        octets[at] = (byte) value;
        return octets;
    }

    @Test
    @Requirement("REQ-PCCC-002")
    void statusesAndRequestorIds() throws Exception {
        // A status without an extended status.
        answer(request -> reply(request, 0x10));
        assertThat(failure(pccc.read("N7:0"))).isInstanceOfSatisfying(PcccException.class, e -> {
            assertThat(e.status()).isEqualTo(0x10);
            assertThat(e.extendedStatus()).isEmpty();
            assertThat(e).hasMessage("PCCC status 0x10");
        });
        // The requestor id can have another length and content than the one sent.
        answer(request -> new Octets.Writer().u8(1).u8(0x4F).u8(0).u8(request[TRANSACTION])
                .u8(request[TRANSACTION + 1]).u16(9).toBytes());
        assertThat(get(pccc.read("N7:0"))).isEqualTo(integers(CipType.INT, 9));
        // The device refuses the CIP service.
        device.objects = (request, path) -> FakeDevice.reply(request.service(), 8, new byte[0]);
        assertThat(failure(pccc.read("N7:0"))).isInstanceOf(CipException.class);
    }

    @Test
    @Requirement({"REQ-PCCC-001", "SEC-DANGER-002"})
    void everyRequestHasItsOwnTransactionAndOnlyWritesWrite() throws Exception {
        answer(request -> reply(request, 0, request[TRANSACTION + 2] == (byte) 0x68
                ? hex("920942 0100") : hex("0100")));
        get(pccc.read("N7:0"));
        get(pccc.read("B3:0/1"));
        get(pccc.readPlc5Words(DataAddress.parse("N7:0"), 1));
        get(pccc.readPlc5Typed(DataAddress.parse("N7:0")));
        assertThat(requests).extracting(r -> r[TRANSACTION + 2] & 0xFF).containsExactly(0xA2, 0xA2, 0x01, 0x68);
        assertThat(requests).extracting(r -> r[TRANSACTION] & 0xFF).containsExactly(1, 2, 3, 4);
        // The requestor id: 7, the vendor id and the serial number, then CMD and STS.
        assertThat(requests.get(0)).startsWith(hex("07 ffff 01504945 0f 00"));
        assertThat(client.pccc(target())).isSameAs(pccc);
    }

    @Test
    @Requirement("SEC-DANGER-002")
    void aWriteThatGetsNoReplyIsNotSentAgain() throws Exception {
        succeed();
        device.tamper = m -> m.command() == Encapsulation.SEND_RR_DATA ? null : m;
        EthipClient retrying = EthipClient.builder().originator(VENDOR, SERIAL).retries(3)
                .limits(EthipClientTest.limits(Duration.ofMillis(200))).build();
        try (retrying) {
            retrying.connect();
            CompletionStage<Void> write = retrying.pccc(target())
                    .write(DataAddress.parse("N7:0"), integers(CipType.INT, 1));
            assertThat(failure(write)).isInstanceOf(com.monindo.protocol.ethip.EthipTimeoutException.class);
        }
        assertThat(requests).hasSize(1);
    }

    @Test
    void overAConnection() throws Exception {
        succeed(hex("0100"));
        CipConnection connection = get(client.openConnection(
                new EthipTarget(device.address(), Route.backplane(0)), ConnectionOptions.defaults()));
        assertThat(get(client.pccc(connection).read("N7:0"))).isEqualTo(integers(CipType.INT, 1));
    }

    @Test
    @Requirement("SEC-INPUT-001")
    void argumentsAndBoundsAreCheckedBeforeAnythingIsSent() {
        DataAddress n7 = DataAddress.parse("N7:0");
        DataAddress st = DataAddress.parse("ST9:0");
        DataAddress bit = DataAddress.parse("B3:0/5");
        TagValue one = integers(CipType.INT, 1);
        List<Runnable> refused = List.of(
                () -> pccc.read(n7, 0),
                () -> pccc.read(n7, 123),
                () -> pccc.read(bit, 2),
                () -> pccc.read("ST9:0"),
                () -> pccc.write(st, one),
                () -> pccc.write(bit, integers(CipType.UINT, 1)),
                () -> pccc.write(n7, integers(CipType.DINT, 1)),
                () -> pccc.write(n7, integers(CipType.INT, IntStream.range(0, 120).asLongStream().toArray())),
                () -> pccc.readStrings(n7, 1),
                () -> pccc.readStrings(st, 3),
                () -> pccc.writeStrings(st, List.of()),
                () -> pccc.writeStrings(st, List.of("a", "b", "c")),
                () -> pccc.writeStrings(st, List.of("x".repeat(83))),
                () -> pccc.writeStrings(st, List.of("Ā")),
                () -> pccc.readPlc5Words(n7, 123),
                () -> pccc.readPlc5Words(bit, 1),
                () -> pccc.writePlc5Words(n7, integers(CipType.DINT, 1)),
                () -> pccc.writePlc5Words(n7, integers(CipType.INT, IntStream.range(0, 120).asLongStream().toArray())),
                () -> pccc.writePlc5Words(bit, one),
                () -> pccc.readPlc5Typed(bit),
                () -> pccc.writePlc5Typed(n7, new CipValue.Bool(true)),
                () -> pccc.writePlc5Typed(n7, new CipValue.Integral(CipType.UINT, 1)),
                () -> pccc.writePlc5Typed(bit, one),
                () -> pccc.readPlc5Typed(st),
                () -> pccc.readPlc5TypedStrings(n7, 1),
                () -> pccc.readPlc5TypedStrings(st, 0),
                () -> pccc.readPlc5TypedStrings(st, 3),
                () -> pccc.writePlc5TypedStrings(n7, List.of("a")),
                () -> pccc.writePlc5TypedStrings(st, List.of()),
                () -> pccc.writePlc5TypedStrings(st, List.of("a", "b", "c")),
                () -> pccc.writePlc5TypedStrings(st, List.of("x".repeat(83))),
                () -> pccc.writePlc5TypedStrings(st, List.of("\u0100")),
                () -> pccc.writePlc5Typed(DataAddress.parse("B3:0"), integers(CipType.UINT, new long[118])),
                () -> pccc.readPlc5Typed(n7, 0),
                () -> pccc.readPlc5Typed(n7, -1),
                () -> pccc.readPlc5Typed(n7, 118),
                () -> pccc.readPlc5Typed(DataAddress.parse("F8:0"), 59),
                () -> pccc.readPlc5Typed(DataAddress.parse("N300:300"), 116),
                () -> pccc.writePlc5Typed(n7, integers(CipType.INT, new long[118])),
                () -> pccc.writePlc5Typed(DataAddress.parse("F8:0"), integers(CipType.DINT, new long[59])));
        for (int i = 0; i < refused.size(); i++) {
            Runnable call = refused.get(i);
            assertThatThrownBy(call::run).as("call " + i).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(device.received).isEmpty();
    }

    @Test
    void theClientNeedsAnOriginatorAndItsBounds() {
        try (EthipClient anonymous = EthipClient.builder().build()) {
            anonymous.connect();
            assertThatThrownBy(() -> anonymous.pccc(target()))
                    .isInstanceOf(IllegalStateException.class);
        }
        MessageChannel channel = client.channel(target());
        ClientLimits d = ClientLimits.defaults();
        ClientLimits small = new ClientLimits(1, 1, d.requestTimeout(), 8, 1, 1, 1);
        assertThatThrownBy(() -> new PcccClient(channel, small, VENDOR, SERIAL).read(DataAddress.parse("N7:0"), 5))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PcccClient(channel, d, -1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PcccClient(channel, d, 0, 0x1_0000_0000L))
                .isInstanceOf(IllegalArgumentException.class);
        for (int i = 2; i <= EthipClient.MAX_TARGETS; i++) {
            client.pccc(EthipTarget.of("127.0.0." + i));
        }
        assertThatThrownBy(() -> client.pccc(EthipTarget.of("127.0.1.1")))
                .isInstanceOf(com.monindo.protocol.ethip.OverloadException.class);
    }

    @Test
    void addressesAreParsedAndPrinted() {
        for (String text : List.of("N7:0", "F8:1", "B3:0/5", "ST9:0", "L19:65535/31")) {
            assertThat(DataAddress.parse(text)).hasToString(text);
        }
        assertThat(FileType.STRING.dataType()).isEmpty();
        assertThat(FileType.FLOAT.dataType()).contains(CipType.REAL);
        for (String text : List.of("", "N7", "n7:0", "T4:0", "N7:0/16", "F8:0/1", "ST9:0/1", "N7:65536", "N65536:0",
                "N7:0.1", "N:0")) {
            assertThatThrownBy(() -> DataAddress.parse(text)).as(text).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
