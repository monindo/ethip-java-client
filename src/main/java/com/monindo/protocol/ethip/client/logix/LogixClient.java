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
import com.monindo.protocol.ethip.codec.EPath;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.codec.TagCodec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * The tag services of Logix controllers, over one {@link MessageChannel}. Read methods never change the
 * controller. Each write method changes it, and no write is ever sent again.
 *
 * <p>Every number that a controller reports is checked against the bounds of the client.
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

    /**
     * Creates a tag client. Applications normally get one from the EthipClient.
     *
     * @param channel channel to the controller
     * @param limits  bounds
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
     * Reads one value.
     *
     * @param tag tag name, for example {@code Counter} or {@code Fans[1].Speed}
     * @return the value
     */
    public CompletionStage<TagValue> readTag(String tag) {
        return readTag(new TagName(tag), 1);
    }

    /**
     * Reads array elements. A large value arrives in fragments.
     *
     * @param tag   tag or first element
     * @param count number of elements, 1 to 65535
     * @return the elements; a structure read gives one value with the octets of all elements
     */
    public CompletionStage<TagValue> readTag(TagName tag, int count) {
        return read(new CipPath(tag.segments()), count);
    }

    /**
     * Reads array elements of a tag addressed by its Symbol instance. A large value arrives in fragments.
     *
     * @param tag   tag or first element
     * @param count number of elements, 1 to 65535
     * @return the elements; a structure read gives one value with the octets of all elements
     */
    public CompletionStage<TagValue> readTag(SymbolInstance tag, int count) {
        return read(new CipPath(tag.segments()), count);
    }

    private CompletionStage<TagValue> read(CipPath path, int count) {
        checkCount(count);
        CipData data = new Octets.Writer().u16(count).toData();
        return send(TagCodec.READ, path, data).thenCompose(reply -> {
            Fragment first = fragment(reply);
            if (reply.status().isSuccess()) {
                return CompletableFuture.completedFuture(TagCodec.decodeValues(first.type(), first.data()));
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
            throw new MalformedMessageException("fragmented value outside the bounds; see ClientLimits reassemblyOctets");
        }
        CipData data = new Octets.Writer().u16(count).u32(received.size()).toData();
        return send(TagCodec.READ_FRAGMENTED, path, data).thenCompose(reply -> {
            Fragment next = fragment(reply);
            if (!next.type().equals(type)) {
                throw new MalformedMessageException("data type changed between fragments");
            }
            if (next.data().length() == 0 && !reply.status().isSuccess()) {
                throw new MalformedMessageException("empty fragment");
            }
            received.data(next.data());
            if (reply.status().isSuccess()) {
                return CompletableFuture.completedFuture(TagCodec.decodeValues(type, received.toData()));
            }
            return readRest(path, count, type, received, fragments + 1);
        });
    }

    /**
     * Reads several single values in as few Multiple Service Packets as they need.
     *
     * @param tags tag names
     * @return one result for each tag, in order; a failed tag does not fail the others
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
        return channel.sendAll(requests).thenCompose(replies -> {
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
        });
    }

    private CompletionStage<TagResult> result(TagName name, ServiceReply reply) {
        if (reply.status().isSuccess()) {
            Fragment f = fragment(reply);
            return CompletableFuture.completedFuture(new TagResult(name, reply.status(),
                    Optional.of(TagCodec.decodeValues(f.type(), f.data()))));
        }
        if (reply.status().general() == CipStatus.PARTIAL_TRANSFER) {
            return readTag(name, 1).thenApply(v -> new TagResult(name, CipStatus.SUCCESS, Optional.of(v)));
        }
        return CompletableFuture.completedFuture(new TagResult(name, reply.status(), Optional.empty()));
    }

    // ---- write

    /**
     * Writes a value or array elements. This changes the controller. A value that does not fit in one message goes
     * in fragments; if one fails, the controller keeps the fragments already written.
     *
     * @param tag   tag or first element
     * @param value the values; their type must be the tag type
     * @return completes when the controller has accepted the value
     */
    public CompletionStage<Void> writeTag(TagName tag, TagValue value) {
        return write(new CipPath(tag.segments()), value);
    }

    /**
     * Writes a value or array elements of a tag addressed by its Symbol instance. This changes the controller. It
     * behaves like {@link #writeTag(TagName, TagValue)}.
     *
     * @param tag   tag or first element
     * @param value the values; their type must be the tag type
     * @return completes when the controller has accepted the value
     */
    public CompletionStage<Void> writeTag(SymbolInstance tag, TagValue value) {
        return write(new CipPath(tag.segments()), value);
    }

    /**
     * Writes structures from their octets. This changes the controller.
     *
     * @param tag   tag or first element
     * @param value structure handle and the octets of all elements
     * @param count number of structures in the octets
     * @return completes when the controller has accepted the value
     */
    public CompletionStage<Void> writeStructures(TagName tag, CipValue.Structure value, int count) {
        checkCount(count);
        return write(new CipPath(tag.segments()), TagCodec.Type.structure(value.handle()), count, value.data(), true);
    }

    /**
     * Writes structures from their octets to a tag addressed by its Symbol instance. This changes the controller.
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
     * Sets and clears bits of one tag with Read Modify Write. This changes the controller.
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
     * Reads the controller-scope tags. System tags, module tags and reserved types are left out.
     *
     * @return the tags
     */
    public CompletionStage<List<TagInfo>> listTags() {
        return listTags(StructureTags.USER_DEFINED);
    }

    /**
     * Lists the controller-scope tags like {@link #listTags()}, with a choice of the structure tags. System tags
     * and module tags are never in the list. For the tags of a program, use {@link #listProgramTags(String)}.
     *
     * @param structures which structure tags to keep
     * @return the tags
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
        return send(TagCodec.INSTANCE_LIST, new CipPath(segments), data).thenCompose(reply -> {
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
        });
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
     * Reads the definition of a structure. The result is kept; see {@link #changeToken()}.
     *
     * @param id template id from {@link TagInfo#templateId()} or from a structure member
     * @return the definition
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
            return definition(path, (int) length, new Octets.Writer(), 0).thenApply(octets -> {
                Template t = decode(id, (int) handle, size, (int) members, octets);
                synchronized (templates) {
                    templates.put(id, t);
                }
                return t;
            });
        });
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
                if (reply.data().length() == 0) {
                    throw new MalformedMessageException("empty template fragment");
                }
                return definition(path, length, received, fragments + 1);
            }
            return CompletableFuture.completedFuture(received.toData());
        });
    }

    private static Template decode(int id, int handle, long size, int count, CipData definition) {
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
        return new Template(id, cut < 0 ? name : name.substring(0, cut), handle, size, members);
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
     * again. This method then also forgets the templates it kept.
     *
     * @return an opaque value to compare with a later one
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
                }
                lastToken = token;
            }
            return token;
        });
    }

    private CompletionStage<ServiceReply> send(int service, CipPath path, CipData data) {
        return channel.send(new ServiceRequest(new ServiceCode(service), path, data));
    }

    private static void checkCount(int count) {
        if (count < 1 || count > TagValue.MAX_ELEMENTS) {
            throw new IllegalArgumentException("count out of range: " + count);
        }
    }
}
