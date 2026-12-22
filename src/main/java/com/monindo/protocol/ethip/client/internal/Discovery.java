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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BiFunction;

/** One ListIdentity exchange on UDP: send, collect for a window, close. */
public final class Discovery {

    private static final int MAX_DELAY_MILLIS = 2_000;

    private final Core core;
    /** One entry for each discovery that still collects: it ends that discovery. Loop thread only. */
    private final Set<Runnable> collecting = new LinkedHashSet<>();
    private boolean closed;

    /**
     * No discovery runs yet.
     *
     * @param core the shared state of the client
     */
    public Discovery(Core core) {
        this.core = core;
    }

    /**
     * Sends ListIdentity and collects the replies for the window.
     *
     * @param destination a device or a broadcast address
     * @param window      how long to collect
     * @param maxEntries  largest number of devices
     * @param random      the random part of the sender context
     * @param entry       makes one result from the source and the identity
     * @param <T>         the type of one result
     * @return the results, after the window
     */
    public <T> CompletableFuture<List<T>> run(InetSocketAddress destination, Duration window, int maxEntries,
            long random, BiFunction<InetSocketAddress, DeviceIdentity, T> entry) {
        CompletableFuture<List<T>> result = new CompletableFuture<>();
        // The first two octets of the context are the longest time a device may wait before it answers.
        long delay = Math.min(MAX_DELAY_MILLIS, Math.max(1, window.toMillis() / 2));
        long context = random & ~0xFFFFL | delay;
        try {
            core.loop().execute(() -> start(destination, window, maxEntries, context, entry, result));
        } catch (RejectedExecutionException e) {
            result.completeExceptionally(new ConnectionClosedException("client closed"));
        }
        return result;
    }

    /** Fails the discoveries that still collect, and every later one. Loop thread only. */
    public void close() {
        closed = true;
        List.copyOf(collecting).forEach(Runnable::run);
        collecting.clear();
    }

    private <T> void start(InetSocketAddress destination, Duration window, int maxEntries, long context,
            BiFunction<InetSocketAddress, DeviceIdentity, T> entry, CompletableFuture<List<T>> result) {
        if (closed) {
            core.fail(result, new ConnectionClosedException("client closed"));
            return;
        }
        Map<InetSocketAddress, T> found = new LinkedHashMap<>();
        UdpSocket socket = null;
        try {
            socket = UdpSocket.open(core.loop(), new InetSocketAddress("0.0.0.0", 0), true,
                    (from, octets) -> core.receive(from, () -> octets, MessageRedaction.Layer.ENCAPSULATION,
                            "udp", true, () -> collect(from, octets, context, maxEntries, entry, found)));
            socket.send(Encapsulation.request(Encapsulation.LIST_IDENTITY, 0, context, CipData.empty()).encode(),
                    destination);
        } catch (IOException | RuntimeException e) {
            if (socket != null) {
                socket.close();
            }
            core.fail(result, new ConnectionClosedException("discovery failed: " + e.getMessage()));
            return;
        }
        UdpSocket open = socket;
        Runnable abort = () -> {
            open.close();
            core.fail(result, new ConnectionClosedException("client closed"));
        };
        collecting.add(abort);
        core.loop().schedule(window, () -> {
            if (collecting.remove(abort)) {
                open.close();
                core.succeed(result, new ArrayList<>(found.values()));
            }
        });
    }

    private <T> void collect(InetSocketAddress from, byte[] octets, long context, int maxEntries,
            BiFunction<InetSocketAddress, DeviceIdentity, T> entry, Map<InetSocketAddress, T> found) {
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
