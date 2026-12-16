package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.AttributeId;
import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipException;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipStatus;
import com.monindo.protocol.ethip.ClassId;
import com.monindo.protocol.ethip.ConnectionClosedException;
import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.EthipTimeoutException;
import com.monindo.protocol.ethip.InstanceId;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.OverloadException;
import com.monindo.protocol.ethip.ServiceCode;
import com.monindo.protocol.ethip.client.internal.Core;
import com.monindo.protocol.ethip.client.internal.Discovery;
import com.monindo.protocol.ethip.client.internal.IoEngine;
import com.monindo.protocol.ethip.client.internal.Session;
import com.monindo.protocol.ethip.client.logix.LogixClient;
import com.monindo.protocol.ethip.client.pccc.PcccClient;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.EPath;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.IdentityItem;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.MultipleService;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.diagnostics.DiagnosticListener;
import com.monindo.protocol.ethip.diagnostics.Statistics;
import com.monindo.protocol.ethip.support.Diagnostics;
import com.monindo.protocol.ethip.transport.EventLoop;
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
import java.util.function.Consumer;

/**
 * An EtherNet/IP originator. It is safe for use by many threads. Call {@link #connect()} first and
 * {@link #close()} at the end. It never writes to a device unless the application calls a method that writes.
 *
 * <p>EtherNet/IP does not authenticate devices. Use it on a network that only trusted devices reach.
 */
public final class EthipClient implements AutoCloseable {

    /** Largest number of devices that one client talks to. */
    public static final int MAX_TARGETS = 64;
    private static final int UNCONNECTED_OCTETS = 504;
    private static final int SMALL_CONNECTION = 511;
    private static final int FALLBACK_SIZE = 504;
    private static final int RR_TIMEOUT_SECONDS = 10;
    private static final int IO_PORT = 2222;
    private static final Set<Integer> IDEMPOTENT = Set.of(0x01, 0x03, 0x0E, 0x4C, 0x52, 0x55);
    private static final int SERVICE_NOT_SUPPORTED = 0x08;
    private static final int CONNECTION_FAILURE = 0x01;
    private static final int DUPLICATE_CONNECTION = 0x0100;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Builder config;
    private final AtomicInteger serials = new AtomicInteger(RANDOM.nextInt(0x10000));
    private final Map<InetSocketAddress, Session> sessions = new ConcurrentHashMap<>();
    private final Map<EthipTarget, LogixClient> logix = new ConcurrentHashMap<>();
    private final Map<EthipTarget, PcccClient> pccc = new ConcurrentHashMap<>();
    private volatile Core core;
    private ExecutorService ownCallbacks;
    private Diagnostics diagnostics;
    private volatile IoEngine io;
    private boolean closed;

    private EthipClient(Builder config) {
        this.config = config;
    }

    /**
     * Starts a configuration.
     *
     * @return the builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /** The configuration of a client. */
    public static final class Builder {

        private int vendorId = -1;
        private long originatorSerial;
        private ClientLimits limits = ClientLimits.defaults();
        private int retries;
        private boolean lenientReplies;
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
            ioLocalPort = other.ioLocalPort;
            ioRemotePort = other.ioRemotePort;
            callbacks = other.callbacks;
            listener = other.listener;
        }

        /**
         * Sets the identity that names this originator in CIP connections and PCCC requests. It is needed to open
         * a connection and to get a PCCC client.
         *
         * @param vendor the vendor id of the application, assigned by ODVA
         * @param serial a serial number that is unique for this vendor id
         * @return this builder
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
         * Replaces all bounds.
         *
         * @param newLimits the bounds
         * @return this builder
         */
        public Builder limits(ClientLimits newLimits) {
            this.limits = Objects.requireNonNull(newLimits, "limits");
            return this;
        }

