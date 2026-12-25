package com.monindo.protocol.ethip.client.logix;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipException;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipStatus;
import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.CipValue;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.OverloadException;
import com.monindo.protocol.ethip.ServiceCode;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.TagValue;
import com.monindo.protocol.ethip.client.ClientLimits;
import com.monindo.protocol.ethip.client.MessageChannel;
import com.monindo.protocol.ethip.client.ServiceReply;
import com.monindo.protocol.ethip.client.ServiceRequest;
import com.monindo.protocol.ethip.client.internal.EndableChannel;
import com.monindo.protocol.ethip.client.internal.ReportingChannel;
import com.monindo.protocol.ethip.codec.EPath;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.codec.TagCodec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

/**
 * The tag services of Logix controllers (ControlLogix, CompactLogix and compatible controllers), over one
 * {@link MessageChannel}. Get one from
 * {@link com.monindo.protocol.ethip.client.EthipClient#logix(com.monindo.protocol.ethip.client.EthipTarget)
 * EthipClient.logix(EthipTarget)} for unconnected messages, or from
 * {@link com.monindo.protocol.ethip.client.EthipClient#logix(MessageChannel) EthipClient.logix(MessageChannel)}
 * for a {@link com.monindo.protocol.ethip.client.CipConnection}.
 * {@snippet class=JavadocSnippetsTest region=tags}
 *
 * <h2>Values</h2>
 * The client decodes the elementary types into {@link CipValue.Bool}, {@link CipValue.Integral} and
 * {@link CipValue.Floating}. It keeps a structure as octets in a {@link CipValue.Structure}.
 * {@link #readStructure(TagName)} gives the members by name instead. A value larger than one message is read with Read Tag Fragmented and
 * written with Write Tag Fragmented. The client rebuilds at most {@link ClientLimits#reassemblyOctets()} octets.
 *
 * <h2>Subscriptions</h2>
 * {@link #subscribe(List, Duration, TagListener)} reads tags again and again and reports the changes. EtherNet/IP
 * has no notification for a tag, so the client polls.
 *
 * <h2>Errors</h2>
 * The stages fail as the class description of {@link com.monindo.protocol.ethip.client.EthipClient} says. The
 * controller refuses a request with a {@link com.monindo.protocol.ethip.CipException}. Frequent statuses:
 * <ul>
 * <li>0x04 (path segment error) or 0x05 (path destination unknown): the tag, the member or the element does not
 *     exist;</li>
 * <li>0xFF with extended status 0x2107: the type of the value is not the type of the tag;</li>
 * <li>0x06 (partial transfer) never reaches the application: the client asks for the rest itself.</li>
 * </ul>
 *
 * <h2>Writes</h2>
 * The read and list methods never change the controller. Each write method changes it, and the client never sends
 * a write again. A fragmented write is not atomic: when one fragment fails, the controller keeps the fragments that
 * it already took.
 *
 * <p>The client checks every number that a controller reports against the bounds of the client. It is safe for use
 * by many threads.
 */
public final class LogixClient {

    private static final int MAX_FRAGMENTS = 10_000;
    private static final int MAX_PAGES = 1_000;
    private static final int MAX_DEFINITION_OCTETS = 0x10000;
    private static final int FRAGMENT_OVERHEAD = 10;

    private final MessageChannel channel;
    private final ClientLimits limits;
    private final Map<Integer, Template> templates;
    private CipData lastToken;
    /** Symbol types by scope (a program name, or empty), then by tag name. Guarded by {@code templates}. */
    private final Map<String, Map<String, Integer>> symbols = names();

    private static final int MAX_NESTING = 16;
    /** General status: the answer does not fit in the reply. */
    private static final int REPLY_TOO_LARGE = 0x11;
    private static final int MAX_SCOPES = 256;
    private static final Duration SHORTEST_PERIOD = Duration.ofMillis(10);
    private static final Duration LONGEST_PERIOD = Duration.ofDays(1);

    /**
     * Creates a tag client. Applications usually get one from
     * {@link com.monindo.protocol.ethip.client.EthipClient#logix(com.monindo.protocol.ethip.client.EthipTarget)
     * EthipClient.logix(EthipTarget)}: that one also adds the anomaly reports of the client.
     *
     * @param channel channel to the controller
     * @param limits  bounds: the reassembly, tag list and template bounds apply
     */
    public LogixClient(MessageChannel channel, ClientLimits limits) {
        this.channel = Objects.requireNonNull(channel, "channel");
        this.limits = Objects.requireNonNull(limits, "limits");
        this.templates = new TemplateCache(limits.cachedTemplates());
    }

    /** Keeps the templates used last. */
    private static final class TemplateCache extends LinkedHashMap<Integer, Template> {

        private static final long serialVersionUID = 1L;
        private final int max;

        TemplateCache(int max) {
            super(16, 0.75f, true);
            this.max = max;
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, Template> eldest) {
            return size() > max;
        }

        @Override
        public boolean equals(Object other) {
            return this == other;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(this);
        }
    }

    // ---- read

    /**
     * Reads one value with Read Tag: the whole tag, one element or one member.
     *
     * @param tag tag name, for example {@code Counter} or {@code Fans[1].Speed}
     * @return the value: one element, or for a structure one {@link CipValue.Structure}
     * @throws IllegalArgumentException if {@code tag} is not a valid tag name
     */
    public CompletionStage<TagValue> readTag(String tag) {
        return readTag(new TagName(tag), 1);
    }

