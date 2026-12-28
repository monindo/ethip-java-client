package com.monindo.protocol.ethip.client;

import static com.monindo.protocol.ethip.client.EthipClientTest.failure;
import static com.monindo.protocol.ethip.client.EthipClientTest.get;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipException;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipStatus;
import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.CipValue;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.OverloadException;
import com.monindo.protocol.ethip.Route;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.TagValue;
import com.monindo.protocol.ethip.client.logix.LogixClient;
import com.monindo.protocol.ethip.client.logix.ProgramTag;
import com.monindo.protocol.ethip.client.logix.StructureTags;
import com.monindo.protocol.ethip.client.logix.SymbolInstance;
import com.monindo.protocol.ethip.client.logix.TagInfo;
import com.monindo.protocol.ethip.client.logix.Template;
import com.monindo.protocol.ethip.codec.EPath;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.codec.TagCodec;
import com.monindo.protocol.ethip.kb.Requirement;
import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The tag client against scripted tag objects. */
class LogixClientTest {

    private static final int FRAGMENT = 200;

    private FakeDevice device;
    private EthipClient client;
    private LogixClient logix;
    /** The octets of the one array tag, type DINT unless a test changes it. */
    private byte[] memory = new byte[1_200];
    private final Octets.Writer lastWrite = new Octets.Writer();
    private int writes;
    private byte[] token = {1};

    @BeforeEach
    void start() throws IOException {
        device = new FakeDevice();
        client = EthipClientTest.client(EthipClientTest.limits(Duration.ofSeconds(2)), 0);
        logix = client.logix(new EthipTarget(device.address(), Route.backplane(0)));
        for (int i = 0; i < 300; i++) {
            byte[] v = new Octets.Writer().u32(7 * i - 1_000).toBytes();
            System.arraycopy(v, 0, memory, 4 * i, 4);
        }
    }

    @AfterEach
    void stop() throws IOException {
        client.close();
        device.close();
    }

    private void tags() {
        device.objects = (request, path) -> answer(request, path);
    }

    private MessageRouter.Reply answer(MessageRouter.Request request, CipPath path) {
        int service = request.service();
        Octets.Reader r = Octets.Reader.of(request.data());
        if (path.segments().get(0) instanceof CipPath.Symbol s && s.name().equals("Missing")) {
            return FakeDevice.reply(service, 5, new byte[0]);
        }
        if (service == TagCodec.READ_FRAGMENTED || service == TagCodec.READ) {
            int count = r.u16();
            int offset = service == TagCodec.READ_FRAGMENTED ? (int) r.u32() : 0;
            int end = Math.min(count * 4, offset + FRAGMENT);
            Octets.Writer w = new Octets.Writer().u16(0xC4).bytes(Arrays.copyOfRange(memory, offset, end));
            return FakeDevice.reply(service, end < count * 4 ? 6 : 0, w.toBytes());
        }
        if (service == TagCodec.WRITE || service == TagCodec.WRITE_FRAGMENTED) {
            writes++;
            int type = r.u16();
            if (type != 0xC4 && type != 0x02A0) {
                return new MessageRouter.Reply(service, CipStatus.of(0xFF, 0x2107), CipData.empty());
            }
            if (type == 0x02A0) {
                r.u16();
            }
            r.u16();
            if (service == TagCodec.WRITE_FRAGMENTED) {
                r.u32();
            }
            lastWrite.data(r.rest());
        }
        if (service == TagCodec.READ_MODIFY_WRITE) {
            lastWrite.data(r.rest());
        }
        return FakeDevice.reply(service, 0, new byte[0]);
    }

