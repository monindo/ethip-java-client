package com.monindo.protocol.ethip.client.internal;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.ConnectionClosedException;
import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.EthipException;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.IdentityItem;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.support.MessageRedaction;
import com.monindo.protocol.ethip.transport.UdpSocket;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BiFunction;

/** One ListIdentity exchange on UDP: send, collect for a window, close. */
public final class Discovery {

    private static final int MAX_DELAY_MILLIS = 2_000;

    private Discovery() {
    }

    /**
     * Sends one ListIdentity request and collects the replies until the window ends. A device that answers twice gives
     * one entry. A reply after {@code maxEntries} devices is dropped and counted as {@code SECURITY_OVERLOAD}.
     *
     * @param <T>         the type of an entry
     * @param core        the shared state of the client
     * @param destination the unicast or broadcast address
     * @param window      how long to collect the replies
     * @param maxEntries  the most devices to keep
     * @param random      random bits for the sender context; the low 16 bits are replaced
     * @param entry       makes an entry from the address and the identity of a device
     * @return the entries, when the window ends; {@link ConnectionClosedException} if the client is closed or the
     *         socket fails
     */
    public static <T> CompletableFuture<List<T>> run(Core core, InetSocketAddress destination, Duration window,
            int maxEntries, long random, BiFunction<InetSocketAddress, DeviceIdentity, T> entry) {
        CompletableFuture<List<T>> result = new CompletableFuture<>();
        // The first two octets of the context are the longest time a device may wait before it answers.
        long delay = Math.min(MAX_DELAY_MILLIS, Math.max(1, window.toMillis() / 2));
        long context = random & ~0xFFFFL | delay;
        try {
            core.loop().execute(() -> start(core, destination, window, maxEntries, context, entry, result));
        } catch (RejectedExecutionException e) {
            result.completeExceptionally(new ConnectionClosedException("client closed"));
        }
        return result;
    }

    private static <T> void start(Core core, InetSocketAddress destination, Duration window, int maxEntries,
            long context, BiFunction<InetSocketAddress, DeviceIdentity, T> entry, CompletableFuture<List<T>> result) {
        Map<InetSocketAddress, T> found = new LinkedHashMap<>();
        try {
            UdpSocket socket = UdpSocket.open(core.loop(), new InetSocketAddress("0.0.0.0", 0), true,
                    (from, octets) -> core.receive(from, () -> octets, MessageRedaction.Layer.ENCAPSULATION,
                            "udp", true, () -> {
                        DeviceIdentity identity = read(core, from, octets, context);
                        if (identity == null) {
                            return;
                        }
                        if (found.size() >= maxEntries && !found.containsKey(from)) {
                            core.diagnostics().emit(DiagnosticEvent.Type.SECURITY_OVERLOAD, from.toString(),
                                    "discovery answer dropped; see ClientLimits discoveryEntries");
                            return;
                        }
                        core.diagnostics().count(DiagnosticEvent.Type.DISCOVERY);
                        found.put(from, entry.apply(from, identity));
                    }));
            socket.send(Encapsulation.request(Encapsulation.LIST_IDENTITY, 0, context, CipData.empty()).encode(),
                    destination);
            core.loop().schedule(window, () -> {
                socket.close();
                core.succeed(result, new ArrayList<>(found.values()));
            });
        } catch (IOException | RuntimeException e) {
            core.fail(result, new ConnectionClosedException("discovery failed: " + e.getMessage()));
        }
    }

    private static DeviceIdentity read(Core core, InetSocketAddress from, byte[] octets, long context) {
        try {
            Encapsulation m = Encapsulation.decode(octets);
            if (m.command() == Encapsulation.LIST_IDENTITY && m.status() == 0 && m.senderContext() == context) {
                for (Cpf.Item item : Cpf.decode(Octets.Reader.of(m.data()))) {
                    if (item.type() == Cpf.LIST_IDENTITY) {
                        return IdentityItem.decode(item.data()).identity();
                    }
                }
            }
            core.diagnostics().emit(DiagnosticEvent.Type.SECURITY_UNMATCHED, from.toString(), "not a discovery reply");
        } catch (EthipException e) {
            core.diagnostics().emit(DiagnosticEvent.Type.SECURITY_MALFORMED, from.toString(), e.getMessage());
        }
        return null;
    }
}