    /**
     * Reads array elements, from the element that the name gives. A large value arrives in fragments, which the client
     * joins.
     *
     * @param tag   tag or first element, for example {@code Levels[10]}
     * @param count number of elements, 1 to 65535
     * @return the elements; a structure read gives one value with the octets of all elements
     * @throws IllegalArgumentException if {@code count} is out of range
     */
    public CompletionStage<TagValue> readTag(TagName tag, int count) {
        return read(new CipPath(tag.segments()), count);
    }

    /**
     * Reads array elements of a tag addressed by its Symbol instance. It behaves like
     * {@link #readTag(TagName, int)}.
     *
     * @param tag   tag or first element
     * @param count number of elements, 1 to 65535
     * @return the elements; a structure read gives one value with the octets of all elements
     * @throws IllegalArgumentException if {@code count} is out of range
     */
    public CompletionStage<TagValue> readTag(SymbolInstance tag, int count) {
        return read(new CipPath(tag.segments()), count);
    }

    private CompletionStage<TagValue> read(CipPath path, int count) {
        checkCount(count);
        CipData data = new Octets.Writer().u16(count).toData();
        return send(TagCodec.READ, path, data).thenCompose(reply -> {
            Fragment first = decoded(TagCodec.READ, reply, LogixClient::fragment);
            if (reply.status().isSuccess()) {
                return CompletableFuture.completedFuture(decoded(TagCodec.READ, reply,
                        r -> TagCodec.decodeValues(first.type(), first.data())));
            }
            Octets.Writer received = new Octets.Writer().data(first.data());
            return readRest(path, count, first.type(), received, 1);
        });
    }

    /** The type field and the value octets of a read reply. */
    private record Fragment(TagCodec.Type type, CipData data) {
    }

    private static Fragment fragment(ServiceReply reply) {
        if (!reply.status().isSuccess() && reply.status().general() != CipStatus.PARTIAL_TRANSFER) {
            throw new CipException(reply.status());
        }
        Octets.Reader r = Octets.Reader.of(reply.data());
        return new Fragment(TagCodec.Type.read(r), r.rest());
    }

    private CompletionStage<TagValue> readRest(CipPath path, int count, TagCodec.Type type, Octets.Writer received,
            int fragments) {
        if (received.size() == 0 || received.size() > limits.reassemblyOctets() || fragments >= MAX_FRAGMENTS) {
            throw new MalformedMessageException(
                    "fragmented value outside the bounds; see ClientLimits reassemblyOctets");
        }
        CipData data = new Octets.Writer().u16(count).u32(received.size()).toData();
        return send(TagCodec.READ_FRAGMENTED, path, data).thenCompose(reply -> {
            Fragment next = decoded(TagCodec.READ_FRAGMENTED, reply, r -> {
                Fragment f = fragment(r);
                if (!f.type().equals(type)) {
                    throw new MalformedMessageException("data type changed between fragments");
                }
                if (f.data().length() == 0 && !r.status().isSuccess()) {
                    throw new MalformedMessageException("empty fragment");
                }
                return f;
            });
            received.data(next.data());
            if (reply.status().isSuccess()) {
                return CompletableFuture.completedFuture(TagCodec.decodeValues(type, received.toData()));
            }
            return readRest(path, count, type, received, fragments + 1);
        });
    }

    /**
     * Reads several single values in as few Multiple Service Packets as they need: at most 20 tags in one packet, as
     * many as fit in {@link MessageChannel#maxRequestOctets()}. The packets go one after the other. A value too large
     * for its packet is read again alone. When the device says that the answer to a whole packet is too large, the
     * client sends the tags again in smaller packets.
     *
     * @param tags tag names
     * @return one result for each tag, in order; a tag that fails has its own status and does not fail the others.
     *         The stage fails when a whole packet fails for another reason than the size of its answer.
     */
    public CompletionStage<List<TagResult>> readTags(List<TagName> tags) {
        List<TagName> names = List.copyOf(tags);
        List<List<TagName>> packets = new ArrayList<>();
        List<TagName> packet = new ArrayList<>();
        int size = 8;
        for (TagName name : names) {
            // Offset, service, path size, path and element count.
            int needed = 6 + EPath.encode(new CipPath(name.segments())).length;
            if (!packet.isEmpty() && (size + needed > channel.maxRequestOctets() || packet.size() >= 20)) {
                packets.add(packet);
                packet = new ArrayList<>();
                size = 8;
            }
            packet.add(name);
            size += needed;
        }
        if (!packet.isEmpty()) {
            packets.add(packet);
        }
        CompletionStage<List<TagResult>> all = CompletableFuture.completedFuture(new ArrayList<>());
        for (List<TagName> group : packets) {
            all = all.thenCompose(done -> readGroup(group).thenApply(results -> {
                done.addAll(results);
                return done;
            }));
        }
        return all;
    }

