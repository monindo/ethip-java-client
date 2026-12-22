package com.monindo.protocol.ethip.client.docs.examples;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.ethip.AttributeId;
import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipException;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.CipValue;
import com.monindo.protocol.ethip.ClassId;
import com.monindo.protocol.ethip.ConnectionClosedException;
import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.EthipTimeoutException;
import com.monindo.protocol.ethip.InstanceId;
import com.monindo.protocol.ethip.OverloadException;
import com.monindo.protocol.ethip.ServiceCode;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.TagValue;
import com.monindo.protocol.ethip.client.AttributeResult;
import com.monindo.protocol.ethip.client.AttributeSpec;
import com.monindo.protocol.ethip.client.CipConnection;
import com.monindo.protocol.ethip.client.ClientLimits;
import com.monindo.protocol.ethip.client.ConnectionOptions;
import com.monindo.protocol.ethip.client.DiscoveredDevice;
import com.monindo.protocol.ethip.client.EthipClient;
import com.monindo.protocol.ethip.client.EthipTarget;
import com.monindo.protocol.ethip.client.ServiceReply;
import com.monindo.protocol.ethip.client.ServiceRequest;
import com.monindo.protocol.ethip.client.logix.LogixClient;
import com.monindo.protocol.ethip.client.logix.TagSubscription;
import com.monindo.protocol.ethip.client.logix.TagListener;
import com.monindo.protocol.ethip.client.logix.LogixStructure;
import com.monindo.protocol.ethip.client.logix.ProgramTag;
import com.monindo.protocol.ethip.client.logix.SymbolInstance;
import com.monindo.protocol.ethip.client.logix.TagInfo;
import com.monindo.protocol.ethip.client.logix.TagResult;
import com.monindo.protocol.ethip.client.logix.Template;
import com.monindo.protocol.ethip.client.logix.TemplateMember;
import com.monindo.protocol.ethip.client.pccc.DataAddress;
import com.monindo.protocol.ethip.client.pccc.PcccClient;
import com.monindo.protocol.ethip.client.pccc.PcccException;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

/** The code of the how-to guides and of docs/reference/configuration.md. */
class HowToExample {

    private final int vendorId = 0xFFFF;
    private final long serialNumber = 1;
    private EthipClient client;
    private EthipTarget target;
    private LogixClient logix;
    private PcccClient pccc;
    private InetSocketAddress broadcast;

    // ---- discover-devices.md

    private void askEveryone() {
        List<DiscoveredDevice> devices = client.discover(broadcast,
                Duration.ofSeconds(2)).toCompletableFuture().join();
        for (DiscoveredDevice device : devices) {
            DeviceIdentity id = device.identity();
            System.out.println(device.source().getAddress().getHostAddress() + " " + id.productName()
                    + " vendor " + id.vendorId() + " serial " + id.serialNumber());
        }
        assertThat(devices).hasSize(1);
    }

    void theBroadcastAddress() {
        InetSocketAddress broadcast = new InetSocketAddress("192.0.2.255", 44818);
    }

    private void askOneDevice() {
        DeviceIdentity identity = client.identify(target).toCompletableFuture().join();
    }

    // ---- read-and-write-attributes.md

    private void readOne() {
        CipData revision = client.getAttribute(target, new ClassId(1), new InstanceId(1), new AttributeId(4))
                .toCompletableFuture().join();
        long major = revision.unsigned(0, 1);
        long minor = revision.unsigned(1, 1);
        assertThat(major).isEqualTo(1);
    }

    private void readAll() {
        CipData all = client.getAllAttributes(target, new ClassId(1), new InstanceId(1))
                .toCompletableFuture().join();
    }

    private void readSeveral() {
        List<AttributeResult> results = client.getAttributeList(target, new ClassId(1), new InstanceId(1),
                List.of(new AttributeSpec(new AttributeId(1), 2), new AttributeSpec(new AttributeId(2), 2)))
                .toCompletableFuture().join();
        for (AttributeResult result : results) {
            if (result.status() == 0) {
                System.out.println(result.attribute().value() + " = " + result.value().unsigned(0, 2));
            }
        }
    }

    private void write() {
        client.setAttribute(target, new ClassId(4), new InstanceId(150), new AttributeId(3),
                CipData.of(new byte[] {1, 0, 0, 0})).toCompletableFuture().join();
    }

