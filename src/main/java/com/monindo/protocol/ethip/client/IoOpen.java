package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.client.internal.IoEngine;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.EPath;
import com.monindo.protocol.ethip.codec.IoDatagram;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.SockaddrInfo;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** The Forward_Open of an I/O connection and the reading of its reply. */
final class IoOpen {

    private static final int ASSEMBLY_CLASS = 4;
    private static final int SEQUENCE_OCTETS = 2;
    private static final long SHORTEST_GRANT_MICROS = 1_000;
    private static final long LONGEST_GRANT_MICROS = 10_000_000;

    private final IoOptions options;
    private final ConnectionManager.ForwardOpen request;
    private final CipData path;

    IoOpen(EthipTarget target, IoOptions options, ConnectionManager.Triad triad, long toId) {
        this.options = options;
        this.path = path(target, options);
        int outputSize = SEQUENCE_OCTETS + header(options.outputRunIdleHeader()) + options.outputSize();
        int inputSize = SEQUENCE_OCTETS + header(options.inputRunIdleHeader()) + options.inputSize();
        boolean large = Math.max(outputSize, inputSize) > ConnectionManager.MAX_SMALL_SIZE;
        int priority = options.priority().ordinal();
        this.request = new ConnectionManager.ForwardOpen(large, 0, toId, triad, options.timeoutMultiplier(),
                options.outputInterval().toNanos() / 1_000,
                ConnectionManager.parameters(ConnectionManager.POINT_TO_POINT, priority, outputSize, large),
                options.inputInterval().toNanos() / 1_000,
                ConnectionManager.parameters(options.multicast() ? ConnectionManager.MULTICAST
                        : ConnectionManager.POINT_TO_POINT, priority, inputSize, large),
                ConnectionManager.CLASS_1_TRIGGER, path);
    }

    private static int header(boolean runIdle) {
        return runIdle ? IoDatagram.RUN_IDLE_OCTETS : 0;
    }

    private static CipData path(EthipTarget target, IoOptions options) {
        List<CipPath.Segment> segments = new ArrayList<>(target.route().hops());
        options.electronicKey().ifPresent(segments::add);
        segments.add(new CipPath.Logical(CipPath.LogicalType.CLASS, ASSEMBLY_CLASS));
        segments.add(new CipPath.Logical(CipPath.LogicalType.INSTANCE, options.configurationInstance()));
        segments.add(new CipPath.Logical(CipPath.LogicalType.CONNECTION_POINT, options.outputPoint()));
        segments.add(new CipPath.Logical(CipPath.LogicalType.CONNECTION_POINT, options.inputPoint()));
        if (options.configurationData().length() > 0) {
            segments.add(new CipPath.Data(options.configurationData()));
        }
        return CipData.of(EPath.encode(new CipPath(segments)));
    }

    ConnectionManager.Triad triad() {
        return request.triad();
    }

    CipData path() {
        return path;
    }

    int service() {
        return request.large() ? ConnectionManager.LARGE_FORWARD_OPEN : ConnectionManager.FORWARD_OPEN;
    }

    CipData message() {
        return MessageRouter.request(service(), ConnectionManager.PATH, ConnectionManager.encode(request));
    }

    /**
     * What a success reply asks the client to do.
     *
     * @param setup          the traffic of the connection
     * @param outputInterval interval at which the client sends
     * @param inputInterval  interval at which the device sends
     */
    record Granted(IoEngine.Setup setup, Duration outputInterval, Duration inputInterval) {
    }

    /** A device may grant another interval: an absurd one is kept in bounds, so that it cannot flood the client. */
    private static Duration granted(long micros, long requested) {
        long value = micros == 0 ? requested : micros;
        return Duration.ofNanos(Math.clamp(value, SHORTEST_GRANT_MICROS, LONGEST_GRANT_MICROS) * 1_000);
    }

    Granted read(ConnectionManager.Opened opened, List<Cpf.Item> items, InetSocketAddress target,
            EthipClient.IoCallbacks callbacks) {
        if (!opened.triad().equals(request.triad())
                || !options.multicast() && opened.toConnectionId() != request.toConnectionId()) {
            throw new MalformedMessageException("Forward_Open reply names another connection");
        }
        InetSocketAddress group = null;
        if (options.multicast()) {
            for (Cpf.Item item : items) {
                if (item.type() == Cpf.SOCKADDR_T_O) {
                    group = SockaddrInfo.decode(item.data());
                    // Only the administratively scoped block: a device cannot make the client join another group.
                    if ((group.getAddress().getAddress()[0] & 0xFF) != 239) {
                        throw new MalformedMessageException("multicast group outside 239.0.0.0/8");
                    }
                }
            }
        }
        Duration output = granted(opened.otApiMicros(), request.otRpiMicros());
        Duration input = granted(opened.toApiMicros(), request.toRpiMicros());
        // The destination of the output is the device itself: a Sockaddr Info item of the reply is not followed.
        return new Granted(new IoEngine.Setup(target, opened.otConnectionId(), opened.toConnectionId(), output,
                input.multipliedBy(4L << options.timeoutMultiplier()), options.outputSize(),
                options.outputRunIdleHeader(), options.inputSize(), options.inputRunIdleHeader(), group,
                callbacks.input(), callbacks.ended(), callbacks.timedOut()), output, input);
    }
}