    private CompletionStage<List<TagResult>> readGroup(List<TagName> group) {
        CipData one = new Octets.Writer().u16(1).toData();
        List<ServiceRequest> requests = group.stream()
                .map(n -> new ServiceRequest(new ServiceCode(TagCodec.READ), new CipPath(n.segments()), one))
                .toList();
        return channel.sendAll(requests).handle((replies, error) -> {
            if (error == null) {
                return results(group, replies);
            }
            Throwable cause = error instanceof CompletionException && error.getCause() != null
                    ? error.getCause() : error;
            if (!(cause instanceof CipException e) || e.status().general() != REPLY_TOO_LARGE) {
                return CompletableFuture.<List<TagResult>>failedFuture(cause);
            }
            if (group.size() == 1) {
                return readAlone(group.get(0)).thenApply(List::of);
            }
            int half = group.size() / 2;
            return readGroup(group.subList(0, half)).thenCompose(first ->
                    readGroup(group.subList(half, group.size())).thenApply(second -> {
                        List<TagResult> all = new ArrayList<>(first);
                        all.addAll(second);
                        return all;
                    }));
        }).thenCompose(Function.identity());
    }

    private CompletionStage<List<TagResult>> results(List<TagName> group, List<ServiceReply> replies) {
        CompletionStage<List<TagResult>> results = CompletableFuture.completedFuture(new ArrayList<>());
        for (int i = 0; i < group.size(); i++) {
            TagName name = group.get(i);
            ServiceReply reply = replies.get(i);
            results = results.thenCompose(done -> result(name, reply).thenApply(r -> {
                done.add(r);
                return done;
            }));
        }
        return results;
    }

    /** Reads one tag with fragments. A refusal of the device is the status of the tag. */
    private CompletionStage<TagResult> readAlone(TagName name) {
        return readTag(name, 1).handle((value, error) -> {
            if (error == null) {
                return CompletableFuture.completedFuture(
                        new TagResult(name, CipStatus.SUCCESS, Optional.of(value)));
            }
            Throwable cause = error instanceof CompletionException && error.getCause() != null
                    ? error.getCause() : error;
            return cause instanceof CipException e
                    ? CompletableFuture.completedFuture(new TagResult(name, e.status(), Optional.empty()))
                    : CompletableFuture.<TagResult>failedFuture(cause);
        }).thenCompose(Function.identity());
    }

    private CompletionStage<TagResult> result(TagName name, ServiceReply reply) {
        if (reply.status().isSuccess()) {
            TagValue value = decoded(TagCodec.READ, reply, r -> {
                Fragment f = fragment(r);
                return TagCodec.decodeValues(f.type(), f.data());
            });
            return CompletableFuture.completedFuture(new TagResult(name, reply.status(), Optional.of(value)));
        }
        if (reply.status().general() == CipStatus.PARTIAL_TRANSFER
                || reply.status().general() == REPLY_TOO_LARGE) {
            return readAlone(name);
        }
        return CompletableFuture.completedFuture(new TagResult(name, reply.status(), Optional.empty()));
    }

    // ---- structures

    /**
     * Reads one structure with its members by name. The first call for a tag also reads the tag list and the
     * templates; the client keeps them. Reading never changes the controller.
     * {@snippet class=JavadocSnippetsTest region=structures}
     *
     * <p>The tag list of a program uses a service that Rockwell does not document, so a tag of a program
     * ({@code Program:Main.Pump}) depends on it. Module tags, with two colons in their name, are not supported.
     *
     * @param tag a structure tag, element or member, for example {@code Pump} or {@code Line.Pumps[2]}
     * @return the structure; fails with {@link IllegalArgumentException} when the tag is not a structure or is not
     *         in the tag list
     */
    public CompletionStage<LogixStructure> readStructure(TagName tag) {
        return readStructures(tag, 1).thenApply(all -> all.get(0));
    }

    /**
     * Reads elements of an array of structures. It behaves like {@link #readStructure(TagName)}.
     *
     * @param tag   array or first element
     * @param count number of elements, 1 to 65535
     * @return one structure for each element; unmodifiable
     * @throws IllegalArgumentException if {@code count} is out of range
     */
    public CompletionStage<List<LogixStructure>> readStructures(TagName tag, int count) {
        return readTag(tag, count).thenCompose(value -> {
            if (!(value.elements().get(0) instanceof CipValue.Structure structure)) {
                throw new IllegalArgumentException(tag + " is not a structure");
            }
            return decodeStructures(tag, structure).thenApply(all -> {
                if (all.size() != count) {
                    throw new MalformedMessageException("structure count differs");
                }
                return all;
            });
        });
    }

    /**
     * Gives the members of a structure value that was read before, for example by a subscription or by
     * {@link #readTags(List)}. It reads the tag list and the templates when the client does not have them.
     * When the lists that the client kept do not fit the value, because the program changed, it reads them again once.
     *
     * @param tag   the tag that the value comes from
     * @param value the value of that tag
     * @return one structure for each element in the value; unmodifiable
     */
    public CompletionStage<List<LogixStructure>> decodeStructures(TagName tag, CipValue.Structure value) {
        Objects.requireNonNull(tag, "tag");
        Objects.requireNonNull(value, "value");
        boolean kept = keepsList(tag);
        return layoutOf(tag).<CompletionStage<StructureLayout>>handle((layout, error) -> {
            if (error == null && layout.template().handle() == value.handle()) {
                return CompletableFuture.completedFuture(layout);
            }
            if (error != null && !(kept && isOutdated(error))) {
                return CompletableFuture.failedFuture(error);
            }
            // The program changed since the client read its lists.
            forget();
            return layoutOf(tag);
        }).thenCompose(Function.identity()).thenApply(layout -> split(layout, value));
    }