        /**
         * Sets how often a read is sent again after a timeout or a lost connection. Writes are never sent again.
         *
         * @param count 0 to 5, default 0
         * @return this builder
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
         * @param accept true to accept these replies, default false
         * @return this builder
         */
        public Builder acceptRepliesWithoutReplyBit(boolean accept) {
            this.lenientReplies = accept;
            return this;
        }

        /** For tests on one host, where the two sides cannot both use port 2222. */
        Builder ioPorts(int local, int remote) {
            this.ioLocalPort = local;
            this.ioRemotePort = remote;
            return this;
        }

        /**
         * Sets the executor that completes the returned stages and runs the listener. The client does not shut it
         * down. Without one, the client uses its own thread.
         *
         * @param executor the executor
         * @return this builder
         */
        public Builder callbackExecutor(Executor executor) {
            this.callbacks = Objects.requireNonNull(executor, "executor");
            return this;
        }

        /**
         * Sets the receiver of diagnostic events.
         *
         * @param diagnosticListener the listener
         * @return this builder
         */
        public Builder diagnostics(DiagnosticListener diagnosticListener) {
            this.listener = Objects.requireNonNull(diagnosticListener, "listener");
            return this;
        }

        /**
         * Creates the client.
         *
         * @return a client that is not connected yet
         */
        public EthipClient build() {
            return new EthipClient(new Builder(this));
        }
    }

    /** Starts the client. No socket opens before the first request. */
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
        core = new Core(EventLoop.start("ethip-client-io", diagnostics), diagnostics, callbacks,
                config.limits.requestTimeout(), config.limits.requestsInFlightPerConnection(),
                config.limits.queuedRequestsPerConnection());
        io = new IoEngine(core, config.ioLocalPort, config.ioRemotePort);
    }

    /** Ends every session and fails every request that waits. It does not send Forward_Close. */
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
     * Returns the event counters.
     *
     * @return a snapshot
     */
    public synchronized Statistics statistics() {
        return diagnostics == null ? new Statistics(Map.of()) : diagnostics.statistics();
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
     * Returns the channel that sends unconnected requests to a target.
     *
     * @param target device and route
     * @return the channel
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
     * Sends one unconnected request, through the route of the target.
     *
     * @param target  device and route
     * @param request the request; it can change the state of the device
     * @return the reply, whatever its CIP status
     */
    public CompletionStage<ServiceReply> send(EthipTarget target, ServiceRequest request) {
        CipData message = MessageRouter.request(request.service().value(), request.path(), request.data());
        CipData routed = target.route().isEmpty() ? message
                : ConnectionManager.unconnectedSend(message, target.route());
        int attempts = IDEMPOTENT.contains(request.service().value()) ? config.retries : 0;
        return attempt(session(target), request.service().value(), routed, attempts);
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

    private synchronized boolean isClosed() {
        return closed;
    }

    private CompletableFuture<ServiceReply> unconnected(Session session, int service, CipData message) {
        return session.submit(Encapsulation.SEND_RR_DATA,
                () -> Cpf.unconnected(RR_TIMEOUT_SECONDS, message), (reply, context) -> {
                    if (reply.senderContext() != context) {
                        return null;
                    }
                    MessageRouter.Reply r = parseReply(Cpf.unconnectedData(Cpf.parseMessage(reply.data())),
                            session.peer());
                    // A routing failure answers with the service code of Unconnected_Send.
                    boolean routing = r.service() == ConnectionManager.UNCONNECTED_SEND && !r.status().isSuccess();
                    return r.service() == service || routing ? new ServiceReply(r.status(), r.data()) : null;
                });
    }

    /**
     * Reads the identity of a target with ListIdentity on TCP.
     *
     * @param target the device; its route is not used
     * @return the identity that the device announces
     */
    public CompletionStage<DeviceIdentity> identify(EthipTarget target) {
        return session(target).submit(Encapsulation.LIST_IDENTITY, CipData::empty, (reply, context) -> {
            if (reply.senderContext() != context) {
                return null;
            }
            for (Cpf.Item item : Cpf.decode(Octets.Reader.of(reply.data()))) {
                if (item.type() == Cpf.LIST_IDENTITY) {
                    return IdentityItem.decode(item.data()).identity();
                }
            }
            throw new MalformedMessageException("no identity item");
        });
    }

    /**
     * Sends ListIdentity on UDP and collects the replies. Any host on the network can answer.
     *
     * @param destination a device or a broadcast address
     * @param window      how long to collect, at most one minute
     * @return the devices that answered, at most the discovery bound of the limits
     */
    public CompletionStage<List<DiscoveredDevice>> discover(InetSocketAddress destination, Duration window) {
        Objects.requireNonNull(destination, "destination");
        if (window.isNegative() || window.isZero() || window.compareTo(Duration.ofMinutes(1)) > 0) {
            throw new IllegalArgumentException("window out of range");
        }
        return Discovery.run(core(), destination, window, config.limits.discoveryEntries(),
                RANDOM.nextLong(), (source, identity) -> new DiscoveredDevice(source, identity));
    }

    /**
     * Reads one attribute with Get_Attribute_Single.
     *
     * @param target    device and route
     * @param cls       class id
     * @param instance  instance id
     * @param attribute attribute id
     * @return the value; fails with {@link CipException} when the device refuses
     */
    public CompletionStage<CipData> getAttribute(EthipTarget target, ClassId cls, InstanceId instance,
            AttributeId attribute) {
        return send(target, new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
                CipPath.of(cls, instance, attribute), CipData.empty())).thenApply(ServiceReply::requireSuccess);
    }

    /**
     * Reads all attributes with Get_Attributes_All.
     *
     * @param target   device and route
     * @param cls      class id
     * @param instance instance id
     * @return the values as one run of octets
     */
    public CompletionStage<CipData> getAllAttributes(EthipTarget target, ClassId cls, InstanceId instance) {
        return send(target, new ServiceRequest(ServiceCode.GET_ATTRIBUTES_ALL, CipPath.of(cls, instance),
                CipData.empty())).thenApply(ServiceReply::requireSuccess);
    }

    /**
     * Writes one attribute with Set_Attribute_Single. This changes the device.
     *
     * @param target    device and route
     * @param cls       class id
     * @param instance  instance id
     * @param attribute attribute id
     * @param value     the new value
     * @return completes when the device has accepted the value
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
     * Reads several attributes with one Get_Attribute_List.
     *
     * @param target     device and route
     * @param cls        class id
     * @param instance   instance id
     * @param attributes attributes with their value sizes
     * @return one result for each attribute, in request order
     */
    public CompletionStage<List<AttributeResult>> getAttributeList(EthipTarget target, ClassId cls,
            InstanceId instance, List<AttributeSpec> attributes) {
        List<AttributeSpec> specs = List.copyOf(attributes);
        Octets.Writer w = new Octets.Writer().u16(specs.size());
        specs.forEach(s -> w.u16((int) s.attribute().value()));
        ServiceRequest request = new ServiceRequest(ServiceCode.GET_ATTRIBUTE_LIST, CipPath.of(cls, instance),
                w.toData());
        return send(target, request).thenApply(reply -> {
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
        });
    }

    // ---- connections

    /**
     * Opens a class 3 connection to the Message Router. A device that refuses Large_Forward_Open gets a
     * Forward_Open with 504 octets.
     *
     * @param target  device and route
     * @param options connection parameters
     * @return the connection; fails with {@link CipException} when the device refuses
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
        CompletableFuture<ServiceReply> sent = session.submit(Encapsulation.SEND_RR_DATA, () -> {
            generation[0] = session.generation();
            return Cpf.unconnected(RR_TIMEOUT_SECONDS, message);
        }, (reply, context) -> {
            if (reply.senderContext() != context) {
                return null;
            }
            MessageRouter.Reply r = parseReply(Cpf.unconnectedData(Cpf.parseMessage(reply.data())), session.peer());
            return r.service() == service ? new ServiceReply(r.status(), r.data()) : null;
        });
        return sent.thenCompose(reply -> {
            CipStatus status = reply.status();
            if (status.isSuccess()) {
                ConnectionManager.Opened opened = ConnectionManager.decodeOpened(reply.data());
                if (!opened.triad().equals(triad) || opened.toConnectionId() != toId) {
                    throw new MalformedMessageException("Forward_Open reply names another connection");
                }
                return CompletableFuture.completedFuture(
                        new CipConnection(this, session, generation[0], opened, path, options.size()));
            }
            if (large && status.general() == SERVICE_NOT_SUPPORTED) {
                return open(session, options.withSize(FALLBACK_SIZE), path, newSerialOnDuplicate);
            }
            if (newSerialOnDuplicate && status.general() == CONNECTION_FAILURE
                    && status.extended().contains(DUPLICATE_CONNECTION)) {
                return open(session, options, path, false);
            }
            throw new CompletionException(KeyRefusal.of(status, options.key(), "ConnectionOptions.withKey", sink(),
                    session.peer()));
        }).exceptionallyCompose(f -> CompletableFuture.failedFuture(unwrap(f)));
    }

    private static Throwable unwrap(Throwable f) {
        return f instanceof CompletionException && f.getCause() != null ? f.getCause() : f;
    }

    private synchronized Diagnostics sink() {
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
     * Opens an I/O (class 1) connection to the Assembly object of a device and starts the cyclic exchange on UDP
     * port 2222. The connection starts in idle. An exclusive-owner connection takes over the outputs of the device.
     *
     * @param target   device and route
     * @param options  connection points, sizes and timing
     * @param listener receives the input data and the end of the connection
     * @return the connection; fails with {@link CipException} when the device refuses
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
        CompletableFuture<IoResult> sent = session.submit(Encapsulation.SEND_RR_DATA, () -> {
            // Before the request: the port must be free, and the data of the device must find it open.
            engine.prepare();
            return Cpf.unconnected(RR_TIMEOUT_SECONDS, open.message());
        }, (reply, context) -> {
            if (reply.senderContext() != context) {
                return null;
            }
            List<Cpf.Item> items = Cpf.parseMessage(reply.data());
            MessageRouter.Reply r = parseReply(Cpf.unconnectedData(items), session.peer());
            if (r.service() != open.service()) {
                return null;
            }
            if (!r.status().isSuccess()) {
                return new IoResult(r.status(), null);
            }
            // On the I/O thread, so that no data of the device arrives before the client expects it.
            return new IoResult(r.status(), start(engine, session, target, open, listener,
                    ConnectionManager.decodeOpened(r.data()), items));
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
     * Returns the Logix tag client of a controller, over unconnected messages. The same instance is returned for
     * the same target.
     *
     * @param target controller and route
     * @return the tag client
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
        return logix.computeIfAbsent(target, t -> logix(channel(t)));
    }

    /**
     * Returns a Logix tag client over a channel, for example a connection.
     *
     * @param channel channel to the controller
     * @return a new tag client
     */
    public LogixClient logix(MessageChannel channel) {
        return new LogixClient(channel, config.limits);
    }

    // ---- PCCC

    /**
     * Returns the PCCC client of an SLC 500, MicroLogix or PLC-5 controller, over unconnected messages. The same
     * instance is returned for the same target.
     *
     * @param target controller and route
     * @return the PCCC client
     * @throws IllegalStateException when the client is not connected or has no originator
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
        return pccc.computeIfAbsent(target, t -> pccc(channel(t)));
    }

    /**
     * Returns a PCCC client over a channel, for example a connection.
     *
     * @param channel channel to the controller
     * @return a new PCCC client
     * @throws IllegalStateException when the client has no originator
     */
    public PcccClient pccc(MessageChannel channel) {
        if (config.vendorId < 0) {
            throw new IllegalStateException("set originator() to send PCCC commands");
        }
        return new PcccClient(channel, config.limits, config.vendorId, config.originatorSerial);
    }
}
