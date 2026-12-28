package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.AttributeId;
import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipException;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipStatus;
import com.monindo.protocol.ethip.ClassId;
import com.monindo.protocol.ethip.ConnectionClosedException;
import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.EthipException;
import com.monindo.protocol.ethip.EthipTimeoutException;
import com.monindo.protocol.ethip.InstanceId;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.OverloadException;
import com.monindo.protocol.ethip.ServiceCode;
import com.monindo.protocol.ethip.client.internal.Core;
import com.monindo.protocol.ethip.client.internal.Discovery;
import com.monindo.protocol.ethip.client.internal.IoEngine;
import com.monindo.protocol.ethip.client.internal.ReportingChannel;
import com.monindo.protocol.ethip.client.internal.Session;
import com.monindo.protocol.ethip.client.logix.LogixClient;
import com.monindo.protocol.ethip.client.pccc.PcccClient;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.EPath;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.IdentityItem;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.codec.TagCodec;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.diagnostics.DiagnosticListener;
import com.monindo.protocol.ethip.diagnostics.Statistics;
import com.monindo.protocol.ethip.support.AnomalyReports;
import com.monindo.protocol.ethip.support.Diagnostics;
import com.monindo.protocol.ethip.transport.EventLoop;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * An EtherNet/IP originator: the client that sends requests to devices. One client talks to at most
 * {@link #MAX_TARGETS} devices, with one TCP connection and one session to each device.
 *
 * <h2>Life cycle</h2>
 * <ol>
 * <li>{@link #builder()} starts the configuration, and {@link Builder#build()} creates the client.</li>
 * <li>{@link #connect()} starts the threads of the client. It opens no socket: the first request to a device opens
 *     the TCP connection and the session to that device.</li>
 * <li>The other methods send requests. Each one returns a {@link CompletionStage} at once.</li>
 * <li>{@link #close()} ends every session and fails the requests that wait. Use a try-with-resources
 *     statement.</li>
 * </ol>
 * {@snippet class=JavadocSnippetsTest region=quick-start}
 *
 * <h2>Configuration</h2>
 * The builder sets the identity of the client, the bounds, the retries of reads, the executor of the callbacks and
 * the diagnostics. Every setting has a safe default, except the originator identity, which connections and PCCC
 * need.
 * {@snippet class=JavadocSnippetsTest region=configure}
 *
 * <h2>Results and errors</h2>
 * <table class="striped">
 * <caption>Why a returned stage fails</caption>
 * <thead>
 * <tr><th scope="col">Exception</th><th scope="col">Cause</th></tr>
 * </thead>
 * <tbody>
 * <tr><th scope="row">{@link CipException}</th><td>The device refused the request. A method that returns a
 *     {@link ServiceReply} gives the status in the reply instead.</td></tr>
 * <tr><th scope="row">{@link EthipTimeoutException}</th><td>No answer before the
 *     {@linkplain ClientLimits#requestTimeout() request timeout}. The time counts from the call, so it includes
 *     the connection set-up and the wait in the queue.</td></tr>
 * <tr><th scope="row">{@link ConnectionClosedException}</th><td>The TCP connection did not open or ended, or the
 *     client was closed.</td></tr>
 * <tr><th scope="row">{@link OverloadException}</th><td>Too many requests wait for one device
 *     ({@link ClientLimits#queuedRequestsPerConnection()}).</td></tr>
 * <tr><th scope="row">{@link MalformedMessageException}</th><td>The reply does not follow the protocol or is
 *     over a bound.</td></tr>
 * <tr><th scope="row">{@link com.monindo.protocol.ethip.EncapsulationException}</th><td>The device refused the
 *     encapsulated message.</td></tr>
 * </tbody>
 * </table>
 *
 * <p>Some failures come at once, before any traffic: {@link IllegalStateException} before {@link #connect()} or
 * without the originator identity that a method needs, {@link IllegalArgumentException} for a value out of range,
 * and {@link OverloadException} for a new device when the client already talks to {@link #MAX_TARGETS}
 * devices. After {@link #close()}, a new request fails with {@link ConnectionClosedException}.
 *
 * <h2>Threads</h2>
 * The client is safe for use by many threads. The returned stages complete, and the listeners run, on the callback
 * executor: one thread of the client, unless {@link Builder#callbackExecutor(Executor)} gives another one. Do not
 * block in a callback: a {@code join()} there waits for a stage that the same thread must complete, so it never
 * returns.
 * {@snippet class=JavadocSnippetsTest region=async}
 *
 * <h2>Writes and retries</h2>
 * The client changes a device only in the methods that say so: {@link #setAttribute setAttribute},
 * {@link #send send} with a service that changes the device, {@link #openIo openIo}, and the write methods of the
 * tag clients. With {@link Builder#retries(int)}, the client sends a read again after a timeout or a lost connection.
 * It never sends a write again.
 *
 * <p>EtherNet/IP does not authenticate devices. Use the client on a network that only trusted devices can reach.
 */
public final class EthipClient implements AutoCloseable {

    /**
     * Largest number of devices that one client talks to. A request to one more device throws
     * {@link OverloadException}. Use a second client to talk to more devices.
     */
    public static final int MAX_TARGETS = 64;
    private static final int UNCONNECTED_OCTETS = 504;
    private static final int SMALL_CONNECTION = 511;
    private static final int FALLBACK_SIZE = 504;
    private static final int RR_TIMEOUT_SECONDS = 10;
    private static final int IO_PORT = 2222;
    /** Get_Attributes_All, Get_Attribute_List and Get_Attribute_Single: they read on every object. */
    private static final Set<Integer> COMMON_READS = Set.of(0x01, 0x03, 0x0E);
    /** Read Tag, Read Tag Fragmented and Get_Instance_Attribute_List: each object gives its own meaning to them. */
    private static final Set<Integer> TAG_READS =
            Set.of(TagCodec.READ, TagCodec.READ_FRAGMENTED, TagCodec.INSTANCE_LIST);
    private static final int SERVICE_NOT_SUPPORTED = 0x08;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_IDENTITIES = 256;

    private final Builder config;
    private final AtomicInteger serials = new AtomicInteger(RANDOM.nextInt(0x10000));
    private final Map<InetSocketAddress, Session> sessions = new ConcurrentHashMap<>();
    private final Map<EthipTarget, LogixClient> logix = new ConcurrentHashMap<>();
    private final Map<EthipTarget, PcccClient> pccc = new ConcurrentHashMap<>();
    /** What ListIdentity told of each device, for the anomaly reports. */
    private final Map<InetAddress, AnomalyReports.PeerIdentity> identities = new ConcurrentHashMap<>();
    private volatile Core core;
    private ExecutorService ownCallbacks;
    // Volatile, not read under the lock: close() holds the lock while it waits for the I/O thread, which reads both.
    private volatile Diagnostics diagnostics;
    private volatile IoEngine io;
    private volatile Discovery discovery;
    private volatile boolean closed;

    private EthipClient(Builder config) {
        this.config = config;
    }

    /**
     * Starts the configuration of a client.
     *
     * @return a builder with the default settings
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * The configuration of a client. Each setter checks its value at once. {@link #build()} can be called more than
     * once: each client gets a copy of the configuration.
     */
    public static final class Builder {

        private int vendorId = -1;
        private long originatorSerial;
        private ClientLimits limits = ClientLimits.defaults();
        private int retries;
        private boolean lenientReplies;
        private boolean anomalyReports;
        private int ioLocalPort = IO_PORT;
        private int ioRemotePort = IO_PORT;
        private Executor callbacks;
        private DiagnosticListener listener = e -> {
        };

        private Builder() {
        }

        private Builder(Builder other) {
            vendorId = other.vendorId;
            originatorSerial = other.originatorSerial;
            limits = other.limits;
            retries = other.retries;
            lenientReplies = other.lenientReplies;
            anomalyReports = other.anomalyReports;
            ioLocalPort = other.ioLocalPort;
            ioRemotePort = other.ioRemotePort;
            callbacks = other.callbacks;
            listener = other.listener;
        }

        /**
         * Sets the identity that names this originator in CIP connections and PCCC requests. A device uses it to
         * tell the connections of two originators apart. {@link #openConnection openConnection},
         * {@link #openIo openIo} and {@link #pccc(EthipTarget)} need it; without it they throw
         * {@link IllegalStateException}.
         *
         * @param vendor the vendor id of the application, assigned by ODVA, 0 to 0xFFFF
         * @param serial a serial number that is unique for this vendor id, 0 to 0xFFFF_FFFF
         * @return this builder
         * @throws IllegalArgumentException if a value is out of range
         */
        public Builder originator(int vendor, long serial) {
            if (vendor < 0 || vendor > 0xFFFF || serial < 0 || serial > 0xFFFF_FFFFL) {
                throw new IllegalArgumentException("originator out of range");
            }
            this.vendorId = vendor;
            this.originatorSerial = serial;
            return this;
        }

        /**
         * Replaces all bounds. The default is {@link ClientLimits#defaults()}.
         *
         * @param newLimits the bounds
         * @return this builder
         */
        public Builder limits(ClientLimits newLimits) {
            this.limits = Objects.requireNonNull(newLimits, "limits");
            return this;
        }

        /**
         * Sets how often the client sends a read again after a timeout or a lost connection.
         *
         * <p>It applies to the unconnected requests of the services that only read. These are Get_Attributes_All,
         * Get_Attribute_List and Get_Attribute_Single of any object. These are also Read Tag, Read Tag Fragmented and
         * Get_Instance_Attribute_List, when the request path starts with a tag name or with the Symbol or Template
         * class. Another object can use the codes of these three tag services to change the device, so the client
         * does not send them again there.
         *
         * <p>The client never sends again another service, a PCCC command, or a request over a
         * {@link CipConnection}. A write is never sent again.
         *
         * @param count 0 to 5, default 0
         * @return this builder
         * @throws IllegalArgumentException if {@code count} is not 0 to 5
         */
        public Builder retries(int count) {
            if (count < 0 || count > 5) {
                throw new IllegalArgumentException("retries out of range");
            }
            this.retries = count;
            return this;
        }

        /**
         * Accepts CIP replies whose service code does not have the reply bit (0x80). A device that sends such
         * replies does not follow the protocol, and the client refuses them by default. Set this only for a device
         * that you know and that you cannot correct. The reply must still match the request.
         *
         * <p>When the client refuses such a reply, the request fails with {@link MalformedMessageException}, and the
         * message names this setting.
         *
         * @param accept true to accept these replies, default false
         * @return this builder
         */
        public Builder acceptRepliesWithoutReplyBit(boolean accept) {
            this.lenientReplies = accept;
            return this;
        }

        /**
         * Logs a report when a device sends a message that does not follow the protocol. Each report is one WARNING
         * line on the {@link System.Logger} named {@code com.monindo.protocol.ethip.anomaly}: a link to open an
         * issue, then the report as JSON. The report holds the message, with IP addresses, tag names and process data
         * removed. The client never sends a report: you read the line and you open the issue.
         *
         * @param enabled true to log the reports, default false
         * @return this builder
         */
        public Builder anomalyReports(boolean enabled) {
            this.anomalyReports = enabled;
            return this;
        }

        /** For tests on one host, where the two sides cannot both use port 2222. */
        Builder ioPorts(int local, int remote) {
            this.ioLocalPort = local;
            this.ioRemotePort = remote;
            return this;
        }

        /**
         * Sets the executor that completes the returned stages and runs the listeners. Without one, the client uses
         * one thread of its own, which {@link #close()} stops. The client does not shut down an executor that you
         * give.
         *
         * <p>Give an executor with several threads when the callbacks do long work. Do not block in a callback in
         * any case.
         *
         * @param executor the executor
         * @return this builder
         */
        public Builder callbackExecutor(Executor executor) {
            this.callbacks = Objects.requireNonNull(executor, "executor");
            return this;
        }

        /**
         * Sets the receiver of the diagnostic events. The default listener does nothing; the counters of
         * {@link EthipClient#statistics()} count the events in any case.
         *
         * @param diagnosticListener the listener; it runs on the callback executor
         * @return this builder
         */
        public Builder diagnostics(DiagnosticListener diagnosticListener) {
            this.listener = Objects.requireNonNull(diagnosticListener, "listener");
            return this;
        }

        /**
         * Creates a client with a copy of this configuration.
         *
         * @return a client that is not connected yet: call {@link EthipClient#connect()}
         */
        public EthipClient build() {
            return new EthipClient(new Builder(this));
        }
    }

    /**
     * Starts the client: its network thread, and its callback thread when no executor was given. No socket opens
     * before the first request. A second call does nothing.
     *
     * @throws IllegalStateException if the client is closed
     */
    public synchronized void connect() {
        if (closed) {
            throw new IllegalStateException("client closed");
        }
        if (core != null) {
            return;
        }
        Executor callbacks = config.callbacks;
        if (callbacks == null) {
            ownCallbacks = Executors.newSingleThreadExecutor(
                    Thread.ofPlatform().name("ethip-client-callback").daemon(true).factory());
            callbacks = ownCallbacks;
        }
        diagnostics = new Diagnostics(config.listener, callbacks);
        AnomalyReports anomalies = null;
        if (config.anomalyReports) {
            anomalies = new AnomalyReports("client", callbacks, AnomalyReports.systemLogger(),
                    Map.of("acceptRepliesWithoutReplyBit", config.lenientReplies), System::nanoTime);
            anomalies.library("ethip-client", EthipClient.class);
            anomalies.identities(peer -> identities.get(peer.getAddress()));
            diagnostics.reporter(anomalies::reported);
        }
        core = new Core(EventLoop.start("ethip-client-io", diagnostics), diagnostics, callbacks,
                config.limits.requestTimeout(), config.limits.requestsInFlightPerConnection(),
                config.limits.queuedRequestsPerConnection(), anomalies);
        io = new IoEngine(core, config.ioLocalPort, config.ioRemotePort);
        discovery = new Discovery(core);
    }

    /**
     * Ends every session, stops every I/O connection and fails every request that waits with
     * {@link ConnectionClosedException}. It does not send Forward_Close: close the connections first when the
     * device must free them at once. A second call does nothing. A closed client cannot connect again.
     */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (core != null) {
            try {
                core.loop().execute(() -> {
                    engine().close();
                    discovery().close();
                    sessions.values().forEach(Session::close);
                });
            } catch (RejectedExecutionException e) {
                sessions.clear();
            }
            core.loop().close();
        }
        if (ownCallbacks != null) {
            ownCallbacks.shutdown();
        }
    }

    /**
     * Returns the number of diagnostic events of each type since {@link #connect()}.
     *
     * @return a snapshot; all counts are 0 before {@link #connect()}
     */
    public Statistics statistics() {
        Diagnostics d = diagnostics;
        return d == null ? new Statistics(Map.of()) : d.statistics();
    }

    private Core core() {
        Core c = core;
        if (c == null) {
            throw new IllegalStateException("call connect() first");
        }
        return c;
    }

    private Session session(EthipTarget target) {
        Core c = core();
        Session s = sessions.get(target.address());
        if (s != null) {
            return s;
        }
        if (sessions.size() >= MAX_TARGETS) {
            throw new OverloadException("too many targets");
        }
        return sessions.computeIfAbsent(target.address(), a -> new Session(c, a));
    }

    // ---- requests

    /**
     * Returns the channel that sends unconnected requests to a target. Use it with
     * {@link MessageChannel#sendAll(List)}, or to give the target to code that takes a {@link MessageChannel}.
     *
     * @param target device and route
     * @return the channel; its requests behave as those of {@link #send(EthipTarget, ServiceRequest)}
     */
    public MessageChannel channel(EthipTarget target) {
        Objects.requireNonNull(target, "target");
        return new MessageChannel() {
            @Override
            public CompletionStage<ServiceReply> send(ServiceRequest request) {
                return EthipClient.this.send(target, request);
            }

            @Override
            public CompletionStage<List<ServiceReply>> sendAll(List<ServiceRequest> requests) {
                return Replies.sendAll(this, requests, r -> parseReply(r, target.address().toString()));
            }

            @Override
            public int maxRequestOctets() {
                return UNCONNECTED_OCTETS - (target.route().isEmpty() ? 0 : 16);
            }
        };
    }

    /**
     * Sends one unconnected request, through the route of the target. Use it for a service that the other methods
     * do not offer.
     * {@snippet class=JavadocSnippetsTest region=send}
     *
     * <p>The service decides whether the request changes the device. The client sends a request again only for the
     * services that read (see {@link Builder#retries(int)}).
     *
     * @param target  device and route
     * @param request the request; it can change the state of the device
     * @return the reply, whatever its CIP status: a refusal does not fail the stage. The stage fails for the other
     *         causes in the class description.
     * @throws IllegalStateException before {@link #connect()}
     */
    public CompletionStage<ServiceReply> send(EthipTarget target, ServiceRequest request) {
        CipData message = MessageRouter.request(request.service().value(), request.path(), request.data());
        CipData routed = target.route().isEmpty() ? message
                : ConnectionManager.unconnectedSend(message, target.route());
        int attempts = onlyReads(request) ? config.retries : 0;
        return attempt(session(target), request.service().value(), routed, attempts);
    }

    /**
     * Whether a request only reads, so that the client can send it again. A code of the tag services reads only on
     * a tag or on the Symbol and Template objects: on another object the same code can change the device.
     */
    private static boolean onlyReads(ServiceRequest request) {
        int service = request.service().value();
        if (COMMON_READS.contains(service)) {
            return true;
        }
        List<CipPath.Segment> path = request.path().segments();
        if (!TAG_READS.contains(service) || path.isEmpty()) {
            return false;
        }
        return path.get(0) instanceof CipPath.Symbol
                || path.get(0) instanceof CipPath.Logical first && first.type() == CipPath.LogicalType.CLASS
                        && (first.value() == TagCodec.SYMBOL_CLASS || first.value() == TagCodec.TEMPLATE_CLASS);
    }

    private CompletableFuture<ServiceReply> attempt(Session session, int service, CipData message, int retries) {
        CompletableFuture<ServiceReply> result = new CompletableFuture<>();
        unconnected(session, service, message).whenComplete((reply, failure) -> {
            if (failure == null) {
                result.complete(reply);
            } else if (retries > 0 && !isClosed()
                    && (failure instanceof EthipTimeoutException || failure instanceof ConnectionClosedException)) {
                attempt(session, service, message, retries - 1).whenComplete((r, f) -> {
                    if (f == null) {
                        result.complete(r);
                    } else {
                        result.completeExceptionally(f);
                    }
                });
            } else {
                result.completeExceptionally(failure);
            }
        });
        return result;
    }

    private boolean isClosed() {
        return closed;
    }

    private CompletableFuture<ServiceReply> unconnected(Session session, int service, CipData message) {
        return sendRrData(session, () -> message, (r, items) -> {
            // A routing failure answers with the service code of Unconnected_Send.
            boolean routing = r.service() == ConnectionManager.UNCONNECTED_SEND && !r.status().isSuccess();
            return r.service() == service || routing ? new ServiceReply(r.status(), r.data()) : null;
        });
    }

    /**
     * Sends one Message Router request in SendRRData.
     *
     * @param message builds the request when the session sends it, on the loop thread
     * @param match   reads the reply and its items; {@code null} means that the reply is for another request
     */
    private <T> CompletableFuture<T> sendRrData(Session session, Supplier<CipData> message,
            BiFunction<MessageRouter.Reply, List<Cpf.Item>, T> match) {
        return session.submit(Encapsulation.SEND_RR_DATA,
                () -> Cpf.unconnected(RR_TIMEOUT_SECONDS, message.get()), (reply, context) -> {
                    if (reply.senderContext() != context) {
                        return null;
                    }
                    List<Cpf.Item> items = Cpf.parseMessage(reply.data());
                    return match.apply(parseReply(Cpf.unconnectedData(items), session.peer()), items);
                });
    }

    /**
     * Reads the identity of a device with ListIdentity, on its TCP connection. With the anomaly reports on, the
     * client keeps the identity to name the device in a report.
     *
     * @param target the device; its route is not used
     * @return the identity that the device announces; it is not authenticated
     * @throws IllegalStateException before {@link #connect()}
     */
    public CompletionStage<DeviceIdentity> identify(EthipTarget target) {
        return session(target).submit(Encapsulation.LIST_IDENTITY, CipData::empty, (reply, context) -> {
            if (reply.senderContext() != context) {
                return null;
            }
            for (Cpf.Item item : Cpf.decode(Octets.Reader.of(reply.data()))) {
                if (item.type() == Cpf.LIST_IDENTITY) {
                    DeviceIdentity identity = IdentityItem.decode(item.data()).identity();
                    remember(target.address(), identity);
                    return identity;
                }
            }
            throw new MalformedMessageException("no identity item");
        });
    }

    /**
     * Sends ListIdentity on UDP and collects the replies during a time window. Any host on the network can answer,
     * and can answer anything: treat every field as untrusted.
     * {@snippet class=JavadocSnippetsTest region=discover}
     *
     * @param destination a device, or a broadcast address with {@link EthipTarget#DEFAULT_PORT}
     * @param window      how long to collect, more than 0 and at most one minute
     * @return the devices that answered, after the window; at most {@link ClientLimits#discoveryEntries()}. It
     *         fails with {@link ConnectionClosedException} when the client closes first or cannot send.
     * @throws IllegalArgumentException if {@code window} is out of range
     * @throws IllegalStateException    before {@link #connect()}
     */
    public CompletionStage<List<DiscoveredDevice>> discover(InetSocketAddress destination, Duration window) {
        Objects.requireNonNull(destination, "destination");
        if (window.isNegative() || window.isZero() || window.compareTo(Duration.ofMinutes(1)) > 0) {
            throw new IllegalArgumentException("window out of range");
        }
        return discovery().run(destination, window, config.limits.discoveryEntries(),
                RANDOM.nextLong(), (source, identity) -> {
                    remember(source, identity);
                    return new DiscoveredDevice(source, identity);
                });
    }

    private Discovery discovery() {
        Discovery d = discovery;
        if (d == null) {
            throw new IllegalStateException("call connect() first");
        }
        return d;
    }

    /** Keeps the identity of a device for the anomaly reports, when they are on. */
    private void remember(InetSocketAddress device, DeviceIdentity identity) {
        Core c = core;
        if (c != null && c.anomalies() != null
                && (identities.size() < MAX_IDENTITIES || identities.containsKey(device.getAddress()))) {
            identities.put(device.getAddress(), AnomalyReports.PeerIdentity.of(identity));
        }
    }

    /**
     * Reads one attribute with Get_Attribute_Single.
     * {@snippet class=JavadocSnippetsTest region=attributes}
     *
     * @param target    device and route
     * @param cls       class id
     * @param instance  instance id
     * @param attribute attribute id
     * @return the value, as the octets that the device sent; fails with {@link CipException} when the device
     *         refuses, for example 0x14 when the attribute does not exist
     * @throws IllegalStateException before {@link #connect()}
     */
    public CompletionStage<CipData> getAttribute(EthipTarget target, ClassId cls, InstanceId instance,
            AttributeId attribute) {
        return send(target, new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
                CipPath.of(cls, instance, attribute), CipData.empty())).thenApply(ServiceReply::requireSuccess);
    }

    /**
     * Reads all the attributes of an instance with Get_Attributes_All. The object defines which attributes the
     * reply holds and in which order.
     *
     * @param target   device and route
     * @param cls      class id
     * @param instance instance id
     * @return the values as one run of octets; fails with {@link CipException} when the device refuses
     * @throws IllegalStateException before {@link #connect()}
     */
    public CompletionStage<CipData> getAllAttributes(EthipTarget target, ClassId cls, InstanceId instance) {
        return send(target, new ServiceRequest(ServiceCode.GET_ATTRIBUTES_ALL, CipPath.of(cls, instance),
                CipData.empty())).thenApply(ServiceReply::requireSuccess);
    }

    /**
     * Writes one attribute with Set_Attribute_Single. <b>This changes the device.</b> The client never sends it
     * again.
     *
     * @param target    device and route
     * @param cls       class id
     * @param instance  instance id
     * @param attribute attribute id
     * @param value     the new value, in the octets of the attribute type
     * @return completes when the device has accepted the value; fails with {@link CipException} when the device
     *         refuses, for example 0x0E when the attribute is read-only. After a timeout, read the attribute to know
     *         whether the device took the value.
     * @throws IllegalStateException before {@link #connect()}
     */
    public CompletionStage<Void> setAttribute(EthipTarget target, ClassId cls, InstanceId instance,
            AttributeId attribute, CipData value) {
        return send(target, new ServiceRequest(ServiceCode.SET_ATTRIBUTE_SINGLE,
                CipPath.of(cls, instance, attribute), value)).thenApply(reply -> {
                    reply.requireSuccess();
                    return null;
                });
    }

    /**
     * Reads several attributes of one instance with one Get_Attribute_List. The reply does not give the size of each
     * value, so each {@link AttributeSpec} gives it.
     *
     * @param target     device and route
     * @param cls        class id
     * @param instance   instance id
     * @param attributes attributes with their value sizes, in the order to read them
     * @return one result for each attribute, in request order; an attribute that fails has its own status and does
     *         not fail the others. The stage fails with {@link MalformedMessageException} when the reply does not
     *         match the sizes.
     * @throws IllegalStateException before {@link #connect()}
     */
    public CompletionStage<List<AttributeResult>> getAttributeList(EthipTarget target, ClassId cls,
            InstanceId instance, List<AttributeSpec> attributes) {
        List<AttributeSpec> specs = List.copyOf(attributes);
        Octets.Writer w = new Octets.Writer().u16(specs.size());
        specs.forEach(s -> w.u16((int) s.attribute().value()));
        ServiceRequest request = new ServiceRequest(ServiceCode.GET_ATTRIBUTE_LIST, CipPath.of(cls, instance),
                w.toData());
        return send(target, request).thenApply(reply -> decoded(target.address(), ServiceCode.GET_ATTRIBUTE_LIST,
                reply, x -> attributes(specs, x)));
    }

    private static List<AttributeResult> attributes(List<AttributeSpec> specs, ServiceReply reply) {
        // 0x0A, attribute list error, still carries one status for each attribute.
        if (!reply.status().isSuccess() && reply.status().general() != 0x0A) {
            throw new CipException(reply.status());
        }
        Octets.Reader r = Octets.Reader.of(reply.data());
        if (r.u16() != specs.size()) {
            throw new MalformedMessageException("attribute count differs");
        }
        List<AttributeResult> out = new ArrayList<>();
        for (AttributeSpec s : specs) {
            if (r.u16() != s.attribute().value()) {
                throw new MalformedMessageException("attribute order differs");
            }
            int status = r.u16();
            out.add(new AttributeResult(s.attribute(), status, status == 0 ? r.data(s.size()) : CipData.empty()));
        }
        r.end();
        return out;
    }

    // ---- connections

    /**
     * Opens a class 3 connection to the Message Router of a device, with Forward_Open or Large_Forward_Open. The
     * device keeps resources for the connection until it is closed or times out.
     * {@snippet class=JavadocSnippetsTest region=connection}
     *
     * <p>Above 511 octets, the client asks for a large connection. When the device does not support
     * Large_Forward_Open, the client opens a connection of 504 octets instead. When the device reports a duplicate
     * connection and the options give no serial number, the client tries once more with a new serial number.
     *
     * @param target  device and route
     * @param options connection parameters
     * @return the connection; fails with {@link CipException} when the device refuses. When an electronic key does
     *         not match, the message of the exception says which part differs. When the device has accepted the
     *         connection and the client cannot use its reply, the stage fails with
     *         {@link MalformedMessageException} and the client asks the device to close the connection.
     * @throws IllegalStateException before {@link #connect()}, or without
     *                               {@link Builder#originator(int, long) originator}
     */
    public CompletionStage<CipConnection> openConnection(EthipTarget target, ConnectionOptions options) {
        Objects.requireNonNull(options, "options");
        if (config.vendorId < 0) {
            throw new IllegalStateException("set originator() to open connections");
        }
        List<CipPath.Segment> segments = new ArrayList<>(target.route().hops());
        options.key().ifPresent(segments::add);
        segments.add(new CipPath.Logical(CipPath.LogicalType.CLASS, 2));
        segments.add(new CipPath.Logical(CipPath.LogicalType.INSTANCE, 1));
        CipData path = CipData.of(EPath.encode(new CipPath(segments)));
        return open(session(target), options, path, options.serial().isEmpty());
    }

    private CompletableFuture<CipConnection> open(Session session, ConnectionOptions options, CipData path,
            boolean newSerialOnDuplicate) {
        boolean large = options.size() > SMALL_CONNECTION;
        int serial = options.serial().orElseGet(() -> serials.incrementAndGet() & 0xFFFF);
        ConnectionManager.Triad triad = new ConnectionManager.Triad(serial, config.vendorId, config.originatorSerial);
        long toId = RANDOM.nextInt() & 0xFFFF_FFFFL;
        long rpi = options.rpi().toNanos() / 1_000;
        long parameters = ConnectionManager.classThreeParameters(options.size(), large);
        ConnectionManager.ForwardOpen request = new ConnectionManager.ForwardOpen(large, 0, toId, triad,
                options.timeoutMultiplier(), rpi, parameters, rpi, parameters, ConnectionManager.CLASS_3_TRIGGER,
                path);
        int service = large ? ConnectionManager.LARGE_FORWARD_OPEN : ConnectionManager.FORWARD_OPEN;
        CipData message = MessageRouter.request(service, ConnectionManager.PATH, ConnectionManager.encode(request));
        int[] generation = new int[1];
        CompletableFuture<ServiceReply> sent = sendRrData(session, () -> {
            generation[0] = session.generation();
            return message;
        }, (r, items) -> r.service() == service ? new ServiceReply(r.status(), r.data()) : null);
        return sent.thenCompose(reply -> {
            CipStatus status = reply.status();
            if (status.isSuccess()) {
                ConnectionManager.Opened opened;
                try {
                    opened = decoded(session.address(), new ServiceCode(service), reply, x -> {
                        ConnectionManager.Opened o = ConnectionManager.decodeOpened(x.data());
                        if (!o.triad().equals(triad) || o.toConnectionId() != toId) {
                            throw new MalformedMessageException("Forward_Open reply names another connection");
                        }
                        return o;
                    });
                } catch (EthipException e) {
                    // The device holds the connection until a timeout: ask it to close.
                    forwardClose(session, triad, path);
                    throw e;
                }
                return CompletableFuture.completedFuture(
                        new CipConnection(this, session, generation[0], opened, path, options.size()));
            }
            if (large && status.general() == SERVICE_NOT_SUPPORTED) {
                return open(session, options.withSize(FALLBACK_SIZE), path, newSerialOnDuplicate);
            }
            if (newSerialOnDuplicate && status.general() == ConnectionManager.CONNECTION_FAILURE
                    && status.extended().contains(ConnectionManager.CONNECTION_IN_USE)) {
                return open(session, options, path, false);
            }
            throw new CompletionException(KeyRefusal.of(status, options.key(), "ConnectionOptions.withKey", sink(),
                    session.peer()));
        }).exceptionallyCompose(f -> CompletableFuture.failedFuture(unwrap(f)));
    }

    /** Decodes the data of one reply; with anomaly reports on, a reply that does not decode gives a report. */
    private <R> R decoded(InetSocketAddress peer, ServiceCode service, ServiceReply reply,
            Function<ServiceReply, R> decoder) {
        Core c = core;
        return ReportingChannel.decode(c == null ? null : c.anomalies(), peer, service.value(), reply, decoder);
    }

    private static Throwable unwrap(Throwable f) {
        return f instanceof CompletionException && f.getCause() != null ? f.getCause() : f;
    }

    private Diagnostics sink() {
        return diagnostics;
    }

    /** Reads a Message Router reply. A refusal for the reply bit names the setting that accepts the reply. */
    MessageRouter.Reply parseReply(CipData octets, String peer) {
        if (!config.lenientReplies && octets.length() > 0
                && (octets.unsigned(0, 1) & MessageRouter.REPLY_BIT) == 0) {
            String why = "reply without the reply bit refused; "
                    + "EthipClient.Builder.acceptRepliesWithoutReplyBit(true) accepts it";
            sink().emit(DiagnosticEvent.Type.SECURITY_MALFORMED, peer, why);
            throw new MalformedMessageException(why);
        }
        return MessageRouter.parseReply(octets, !config.lenientReplies);
    }

    CompletionStage<Void> forwardClose(Session session, ConnectionManager.Triad triad, CipData path) {
        CipData message = MessageRouter.request(ConnectionManager.FORWARD_CLOSE, ConnectionManager.PATH,
                ConnectionManager.encodeForwardClose(triad, path));
        return unconnected(session, ConnectionManager.FORWARD_CLOSE, message).thenApply(reply -> {
            reply.requireSuccess();
            return null;
        });
    }

    // ---- I/O

    /** What the client does with the traffic of one I/O connection. */
    record IoCallbacks(BiConsumer<CipData, Boolean> input, Consumer<String> ended, Runnable timedOut) {
    }

    /** The I/O socket address, for tests. */
    InetSocketAddress ioAddress() {
        return engine().localAddress();
    }

    private IoEngine engine() {
        IoEngine e = io;
        if (e == null) {
            throw new IllegalStateException("call connect() first");
        }
        return e;
    }

    /**
     * Opens an I/O (class 1) connection to the Assembly object of a device, and starts the cyclic exchange on UDP
     * port 2222. <b>This changes the device</b>: an exclusive-owner connection takes over its outputs, and the
     * configuration data of the options goes to the device.
     * {@snippet class=JavadocSnippetsTest region=io}
     *
     * <p>The connection starts in idle, with outputs of zeros: the device does not apply them before
     * {@link IoConnection#run(boolean)}. When the device stops sending for the timeout of the connection, the
     * client ends the connection and calls {@link IoListener#ended(String)}.
     *
     * @param target   device and route
     * @param options  connection points, sizes and timing
     * @param listener receives the input data and the end of the connection, on the callback executor
     * @return the connection, once the device has accepted it; fails with {@link CipException} when the device
     *         refuses, with the reason in the extended status, and with {@link ConnectionClosedException} when
     *         the client cannot open its UDP port or join the multicast group. When the device has accepted the
     *         connection and the client cannot use it, the client asks the device to close it.
     * @throws IllegalStateException before {@link #connect()}, or without
     *                               {@link Builder#originator(int, long) originator}
     */
    public CompletionStage<IoConnection> openIo(EthipTarget target, IoOptions options, IoListener listener) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(listener, "listener");
        if (config.vendorId < 0) {
            throw new IllegalStateException("set originator() to open connections");
        }
        Session session = session(target);
        ConnectionManager.Triad triad = new ConnectionManager.Triad(serials.incrementAndGet() & 0xFFFF,
                config.vendorId, config.originatorSerial);
        IoOpen open = new IoOpen(target, options, triad, RANDOM.nextInt() & 0xFFFF_FFFFL);
        IoEngine engine = engine();
        CompletableFuture<IoResult> sent = sendRrData(session, () -> {
            // Before the request: the port must be free, and the data of the device must find it open.
            engine.prepare();
            return open.message();
        }, (r, items) -> {
            if (r.service() != open.service()) {
                return null;
            }
            if (!r.status().isSuccess()) {
                return new IoResult(r.status(), null);
            }
            // On the I/O thread, so that no data of the device arrives before the client expects it.
            try {
                return new IoResult(r.status(), start(engine, session, target, open, listener,
                        ConnectionManager.decodeOpened(r.data()), items));
            } catch (EthipException e) {
                // The device holds the connection, and its outputs, until a timeout: ask it to close.
                forwardClose(session, open.triad(), open.path());
                throw e;
            }
        });
        return sent.thenCompose(result -> result.connection() != null
                ? CompletableFuture.completedFuture(result.connection())
                : CompletableFuture.failedFuture(KeyRefusal.of(result.status(), options.electronicKey(),
                        "IoOptions.Builder.electronicKey", sink(), session.peer())));
    }

    private record IoResult(CipStatus status, IoConnection connection) {
    }

    private IoConnection start(IoEngine engine, Session session, EthipTarget target, IoOpen open, IoListener listener,
            ConnectionManager.Opened opened, List<Cpf.Item> items) {
        IoEngine.Link[] link = new IoEngine.Link[1];
        // A device that fell silent may still hold the connection: ask it to close.
        IoCallbacks callbacks = new IoCallbacks(listener::inputChanged, listener::ended,
                () -> forwardClose(session, open.triad(), open.path()));
        IoOpen.Granted granted = open.read(opened, items, target.address(), callbacks);
        link[0] = engine.start(granted.setup());
        return new IoConnection(link[0], () -> {
            if (link[0].ended()) {
                return CompletableFuture.completedFuture(null);
            }
            // The output continues until the device has answered, so that it does not time out first.
            return forwardClose(session, open.triad(), open.path()).whenComplete((done, failure) -> stop(link[0]));
        }, granted.outputInterval(), granted.inputInterval(), granted.setup().group() != null);
    }

    private void stop(IoEngine.Link link) {
        try {
            core().loop().execute(() -> link.stop("closed"));
        } catch (RejectedExecutionException e) {
            // The client is closed: its engine has stopped every connection.
        }
    }

    // ---- Logix

    /**
     * Returns the Logix tag client of a controller, over unconnected messages. The same target always gives the same
     * instance, which keeps the structure templates that it read.
     *
     * @param target controller and route, for example {@link EthipTarget#logix(String, int)}
     * @return the tag client
     * @throws IllegalStateException before {@link #connect()}
     * @throws OverloadException     when the client already has {@link #MAX_TARGETS} tag clients
     */
    public LogixClient logix(EthipTarget target) {
        core();
        LogixClient existing = logix.get(target);
        if (existing != null) {
            return existing;
        }
        if (logix.size() >= MAX_TARGETS) {
            throw new OverloadException("too many targets");
        }
        return logix.computeIfAbsent(target,
                t -> new LogixClient(reporting(channel(t), t.address()), config.limits));
    }

    /**
     * Returns a new Logix tag client over a channel, for example a {@link CipConnection}. A connection carries larger
     * requests than unconnected messages, so reads and writes need fewer fragments.
     *
     * @param channel channel to the controller
     * @return a new tag client; it does not share templates with other tag clients
     */
    public LogixClient logix(MessageChannel channel) {
        return new LogixClient(reporting(channel, peer(channel)), config.limits);
    }

    /** The channel that the Logix and PCCC clients use: it reports the replies that do not decode, when asked. */
    private MessageChannel reporting(MessageChannel channel, InetSocketAddress peer) {
        Objects.requireNonNull(channel, "channel");
        Core c = core;
        if (channel instanceof ReportingChannel) {
            return channel;
        }
        return new ReportingChannel(channel, c == null ? null : c.anomalies(), peer, this::isClosed);
    }

    private static InetSocketAddress peer(MessageChannel channel) {
        return channel instanceof CipConnection connection ? connection.peer() : null;
    }

    // ---- PCCC

    /**
     * Returns the PCCC client of an SLC 500, MicroLogix or PLC-5 controller, over unconnected messages. The same
     * target always gives the same instance.
     *
     * @param target controller and route
     * @return the PCCC client
     * @throws IllegalStateException when the client is not connected or has no
     *                               {@link Builder#originator(int, long) originator}
     * @throws OverloadException     when the client already has {@link #MAX_TARGETS} PCCC clients
     */
    public PcccClient pccc(EthipTarget target) {
        core();
        PcccClient existing = pccc.get(target);
        if (existing != null) {
            return existing;
        }
        if (pccc.size() >= MAX_TARGETS) {
            throw new OverloadException("too many targets");
        }
        return pccc.computeIfAbsent(target, t -> pccc(reporting(channel(t), t.address())));
    }

    /**
     * Returns a new PCCC client over a channel, for example a {@link CipConnection}.
     *
     * @param channel channel to the controller
     * @return a new PCCC client
     * @throws IllegalStateException when the client has no {@link Builder#originator(int, long) originator}
     */
    public PcccClient pccc(MessageChannel channel) {
        if (config.vendorId < 0) {
            throw new IllegalStateException("set originator() to send PCCC commands");
        }
        return new PcccClient(reporting(channel, peer(channel)), config.limits, config.vendorId,
                config.originatorSerial);
    }
}