    /** Whether the client already has the tag list that holds a tag. */
    private boolean keepsList(TagName tag) {
        String scope = scopeOf(symbolNames(tag));
        synchronized (templates) {
            return symbols.containsKey(scope);
        }
    }

    /**
     * Whether a failure can come from a kept list that is older than the program: the tag was not a structure, the
     * member did not exist, or the template is no longer in the controller.
     */
    private static boolean isOutdated(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        return cause instanceof IllegalArgumentException || cause instanceof CipException;
    }

    /**
     * Writes one whole structure. <b>This changes the controller.</b> Read it just before: the write replaces every
     * member, so it undoes what the controller program changed since the read. Rockwell advises against whole
     * writes of built-in, module-defined and add-on structures; write their members one by one.
     *
     * @param tag   the structure tag or element
     * @param value the structure, from {@link #readStructure(TagName)} and {@link LogixStructure#with}
     * @return completes when the controller has accepted the value
     */
    public CompletionStage<Void> writeStructure(TagName tag, LogixStructure value) {
        return writeStructures(tag, value.value(), 1);
    }

    private static List<LogixStructure> split(StructureLayout layout, CipValue.Structure value) {
        long size = layout.template().structureSize();
        int length = value.data().length();
        if (layout.template().handle() != value.handle() || size < 1 || length == 0 || length % size != 0) {
            throw new MalformedMessageException("value does not fit the template of the tag");
        }
        byte[] octets = value.data().bytes();
        List<LogixStructure> out = new ArrayList<>();
        for (int at = 0; at < length; at += (int) size) {
            out.add(new LogixStructure(layout, java.util.Arrays.copyOfRange(octets, at, at + (int) size)));
        }
        return List.copyOf(out);
    }

    private void forget() {
        synchronized (templates) {
            templates.clear();
            symbols.clear();
        }
    }

    private static List<String> symbolNames(TagName tag) {
        return tag.segments().stream()
                .filter(CipPath.Symbol.class::isInstance)
                .map(s -> ((CipPath.Symbol) s).name())
                .toList();
    }

    /** The program of a tag, or an empty text for the controller scope. */
    private static String scopeOf(List<String> names) {
        boolean scoped = names.size() > 1
                && names.get(0).regionMatches(true, 0, ProgramTag.PREFIX, 0, ProgramTag.PREFIX.length());
        return scoped ? names.get(0).substring(ProgramTag.PREFIX.length()) : "";
    }

    /** Finds the template of a tag name: the tag in the tag list, then its members in the templates. */
    private CompletionStage<StructureLayout> layoutOf(TagName tag) {
        List<String> names = symbolNames(tag);
        String scope = scopeOf(names);
        int first = scope.isEmpty() ? 0 : 1;
        return symbolType(scope, names.get(first)).thenCompose(type -> {
            if ((type & 0x8000) == 0) {
                throw new IllegalArgumentException(tag + " is not a structure");
            }
            return member(layout(type & 0x0FFF, new HashMap<>(), 0), names, first + 1, tag);
        });
    }

    private static CompletionStage<StructureLayout> member(CompletionStage<StructureLayout> outer,
            List<String> names, int next, TagName tag) {
        if (next == names.size()) {
            return outer;
        }
        return member(outer.thenApply(layout -> layout.member(names.get(next))
                .filter(StructureLayout::isStructure)
                .map(m -> layout.nested().get(StructureLayout.code(m)))
                .orElseThrow(() -> new IllegalArgumentException(tag + " is not a structure"))), names, next + 1, tag);
    }

    private CompletionStage<Integer> symbolType(String scope, String name) {
        synchronized (templates) {
            Integer known = symbols.getOrDefault(scope, Map.of()).get(name);
            if (known != null) {
                return CompletableFuture.completedFuture(known);
            }
        }
        CompletionStage<Map<String, Integer>> list = scope.isEmpty()
                ? listTags(StructureTags.ALL).thenApply(tags -> {
                    Map<String, Integer> types = names();
                    tags.forEach(t -> types.put(t.name(), t.symbolType()));
                    return types;
                })
                : listProgramTags(scope, StructureTags.ALL).thenApply(tags -> {
                    Map<String, Integer> types = names();
                    tags.forEach(t -> types.put(t.name(), t.symbolType()));
                    return types;
                });
        return list.thenApply(types -> {
            synchronized (templates) {
                if (symbols.size() >= MAX_SCOPES) {
                    symbols.clear();
                }
                symbols.put(scope, types);
            }
            Integer type = types.get(name);
            if (type == null) {
                throw new IllegalArgumentException("no tag " + name + " in the tag list");
            }
            return type;
        });
    }

    /** A map by name; the names of a Logix controller ignore case. */
    private static <T> Map<String, T> names() {
        return new TreeMap<>(StructureLayout.NAMES);
    }

