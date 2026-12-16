package com.monindo.protocol.ethip.client.docs.examples;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.client.EthipClient;
import com.monindo.protocol.ethip.client.EthipTarget;
import com.monindo.protocol.ethip.client.ExampleSupport;
import com.monindo.protocol.ethip.client.IoConnection;
import com.monindo.protocol.ethip.client.IoListener;
import com.monindo.protocol.ethip.client.IoOptions;
import com.monindo.protocol.ethip.codec.IoDatagram;
import java.io.IOException;
import java.io.PrintStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** The code of docs/tutorials/first-io-connection.md and docs/how-to/run-io.md. */
class IoTutorialExample {

    private final int vendorId = 0xFFFF;
    private final int deviceType = 12;
    private final int productCode = 1;
    private final int major = 1;
    private final int minor = 0;
    private final byte[] bytes = new byte[32];
    private EthipClient client;
    private EthipTarget target;

    private IoOptions describeTheConnection() {
        IoOptions options = IoOptions.exclusiveOwner(150, 32, 100, 32)
                .intervals(Duration.ofMillis(100), Duration.ofMillis(100))
                .build();
        return options;
    }

    /** The address of a real device: compiles only. */
    void theDevice() {
        EthipTarget target = EthipTarget.of("192.0.2.10");
    }

    private IoListener listen() {
        IoListener listener = new IoListener() {
            @Override
            public void inputChanged(CipData data, boolean run) {
                System.out.println("input " + data.hex() + (run ? "" : " (idle)"));
            }

            @Override
            public void ended(String reason) {
                System.out.println("connection ended: " + reason);
            }
        };
        return listener;
    }

    private IoConnection openTheConnection(IoOptions options, IoListener listener) {
        IoConnection io = client.openIo(target, options, listener)
                .toCompletableFuture().join();
        return io;
    }

    private void sendOutputsThenRun(IoConnection io) {
        byte[] outputs = new byte[32];
        outputs[0] = 1;
        io.output(CipData.of(outputs));
        io.run(true);
    }

    private void close(IoConnection io) {
        io.close();
        client.close();
    }

    /** The how-to guide: the client and the device of a real network. */
    void runIo() {
        IoOptions options = IoOptions.exclusiveOwner(150, 32, 100, 32)
                .intervals(Duration.ofMillis(20), Duration.ofMillis(20))
                .build();
        IoConnection io = client.openIo(target, options, new IoListener() {
            @Override
            public void inputChanged(CipData data, boolean run) {
                // the device sent new data
            }

            @Override
            public void ended(String reason) {
                // the connection is gone: put your process in its safe state
            }
        }).toCompletableFuture().join();
        io.output(CipData.of(bytes));
        io.run(true);
    }

    void runIoStepByStep() {
        IoOptions options = describeTheConnection();
        IoConnection io = client.openIo(target, options, listen()).toCompletableFuture().join();
        io.output(CipData.of(bytes));
        io.run(true);
    }

    void electronicKey() {
        IoOptions keyed = IoOptions.exclusiveOwner(150, 32, 100, 32)
                .electronicKey(new CipPath.ElectronicKey(vendorId, deviceType, productCode, major, minor, false))
                .build();
    }

    @Test
    void theTutorialRunsAndTimesOut() throws Exception {
        PrintStream stdout = System.out;
        var output = new java.io.ByteArrayOutputStream();
        AtomicBoolean produce = new AtomicBoolean(true);
        try (ControllerDevice controller = new ControllerDevice();
                DatagramSocket io = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))) {
            client = ExampleSupport.ioClient(io.getLocalPort());
            target = controller.target();
            System.setOut(new PrintStream(output, true));
            IoConnection connection = openTheConnection(describeTheConnection(), listen());
            Thread device = Thread.ofVirtual().start(() -> produce(controller, io, produce));
            sendOutputsThenRun(connection);
            awaitLine(output, "input 0000");
            produce.set(false);
            awaitLine(output, "connection ended: timed out");
            device.join();
            close(connection);
        } finally {
            System.setOut(stdout);
        }
        assertThat(output.toString()).contains("connection ended: timed out");
    }

    private void produce(ControllerDevice controller, DatagramSocket io, AtomicBoolean produce) {
        try {
            var to = new InetSocketAddress(InetAddress.getLoopbackAddress(), ExampleSupport.ioPort(client));
            long id = controller.device.opens.get(0).toConnectionId();
            for (long sequence = 1; produce.get(); sequence++) {
                byte[] octets = new IoDatagram(id, sequence, (int) sequence, CipData.of(new byte[32])).encode();
                io.send(new DatagramPacket(octets, octets.length, to));
                Thread.sleep(50);
            }
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void awaitLine(java.io.ByteArrayOutputStream output, String text) throws InterruptedException {
        for (int i = 0; i < 200 && !output.toString().contains(text); i++) {
            Thread.sleep(50);
        }
        assertThat(output.toString()).contains(text);
    }
}
