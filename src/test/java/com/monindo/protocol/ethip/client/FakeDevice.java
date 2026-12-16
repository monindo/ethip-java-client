package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipStatus;
import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.EPath;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.IdentityItem;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.MultipleService;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.codec.SockaddrInfo;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;

/**
 * A scripted device on the loopback. It answers the encapsulation and connection layers; a test gives the object
 * behaviour, and can change or suppress any reply to play a faulty device.
 */
@SuppressWarnings("exports") // test code: the codec types are those of the module under test
public final class FakeDevice implements AutoCloseable {

    public static final DeviceIdentity IDENTITY = new DeviceIdentity(0xFFFF, 12, 1, 1, 1, 0, 99, "fake", 3);

    /** Service and path to reply. */
    public volatile BiFunction<MessageRouter.Request, CipPath, MessageRouter.Reply> objects =
            (request, path) -> reply(request.service(), 0, new byte[] {1, 0});
    /** Changes a reply before it is sent; a null result sends nothing. */
    public volatile UnaryOperator<Encapsulation> tamper = m -> m;
    /** Changes the octets of a TCP reply, to break the framing. */
    public volatile UnaryOperator<byte[]> wire = octets -> octets;
    /** General and extended status of the next Forward_Opens. */
    public final List<CipStatus> openStatus = new CopyOnWriteArrayList<>();
    public final List<Encapsulation> received = new CopyOnWriteArrayList<>();
    public final List<ConnectionManager.ForwardOpen> opens = new CopyOnWriteArrayList<>();
    public volatile boolean closeOnRequest;
    /** Sends CIP replies without the reply bit, as some devices do. */
    public volatile boolean omitReplyBit;
    /** Multicast group that the next Forward_Open replies name, or null. */
    public volatile InetAddress group;
    /** Packet interval that the device grants, or -1 to grant what is asked. */
    public volatile long grantMicros = -1;
    /** Connection id of the data of the device, or 0 to keep the one of the request. */
    public volatile long producedId;
    public final List<CipData> closes = new CopyOnWriteArrayList<>();

    private final ServerSocket server;
    private final DatagramSocket udp;
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();
    private volatile long toConnectionId;

    public FakeDevice() throws IOException {
        server = new ServerSocket(0, 16, InetAddress.getLoopbackAddress());
        udp = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        Thread.ofVirtual().start(this::accept);
        Thread.ofVirtual().start(this::datagrams);
    }