    /** Reads a template and the templates of its structure members. A null entry in {@code seen} is being read. */
    private CompletionStage<StructureLayout> layout(int id, Map<Integer, StructureLayout> seen, int depth) {
        if (seen.containsKey(id)) {
            StructureLayout known = seen.get(id);
            if (known == null) {
                throw new MalformedMessageException("template holds itself");
            }
            return CompletableFuture.completedFuture(known);
        }
        if (depth >= MAX_NESTING || seen.size() >= limits.cachedTemplates() || id < 1) {
            throw new MalformedMessageException("templates outside the bounds");
        }
        seen.put(id, null);
        return readTemplate(id).thenCompose(template -> {
            CompletionStage<Map<Integer, StructureLayout>> nested =
                    CompletableFuture.completedFuture(new HashMap<>());
            for (TemplateMember m : template.members()) {
                if (StructureLayout.isStructure(m) && !StructureLayout.isHidden(m)) {
                    int inner = StructureLayout.code(m);
                    nested = nested.thenCompose(done -> layout(inner, seen, depth + 1).thenApply(l -> {
                        done.put(inner, l);
                        return done;
                    }));
                }
            }
            return nested.thenApply(done -> {
                StructureLayout layout = new StructureLayout(template, Map.copyOf(done));
                seen.put(id, layout);
                return layout;
            });
        });
    }

    // ---- subscriptions

    /**
     * Reads tags again and again and reports what changed. It is the same as
     * {@code subscribe(tags, period, 0, listener)}.
     * {@snippet class=JavadocSnippetsTest region=subscribe}
     *
     * @param tags     tag names, one value each
     * @param period   time from one read to the next, 10 ms to 1 day
     * @param listener receives the changes
     * @return the subscription; close it to stop the reads
     * @throws IllegalArgumentException if there is no tag or more than {@link ClientLimits#tagsPerBrowse()}, or
     *                                  {@code period} is out of range
     */
    public TagSubscription subscribe(List<TagName> tags, Duration period, TagListener listener) {
        return subscribe(tags, period, 0, listener);
    }

    /**
     * Reads tags again and again with {@link #readTags(List)} and reports what changed. The first read starts at
     * once. Reading never changes the controller.
     *
     * <p>A subscription over a client of
     * {@link com.monindo.protocol.ethip.client.EthipClient#logix(com.monindo.protocol.ethip.client.EthipTarget)
     * EthipClient.logix(EthipTarget)} continues after a lost connection, and stops when the {@code EthipClient} is
     * closed. Over a {@link com.monindo.protocol.ethip.client.CipConnection} that ended, it cannot continue: close
     * the subscription and make a new one on a new connection.
     *
     * @param tags     tag names, one value each: an array name without an index gives its first element
     * @param period   time from one read to the next, 10 ms to 1 day
     * @param deadband a numeric value is reported when it differs from the last reported value by more than this;
     *                 0 reports every change
     * @param listener receives the changes
     * @return the subscription; close it to stop the reads
     * @throws IllegalArgumentException if there is no tag or more than {@link ClientLimits#tagsPerBrowse()}, or
     *                                  {@code period} or {@code deadband} is out of range
     */
    public TagSubscription subscribe(List<TagName> tags, Duration period, double deadband, TagListener listener) {
        List<TagName> names = List.copyOf(tags);
        Objects.requireNonNull(listener, "listener");
        if (names.isEmpty() || names.size() > limits.tagsPerBrowse()) {
            throw new IllegalArgumentException("tag count out of range");
        }
        if (period.compareTo(SHORTEST_PERIOD) < 0 || period.compareTo(LONGEST_PERIOD) > 0) {
            throw new IllegalArgumentException("period out of range");
        }
        if (!(deadband >= 0) || Double.isInfinite(deadband)) {
            throw new IllegalArgumentException("deadband out of range");
        }
        TagSubscription subscription = new TagSubscription(this::readTags,
                () -> channel instanceof EndableChannel c && c.ended(), names, period, deadband, listener);
        subscription.schedule(0);
        return subscription;
    }

    // ---- write

    /**
     * Writes a value or array elements with Write Tag. <b>This changes the controller.</b> A value that does not fit
     * in one message goes in fragments; when one fails, the controller keeps the fragments already written.
     *
     * @param tag   tag or first element
     * @param value the values; their type must be the type of the tag
     * @return completes when the controller has accepted the value; fails with
     *         {@link com.monindo.protocol.ethip.CipException} when it refuses, for example 0xFF with extended status
     *         0x2107 for another type. After a timeout, read the tag to know whether the controller took the value.
     */
    public CompletionStage<Void> writeTag(TagName tag, TagValue value) {
        return write(new CipPath(tag.segments()), value);
    }

    /**
     * Writes a value or array elements of a tag addressed by its Symbol instance. <b>This changes the
     * controller.</b> It behaves like {@link #writeTag(TagName, TagValue)}.
     *
     * @param tag   tag or first element
     * @param value the values; their type must be the tag type
     * @return completes when the controller has accepted the value
     */
    public CompletionStage<Void> writeTag(SymbolInstance tag, TagValue value) {
        return write(new CipPath(tag.segments()), value);
    }

    /**
     * Writes structures from their octets. <b>This changes the controller.</b> Read the structure first, change the
     * members at the offsets of its {@link Template}, then write the octets back.
     *
     * @param tag   tag or first element
     * @param value structure handle and the octets of all elements; the handle must be the one of the tag
     * @param count number of structures in the octets
     * @return completes when the controller has accepted the value
     */
    public CompletionStage<Void> writeStructures(TagName tag, CipValue.Structure value, int count) {
        checkCount(count);
        return write(new CipPath(tag.segments()), TagCodec.Type.structure(value.handle()), count, value.data(), true);
    }