    private void anyService() {
        ServiceReply reply = client.send(target, new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
                CipPath.of(new ClassId(1), new InstanceId(1), new AttributeId(7)), CipData.empty()))
                .toCompletableFuture().join();
        if (reply.status().isSuccess()) {
            System.out.println(reply.data().hex());
        }
    }

    private void severalInOne() {
        ServiceRequest vendor = new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
                CipPath.of(new ClassId(1), new InstanceId(1), new AttributeId(1)), CipData.empty());
        ServiceRequest type = new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
                CipPath.of(new ClassId(1), new InstanceId(1), new AttributeId(2)), CipData.empty());
        List<ServiceReply> replies = client.channel(target).sendAll(List.of(vendor, type))
                .toCompletableFuture().join();
        assertThat(replies).hasSize(2);
    }

    // ---- use-a-class3-connection.md

    private void class3() {
        CipConnection connection = client.openConnection(target, ConnectionOptions.defaults())
                .toCompletableFuture().join();
        sendOver(connection);
        tagsOver(connection);
        closeIt(connection);
    }

    private void sendOver(CipConnection connection) {
        ServiceReply reply = connection.send(new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
                CipPath.of(new ClassId(1), new InstanceId(1), new AttributeId(1)), CipData.empty()))
                .toCompletableFuture().join();
        assertThat(reply.status().isSuccess()).isTrue();
    }

    private void tagsOver(CipConnection connection) {
        LogixClient logix = client.logix(connection);
        TagValue value = logix.readTag("Counter").toCompletableFuture().join();
    }

    private void closeIt(CipConnection connection) {
        connection.close();
    }

    // ---- read-structures.md

    private void structures() {
        listAndRead();
    }

    private void listAndRead() {
        LogixClient logix = client.logix(target);
        List<TagInfo> tags = logix.listTags().toCompletableFuture().join();
        for (TagInfo tag : tags) {
            System.out.println(tag.name() + (tag.isStructure() ? " (structure)" : " " + tag.type().orElse(null)));
        }
        readTemplate(tags);
    }

    private void readTemplate(List<TagInfo> tags) {
        TagInfo pump = tags.stream().filter(t -> t.name().equals("Pump")).findFirst().orElseThrow();
        Template template = logix.readTemplate(pump.templateId().orElseThrow()).toCompletableFuture().join();
        for (TemplateMember member : template.members()) {
            System.out.println(member.name() + " at offset " + member.offset());
        }
        decodeAndWrite(template);
    }

    private void decodeAndWrite(Template template) {
        CipValue.Structure value = (CipValue.Structure) logix.readTag("Pump").toCompletableFuture().join()
                .elements().get(0);
        TemplateMember speed = template.members().stream().filter(m -> m.name().equals("Speed")).findFirst()
                .orElseThrow();
        int rpm = (int) value.data().unsigned((int) speed.offset(), 4);
        assertThat(rpm).isEqualTo(1_500);
        byte[] bytes = value.data().bytes();
        bytes[(int) speed.offset()] = 100;
        logix.writeStructures(new TagName("Pump"), new CipValue.Structure(value.handle(), CipData.of(bytes)), 1)
                .toCompletableFuture().join();
    }

    private void byName() {
        LogixClient logix = client.logix(target);
        LogixStructure pump = logix.readStructure(new TagName("Pump")).toCompletableFuture().join();
        long rpm = pump.integer("Speed");
        boolean running = pump.bool("Running");
        System.out.println(pump.typeName() + " " + pump.toMap());
        assertThat(rpm).isEqualTo(1_500);
        assertThat(running).isTrue();
        logix.writeStructure(new TagName("Pump"), pump.with("Speed", 900)).toCompletableFuture().join();
        useARecord(pump);
    }

    private void useARecord(LogixStructure pump) {
        record Motor(boolean running, int speed) {
        }
        Motor motor = pump.as(Motor.class);
        LogixStructure slower = pump.with(new Motor(true, 900));
        assertThat(motor.speed()).isEqualTo(1_500);
        assertThat(slower.integer("Speed")).isEqualTo(900);
    }

    // ---- watch-tags.md

    private void watchTags() {
        LogixClient logix = client.logix(target);
        List<TagName> tags = List.of(new TagName("Counter"), new TagName("Setpoint"));
        TagListener listener = new TagListener() {
            @Override
            public void changed(List<TagResult> changes) {
                for (TagResult change : changes) {
                    System.out.println(change.name() + " " + change.status() + " " + change.value());
                }
            }

            @Override
            public void failed(Throwable cause) {
                System.out.println("The values are stale: " + cause.getMessage());
            }

            @Override
            public void recovered() {
                System.out.println("The values are current again.");
            }
        };
        TagSubscription subscription = logix.subscribe(tags, Duration.ofSeconds(1), 0.5, listener);
        subscription.close();
    }

    private void decodeChanges() {
        LogixClient logix = client.logix(target);
        TagSubscription subscription = logix.subscribe(List.of(new TagName("Pump")), Duration.ofSeconds(1),
                changes -> {
                    for (TagResult change : changes) {
                        if (change.value().isPresent()
                                && change.value().get().elements().get(0) instanceof CipValue.Structure value) {
                            logix.decodeStructures(change.name(), value)
                                    .thenAccept(pumps -> System.out.println(pumps.get(0).toMap()));
                        }
                    }
                });
        subscription.close();
    }

    private void bits() {
        logix.readModifyWrite(new TagName("Flags"), CipType.DINT, 0x01, 0xFFFF_FFFFL)
                .toCompletableFuture().join();
    }

    // ---- handle-errors.md

    private void causes() {
        try {
            client.logix(target).readTag("Counter").toCompletableFuture().join();
        } catch (CompletionException e) {
            switch (e.getCause()) {
                case CipException refused -> System.out.println("device refused: " + refused.status());
                case EthipTimeoutException late -> System.out.println("no answer in time");
                case ConnectionClosedException gone -> System.out.println("connection lost");
                case OverloadException busy -> System.out.println("too many requests waiting");
                default -> throw e;
            }
        }
    }

    void retries() {
        EthipClient retrying = EthipClient.builder()
                .originator(vendorId, serialNumber)
                .retries(2)
                .anomalyReports(true)
                .build();
    }

    void watch() {
        EthipClient watched = EthipClient.builder()
                .anomalyReports(true)
                .originator(vendorId, serialNumber)
                .diagnostics(event -> System.out.println(event.type() + " " + event.peer() + " " + event.detail()))
                .build();
    }

    private void count() {
        long timeouts = client.statistics().count(DiagnosticEvent.Type.TIMEOUT);
    }

    // ---- use-the-async-api.md

    private CompletionStage<Long> compose() {
        LogixClient logix = client.logix(target);
        CompletionStage<Long> total = logix.readTag("Counter")
                .thenCombine(logix.readTag("Setpoint"), (a, b) ->
                        ((CipValue.Integral) a.elements().get(0)).value() + ((CipValue.Integral) b.elements().get(0)).value());
        total.whenComplete((sum, failure) -> System.out.println(failure == null ? "sum " + sum : "failed " + failure));
        return total;
    }

    private void readMany() {
        List<TagResult> results = logix.readTags(List.of(new TagName("Counter"), new TagName("Setpoint")))
                .toCompletableFuture().join();
        assertThat(results).allMatch(r -> r.status().isSuccess());
    }

    void patient() {
        ClientLimits d = ClientLimits.defaults();
        ClientLimits patient = new ClientLimits(d.requestsInFlightPerConnection(), d.queuedRequestsPerConnection(),
                Duration.ofSeconds(10), d.reassemblyOctets(), d.tagsPerBrowse(), d.cachedTemplates(), d.discoveryEntries());
    }

    void pooled() {
        ExecutorService workers = Executors.newFixedThreadPool(4);
        EthipClient pooled = EthipClient.builder()
                .originator(vendorId, serialNumber)
                .callbackExecutor(workers)
                .anomalyReports(true)
                .build();
    }

    // ---- read-and-write-tags.md

    void connect() {
        EthipClient client = EthipClient.builder()
                .anomalyReports(true)
                .originator(vendorId, serialNumber)
                .build();
        client.connect();
        LogixClient logix = client.logix(EthipTarget.logix("192.0.2.10", 0));
    }

    private void read() {
        TagValue one = logix.readTag("Counter").toCompletableFuture().join();
        TagValue part = logix.readTag(new TagName("Samples"), 100).toCompletableFuture().join();
        List<TagResult> many = logix.readTags(List.of(new TagName("Flags"), new TagName("Pump.Speed")))
                .toCompletableFuture().join();
    }

    private void writeTag() {
        logix.writeTag(new TagName("Setpoint"), TagValue.of(CipType.DINT, 1500)).toCompletableFuture().join();
    }

    private void listTags() {
        for (TagInfo tag : logix.listTags().toCompletableFuture().join()) {
            if (tag.isStructure()) {
                Template template = logix.readTemplate(tag.templateId().orElseThrow()).toCompletableFuture().join();
            }
        }
    }

    private void listProgramTags() {
        for (String program : logix.listPrograms().toCompletableFuture().join()) {
            for (ProgramTag tag : logix.listProgramTags(program).toCompletableFuture().join()) {
                System.out.println(tag.tagName());
            }
        }
    }

    private void bySymbolInstance() {
        TagInfo counter = logix.listTags().toCompletableFuture().join().stream()
                .filter(t -> t.name().equals("Counter")).findFirst().orElseThrow();
        SymbolInstance address = SymbolInstance.of(counter.instanceId());
        TagValue value = logix.readTag(address, 1).toCompletableFuture().join();
        logix.writeTag(address, value).toCompletableFuture().join();
    }

    private void close() {
        client.close();
    }

    // ---- read-pccc.md

    void connectPccc() {
        EthipClient client = EthipClient.builder()
                .anomalyReports(true)
                .originator(vendorId, serialNumber)
                .build();
        client.connect();
        PcccClient pccc = client.pccc(EthipTarget.of("192.0.2.20"));
    }

    private void readFiles() {
        TagValue count = pccc.read("N7:0").toCompletableFuture().join();
        TagValue levels = pccc.read(DataAddress.parse("F8:0"), 10).toCompletableFuture().join();
        TagValue running = pccc.read("B3:0/5").toCompletableFuture().join();
        List<String> names = pccc.readStrings(DataAddress.parse("ST9:0"), 2).toCompletableFuture().join();
        assertThat(names).hasSize(2);
    }

    private void writeFiles() {
        pccc.write(DataAddress.parse("N7:2"), TagValue.of(CipType.INT, 1500)).toCompletableFuture().join();
        pccc.writeStrings(DataAddress.parse("ST9:0"), List.of("hello")).toCompletableFuture().join();
    }

    private void plc5Words() {
        TagValue words = pccc.readPlc5Words(DataAddress.parse("N7:0"), 4).toCompletableFuture().join();
        pccc.writePlc5Words(DataAddress.parse("N7:1"), TagValue.of(CipType.INT, 77)).toCompletableFuture().join();
    }

    private void plc5Typed() {
        TagValue levels = pccc.readPlc5Typed(DataAddress.parse("N7:0"), 10).toCompletableFuture().join();
        pccc.writePlc5Typed(DataAddress.parse("N7:0"), levels).toCompletableFuture().join();
        List<String> labels = pccc.readPlc5TypedStrings(DataAddress.parse("ST9:0"), 2).toCompletableFuture().join();
        pccc.writePlc5TypedStrings(DataAddress.parse("ST9:0"), labels).toCompletableFuture().join();
    }

    private void refusedCommand() {
        try {
            pccc.read("N9:0").toCompletableFuture().join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof PcccException refused) {
                System.out.println("status " + refused.status() + ", extended " + refused.extendedStatus());
            } else {
                throw e;
            }
        }
    }

    // ---- reference/configuration.md

    private void keys() {
        DeviceIdentity found = client.identify(target).toCompletableFuture().join();
        CipPath.ElectronicKey key = CipPath.ElectronicKey.of(found);
    }

    @Test
    void theGuidesRun() throws IOException {
        try (ControllerDevice controller = new ControllerDevice()) {
            client = ControllerDevice.client();
            target = controller.target();
            logix = client.logix(target);
            pccc = client.pccc(target);
            broadcast = controller.device.udpAddress();
            askEveryone();
            askOneDevice();
            readOne();
            readAll();
            readSeveral();
            write();
            anyService();
            severalInOne();
            class3();
            structures();
            byName();
            watchTags();
            decodeChanges();
            bits();
            causes();
            count();
            assertThat(compose().toCompletableFuture().join()).isEqualTo(1_542);
            readMany();
            read();
            writeTag();
            listTags();
            listProgramTags();
            bySymbolInstance();
            readFiles();
            writeFiles();
            plc5Words();
            plc5Typed();
            refusedCommand();
            keys();
            close();
        }
    }
}
