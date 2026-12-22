package com.monindo.protocol.ethip.client.snippets;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.ethip.AttributeId;
import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.CipValue;
import com.monindo.protocol.ethip.ClassId;
import com.monindo.protocol.ethip.InstanceId;
import com.monindo.protocol.ethip.ServiceCode;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.TagValue;
import com.monindo.protocol.ethip.client.CipConnection;
import com.monindo.protocol.ethip.client.ClientLimits;
import com.monindo.protocol.ethip.client.ConnectionOptions;
import com.monindo.protocol.ethip.client.DiscoveredDevice;
import com.monindo.protocol.ethip.client.EthipClient;
import com.monindo.protocol.ethip.client.EthipTarget;
import com.monindo.protocol.ethip.client.ExampleSupport;
import com.monindo.protocol.ethip.client.IoConnection;
import com.monindo.protocol.ethip.client.IoListener;
import com.monindo.protocol.ethip.client.IoOptions;
import com.monindo.protocol.ethip.client.ServiceReply;
import com.monindo.protocol.ethip.client.ServiceRequest;
import com.monindo.protocol.ethip.client.docs.examples.ControllerDevice;
import com.monindo.protocol.ethip.client.logix.LogixClient;
import com.monindo.protocol.ethip.client.logix.LogixStructure;
import com.monindo.protocol.ethip.client.logix.TagSubscription;
import com.monindo.protocol.ethip.client.logix.TagInfo;
import com.monindo.protocol.ethip.client.logix.TagResult;
import com.monindo.protocol.ethip.client.logix.Template;
import com.monindo.protocol.ethip.client.pccc.DataAddress;
import com.monindo.protocol.ethip.client.pccc.PcccClient;
import com.monindo.protocol.ethip.client.pccc.PcccException;
import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

/**
 * The code examples of the Javadoc. The Javadoc shows the regions between {@code @start} and {@code @end}; the tests
 * run them against a simulated controller on the loopback. A {@code @replace} shows the address of a real device
 * where the test uses the simulated one.
 */
class JavadocSnippetsTest {

    private final int vendorId = 0xFFFF;
    private final long serialNumber = 1;
    private final List<String> seen = new ArrayList<>();
    private EthipClient client;
    private EthipTarget target;
    private LogixClient logix;

    private void quickStart(EthipTarget controller) {
        // @start region=quick-start
        try (EthipClient client = EthipClient.builder()
                .originator(vendorId, serialNumber) // your vendor id, and a serial number unique for it
                .anomalyReports(true)
                .build()) {
            client.connect();
            // @replace substring="controller" replacement='EthipTarget.logix("192.0.2.10", 0)' :
            LogixClient logix = client.logix(controller);
            TagValue counter = logix.readTag("Counter").toCompletableFuture().join();
            logix.writeTag(new TagName("Setpoint"), TagValue.of(CipType.DINT, 1_500)).toCompletableFuture().join();
        }
        // @end
    }

    private EthipClient configure(ExecutorService workers) {
        // @start region=configure
        EthipClient client = EthipClient.builder()
                .originator(vendorId, serialNumber)
                .anomalyReports(true)
                .retries(2)                     // reads only: a write is never sent again
                .callbackExecutor(workers)      // completes the stages; the client does not shut it down
                .diagnostics(event -> seen.add(event.type() + " " + event.detail()))
                .build();
        // @end
        return client;
    }

    private ClientLimits limits() {
        // @start region=limits
        ClientLimits d = ClientLimits.defaults();
        ClientLimits patient = new ClientLimits(d.requestsInFlightPerConnection(), d.queuedRequestsPerConnection(),
                Duration.ofSeconds(10), d.reassemblyOctets(), d.tagsPerBrowse(), d.cachedTemplates(),
                d.discoveryEntries());
        // @end
        return patient;
    }

    private void attributes() {
        // @start region=attributes
        // Attribute 1 of instance 1 of the Identity object: the vendor id
        CipData vendor = client.getAttribute(target, new ClassId(0x01), new InstanceId(1), new AttributeId(1))
                .toCompletableFuture().join();
        long vendorId = vendor.unsigned(0, 2);
        // @end
        assertThat(vendorId).isEqualTo(0xFFFF);
    }