    /**
     * Writes structures from their octets to a tag addressed by its Symbol instance. <b>This changes the
     * controller.</b> It behaves like {@link #writeStructures(TagName, CipValue.Structure, int)}.
     *
     * @param tag   tag or first element
     * @param value structure handle and the octets of all elements
     * @param count number of structures in the octets
     * @return completes when the controller has accepted the value
     */
    public CompletionStage<Void> writeStructures(SymbolInstance tag, CipValue.Structure value, int count) {
        checkCount(count);
        return write(new CipPath(tag.segments()), TagCodec.Type.structure(value.handle()), count, value.data(), true);
    }

    private CompletionStage<Void> write(CipPath path, TagValue value) {
        return write(path, TagCodec.typeOf(value), value.elements().size(), TagCodec.encodeValues(value),
                value.elements().get(0) instanceof CipValue.Structure);
    }

    private CompletionStage<Void> write(CipPath path, TagCodec.Type type, int count, CipData values,
            boolean structure) {
        int overhead = 2 + EPath.encode(path).length + FRAGMENT_OVERHEAD;
        Octets.Writer whole = new Octets.Writer();
        type.write(whole);
        whole.u16(count).data(values);
        if (overhead - 4 + values.length() <= channel.maxRequestOctets()) {
            return send(TagCodec.WRITE, path, whole.toData()).thenApply(LogixClient::accepted);
        }
        // Whole elements in each fragment; a structure goes in multiples of 4 octets.
        int unit = structure ? 4 : Math.max(1, values.length() / count);
        int chunk = (channel.maxRequestOctets() - overhead) / unit * unit;
        if (chunk <= 0) {
            throw new IllegalArgumentException("tag path leaves no room for data");
        }
        byte[] octets = values.bytes();
        CompletionStage<Void> done = CompletableFuture.completedFuture(null);
        for (int offset = 0; offset < octets.length; offset += chunk) {
            Octets.Writer w = new Octets.Writer();
            type.write(w);
            w.u16(count).u32(offset)
                    .bytes(java.util.Arrays.copyOfRange(octets, offset, Math.min(octets.length, offset + chunk)));
            CipData data = w.toData();
            done = done.thenCompose(v -> send(TagCodec.WRITE_FRAGMENTED, path, data)
                    .thenApply(LogixClient::accepted));
        }
        return done;
    }

    private static Void accepted(ServiceReply reply) {
        reply.requireSuccess();
        return null;
    }

    /**
     * Sets and clears bits of one tag with Read Modify Write. <b>This changes the controller.</b> The controller
     * changes the bits in one step, so bits that the program or another client changes in between stay as they are.
     * For example, {@code readModifyWrite(tag, CipType.DINT, 0b100, ~0b1L)} sets bit 2 and clears bit 0.
     *
     * @param tag     the tag
     * @param type    a type whose size is the mask size: SINT, INT, DINT or LINT for example
     * @param setBits bits to set
     * @param keep    bits to keep; a 0 clears the bit after the set bits
     * @return completes when the controller has accepted the change
     */
    public CompletionStage<Void> readModifyWrite(TagName tag, CipType type, long setBits, long keep) {
        Octets.Writer w = new Octets.Writer().u16(type.size());
        for (long mask : new long[] {setBits, keep}) {
            for (int i = 0; i < type.size(); i++) {
                w.u8((int) (mask >>> (8 * i)));
            }
        }
        return send(TagCodec.READ_MODIFY_WRITE, new CipPath(tag.segments()), w.toData())
                .thenApply(LogixClient::accepted);
    }

    // ---- tag list

    /**
     * Reads the controller-scope tags, with the tags of user-defined structures. System tags, module tags (with a
     * colon in their name) and reserved types are left out. The same as
     * {@code listTags(StructureTags.USER_DEFINED)}.
     *
     * @return the tags, in the order of their instance numbers; fails with
     *         {@link com.monindo.protocol.ethip.OverloadException} when the list is longer than
     *         {@link ClientLimits#tagsPerBrowse()}
     */
    public CompletionStage<List<TagInfo>> listTags() {
        return listTags(StructureTags.USER_DEFINED);
    }

    /**
     * Lists the controller-scope tags like {@link #listTags()}, with a choice of the structure tags. System tags
     * and module tags are never in the list. For the tags of a program, use {@link #listProgramTags(String)}.
     *
     * @param structures which structure tags to keep
     * @return the tags, in the order of their instance numbers
     */
    public CompletionStage<List<TagInfo>> listTags(StructureTags structures) {
        Objects.requireNonNull(structures, "structures");
        return page(List.of(), (name, instance, type) -> isListed(name, type, structures)
                ? Optional.of(new TagInfo(name, instance, type)) : Optional.empty(), 0, new ArrayList<>(), 0);
    }

    /**
     * Reads the names of the programs of the controller.
     *
     * <p>This is not official. Rockwell does not document it; other client libraries use it.
     *
     * @return the program names, without the {@code Program:} prefix
     */
    public CompletionStage<List<String>> listPrograms() {
        return page(List.of(), (name, instance, type) -> Optional.of(name)
                .filter(n -> n.startsWith(ProgramTag.PREFIX))
                .map(n -> n.substring(ProgramTag.PREFIX.length()))
                .filter(ProgramTag::isProgramName), 0, new ArrayList<>(), 0);
    }

