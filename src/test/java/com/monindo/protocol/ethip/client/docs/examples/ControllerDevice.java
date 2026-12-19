package com.monindo.protocol.ethip.client.docs.examples;

import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipStatus;
import com.monindo.protocol.ethip.client.EthipClient;
import com.monindo.protocol.ethip.client.EthipTarget;
import com.monindo.protocol.ethip.client.FakeDevice;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.Octets;
import java.io.IOException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** The device that the examples talk to: an Identity object, a few Logix tags and PCCC, on the loopback. */
public final class ControllerDevice implements AutoCloseable {

    private static final int STRUCTURE_HANDLE = 0x1234;
    private static final int TEMPLATE_ID = 0x101;

    public final FakeDevice device;

    public ControllerDevice() throws IOException {
        device = new FakeDevice();
        device.objects = ControllerDevice::answer;
    }

    public EthipTarget target() {
        return new EthipTarget(device.address(), com.monindo.protocol.ethip.Route.none());
    }

    public static EthipClient client() {
        EthipClient client = EthipClient.builder().originator(0xFFFF, 1).build();
        client.connect();
        return client;
    }

    static <T> T get(CompletionStage<T> stage) throws InterruptedException, ExecutionException, TimeoutException {
        return stage.toCompletableFuture().get(20, TimeUnit.SECONDS);
    }

    private static MessageRouter.Reply answer(MessageRouter.Request request, CipPath path) {
        CipPath.Segment first = path.segments().get(0);
        if (first instanceof CipPath.Symbol symbol) {
            return tag(request, symbol.name(), path);
        }
        CipPath.Logical cls = (CipPath.Logical) first;
        return switch ((int) cls.value()) {
            case 0x01 -> identity(request, path);
            case 0x67 -> pccc(request);
            case 0x6B -> request.service() == 0x55 ? tagList(request) : tag(request, "Counter", path);
            case 0x6C -> template(request);
            default -> ok(request, new byte[0]);
        };
    }

    private static MessageRouter.Reply ok(MessageRouter.Request request, byte[] data) {
        return FakeDevice.reply(request.service(), 0, data);
    }

    private static MessageRouter.Reply identity(MessageRouter.Request request, CipPath path) {
        Octets.Writer w = new Octets.Writer();
        if (request.service() == 0x0E) {
            long attribute = ((CipPath.Logical) path.segments().get(2)).value();
            switch ((int) attribute) {
                case 1 -> w.u16(0xFFFF);
                case 4 -> w.u8(1).u8(0);
                case 7 -> w.u8(9).latin1("My device");
                default -> w.u16(12);
            }
        } else if (request.service() == 0x03) {
            w.u16(2).u16(1).u16(0).u16(0xFFFF).u16(2).u16(0).u16(12);
        } else {
            w.u16(0xFFFF).u16(12).u16(1).u8(1).u8(0);
        }
        return ok(request, w.toBytes());
    }

    /** Zeros for every read, except for the file N9, which does not exist. */
    private static MessageRouter.Reply pccc(MessageRouter.Request request) {
        byte[] data = request.data().bytes();
        int function = data[11];
        boolean missing = function == (byte) 0xA2 && data[13] == 9 && data[14] == (byte) 0x89;
        Octets.Writer w = new Octets.Writer().u8(7).u16(0xFFFF).u32(1).u8(0x4F).u8(missing ? 0xF0 : 0)
                .u8(data[9]).u8(data[10]);
        if (missing) {
            w.u8(0x06);
        } else if (function == (byte) 0xA2) {
            w.zeros(data[12] & 0xFF);
        } else if (function == 0x01) {
            w.zeros(data[data.length - 1]);
        } else if (function == 0x68) {
            // An array of INT: as many elements as the request asks for.
            int count = data[data.length - 2] & 0xFF;
            // The request ends with the address (mask, file, element) and the size. File 9 holds strings here.
            if (data[data.length - 4] == 9) {
                w.u8(0x99).u8(9).u8(84 * count).u8(0x39).u8(84).zeros(84 * count);
            } else {
                w.u8(0x99).u8(9).u8(2 * count).u8(0x42).zeros(2 * count);
            }
        }
        return ok(request, w.toBytes());
    }

    private static MessageRouter.Reply tag(MessageRouter.Request request, String name, CipPath path) {
        int service = request.service();
        if (name.equals("NoSuchTag")) {
            return new MessageRouter.Reply(service, CipStatus.of(5), com.monindo.protocol.ethip.CipData.empty());
        }
        if (service != 0x4C) {
            return ok(request, new byte[0]);
        }
        int count = Octets.Reader.of(request.data()).u16();
        Octets.Writer w = new Octets.Writer();
        boolean member = path.segments().size() > 1 && path.segments().get(1) instanceof CipPath.Symbol;
        if (name.equals("Pump") && !member) {
            w.u16(0x02A0).u16(STRUCTURE_HANDLE).u32(1).u32(1_500);
        } else if (name.equals("Flags")) {
            w.u16(0xD3).u32(5);
        } else {
            w.u16(0xC4);
            for (int i = 0; i < count; i++) {
                w.u32(name.equals("Setpoint") ? 1_500 : 42);
            }
        }
        return ok(request, w.toBytes());
    }

    private static MessageRouter.Reply tagList(MessageRouter.Request request) {
        Octets.Writer w = new Octets.Writer();
        w.u32(1).u16(7).latin1("Counter").u16(0xC4);
        w.u32(2).u16(4).latin1("Pump").u16(0x8000 | TEMPLATE_ID);
        return ok(request, w.toBytes());
    }

    private static MessageRouter.Reply template(MessageRouter.Request request) {
        Octets.Writer definition = new Octets.Writer()
                .u16(0).u16(0xC1).u32(0)
                .u16(0).u16(0xC4).u32(4)
                .latin1("Pump").u8(0).latin1("Running").u8(0).latin1("Speed").u8(0);
        if (request.service() == 0x03) {
            Octets.Writer w = new Octets.Writer().u16(4)
                    .u16(1).u16(0).u16(STRUCTURE_HANDLE)
                    .u16(2).u16(0).u16(2)
                    .u16(4).u16(0).u32((definition.size() + 23 + 3) / 4)
                    .u16(5).u16(0).u32(8);
            return ok(request, w.toBytes());
        }
        return ok(request, definition.toBytes());
    }

    @Override
    public void close() throws IOException {
        device.close();
    }
}