    private void send() {
        // @start region=send
        ServiceRequest productName = new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
                CipPath.of(new ClassId(0x01), new InstanceId(1), new AttributeId(7)), CipData.empty());
        ServiceReply reply = client.send(target, productName).toCompletableFuture().join();
        if (reply.status().isSuccess()) {
            seen.add("name " + reply.data().hex());
        } else {
            seen.add("refused: " + reply.status());
        }
        // @end
    }

    private void sendAll() {
        // @start region=send-all
        ServiceRequest vendor = new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
                CipPath.of(new ClassId(0x01), new InstanceId(1), new AttributeId(1)), CipData.empty());
        ServiceRequest deviceType = new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
                CipPath.of(new ClassId(0x01), new InstanceId(1), new AttributeId(2)), CipData.empty());
        List<ServiceReply> replies = client.channel(target).sendAll(List.of(vendor, deviceType))
                .toCompletableFuture().join();
        // one reply for each request, in order; each has its own status
        // @end
        assertThat(replies).hasSize(2).allMatch(r -> r.status().isSuccess());
    }

    private CompletionStage<Void> async() {
        // @start region=async
        CompletionStage<Void> done = logix.readTag("Counter")
                .thenApply(value -> ((CipValue.Integral) value.elements().get(0)).value())
                .thenCompose(count -> logix.writeTag(new TagName("Setpoint"), TagValue.of(CipType.DINT, count + 100)))
                .whenComplete((ignored, failure) -> {
                    if (failure != null) {
                        // after thenApply or thenCompose, the failure is a CompletionException: read its cause
                        seen.add("failed: " + failure.getCause());
                    }
                });
        // do not call join() inside a callback: wait outside, or not at all
        // @end
        return done;
    }

    private void connection() {
        // @start region=connection
        CipConnection connection = client.openConnection(target, ConnectionOptions.defaults())
                .toCompletableFuture().join();
        try {
            ServiceReply reply = connection.send(new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
                    CipPath.of(new ClassId(0x01), new InstanceId(1), new AttributeId(1)), CipData.empty()))
                    .toCompletableFuture().join();
            LogixClient tags = client.logix(connection); // tag services over the same connection
            TagValue counter = tags.readTag("Counter").toCompletableFuture().join();
        } finally {
            connection.close(); // sends Forward_Close
        }
        // @end
    }

    private void io() {
        // @start region=io
        // Output assembly 150 (32 octets), input assembly 100 (32 octets), both every 20 ms
        IoOptions options = IoOptions.exclusiveOwner(150, 32, 100, 32)
                .intervals(Duration.ofMillis(20), Duration.ofMillis(20))
                .build();
        IoConnection io = client.openIo(target, options, new IoListener() {
            @Override
            public void inputChanged(CipData data, boolean run) {
                // the device sent new input data
            }

            @Override
            public void ended(String reason) {
                // the connection is gone: put your process in its safe state
            }
        }).toCompletableFuture().join();
        byte[] outputs = new byte[32];
        outputs[0] = 1;
        io.output(CipData.of(outputs)); // sent at each interval from now on
        io.run(true);                   // the connection starts in idle: the device applies outputs in run only
        // ...
        io.close();                     // sends Forward_Close and stops the traffic
        // @end
    }

    private void tags() {
        // @start region=tags
        LogixClient logix = client.logix(target);

        TagValue counter = logix.readTag("Counter").toCompletableFuture().join();
        long count = ((CipValue.Integral) counter.elements().get(0)).value();

        TagValue firstTen = logix.readTag(new TagName("Levels[0]"), 10).toCompletableFuture().join();

        logix.writeTag(new TagName("Setpoint"), TagValue.of(CipType.DINT, 1_500)).toCompletableFuture().join();

        List<TagResult> results = logix.readTags(List.of(new TagName("Counter"), new TagName("NoSuchTag")))
                .toCompletableFuture().join();
        for (TagResult result : results) {
            // a tag that fails does not fail the others
            if (result.status().isSuccess()) {
                seen.add(result.name() + " = " + result.value().orElseThrow());
            } else {
                seen.add(result.name() + " refused: " + result.status());
            }
        }
        // @end
        assertThat(count).isEqualTo(42);
        assertThat(firstTen.elements()).hasSize(10);
        assertThat(results.get(0).status().isSuccess()).isTrue();
        assertThat(results.get(1).status().general()).isEqualTo(5);
    }

    private void structures() {
        // @start region=structures
        LogixStructure pump = logix.readStructure(new TagName("Pump")).toCompletableFuture().join();
        long speed = pump.integer("Speed");
        boolean running = pump.bool("Running");

        // with() gives a copy: nothing is sent until writeStructure
        LogixStructure slower = pump.with("Speed", 900);
        logix.writeStructure(new TagName("Pump"), slower).toCompletableFuture().join();
        // @end
        assertThat(speed).isEqualTo(1_500);
        assertThat(running).isTrue();
        assertThat(slower.integer("Speed")).isEqualTo(900);
        assertThat(pump.integer("Speed")).isEqualTo(1_500);
    }

    record Pump(boolean running, int speed) {
    }

    private void records() {
        LogixStructure structure = logix.readStructure(new TagName("Pump")).toCompletableFuture().join();
        // @start region=records
        // record Pump(boolean running, int speed) {}
        Pump pump = structure.as(Pump.class);
        LogixStructure changed = structure.with(new Pump(false, 900));
        // @end
        assertThat(pump).isEqualTo(new Pump(true, 1_500));
        assertThat(changed.as(Pump.class)).isEqualTo(new Pump(false, 900));
    }

    private void subscribe() throws InterruptedException {
        CountDownLatch first = new CountDownLatch(1);
        // @start region=subscribe
        List<TagName> tags = List.of(new TagName("Counter"), new TagName("Setpoint"));
        TagSubscription subscription = logix.subscribe(tags, Duration.ofMillis(500), changes -> {
            for (TagResult change : changes) {
                seen.add(change.name() + " = " + change.value());
            }
            // @replace substring="first.countDown();" replacement="" :
            first.countDown();
        });
        // later, when you do not need the values any more: subscription.close();
        // @end
        assertThat(first.await(20, TimeUnit.SECONDS)).isTrue();
        assertThat(subscription.isActive()).isTrue();
        subscription.close();
        assertThat(subscription.isActive()).isFalse();
    }

    private void browse() {
        // @start region=browse
        List<TagInfo> tags = logix.listTags().toCompletableFuture().join();
        for (TagInfo tag : tags) {
            if (tag.isStructure()) {
                Template template = logix.readTemplate(tag.templateId().orElseThrow()).toCompletableFuture().join();
                seen.add(tag.name() + ": " + template.name() + ", " + template.members().size() + " members");
            } else {
                seen.add(tag.name() + ": " + tag.type().map(CipType::name).orElse("other type"));
            }
        }
        // @end
        assertThat(tags).extracting(TagInfo::name).containsExactly("Counter", "Pump");
    }

    private void pccc(EthipTarget controller) {
        // @start region=pccc
        // @replace substring="controller" replacement='EthipTarget.of("192.0.2.20")' :
        PcccClient slc = client.pccc(controller);
        TagValue count = slc.read("N7:0").toCompletableFuture().join();
        TagValue levels = slc.read(DataAddress.parse("F8:0"), 10).toCompletableFuture().join();
        slc.write(DataAddress.parse("N7:2"), TagValue.of(CipType.INT, 1_500)).toCompletableFuture().join();
        try {
            slc.read("N9:0").toCompletableFuture().join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof PcccException refused) {
                seen.add("PCCC status 0x" + Integer.toHexString(refused.status()) + ", extended "
                        + refused.extendedStatus());
            } else {
                throw e;
            }
        }
        // @end
        assertThat(levels.elements()).hasSize(10);
    }

    private void discover(InetSocketAddress broadcast) {
        // @start region=discover
        // @replace substring="broadcast" replacement='new InetSocketAddress("255.255.255.255", 44818)' :
        InetSocketAddress everyone = broadcast;
        List<DiscoveredDevice> devices = client.discover(everyone, Duration.ofSeconds(1))
                .toCompletableFuture().join();
        for (DiscoveredDevice device : devices) {
            // every field comes from the network and is not authenticated
            seen.add(device.source() + " " + device.identity().productName());
        }
        // @end
        assertThat(devices).isNotEmpty();
    }

    @Test
    void theExamplesRun() throws IOException, InterruptedException {
        try (ControllerDevice controller = new ControllerDevice()) {
            quickStart(controller.target());
            client = ControllerDevice.client();
            target = controller.target();
            logix = client.logix(target);
            attributes();
            send();
            sendAll();
            async().toCompletableFuture().join();
            connection();
            tags();
            browse();
            structures();
            records();
            subscribe();
            pccc(controller.target());
            discover(controller.device.udpAddress());
            client.close();
        }
        assertThat(seen).contains("name 094d7920646576696365", "PCCC status 0xf0, extended OptionalInt[6]");
        assertThat(seen).noneMatch(s -> s.startsWith("failed"));
    }

    @Test
    void theConfigurationBuilds() {
        ExecutorService workers = Executors.newFixedThreadPool(2);
        assertThat(limits().requestTimeout()).isEqualTo(Duration.ofSeconds(10));
        try (EthipClient configured = configure(workers)) {
            configured.connect();
            assertThat(configured.statistics().counts()).isNotNull();
        } finally {
            workers.shutdown();
        }
    }

    @Test
    void theIoExampleRuns() throws IOException {
        InetSocketAddress loopback = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
        try (ControllerDevice controller = new ControllerDevice();
                DatagramSocket device = new DatagramSocket(loopback)) {
            client = ExampleSupport.ioClient(device.getLocalPort());
            target = controller.target();
            io();
            client.close();
        }
    }
}