    /**
     * Reads the tags of one program. System tags, module tags, reserved types and the tags of built-in structures
     * are left out.
     *
     * <p>This is not official. Rockwell does not document it; other client libraries use it.
     *
     * @param program program name, without the {@code Program:} prefix
     * @return the tags
     * @throws IllegalArgumentException if {@code program} is not a plain name
     */
    public CompletionStage<List<ProgramTag>> listProgramTags(String program) {
        return listProgramTags(program, StructureTags.USER_DEFINED);
    }

    /**
     * Lists the tags of one program like {@link #listProgramTags(String)}, with a choice of the structure tags.
     *
     * @param program    program name, without the {@code Program:} prefix
     * @param structures which structure tags to keep
     * @return the tags
     * @throws IllegalArgumentException if {@code program} is not a plain name
     */
    public CompletionStage<List<ProgramTag>> listProgramTags(String program, StructureTags structures) {
        Objects.requireNonNull(program, "program");
        Objects.requireNonNull(structures, "structures");
        if (!ProgramTag.isProgramName(program)) {
            throw new IllegalArgumentException("not a program name: " + program);
        }
        return page(List.of(new CipPath.Symbol(ProgramTag.PREFIX + program)),
                (name, instance, type) -> isListed(name, type, structures) && ProgramTag.isMemberName(name)
                        ? Optional.of(new ProgramTag(program, name, type)) : Optional.empty(),
                0, new ArrayList<>(), 0);
    }

    /** What one entry of a Symbol list gives, or nothing. */
    @FunctionalInterface
    private interface SymbolEntry<T> {
        Optional<T> keep(String name, long instance, int type);
    }

    private <T> CompletionStage<List<T>> page(List<CipPath.Segment> scope, SymbolEntry<T> entry, long start,
            List<T> found, int pages) {
        if (pages >= MAX_PAGES || found.size() > limits.tagsPerBrowse()) {
            throw new OverloadException("tag list larger than the bound; see ClientLimits tagsPerBrowse");
        }
        List<CipPath.Segment> segments = new ArrayList<>(scope);
        segments.add(new CipPath.Logical(CipPath.LogicalType.CLASS, TagCodec.SYMBOL_CLASS));
        segments.add(new CipPath.Logical(CipPath.LogicalType.INSTANCE, start));
        CipData data = new Octets.Writer().u16(2).u16(1).u16(2).toData();
        return send(TagCodec.INSTANCE_LIST, new CipPath(segments), data).thenCompose(reply ->
                decoded(TagCodec.INSTANCE_LIST, reply, r -> nextPage(scope, entry, start, found, pages, r)));
    }

    private <T> CompletionStage<List<T>> nextPage(List<CipPath.Segment> scope, SymbolEntry<T> entry, long start,
            List<T> found, int pages, ServiceReply reply) {
        boolean more = reply.status().general() == CipStatus.PARTIAL_TRANSFER;
        if (!more) {
            reply.requireSuccess();
        }
        Octets.Reader r = Octets.Reader.of(reply.data());
        long last = start - 1;
        while (r.remaining() > 0) {
            long instance = r.u32();
            String name = r.latin1(r.u16());
            int type = r.u16();
            if (instance <= last) {
                throw new MalformedMessageException("tag list does not advance");
            }
            last = instance;
            entry.keep(name, instance, type).ifPresent(found::add);
            if (found.size() > limits.tagsPerBrowse()) {
                throw new OverloadException("tag list larger than the bound; see ClientLimits tagsPerBrowse");
            }
        }
        if (!more) {
            return CompletableFuture.completedFuture(List.copyOf(found));
        }
        if (last < start) {
            throw new MalformedMessageException("empty page of the tag list");
        }
        if (last == 0xFFFF_FFFFL) {
            throw new MalformedMessageException("tag list does not end");
        }
        return page(scope, entry, last + 1, found, pages + 1);
    }

    private static boolean isListed(String name, int type, StructureTags structures) {
        if ((type & 0x1000) != 0 || name.startsWith("__") || name.indexOf(':') >= 0) {
            return false;
        }
        int code = type & 0x0FFF;
        if ((type & 0x8000) == 0) {
            return (type & 0xFF) != 0;
        }
        return structures == StructureTags.ALL ? code != 0 : code >= 0x100 && code <= 0xEFF;
    }

    // ---- templates

    /**
     * Reads the definition of a structure from its Template object. The client keeps the result, at most
     * {@link ClientLimits#cachedTemplates()} of them, and gives it again without traffic. {@link #changeToken()}
     * forgets them when the program changes.
     *
     * @param id template id, 1 to 0xFFFF, from {@link TagInfo#templateId()} or from a {@link TemplateMember}
     * @return the definition
     * @throws IllegalArgumentException if {@code id} is out of range
     */
    public CompletionStage<Template> readTemplate(int id) {
        if (id < 1 || id > 0xFFFF) {
            throw new IllegalArgumentException("template id out of range");
        }
        synchronized (templates) {
            Template known = templates.get(id);
            if (known != null) {
                return CompletableFuture.completedFuture(known);
            }
        }
        CipPath path = new CipPath(List.of(new CipPath.Logical(CipPath.LogicalType.CLASS, TagCodec.TEMPLATE_CLASS),
                new CipPath.Logical(CipPath.LogicalType.INSTANCE, id)));
        CipData attributes = new Octets.Writer().u16(4).u16(1).u16(2).u16(4).u16(5).toData();
        return send(ServiceCode.GET_ATTRIBUTE_LIST.value(), path, attributes).thenCompose(reply -> {
            TemplateHeader header = decoded(ServiceCode.GET_ATTRIBUTE_LIST.value(), reply, LogixClient::templateHeader);
            return definition(path, header.definitionOctets(), new Octets.Writer(), 0).thenApply(octets -> {
                Template t = decode(id, header, octets);
                synchronized (templates) {
                    templates.put(id, t);
                }
                return t;
            });
        });
    }