    @Test
    @Requirement({"REQ-LGX-008", "REQ-LGX-001", "REQ-LGX-007"})
    void largeArraysArriveInFragments() throws Exception {
        tags();
        TagValue all = get(logix.readTag(new TagName("Samples"), 300));
        assertThat(all.elements()).hasSize(300);
        assertThat(all.elements().get(299)).isEqualTo(new CipValue.Integral(CipType.DINT, 1_093));
        assertThat(get(logix.readTag("Samples")).elements()).containsExactly(
                new CipValue.Integral(CipType.DINT, -1_000));
        assertThat(failure(logix.readTag("Missing"))).isInstanceOf(CipException.class);
        assertThatThrownBy(() -> logix.readTag(new TagName("a"), 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement({"SEC-DANGER-002", "REQ-LGX-004", "REQ-LGX-005", "REQ-LGX-010"})
    void onlyWriteMethodsWrite() throws Exception {
        tags();
        get(logix.readTag("Samples"));
        assertThat(writes).isZero();
        get(logix.writeTag(new TagName("Flags"), TagValue.of(CipType.DINT, 7)));
        assertThat(lastWrite.toBytes()).containsExactly(7, 0, 0, 0);
        assertThat(failure(logix.writeTag(new TagName("Flags"), TagValue.of(CipType.INT, 1))))
                .isInstanceOfSatisfying(CipException.class,
                        e -> assertThat(e.status()).isEqualTo(CipStatus.of(0xFF, 0x2107)));
        get(logix.readModifyWrite(new TagName("Flags"), CipType.DINT, 1, 0xFFFF_FFFFL));
    }

    @Test
    @Requirement("REQ-LGX-021")
    void aBoolReadsWithItsBitNumberInTheTypeField() throws Exception {
        // Bit 3 of its octet: the type field is 0x03C1. A set bit reads 0xFF or 1.
        byte[] octet = {(byte) 0xFF};
        device.objects = (request, path) -> FakeDevice.reply(request.service(), 0,
                new Octets.Writer().u16(0x03C1).bytes(octet).toBytes());
        TagName running = new TagName("Pump.Running");
        TagValue set = TagValue.of(new CipValue.Bool(true));
        assertThat(get(logix.readTag(running, 1))).isEqualTo(set);
        octet[0] = 1;
        assertThat(get(logix.readTag(running, 1))).isEqualTo(set);
        assertThat(get(logix.readTags(List.of(running))).get(0).value()).contains(set);
        octet[0] = 0;
        assertThat(get(logix.readTag(running, 1))).isEqualTo(TagValue.of(new CipValue.Bool(false)));
    }

    @Test
    @Requirement("REQ-LGX-009")
    void largeWritesGoInFragments() throws Exception {
        tags();
        TagValue many = new TagValue(IntStream.range(0, 300)
                .mapToObj(i -> (CipValue) new CipValue.Integral(CipType.DINT, i)).toList());
        get(logix.writeTag(new TagName("Samples"), many));
        assertThat(writes).isGreaterThan(2);
        assertThat(lastWrite.toData()).isEqualTo(TagCodec.encodeValues(many));
        writes = 0;
        get(logix.writeStructures(new TagName("Pumps"), new CipValue.Structure(1, CipData.of(new byte[1_000])), 10));
        assertThat(writes).isGreaterThan(1);
        get(logix.writeTag(new TagName("Pump"), TagValue.of(new CipValue.Structure(1, CipData.of(new byte[8])))));
    }

    @Test
    @Requirement("REQ-LGX-022")
    void groupedReads() throws Exception {
        tags();
        var names = IntStream.range(0, 45).mapToObj(i -> new TagName(i == 3 ? "Missing" : "T" + i)).toList();
        var results = get(logix.readTags(names));
        assertThat(results).hasSize(45);
        assertThat(results.get(3).value()).isEmpty();
        assertThat(results.get(3).status().general()).isEqualTo(5);
        assertThat(results.get(44).value()).isPresent();
        assertThat(get(logix.readTags(List.of()))).isEmpty();
    }

    @Test
    @Requirement("REQ-LGX-024")
    void tagsAreAddressedBySymbolInstance() throws Exception {
        List<CipPath> paths = new CopyOnWriteArrayList<>();
        device.objects = (request, path) -> {
            paths.add(path);
            return answer(request, path);
        };
        CipPath.Segment symbolClass = new CipPath.Logical(CipPath.LogicalType.CLASS, 0x6B);
        SymbolInstance samples = SymbolInstance.of(0x1234);
        assertThat(get(logix.readTag(samples, 300)).elements()).hasSize(300);
        assertThat(paths).hasSizeGreaterThan(1).containsOnly(new CipPath(List.of(symbolClass,
                new CipPath.Logical(CipPath.LogicalType.INSTANCE, 0x1234))));
        // 20 6B 25 00 and the instance.
        assertThat(EPath.encode(paths.get(0))).containsExactly(0x20, 0x6B, 0x25, 0, 0x34, 0x12);

        paths.clear();
        get(logix.writeTag(SymbolInstance.of(7).element(2).member("Speed"), TagValue.of(CipType.DINT, 9)));
        assertThat(lastWrite.toBytes()).containsExactly(9, 0, 0, 0);
        assertThat(paths.get(0).segments()).containsExactly(symbolClass,
                new CipPath.Logical(CipPath.LogicalType.INSTANCE, 7),
                new CipPath.Logical(CipPath.LogicalType.MEMBER, 2), new CipPath.Symbol("Speed"));

        writes = 0;
        paths.clear();
        TagValue many = new TagValue(IntStream.range(0, 300)
                .mapToObj(i -> (CipValue) new CipValue.Integral(CipType.DINT, i)).toList());
        get(logix.writeTag(samples, many));
        assertThat(writes).isGreaterThan(2);
        get(logix.writeStructures(samples, new CipValue.Structure(1, CipData.of(new byte[1_000])), 10));
        assertThat(paths).allSatisfy(p -> assertThat(p.segments()).isEqualTo(samples.segments()));
    }

    @Test
    @Requirement("REQ-LGX-024")
    void symbolInstanceAddressesAreChecked() {
        assertThatThrownBy(() -> SymbolInstance.of(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SymbolInstance.of(0x1_0000)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SymbolInstance.of(1).member("a.b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SymbolInstance.of(1).member("a[1]")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SymbolInstance.of(1).element(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SymbolInstance(1,
                List.of(new CipPath.Logical(CipPath.LogicalType.CLASS, 1))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Octets.Writer symbol(Octets.Writer w, long instance, String name, int type) {
        return w.u32(instance).u16(name.length()).latin1(name).u16(type);
    }

    @Test
    @Requirement({"REQ-LGX-013", "REQ-LGX-020", "REQ-LGX-014"})
    void theTagListIsPagedAndFiltered() throws Exception {
        device.objects = (request, path) -> {
            long start = ((CipPath.Logical) path.segments().get(1)).value();
            Octets.Writer w = new Octets.Writer();
            if (start == 0) {
                symbol(w, 1, "Counter", 0x00C4);
                symbol(w, 2, "Program:Main", 0x1068);
                symbol(w, 3, "__hidden", 0x00C4);
                symbol(w, 4, "Module", 0x9005);
                return FakeDevice.reply(request.service(), 6, w.toBytes());
            }
            symbol(w, 9, "Pumps", 0xA2F0);
            return FakeDevice.reply(request.service(), 0, w.toBytes());
        };
        List<TagInfo> tags = get(logix.listTags());
        assertThat(tags).extracting(TagInfo::name).containsExactly("Counter", "Pumps");
        assertThat(tags.get(0).type()).contains(CipType.DINT);
        assertThat(tags.get(0).templateId()).isEmpty();
        assertThat(tags.get(1).templateId()).contains(0x2F0);
        assertThat(tags.get(1).dimensions()).isOne();
        assertThat(tags.get(1).type()).isEmpty();
    }

    @Test
    @Requirement({"REQ-LGX-026", "REQ-LGX-013"})
    void theProgramsComeFromTheControllerList() throws Exception {
        device.objects = (request, path) -> {
            Octets.Writer w = new Octets.Writer();
            if (((CipPath.Logical) path.segments().get(1)).value() == 0) {
                symbol(w, 1, "Counter", 0x00C4);
                symbol(w, 2, "Program:Main", 0x1068);
                return FakeDevice.reply(request.service(), 6, w.toBytes());
            }
            symbol(w, 5, "Program:Bad.Name", 0x1068);
            symbol(w, 6, "Program:", 0x1068);
            symbol(w, 7, "Program:Fill_2", 0x1068);
            return FakeDevice.reply(request.service(), 0, w.toBytes());
        };
        assertThat(get(logix.listPrograms())).containsExactly("Main", "Fill_2");
    }

    @Test
    @Requirement("REQ-LGX-026")
    void theTagsOfAProgramArePagedUnderItsName() throws Exception {
        List<CipPath> asked = new ArrayList<>();
        device.objects = (request, path) -> {
            asked.add(path);
            Octets.Writer w = new Octets.Writer();
            if (((CipPath.Logical) path.segments().get(2)).value() == 0) {
                symbol(w, 1, "Count", 0x00C4);
                symbol(w, 2, "__hidden", 0x00C4);
                symbol(w, 3, "Other.Tag", 0x00C4);
                symbol(w, 4, "Speeds[0]", 0x00C4);
                symbol(w, 5, "Program:Other", 0x00C4);
                return FakeDevice.reply(request.service(), 6, w.toBytes());
            }
            symbol(w, 6, "Delay", 0x8F83);
            symbol(w, 7, "Pumps", 0xA2F0);
            return FakeDevice.reply(request.service(), 0, w.toBytes());
        };

        List<ProgramTag> tags = get(logix.listProgramTags("Main"));

        assertThat(tags).extracting(ProgramTag::name).containsExactly("Count", "Pumps");
        assertThat(tags.get(0).tagName()).isEqualTo(new TagName("Program:Main.Count"));
        assertThat(tags.get(0).type()).contains(CipType.DINT);
        assertThat(tags.get(1).templateId()).contains(0x2F0);
        assertThat(tags.get(1).dimensions()).isOne();
        assertThat(tags.get(1).isStructure()).isTrue();
        assertThat(asked).hasSize(2);
        assertThat(asked.get(1).segments()).containsExactly(new CipPath.Symbol("Program:Main"),
                new CipPath.Logical(CipPath.LogicalType.CLASS, 0x6B),
                new CipPath.Logical(CipPath.LogicalType.INSTANCE, 6));
        assertThat(get(logix.listProgramTags("Main", StructureTags.ALL))).extracting(ProgramTag::name)
                .containsExactly("Count", "Delay", "Pumps");
    }

    @Test
    @Requirement("REQ-LGX-026")
    void aNameThatIsNotOneProgramIsRefusedBeforeItIsSent() {
        device.objects = (request, path) -> {
            throw new AssertionError("no request expected");
        };
        for (String program : new String[] {"", "Main.Count", "Main[0]", "Program:Main", "Ma in"}) {
            assertThatThrownBy(() -> logix.listProgramTags(program)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ProgramTag(program, "Count", 0x00C4))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new ProgramTag("Main", "Count.Low", 0x00C4))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theCallerChoosesTheStructureTags() throws Exception {
        device.objects = (request, path) -> {
            Octets.Writer w = new Octets.Writer();
            symbol(w, 1, "Message", 0x8FCE);
            symbol(w, 2, "Names", 0xAFCE);
            symbol(w, 3, "Delay", 0x8F83);
            symbol(w, 4, "Pump", 0x8101);
            symbol(w, 5, "Speed", 0x00C4);
            symbol(w, 6, "System", 0x9FCE);
            symbol(w, 7, "Local:1:I", 0x8FCE);
            symbol(w, 8, "__hidden", 0x8FCE);
            symbol(w, 9, "Empty", 0x8000);
            return FakeDevice.reply(request.service(), 0, w.toBytes());
        };
        assertThat(get(logix.listTags())).extracting(TagInfo::name).containsExactly("Pump", "Speed");
        assertThat(get(logix.listTags(StructureTags.USER_DEFINED))).extracting(TagInfo::name)
                .containsExactly("Pump", "Speed");
        assertThat(get(logix.listTags(StructureTags.ALL))).extracting(TagInfo::name)
                .containsExactly("Message", "Names", "Delay", "Pump", "Speed");
    }

    @Test
    @Requirement("SEC-RES-001")
    void aHostileTagListEnds() throws Exception {
        // The same page again and again.
        device.objects = (request, path) -> FakeDevice.reply(request.service(), 6,
                symbol(new Octets.Writer(), 1, "A", 0xC4).toBytes());
        assertThat(failure(logix.listTags())).isInstanceOf(MalformedMessageException.class);
        device.objects = (request, path) -> FakeDevice.reply(request.service(), 6, new byte[0]);
        assertThat(failure(logix.listTags())).isInstanceOf(MalformedMessageException.class);
        device.objects = (request, path) -> {
            long start = ((CipPath.Logical) path.segments().get(1)).value();
            Octets.Writer w = new Octets.Writer();
            for (int i = 0; i < 20; i++) {
                symbol(w, start + i, "T" + (start + i), 0xC4);
            }
            return FakeDevice.reply(request.service(), 6, w.toBytes());
        };
        assertThat(failure(logix.listTags())).isInstanceOf(OverloadException.class);
        // Endless fragments of a read.
        device.objects = (request, path) -> FakeDevice.reply(request.service(), 6,
                new Octets.Writer().u16(0xC4).zeros(400).toBytes());
        assertThat(failure(logix.readTag("Samples"))).isInstanceOf(MalformedMessageException.class);
        device.objects = (request, path) -> FakeDevice.reply(request.service(), 6,
                new Octets.Writer().u16(0xC4).toBytes());
        assertThat(failure(logix.readTag("Samples"))).isInstanceOf(MalformedMessageException.class);
        device.objects = (request, path) -> FakeDevice.reply(request.service(),
                request.service() == TagCodec.READ ? 6 : 0,
                new Octets.Writer().u16(request.service() == TagCodec.READ ? 0xC4 : 0xC3).zeros(4).toBytes());
        assertThat(failure(logix.readTag("Samples"))).isInstanceOf(MalformedMessageException.class);
    }

    @Test
    @Requirement("SEC-INPUT-002")
    void aTagListThatReachesTheLastInstanceEnds() throws Exception {
        // No instance follows 0xFFFFFFFF, so the device cannot ask for one more page.
        device.objects = (request, path) -> FakeDevice.reply(request.service(), 6,
                symbol(new Octets.Writer(), 0xFFFF_FFFFL, "A", 0xC4).toBytes());
        assertThat(failure(logix.listTags())).isInstanceOf(MalformedMessageException.class);
    }

    private static byte[] definition() {
        Octets.Writer w = new Octets.Writer().u16(0).u16(0xC4).u32(0).u16(3).u16(0xC1).u32(4);
        return w.latin1("Motor;n").u8(0).latin1("Speed").u8(0).latin1("Running").u8(0).zeros(2).toBytes();
    }

    @Requirement("REQ-LGX-015")
    private void templates(long words) {
        byte[] definition = definition();
        device.objects = (request, path) -> {
            if (request.service() == 0x03 && ((CipPath.Logical) path.segments().get(0)).value() == 0x6C) {
                Octets.Writer w = new Octets.Writer().u16(4).u16(1).u16(0).u16(0x1234).u16(2).u16(0).u16(2)
                        .u16(4).u16(0).u32(words).u16(5).u16(0).u32(8);
                return FakeDevice.reply(request.service(), 0, w.toBytes());
            }
            if (request.service() == 0x03) {
                return FakeDevice.reply(request.service(), 0, token);
            }
            Octets.Reader r = Octets.Reader.of(request.data());
            int offset = (int) r.u32();
            int wanted = r.u16();
            int end = Math.min(definition.length, offset + Math.min(wanted, 16));
            boolean more = end - offset < wanted && end < definition.length;
            return FakeDevice.reply(request.service(), more ? 6 : 0, Arrays.copyOfRange(definition, offset, end));
        };
    }

    @Test
    @Requirement({"REQ-LGX-016", "REQ-LGX-023"})
    void templatesAreReadCachedAndDropped() throws Exception {
        templates((definition().length + 23 + 3) / 4);
        Template t = get(logix.readTemplate(0x2F0));
        assertThat(t.name()).isEqualTo("Motor");
        assertThat(t.handle()).isEqualTo(0x1234);
        assertThat(t.structureSize()).isEqualTo(8);
        assertThat(t.members()).extracting(m -> m.name()).containsExactly("Speed", "Running");
        CipData first = get(logix.changeToken());
        device.received.clear();
        get(logix.readTemplate(0x2F0));
        assertThat(device.received).isEmpty();
        token = new byte[] {2};
        assertThat(get(logix.changeToken())).isNotEqualTo(first);
        device.received.clear();
        get(logix.readTemplate(0x2F0));
        assertThat(device.received).isNotEmpty();
        for (int id = 1; id <= 6; id++) {
            get(logix.readTemplate(id));
        }
        assertThatThrownBy(() -> logix.readTemplate(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement({"REQ-ROB-006", "SEC-INPUT-001"})
    void hostileTemplatesAreRefused() throws Exception {
        templates(1_000_000);
        assertThat(failure(logix.readTemplate(1))).isInstanceOf(MalformedMessageException.class);
        templates(2);
        assertThat(failure(logix.readTemplate(1))).isInstanceOf(MalformedMessageException.class);
        device.objects = (request, path) -> FakeDevice.reply(request.service(), 0, new byte[] {1, 0});
        assertThat(failure(logix.readTemplate(1))).isInstanceOf(MalformedMessageException.class);
        device.objects = (request, path) -> FakeDevice.reply(request.service(), 0,
                new Octets.Writer().u16(4).u16(9).u16(0).toBytes());
        assertThat(failure(logix.readTemplate(1))).isInstanceOf(MalformedMessageException.class);
    }

    @Test
    @Requirement("REQ-LGX-012")
    void overAConnection() throws Exception {
        tags();
        CipConnection c = get(client.openConnection(new EthipTarget(device.address(), Route.backplane(1)),
                ConnectionOptions.defaults().withSize(4_000)));
        assertThat(get(client.logix(c).readTag(new TagName("Samples"), 10)).elements()).hasSize(10);
    }

    @Test
    @Requirement({"REQ-LGX-002", "REQ-LGX-003", "REQ-LGX-025"})
    void symbolicPathsAndStructureReads() throws Exception {
        java.util.List<CipPath> paths = new java.util.concurrent.CopyOnWriteArrayList<>();
        device.objects = (request, path) -> {
            paths.add(path);
            return FakeDevice.reply(request.service(), 0, new byte[] {(byte) 0xA0, 2, (byte) 0xCE, 0x0F, 1, 2, 3, 4});
        };
        TagValue value = get(logix.readTag("Program:Main.Pump[2].Label"));
        assertThat(paths.get(0).segments()).containsExactly(new CipPath.Symbol("Program:Main"),
                new CipPath.Symbol("Pump"), new CipPath.Logical(CipPath.LogicalType.MEMBER, 2),
                new CipPath.Symbol("Label"));
        assertThat(value.elements().get(0)).isEqualTo(
                new CipValue.Structure(0x0FCE, com.monindo.protocol.ethip.CipData.of(new byte[] {1, 2, 3, 4})));
    }

    @Test
    @Requirement("REQ-LGX-022")
    void aPacketWhoseAnswerIsTooLargeIsSplit() throws Exception {
        var names = IntStream.range(0, 20).mapToObj(i -> new TagName("T" + i)).toList();
        // The device refuses the whole packet as soon as it asks for more than three tags.
        device.tamper = m -> {
            if (m.command() != com.monindo.protocol.ethip.codec.Encapsulation.SEND_RR_DATA) {
                return m;
            }
            var reply = MessageRouter.parseReply(com.monindo.protocol.ethip.codec.Cpf.unconnectedData(
                    com.monindo.protocol.ethip.codec.Cpf.parseMessage(m.data())));
            if (reply.service() != 0x0A || reply.data().unsigned(0, 2) <= 3) {
                return m;
            }
            return m.reply(m.session(), 0, com.monindo.protocol.ethip.codec.Cpf.unconnected(0,
                    MessageRouter.reply(FakeDevice.reply(0x0A, 0x11, new byte[0]))));
        };
        tags();
        assertThat(get(logix.readTags(names))).extracting(r -> r.name().value() + r.value().isPresent())
                .containsExactlyElementsOf(names.stream().map(n -> n.value() + true).toList());
    }

    @Test
    @Requirement("REQ-LGX-022")
    void aTagThatHasNoRoomInItsPacketIsReadAlone() throws Exception {
        tags();
        var answers = device.objects;
        var seen = new java.util.concurrent.atomic.AtomicInteger();
        device.objects = (request, path) -> {
            String tag = path.segments().get(0) instanceof CipPath.Symbol s ? s.name() : "";
            boolean refused = tag.equals("Never") || tag.equals("T1") && seen.getAndIncrement() == 0;
            return refused ? FakeDevice.reply(request.service(), 0x11, new byte[0])
                    : answers.apply(request, path);
        };
        var results = get(logix.readTags(List.of(new TagName("T0"), new TagName("T1"), new TagName("Never"))));
        assertThat(results).extracting(r -> r.status().general()).containsExactly(0, 0, 0x11);
    }
}