    public InetSocketAddress address() {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getLocalPort());
    }

    public InetSocketAddress udpAddress() {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), udp.getLocalPort());
    }

    public static MessageRouter.Reply reply(int service, int status, byte[] data) {
        return new MessageRouter.Reply(service, CipStatus.of(status), CipData.of(data));
    }

    private void accept() {
        try {
            while (true) {
                Socket s = server.accept();
                sockets.add(s);
                Thread.ofVirtual().start(() -> serve(s));
            }
        } catch (IOException closed) {
            // End of the test.
        }
    }

    private void serve(Socket socket) {
        try (socket) {
            DataInputStream in = new DataInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();
            while (true) {
                byte[] header = in.readNBytes(24);
                if (header.length < 24) {
                    return;
                }
                byte[] message = java.util.Arrays.copyOf(header, 24 + ((header[2] & 0xFF) | (header[3] & 0xFF) << 8));
                in.readFully(message, 24, message.length - 24);
                Encapsulation request = Encapsulation.decode(message);
                received.add(request);
                if (closeOnRequest && request.command() != Encapsulation.REGISTER_SESSION) {
                    return;
                }
                Encapsulation reply = answer(request);
                reply = reply == null ? null : tamper.apply(reply);
                if (reply != null) {
                    out.write(wire.apply(reply.encode()));
                    out.flush();
                }
            }
        } catch (IOException closed) {
            // The client closed the connection.
        }
    }

    private void datagrams() {
        byte[] buffer = new byte[600];
        try {
            while (true) {
                DatagramPacket p = new DatagramPacket(buffer, buffer.length);
                udp.receive(p);
                Encapsulation request = Encapsulation.decode(java.util.Arrays.copyOf(buffer, p.getLength()));
                Encapsulation reply = tamper.apply(identity(request));
                if (reply != null) {
                    byte[] out = reply.encode();
                    udp.send(new DatagramPacket(new byte[] {1, 2, 3}, 3, p.getSocketAddress()));
                    udp.send(new DatagramPacket(out, out.length, p.getSocketAddress()));
                }
            }
        } catch (IOException closed) {
            // End of the test.
        }
    }

    private Encapsulation identity(Encapsulation request) {
        CipData item = IdentityItem.encode(address(), IDENTITY);
        return request.reply(0, 0, Cpf.encode(List.of(new Cpf.Item(Cpf.LIST_IDENTITY, item))));
    }

    private Encapsulation answer(Encapsulation request) {
        switch (request.command()) {
            case Encapsulation.REGISTER_SESSION:
                return request.reply(0x1234, 0, request.data());
            case Encapsulation.LIST_IDENTITY:
                return identity(request).reply(request.session(), 0, identity(request).data());
            case Encapsulation.SEND_RR_DATA: {
                CipData mr = Cpf.unconnectedData(Cpf.parseMessage(request.data()));
                CipData answer = route(mr);
                List<Cpf.Item> items = new ArrayList<>(List.of(new Cpf.Item(Cpf.NULL_ADDRESS, CipData.empty()),
                        new Cpf.Item(Cpf.UNCONNECTED_DATA, answer)));
                if (group != null && (answer.unsigned(0, 1) & 0x7F) == ConnectionManager.FORWARD_OPEN) {
                    items.add(new Cpf.Item(Cpf.SOCKADDR_T_O,
                            SockaddrInfo.encode(new InetSocketAddress(group, 2222))));
                }
                return request.reply(request.session(), 0, Cpf.message(0, items));
            }
            case Encapsulation.SEND_UNIT_DATA: {
                Cpf.Connected c = Cpf.connectedData(Cpf.parseMessage(request.data()));
                return request.reply(request.session(), 0,
                        Cpf.connected(toConnectionId, c.sequence(), route(c.messageRouter())));
            }
            default:
                return null;
        }
    }

    private CipData route(CipData message) {
        MessageRouter.Request request = MessageRouter.parseRequest(message);
        CipPath path = EPath.decode(request.path().bytes());
        if (path.equals(ConnectionManager.PATH)) {
            return encode(connectionManager(request));
        }
        if (request.service() == MultipleService.SERVICE) {
            List<CipData> replies = new ArrayList<>();
            MultipleService.decode(request.data()).forEach(m -> replies.add(route(m)));
            return encode(new MessageRouter.Reply(request.service(), CipStatus.SUCCESS,
                    MultipleService.encode(replies)));
        }
        return encode(objects.apply(request, path));
    }

    private CipData encode(MessageRouter.Reply reply) {
        byte[] octets = MessageRouter.reply(reply).bytes();
        if (omitReplyBit) {
            octets[0] &= 0x7F;
        }
        return CipData.of(octets);
    }

    private MessageRouter.Reply connectionManager(MessageRouter.Request request) {
        if (request.service() == ConnectionManager.UNCONNECTED_SEND) {
            CipData inner = ConnectionManager.decodeUnconnectedSend(request.data()).request();
            return MessageRouter.parseReply(route(inner), !omitReplyBit);
        }
        if (request.service() == ConnectionManager.FORWARD_CLOSE) {
            var triad = ConnectionManager.decodeForwardClose(request.data());
            closes.add(request.data());
            return new MessageRouter.Reply(request.service(), CipStatus.SUCCESS,
                    ConnectionManager.forwardCloseReply(triad));
        }
        boolean large = request.service() == ConnectionManager.LARGE_FORWARD_OPEN;
        var open = ConnectionManager.decodeForwardOpen(request.data(), large);
        opens.add(open);
        if (!openStatus.isEmpty()) {
            CipStatus status = openStatus.remove(0);
            if (!status.isSuccess()) {
                return new MessageRouter.Reply(request.service(), status, ConnectionManager.failure(open.triad()));
            }
        }
        toConnectionId = open.toConnectionId();
        return new MessageRouter.Reply(request.service(), CipStatus.SUCCESS, ConnectionManager.encode(
                new ConnectionManager.Opened(77, producedId != 0 ? producedId : open.toConnectionId(), open.triad(),
                        grantMicros < 0 ? open.otRpiMicros() : grantMicros,
                        grantMicros < 0 ? open.toRpiMicros() : grantMicros)));
    }

    public static byte[] u16(int value) {
        return new Octets.Writer().u16(value).toBytes();
    }

    /** Ends the TCP connections. */
    public void drop() throws IOException {
        for (Socket s : sockets) {
            s.close();
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
        udp.close();
        drop();
    }
}