    /** What the attributes of a template say about its definition. */
    private record TemplateHeader(int handle, int members, long structureSize, int definitionOctets) {
    }

    private static TemplateHeader templateHeader(ServiceReply reply) {
        Octets.Reader r = Octets.Reader.of(reply.requireSuccess());
        if (r.u16() != 4) {
            throw new MalformedMessageException("template attributes missing");
        }
        long handle = attribute(r, 1, 2);
        long members = attribute(r, 2, 2);
        long words = attribute(r, 4, 4);
        long size = attribute(r, 5, 4);
        long length = words * 4 - 23;
        if (length <= 0 || length > MAX_DEFINITION_OCTETS || members < 1 || members * 8 > length) {
            throw new MalformedMessageException("template outside the bounds");
        }
        return new TemplateHeader((int) handle, (int) members, size, (int) length);
    }

    private static long attribute(Octets.Reader r, int id, int size) {
        if (r.u16() != id || r.u16() != 0) {
            throw new MalformedMessageException("template attribute " + id + " missing");
        }
        return size == 2 ? r.u16() : r.u32();
    }

    private CompletionStage<CipData> definition(CipPath path, int length, Octets.Writer received, int fragments) {
        if (fragments >= MAX_FRAGMENTS) {
            throw new MalformedMessageException("too many template fragments");
        }
        CipData data = new Octets.Writer().u32(received.size()).u16(length - received.size()).toData();
        return send(TagCodec.READ, path, data).thenCompose(reply -> {
            boolean more = reply.status().general() == CipStatus.PARTIAL_TRANSFER;
            if (!more) {
                reply.requireSuccess();
            }
            received.data(reply.data());
            if (more && received.size() < length) {
                decoded(TagCodec.READ, reply, r -> {
                    if (r.data().length() == 0) {
                        throw new MalformedMessageException("empty template fragment");
                    }
                    return r;
                });
                return definition(path, length, received, fragments + 1);
            }
            return CompletableFuture.completedFuture(received.toData());
        });
    }

    private static Template decode(int id, TemplateHeader header, CipData definition) {
        int count = header.members();
        Octets.Reader r = Octets.Reader.of(definition);
        int[] info = new int[count];
        int[] type = new int[count];
        long[] offset = new long[count];
        for (int i = 0; i < count; i++) {
            info[i] = r.u16();
            type[i] = r.u16();
            offset[i] = r.u32();
        }
        String name = text(r);
        int cut = name.indexOf(';');
        List<TemplateMember> members = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            members.add(new TemplateMember(text(r), type[i], info[i], offset[i]));
        }
        return new Template(id, cut < 0 ? name : name.substring(0, cut), header.handle(),
                header.structureSize(), members);
    }

    /** A NUL-terminated string. */
    private static String text(Octets.Reader r) {
        StringBuilder sb = new StringBuilder();
        while (true) {
            int c = r.u8();
            if (c == 0) {
                return sb.toString();
            }
            sb.append((char) c);
        }
    }

    // ---- change detection

    /**
     * Reads the change counters of the controller. When two tokens differ, the program changed: read the tag list
     * again, because names, types and Symbol instances can have changed. When this method sees a new token, it also
     * forgets the templates it kept.
     *
     * @return an opaque value to compare with {@link CipData#equals(Object)} to a later one
     */
    public CompletionStage<CipData> changeToken() {
        CipPath path = new CipPath(List.of(new CipPath.Logical(CipPath.LogicalType.CLASS, TagCodec.CHANGE_CLASS),
                new CipPath.Logical(CipPath.LogicalType.INSTANCE, 1)));
        CipData data = new Octets.Writer().u16(5).u16(1).u16(2).u16(3).u16(4).u16(10).toData();
        return send(ServiceCode.GET_ATTRIBUTE_LIST.value(), path, data).thenApply(reply -> {
            CipData token = reply.requireSuccess();
            synchronized (templates) {
                if (lastToken != null && !lastToken.equals(token)) {
                    templates.clear();
                    symbols.clear();
                }
                lastToken = token;
            }
            return token;
        });
    }

    private CompletionStage<ServiceReply> send(int service, CipPath path, CipData data) {
        return channel.send(new ServiceRequest(new ServiceCode(service), path, data));
    }

    /** Decodes one reply; through a channel of a client with anomaly reports on, a failure gives a report. */
    private <R> R decoded(int service, ServiceReply reply, Function<ServiceReply, R> decoder) {
        return ReportingChannel.decode(channel, service, reply, decoder);
    }

    private static void checkCount(int count) {
        if (count < 1 || count > TagValue.MAX_ELEMENTS) {
            throw new IllegalArgumentException("count out of range: " + count);
        }
    }
}
