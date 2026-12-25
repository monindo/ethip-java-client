package com.monindo.protocol.ethip.client.logix;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.CipValue;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.TagValue;
import com.monindo.protocol.ethip.codec.TagCodec;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One structure value (a UDT or a built-in structure) with its members by name.
 * {@link LogixClient#readStructure(TagName)} gives it.
 * {@snippet class=JavadocSnippetsTest region=structures}
 *
 * <h2>Member paths</h2>
 * A path names a member as a tag name does: {@code Speed}, {@code Motor.Speed}, {@code Levels[2]} or
 * {@code Stages[1].Name}. Names ignore case. Array indexes start at 0.
 *
 * <h2>Java types</h2>
 * <table class="striped">
 * <caption>What a member gives</caption>
 * <thead><tr><th scope="col">Member</th><th scope="col">Java value</th></tr></thead>
 * <tbody>
 * <tr><th scope="row">BOOL</th><td>{@link Boolean}</td></tr>
 * <tr><th scope="row">integers and bit strings</th><td>{@link Long}; an unsigned 64-bit value holds the same
 *     bits</td></tr>
 * <tr><th scope="row">REAL, LREAL</th><td>{@link Double}</td></tr>
 * <tr><th scope="row">STRING and user string types</th><td>{@link String}, one character for each octet
 *     (ISO 8859-1)</td></tr>
 * <tr><th scope="row">other structures</th><td>{@code LogixStructure}</td></tr>
 * <tr><th scope="row">arrays</th><td>unmodifiable {@link List} of the values above</td></tr>
 * </tbody>
 * </table>
 *
 * <p>A BOOL array is an array of DWORD words, 32 bits in each, as the controller declares it. {@link #bools(String)}
 * gives its bits, and {@link #with(String, Object)} takes a list of Booleans for it.
 *
 * <h2>Records</h2>
 * {@link #as(Class)} fills a record of the application, and {@link #with(Record)} writes one into a copy. Components
 * match members by name, ignoring case. A record can leave members out. A component can be a {@code boolean}, an
 * integer type that holds the value, {@code float}, {@code double}, {@code String}, a nested record,
 * {@code LogixStructure}, or a {@code List} of these.
 * {@snippet class=JavadocSnippetsTest region=records}
 *
 * <p>A value is immutable and safe for use by many threads. {@link #with(String, Object)} gives a changed copy.
 * The names and texts come from the controller: treat them as untrusted text.
 */
public final class LogixStructure {

    /** Each octet counts once for each of the 16 nesting levels at most, and 8 times more when it holds 8 BOOLs. */
    private static final long WORK_PER_OCTET = 32;
    private static final long WORK_MINIMUM = 1_024;

    private final StructureLayout layout;
    private final byte[] octets;

    /** Takes the array: the caller gives it up. */
    LogixStructure(StructureLayout layout, byte[] octets) {
        this.layout = layout;
        this.octets = octets;
    }

    /**
     * Returns the template of the structure.
     *
     * @return the definition that the controller sent
     */
    public Template template() {
        return layout.template();
    }

    /**
     * Returns the name of the structure type.
     *
     * @return for example {@code Pump} or {@code STRING}
     */
    public String typeName() {
        return layout.template().name();
    }

    /**
     * Returns the names of the members that a program sees, in definition order.
     *
     * @return the names; unmodifiable
     */
    public List<String> memberNames() {
        return layout.visible().stream().map(TemplateMember::name).toList();
    }

    /**
     * Returns one member.
     *
     * @param path member path
     * @return the value, of the Java type that the class description gives
     * @throws IllegalArgumentException   if there is no such member or element
     * @throws MalformedMessageException if the template does not fit the structure, or the member has a type that
     *                                   this library does not know
     */
    public Object get(String path) {
        Place place = locate(path);
        return place.owner().decode(place.member(), place.offset(), place.element());
    }

    /**
     * Returns a BOOL member.
     *
     * @param path member path
     * @return the value
     * @throws IllegalArgumentException if there is no such member, or it is not a BOOL
     */
    public boolean bool(String path) {
        return typed(path, Boolean.class);
    }

    /**
     * Returns an integer or bit string member.
     *
     * @param path member path
     * @return the value
     * @throws IllegalArgumentException if there is no such member, or it is not an integer
     */
    public long integer(String path) {
        return typed(path, Long.class);
    }

    /**
     * Returns a REAL or LREAL member.
     *
     * @param path member path
     * @return the value
     * @throws IllegalArgumentException if there is no such member, or it is not a floating point number
     */
    public double real(String path) {
        return typed(path, Double.class);
    }

    /**
     * Returns a string member.
     *
     * @param path member path
     * @return the characters, as many as the length of the string says
     * @throws IllegalArgumentException if there is no such member, or it is not a string
     */
    public String text(String path) {
        return typed(path, String.class);
    }

    /**
     * Returns a structure member that is not a string.
     *
     * @param path member path
     * @return a copy of that part of the structure
     * @throws IllegalArgumentException if there is no such member, or it is not such a structure
     */
    public LogixStructure structure(String path) {
        return typed(path, LogixStructure.class);
    }

    /**
     * Returns the bits of a BOOL array, or of one 32-bit word.
     *
     * @param path member path
     * @return 32 values for each word, the lowest bit of the first word first; unmodifiable
     * @throws IllegalArgumentException if there is no such member, or it is not made of 32-bit words
     */
    public List<Boolean> bools(String path) {
        Place place = locate(path);
        if (!isWords(place.member())) {
            throw new IllegalArgumentException(path + " is not a BOOL array");
        }
        Object value = get(path);
        List<?> words = value instanceof List<?> list ? list : List.of(value);
        List<Boolean> out = new ArrayList<>(words.size() * 32);
        for (Object word : words) {
            for (int bit = 0; bit < 32; bit++) {
                out.add(((Long) word >> bit & 1) != 0);
            }
        }
        return Collections.unmodifiableList(out);
    }

    private static boolean isWords(TemplateMember m) {
        return !StructureLayout.isStructure(m) && (m.type() & 0xFF) == CipType.DWORD.code();
    }

    /** Packs a list of Booleans for a member made of 32-bit words; another value stays as it is. */
    private static Object words(TemplateMember m, int element, Object value) {
        if (!isWords(m) || !(value instanceof List<?> list) || list.isEmpty()
                || !(list.get(0) instanceof Boolean)) {
            return value;
        }
        boolean array = element < 0 && StructureLayout.isArray(m);
        int count = array ? m.info() : 1;
        if (list.size() != 32L * count) {
            throw new IllegalArgumentException(m.name() + " needs a list of " + 32L * count + " Booleans");
        }
        List<Long> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            long word = 0;
            for (int bit = 0; bit < 32; bit++) {
                if (!(list.get(i * 32 + bit) instanceof Boolean set)) {
                    throw new IllegalArgumentException(m.name() + " needs Booleans only");
                }
                word |= set ? 1L << bit : 0;
            }
            out.add(word);
        }
        return array ? out : out.get(0);
    }

    /**
     * Fills a record with members of this structure.
     *
     * <p>A value must fit its component. For example, an LREAL member that holds 1e300 does not fit a {@code float}:
     * use a {@code double}.
     *
     * @param <R>  the record type
     * @param type a record class whose components have member names; in a named module, open its package to
     *             {@code com.monindo.protocol.ethip.client} when the record is not public and exported
     * @return the record
     * @throws IllegalArgumentException   if a component has no member, a value does not fit its component, or the
     *                                    record cannot be created
     * @throws MalformedMessageException if the template does not fit the structure
     */
    public <R extends Record> R as(Class<R> type) {
        return RecordMapping.read(this, Objects.requireNonNull(type, "type"));
    }

    /**
     * Returns a copy with the members that the record names changed. It sends nothing. Members that the record does
     * not name keep their value.
     *
     * @param values a record whose components have member names
     * @return the changed copy
     * @throws IllegalArgumentException if a component has no member, or a value does not fit it
     * @throws NullPointerException     if {@code values} or one of its components is {@code null}
     */
    public LogixStructure with(Record values) {
        return RecordMapping.write(this, Objects.requireNonNull(values, "values"));
    }

    /**
     * Returns the characters when this structure is itself a string, for example the value of a STRING tag.
     *
     * @return the text, or empty for another structure
     */
    public Optional<String> asText() {
        return layout.isString() ? Optional.of(string()) : Optional.empty();
    }

    /**
     * Returns all members as plain Java values, for example to write them as JSON. A nested structure is a map too,
     * and a string is a {@link String}.
     *
     * @return member names to values, in definition order; unmodifiable
     * @throws MalformedMessageException if the template does not fit the structure, a member has a type that this
     *                                   library does not know, or the members overlap so much that their values are
     *                                   many times larger than the structure
     */
    public Map<String, Object> toMap() {
        return toMap(new Budget(WORK_PER_OCTET * octets.length + WORK_MINIMUM));
    }

    private Map<String, Object> toMap(Budget budget) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (TemplateMember m : layout.visible()) {
            // Before the value exists: the template decides its size.
            budget.take((StructureLayout.isArray(m) ? m.info() : 1)
                    * (long) (StructureLayout.isStructure(m) ? size(inner(m)) : type(m).size()));
            out.put(m.name(), plain(decode(m, m.offset(), -1), budget));
        }
        return Collections.unmodifiableMap(out);
    }

    private static Object plain(Object value, Budget budget) {
        if (value instanceof LogixStructure s) {
            return s.toMap(budget);
        }
        if (value instanceof List<?> list) {
            return list.stream().map(v -> plain(v, budget)).toList();
        }
        return value;
    }

    /**
     * Bounds the octets that one {@link #toMap()} decodes. A template of a hostile device can put many members at one
     * place, again at each nesting level, so that a few octets give any number of values.
     */
    private static final class Budget {

        private long left;

        private Budget(long octets) {
            this.left = octets;
        }

        private void take(long octets) {
            // At least 1, so that members without a size count too.
            left -= Math.max(1, octets);
            if (left < 0) {
                throw new MalformedMessageException("the members overlap too much");
            }
        }
    }

    /**
     * Returns a copy with one member changed. It sends nothing: write the copy with
     * {@link LogixClient#writeStructure(TagName, LogixStructure)}.
     *
     * <p>A finite number that is too large for a REAL or LREAL member does not fit: 1e39 is refused for a REAL. NaN and
     * the two infinities are accepted.
     *
     * @param path  member path
     * @param value a {@link Boolean} for a BOOL; a {@link Long}, {@link Integer}, {@link Short} or {@link Byte} for
     *              an integer; any {@link Number} for REAL and LREAL; a {@link String} for a string; a
     *              {@code LogixStructure} of the same type for a structure; a {@link List} of all elements for an
     *              array
     * @return the changed copy
     * @throws IllegalArgumentException if there is no such member, the value has another kind, or it does not fit
     * @throws NullPointerException     if {@code value} is {@code null}
     */
    public LogixStructure with(String path, Object value) {
        Objects.requireNonNull(value, "value");
        Place place = locate(path);
        byte[] copy = octets.clone();
        place.owner().encode(copy, place.base(), place.member(), place.offset(), place.element(),
                words(place.member(), place.element(), value));
        return new LogixStructure(layout, copy);
    }

    /**
     * Returns the structure as the controller sends it: the structure handle and the octets.
     *
     * @return the value for {@link LogixClient#writeStructures(TagName, CipValue.Structure, int)}
     */
    public CipValue.Structure value() {
        return new CipValue.Structure(layout.template().handle(), CipData.of(octets));
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof LogixStructure s && layout.template().handle() == s.layout.template().handle()
                && Arrays.equals(octets, s.octets);
    }

    @Override
    public int hashCode() {
        return 31 * layout.template().handle() + Arrays.hashCode(octets);
    }

    @Override
    public String toString() {
        return "LogixStructure[" + typeName() + ", " + octets.length + " octets]";
    }

    // ---- places

    /**
     * A member inside a structure: {@code owner} is the structure that declares it, {@code base} its offset in the
     * outer one, {@code offset} the offset of the member in the owner, {@code element} an index or -1.
     */
    private record Place(LogixStructure owner, int base, TemplateMember member, long offset, int element) {
    }

    private Place locate(String path) {
        String[] parts = Objects.requireNonNull(path, "path").split("\\.", -1);
        // The tag name syntax checks the path.
        new TagName(path);
        LogixStructure owner = this;
        int base = 0;
        for (int i = 0;; i++) {
            int bracket = parts[i].indexOf('[');
            String name = bracket < 0 ? parts[i] : parts[i].substring(0, bracket);
            TemplateMember m = owner.layout.member(name)
                    .orElseThrow(() -> new IllegalArgumentException("no member " + name + " in the structure"));
            int element = -1;
            if (bracket >= 0) {
                long index = Long.parseLong(parts[i].substring(bracket + 1, parts[i].length() - 1));
                if (!StructureLayout.isArray(m) || index >= m.info()) {
                    throw new IllegalArgumentException("no element " + index + " in member " + name);
                }
                element = (int) index;
            }
            if (i == parts.length - 1) {
                return new Place(owner, base, m, m.offset(), element);
            }
            if (!StructureLayout.isStructure(m) || StructureLayout.isArray(m) && element < 0) {
                throw new IllegalArgumentException("member " + name + " is not one structure");
            }
            StructureLayout inner = owner.inner(m);
            int size = size(inner);
            int at = owner.checked(m.offset() + (long) Math.max(0, element) * size, size);
            owner = new LogixStructure(inner, Arrays.copyOfRange(owner.octets, at, at + size));
            base += at;
        }
    }

    private <T> T typed(String path, Class<T> type) {
        Object value = get(path);
        if (!type.isInstance(value)) {
            throw new IllegalArgumentException(path + " is not a " + type.getSimpleName());
        }
        return type.cast(value);
    }

    private StructureLayout inner(TemplateMember m) {
        StructureLayout inner = layout.nested().get(StructureLayout.code(m));
        if (inner == null) {
            throw new MalformedMessageException("structure member without a template");
        }
        return inner;
    }

    private static int size(StructureLayout layout) {
        long size = layout.template().structureSize();
        if (size < 1 || size > Integer.MAX_VALUE) {
            throw new MalformedMessageException("structure size outside the bounds");
        }
        return (int) size;
    }

    /** Checks a range that the template gives against the octets. */
    private int checked(long offset, int size) {
        if (offset < 0 || offset > octets.length - size) {
            throw new MalformedMessageException("member outside the structure");
        }
        return (int) offset;
    }

    private static CipType type(TemplateMember m) {
        return CipType.ofCode(m.type() & 0xFF)
                .orElseThrow(() -> new MalformedMessageException("unsupported member type " + (m.type() & 0xFF)));
    }

    // ---- decode

    private Object decode(TemplateMember m, long offset, int element) {
        if (element < 0 && StructureLayout.isArray(m)) {
            // The bound of the whole array, before a list of its size exists.
            int stride = StructureLayout.isStructure(m) ? size(inner(m)) : type(m).size();
            if ((long) m.info() * stride > octets.length) {
                throw new MalformedMessageException("member outside the structure");
            }
            List<Object> out = new ArrayList<>(m.info());
            for (int i = 0; i < m.info(); i++) {
                out.add(decode(m, offset, i));
            }
            return Collections.unmodifiableList(out);
        }
        long index = Math.max(0, element);
        if (StructureLayout.isStructure(m)) {
            StructureLayout inner = inner(m);
            int size = size(inner);
            int at = checked(offset + index * size, size);
            LogixStructure value = new LogixStructure(inner, Arrays.copyOfRange(octets, at, at + size));
            return inner.isString() ? value.string() : value;
        }
        CipType type = type(m);
        if (type == CipType.BOOL) {
            int at = checked(offset + m.info() / 8, 1);
            return (octets[at] >> (m.info() % 8) & 1) != 0;
        }
        int at = checked(offset + index * type.size(), type.size());
        CipData data = CipData.of(Arrays.copyOfRange(octets, at, at + type.size()));
        return switch (TagCodec.decodeValues(TagCodec.Type.of(type), data).elements().get(0)) {
            case CipValue.Integral i -> i.value();
            case CipValue.Floating f -> f.value();
            case CipValue.Bool b -> b.value();
            case CipValue.Structure s -> throw new MalformedMessageException("structure in an atomic member");
        };
    }

    private String string() {
        TemplateMember data = layout.visible().get(1);
        long length = integer("LEN");
        int at = checked(data.offset(), data.info());
        if (length < 0 || length > data.info()) {
            throw new MalformedMessageException("string length outside its data");
        }
        return new String(octets, at, (int) length, StandardCharsets.ISO_8859_1);
    }

    // ---- encode

    /** Writes into {@code target}; this structure starts at {@code base} there. */
    private void encode(byte[] target, int base, TemplateMember m, long offset, int element, Object value) {
        if (element < 0 && StructureLayout.isArray(m)) {
            if (!(value instanceof List<?> list) || list.size() != m.info()) {
                throw new IllegalArgumentException(m.name() + " needs a list of " + m.info() + " elements");
            }
            for (int i = 0; i < m.info(); i++) {
                encode(target, base, m, offset, i, list.get(i));
            }
            return;
        }
        long index = Math.max(0, element);
        if (StructureLayout.isStructure(m)) {
            StructureLayout inner = inner(m);
            int size = size(inner);
            int at = checked(offset + index * size, size);
            if (inner.isString() && value instanceof String text) {
                new LogixStructure(inner, Arrays.copyOfRange(octets, at, at + size))
                        .encodeString(target, base + at, text);
            } else if (value instanceof LogixStructure s && s.octets.length == size
                    && s.layout.template().handle() == inner.template().handle()) {
                System.arraycopy(s.octets, 0, target, base + at, size);
            } else {
                throw new IllegalArgumentException(m.name() + " needs a structure " + inner.template().name());
            }
            return;
        }
        CipType type = type(m);
        if (type == CipType.BOOL) {
            if (!(value instanceof Boolean bit)) {
                throw new IllegalArgumentException(m.name() + " needs a Boolean");
            }
            int at = base + checked(offset + m.info() / 8, 1);
            int mask = 1 << (m.info() % 8);
            target[at] = (byte) (bit ? target[at] | mask : target[at] & ~mask);
            return;
        }
        int at = base + checked(offset + index * type.size(), type.size());
        CipValue atomic;
        if (type == CipType.REAL || type == CipType.LREAL) {
            if (!(value instanceof Number n)) {
                throw new IllegalArgumentException(m.name() + " needs a number");
            }
            double number = n.doubleValue();
            // These two are always finite, but can be too large for a double.
            if (Double.isInfinite(number) && (n instanceof BigDecimal || n instanceof BigInteger)) {
                throw new IllegalArgumentException(m.name() + " does not fit " + type);
            }
            atomic = new CipValue.Floating(type, number);
        } else if (value instanceof Long || value instanceof Integer || value instanceof Short
                || value instanceof Byte) {
            atomic = new CipValue.Integral(type, ((Number) value).longValue());
        } else {
            throw new IllegalArgumentException(m.name() + " needs a whole number");
        }
        byte[] encoded = TagCodec.encodeValues(TagValue.of(atomic)).bytes();
        System.arraycopy(encoded, 0, target, at, encoded.length);
    }

    private void encodeString(byte[] target, int base, String text) {
        TemplateMember length = layout.visible().get(0);
        TemplateMember data = layout.visible().get(1);
        if (text.length() > data.info() || !StandardCharsets.ISO_8859_1.newEncoder().canEncode(text)) {
            throw new IllegalArgumentException("text needs at most " + data.info() + " ISO 8859-1 characters");
        }
        encode(target, base, length, length.offset(), -1, text.length());
        int at = base + checked(data.offset(), data.info());
        Arrays.fill(target, at, at + data.info(), (byte) 0);
        byte[] characters = text.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(characters, 0, target, at, characters.length);
    }
}
