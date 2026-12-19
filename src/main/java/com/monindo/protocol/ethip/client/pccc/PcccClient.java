package com.monindo.protocol.ethip.client.pccc;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipException;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.CipValue;
import com.monindo.protocol.ethip.ClassId;
import com.monindo.protocol.ethip.InstanceId;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.ServiceCode;
import com.monindo.protocol.ethip.TagValue;
import com.monindo.protocol.ethip.client.ClientLimits;
import com.monindo.protocol.ethip.client.MessageChannel;
import com.monindo.protocol.ethip.client.ServiceRequest;
import com.monindo.protocol.ethip.client.internal.ReportingChannel;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.codec.TagCodec;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * PCCC commands to one controller, over one {@link MessageChannel}. Read methods never change the controller. Each
 * write method changes it. No request is ever sent again.
 *
 * <p>The methods without {@code Plc5} in their name are for SLC 500 and MicroLogix controllers. One call is one
 * message: it moves at most 244 octets of data, and never more than {@link ClientLimits#reassemblyOctets()}.
 *
 * <p>The client is checked against one third-party simulator only, not against a physical controller. In particular,
 * the order of the characters in a string is not confirmed: the client swaps each pair of characters on the wire, and
 * the simulator cannot show whether a controller does the same. Check a known string on your controller first.
 *
 * {@snippet class=JavadocSnippetsTest region=pccc}
 *
 * <p>A returned stage fails with {@link CipException} when the device refuses Execute PCCC, with
 * {@link PcccException} when the PCCC command fails, and with {@link MalformedMessageException} when the reply does
 * not decode. It also fails for the other causes that the class description of
 * {@link com.monindo.protocol.ethip.client.EthipClient} lists. A wrong address type, count or value throws
 * {@link IllegalArgumentException} at once, before any traffic.
 *
 * <p>The client never sends a PCCC command again by itself. It is safe for use by many threads.
 */
public final class PcccClient {

    private static final int EXECUTE_PCCC = 0x4B;
    private static final int PCCC_CLASS = 0x67;
    private static final int REQUESTOR_ID_OCTETS = 7;
    private static final int COMMAND = 0x0F;
    private static final int REPLY_BIT = 0x40;
    private static final int EXTENDED_STATUS = 0xF0;

    private static final int WORD_RANGE_WRITE = 0x00;
    private static final int WORD_RANGE_READ = 0x01;
    private static final int TYPED_WRITE = 0x67;
    private static final int TYPED_READ = 0x68;
    private static final int LOGICAL_READ = 0xA2;
    private static final int LOGICAL_WRITE = 0xAA;

    /** Octets of one PCCC message, from the function code to the last parameter; also of the data of a reply. */
    private static final int MESSAGE_OCTETS = 244;
    private static final int STRING_CHARACTERS = 82;
    /** Octets of a string element: the length and the characters. */
    private static final int STRING_OCTETS = 2 + STRING_CHARACTERS;
    /** Mask of a PLC-5 logical binary address that gives the file level and the element level. */
    private static final int FILE_AND_ELEMENT = 0x06;

    /** Octets of a typed command before the address: function code, packet offset and total transaction. */
    private static final int TYPED_HEAD_OCTETS = 5;

    private static final int ID_BIT_STRING = 2;
    /** Byte or character string: one octet for a {@code SINT}, {@code STRING_OCTETS} for a string element. */
    private static final int ID_BYTE = 3;
    private static final int ID_INTEGER = 4;
    private static final int ID_FLOAT = 8;
    private static final int ID_ARRAY = 9;

    private final MessageChannel channel;
    private final int maxData;
    private final int vendorId;
    private final long serialNumber;
    private final AtomicInteger transactions = new AtomicInteger();

    /**
     * Creates a PCCC client. Applications usually get one from
     * {@link com.monindo.protocol.ethip.client.EthipClient#pccc(com.monindo.protocol.ethip.client.EthipTarget)
     * EthipClient.pccc}, which gives the originator identity of the client.
     *
     * @param channel      channel to the controller
     * @param limits       bounds
     * @param vendorId     CIP vendor id of the application, 0 to 65535
     * @param serialNumber serial number of the originator, 0 to 4294967295
     * @throws IllegalArgumentException if {@code vendorId} or {@code serialNumber} is out of range
     */
    public PcccClient(MessageChannel channel, ClientLimits limits, int vendorId, long serialNumber) {
        this.channel = Objects.requireNonNull(channel, "channel");
        this.maxData = Math.min(MESSAGE_OCTETS, Objects.requireNonNull(limits, "limits").reassemblyOctets());
        if (vendorId < 0 || vendorId > 0xFFFF || serialNumber < 0 || serialNumber > 0xFFFF_FFFFL) {
            throw new IllegalArgumentException("originator out of range");
        }
        this.vendorId = vendorId;
        this.serialNumber = serialNumber;
    }

    // ---- SLC 500 and MicroLogix

    /**
     * Reads one element or one bit.
     *
     * @param address for example {@code N7:0}, {@code F8:1} or {@code B3:0/5}; not a string
     * @return the value, see {@link #read(DataAddress, int)}
     * @throws IllegalArgumentException if {@code address} is not a valid address, or is a string address
     */
    public CompletionStage<TagValue> read(String address) {
        return read(DataAddress.parse(address), 1);
    }

    /**
     * Reads elements of an SLC 500 or MicroLogix data file with a typed logical read.
     *
     * @param address first element, or one bit; not a string
     * @param count   number of elements; 1 for a bit
     * @return {@code INT} for {@code N}, {@code UINT} for {@code B}, {@code DINT} for {@code L}, {@code REAL} for
     *         {@code F}, and {@code BOOL} for a bit
     */
    public CompletionStage<TagValue> read(DataAddress address, int count) {
        CipType type = numeric(address);
        if (address.bit().isPresent() && count != 1) {
            throw new IllegalArgumentException("a bit is read alone");
        }
        int octets = dataOctets(count, address.type().elementOctets());
        return execute(LOGICAL_READ, logical(address, octets), data -> {
            exactly(data, octets);
            OptionalInt bit = address.bit();
            if (bit.isPresent()) {
                long word = data.unsigned(0, octets);
                return TagValue.of(new CipValue.Bool((word >>> bit.getAsInt() & 1) != 0));
            }
            return TagCodec.decodeValues(TagCodec.Type.of(type), data);
        });
    }

    /**
     * Writes elements of an SLC 500 or MicroLogix data file with a typed logical write. This changes the controller.
     * A single bit cannot be written.
     *
     * @param address first element; not a string and not a bit
     * @param value   the values: {@code INT} for {@code N}, {@code UINT} for {@code B}, {@code DINT} for {@code L},
     *                {@code REAL} for {@code F}
     * @return completes when the controller has accepted the values
     */
    public CompletionStage<Void> write(DataAddress address, TagValue value) {
        CipType type = numeric(address);
        noBit(address);
        if (!TagCodec.typeOf(value).equals(TagCodec.Type.of(type))) {
            throw new IllegalArgumentException("a " + address.type().prefix() + " file holds " + type);
        }
        CipData values = TagCodec.encodeValues(value);
        return accepted(LOGICAL_WRITE, logical(address, dataOctets(values.length(), 1)).data(values));
    }

    /**
     * Reads elements of a string file.
     *
     * @param address first element of an {@code ST} file
     * @param count   number of strings; 1 or 2 fit in one message
     * @return the strings, one octet for each character (ISO 8859-1). The character order is not confirmed on a
     *         physical controller, see the class description
     */
    public CompletionStage<List<String>> readStrings(DataAddress address, int count) {
        string(address);
        int octets = dataOctets(count, address.type().elementOctets());
        return execute(LOGICAL_READ, logical(address, octets), data -> strings(data, count));
    }

    /**
     * Writes elements of a string file. This changes the controller. The character order is not confirmed on a physical
     * controller, see the class description.
     *
     * @param address first element of an {@code ST} file
     * @param values  1 or 2 strings of at most 82 characters, each character at most U+00FF
     * @return completes when the controller has accepted the strings
     */
    public CompletionStage<Void> writeStrings(DataAddress address, List<String> values) {
        string(address);
        List<String> strings = List.copyOf(values);
        int octets = dataOctets(strings.size(), address.type().elementOctets());
        Octets.Writer w = logical(address, octets);
        strings.forEach(text -> string(w, text));
        return accepted(LOGICAL_WRITE, w);
    }

    // ---- PLC-5

    /**
     * Reads 16-bit words of a PLC-5 with a word range read.
     *
     * @param address element where the words start; the controller uses its file and element numbers only
     * @param count   number of words; at most 122 fit in one message
     * @return the words as {@code INT} values
     */
    public CompletionStage<TagValue> readPlc5Words(DataAddress address, int count) {
        noBit(address);
        int octets = dataOctets(count, 2);
        Octets.Writer w = plc5(address, count).u8(octets);
        return execute(WORD_RANGE_READ, w, data -> {
            exactly(data, octets);
            return TagCodec.decodeValues(TagCodec.Type.of(CipType.INT), data);
        });
    }

    /**
     * Writes 16-bit words of a PLC-5 with a word range write. This changes the controller.
     *
     * @param address element where the words start; the controller uses its file and element numbers only
     * @param words   {@code INT} or {@code UINT} values
     * @return completes when the controller has accepted the words
     */
    public CompletionStage<Void> writePlc5Words(DataAddress address, TagValue words) {
        noBit(address);
        TagCodec.Type type = TagCodec.typeOf(words);
        if (!type.equals(TagCodec.Type.of(CipType.INT)) && !type.equals(TagCodec.Type.of(CipType.UINT))) {
            throw new IllegalArgumentException("words are INT or UINT values");
        }
        CipData values = TagCodec.encodeValues(words);
        dataOctets(words.elements().size(), 2);
        return accepted(WORD_RANGE_WRITE, plc5(address, words.elements().size()).data(values));
    }

    /**
     * Reads one element with a PLC-5 typed read. The same as {@code readPlc5Typed(address, 1)}.
     *
     * @param address the element
     * @return one {@code SINT}, {@code INT}, {@code DINT} or {@code REAL} value
     */
    public CompletionStage<TagValue> readPlc5Typed(DataAddress address) {
        return readPlc5Typed(address, 1);
    }

    /**
     * Reads elements with a PLC-5 typed read. The reply gives the type. A reply with a type that is not listed below,
     * or with another number of elements, fails with {@link MalformedMessageException}. Use
     * {@link #readPlc5TypedStrings readPlc5TypedStrings} for an {@code ST} file.
     *
     * <p>The typed commands are checked against one third-party simulator only, not against a physical controller.
     *
     * @param address first element; not a string and not a bit
     * @param count   number of elements; one message takes at most 117 elements of an {@code N} or {@code B} file and
     *                58 of an {@code F} or {@code L} file
     * @return {@code SINT}, {@code INT}, {@code DINT} or {@code REAL} values; {@code UINT} values for bit strings,
     *         which is how the tested simulator answers for a {@code B} file
     */
    public CompletionStage<TagValue> readPlc5Typed(DataAddress address, int count) {
        noBit(address);
        CipType file = numeric(address);
        typedOctets(address, count, file.size(), file == CipType.REAL ? 2 : 1);
        Octets.Writer w = plc5(address, count).u16(count);
        return execute(TYPED_READ, w, data -> typedValues(data, count));
    }

    /**
     * Writes one element with a PLC-5 typed write. This changes the controller. The same as
     * {@code writePlc5Typed(address, TagValue.of(value))}.
     *
     * @param address the element
     * @param value   one {@code SINT}, {@code INT}, {@code DINT} or {@code REAL} value, or {@code UINT} for a {@code B}
     *                file
     * @return completes when the controller has accepted the value
     */
    public CompletionStage<Void> writePlc5Typed(DataAddress address, CipValue value) {
        return writePlc5Typed(address, TagValue.of(value));
    }

    /**
     * Writes elements with a PLC-5 typed write. This changes the controller. The type of the values must be the type of
     * the file.
     *
     * <p>The typed commands are checked against one third-party simulator only, not against a physical controller.
     * {@code SINT} values are not checked at all.
     *
     * @param address first element; not a string and not a bit
     * @param values  {@code SINT}, {@code INT}, {@code DINT} or {@code REAL} values, or {@code UINT} values for a
     *                {@code B} file; one message takes at most 117 {@code INT} or {@code UINT} values, or 58
     *                {@code DINT} or {@code REAL} values
     * @return completes when the controller has accepted the values
     */
    public CompletionStage<Void> writePlc5Typed(DataAddress address, TagValue values) {
        noBit(address);
        CipValue first = values.elements().get(0);
        // Flag octet: the data type id in bits 4 to 6 and the element size in bits 0 to 2. An id above 7 follows.
        byte[] parameter = switch (first) {
            case CipValue.Integral i when i.type() == CipType.SINT -> new byte[] {ID_BYTE << 4 | 1};
            case CipValue.Integral i when i.type() == CipType.INT -> new byte[] {ID_INTEGER << 4 | 2};
            case CipValue.Integral i when i.type() == CipType.DINT -> new byte[] {ID_INTEGER << 4 | 4};
            case CipValue.Integral i when i.type() == CipType.UINT && address.type() == FileType.BINARY ->
                    new byte[] {ID_BIT_STRING << 4 | 2};
            case CipValue.Floating f when f.type() == CipType.REAL -> new byte[] {(byte) 0x94, ID_FLOAT};
            default -> throw new IllegalArgumentException(
                    "a typed write takes SINT, INT, DINT or REAL, or UINT for a B file");
        };
        CipData octets = TagCodec.encodeValues(values);
        int count = values.elements().size();
        typedOctets(address, count, octets.length() / count, parameter.length);
        return accepted(TYPED_WRITE, plc5(address, count).bytes(parameter).data(octets));
    }

    /**
     * Reads string elements with a PLC-5 typed read.
     *
     * <p>Checked against one third-party simulator only, not against a physical controller. Controller documentation
     * gives typed commands for numbers only, so a controller can refuse this command. The character order is not
     * confirmed, see the class description.
     *
     * @param address first element of an {@code ST} file
     * @param count   number of strings; 1 or 2 fit in one message
     * @return the strings, one octet for each character (ISO 8859-1)
     */
    public CompletionStage<List<String>> readPlc5TypedStrings(DataAddress address, int count) {
        string(address);
        typedOctets(address, count, STRING_OCTETS, 2);
        Octets.Writer w = plc5(address, count).u16(count);
        return execute(TYPED_READ, w, data -> typedStrings(data, count));
    }

    /**
     * Writes string elements with a PLC-5 typed write. This changes the controller.
     *
     * <p>Checked against one third-party simulator only, not against a physical controller. Controller documentation
     * gives typed commands for numbers only, so a controller can refuse this command. The character order is not
     * confirmed, see the class description.
     *
     * @param address first element of an {@code ST} file
     * @param values  1 or 2 strings of at most 82 characters, each character at most U+00FF
     * @return completes when the controller has accepted the strings
     */
    public CompletionStage<Void> writePlc5TypedStrings(DataAddress address, List<String> values) {
        string(address);
        List<String> strings = List.copyOf(values);
        typedOctets(address, strings.size(), STRING_OCTETS, 2);
        // Type id 3 in the flag octet; the size of one element, 84, follows in one octet.
        Octets.Writer w = plc5(address, strings.size()).u8(ID_BYTE << 4 | 0x09).u8(STRING_OCTETS);
        strings.forEach(text -> string(w, text));
        return accepted(TYPED_WRITE, w);
    }

    /** The element type of a typed read reply, and the data of the elements. */
    private record TypedData(TypeParameter element, CipData values) {

        /**
         * Reads the type/data parameter. It can be the element type, or an array type followed by the element type. The
         * array size can count the element type or not.
         */
        static TypedData read(CipData data) {
            Octets.Reader r = Octets.Reader.of(data);
            TypeParameter element = TypeParameter.read(r);
            if (element.id() == ID_ARRAY) {
                long size = element.size();
                int withDescriptor = r.remaining();
                element = TypeParameter.read(r);
                if (size != withDescriptor && size != r.remaining()) {
                    throw new MalformedMessageException("PCCC array size differs from the data");
                }
            }
            return new TypedData(element, r.rest());
        }
    }

    /** The values of a typed read reply. The data length gives the element count. */
    private static TagValue typedValues(CipData data, int count) {
        TypedData typed = TypedData.read(data);
        TypeParameter element = typed.element();
        CipType type;
        if (element.id() == ID_BYTE && element.size() == 1) {
            type = CipType.SINT;
        } else if (element.id() == ID_BIT_STRING && element.size() == 2) {
            type = CipType.UINT;
        } else if (element.id() == ID_INTEGER && element.size() == 2) {
            type = CipType.INT;
        } else if (element.id() == ID_INTEGER && element.size() == 4) {
            type = CipType.DINT;
        } else if (element.id() == ID_FLOAT && element.size() == 4) {
            type = CipType.REAL;
        } else {
            throw new MalformedMessageException("unsupported PCCC data type");
        }
        exactly(typed.values(), count * type.size());
        return TagCodec.decodeValues(TagCodec.Type.of(type), typed.values());
    }

    /** The strings of a typed read reply. */
    private static List<String> typedStrings(CipData data, int count) {
        TypedData typed = TypedData.read(data);
        if (typed.element().id() != ID_BYTE || typed.element().size() != STRING_OCTETS) {
            throw new MalformedMessageException("unsupported PCCC data type");
        }
        return strings(typed.values(), count);
    }

    // ---- string elements

    /**
     * The position on the wire of a character of a string element: each pair of characters is swapped. The order is not
     * confirmed on a physical controller. Only this method sets it, for reads and writes of both string commands.
     */
    private static int wirePosition(int character) {
        return character ^ 1;
    }

    /** Decodes exactly {@code count} string elements. */
    private static List<String> strings(CipData data, int count) {
        exactly(data, count * STRING_OCTETS);
        Octets.Reader r = Octets.Reader.of(data);
        List<String> strings = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int length = r.u16();
            if (length > STRING_CHARACTERS) {
                throw new MalformedMessageException("string length above " + STRING_CHARACTERS);
            }
            char[] characters = new char[STRING_CHARACTERS];
            for (int position = 0; position < STRING_CHARACTERS; position++) {
                // The mapping is its own inverse: it also gives the character at a position.
                characters[wirePosition(position)] = (char) r.u8();
            }
            strings.add(new String(characters, 0, length));
        }
        return List.copyOf(strings);
    }

    /** Appends one string element. */
    private static void string(Octets.Writer w, String text) {
        if (text.length() > STRING_CHARACTERS || text.chars().anyMatch(c -> c > 0xFF)) {
            throw new IllegalArgumentException("a string has at most 82 characters of ISO 8859-1");
        }
        w.u16(text.length());
        for (int position = 0; position < STRING_CHARACTERS; position++) {
            int character = wirePosition(position);
            w.u8(character < text.length() ? text.charAt(character) : 0);
        }
    }

    /** A flag octet with its extension octets: a type id and the size in octets that goes with it. */
    private record TypeParameter(long id, long size) {

        static TypeParameter read(Octets.Reader r) {
            int flag = r.u8();
            long id = half(r, flag >>> 4);
            return new TypeParameter(id, half(r, flag & 0x0F));
        }

        /** One half of the flag octet: the value itself, or (top bit set) the number of octets that hold it. */
        private static long half(Octets.Reader r, int half) {
            if ((half & 0x08) == 0) {
                return half;
            }
            int octets = half & 0x07;
            if (octets == 0) {
                throw new MalformedMessageException("unsupported PCCC type parameter");
            }
            long value = 0;
            for (int i = 0; i < octets; i++) {
                int octet = r.u8();
                // No supported id or size needs more than two octets. High octets of zero are permitted.
                if (i >= 2 && octet != 0) {
                    throw new MalformedMessageException("unsupported PCCC type parameter");
                }
                value |= (long) octet << (8 * i);
            }
            return value;
        }
    }

    // ---- addresses and bounds

    private static CipType numeric(DataAddress address) {
        return address.type().dataType()
                .orElseThrow(() -> new IllegalArgumentException("use the string methods for an ST file"));
    }

    private static void string(DataAddress address) {
        if (address.type() != FileType.STRING) {
            throw new IllegalArgumentException("not a string file: " + address);
        }
    }

    private static void noBit(DataAddress address) {
        if (address.bit().isPresent()) {
            throw new IllegalArgumentException("a bit address is for reads of SLC files only: " + address);
        }
    }

    private int dataOctets(int count, int size) {
        if (count < 1 || count > maxData / size) {
            throw new IllegalArgumentException("count outside 1 to " + maxData / size + " for one message");
        }
        return count * size;
    }

    /** Checks that the elements of a typed command, with the address and the type parameter, fit in one message. */
    private void typedOctets(DataAddress address, int count, int size, int parameterOctets) {
        int addressOctets = 1 + numberOctets(address.file()) + numberOctets(address.element());
        int limit = Math.min(maxData, MESSAGE_OCTETS - TYPED_HEAD_OCTETS - addressOctets - parameterOctets);
        if (count < 1 || count > limit / size) {
            throw new IllegalArgumentException("count outside 1 to " + limit / size + " for one message");
        }
    }

    /** Byte count, file number, file type, element and sub-element. */
    private static Octets.Writer logical(DataAddress address, int octets) {
        Octets.Writer w = new Octets.Writer().u8(octets);
        number(w, address.file());
        w.u8(address.type().code());
        number(w, address.element());
        number(w, 0);
        return w;
    }

    /** Packet offset, total transaction and the logical binary address. */
    private static Octets.Writer plc5(DataAddress address, int total) {
        Octets.Writer w = new Octets.Writer().u16(0).u16(total).u8(FILE_AND_ELEMENT);
        number(w, address.file());
        number(w, address.element());
        return w;
    }

    private static int numberOctets(int value) {
        return value > 254 ? 3 : 1;
    }

    /** An address field: one octet, or 0xFF and two octets above 254. */
    private static void number(Octets.Writer w, int value) {
        if (value > 254) {
            w.u8(0xFF).u16(value);
        } else {
            w.u8(value);
        }
    }

    // ---- Execute PCCC

    private CompletionStage<Void> accepted(int function, Octets.Writer arguments) {
        if (1 + arguments.size() > MESSAGE_OCTETS) {
            throw new IllegalArgumentException("the request does not fit in one PCCC message");
        }
        return execute(function, arguments, data -> {
            exactly(data, 0);
            return null;
        });
    }

    /**
     * Sends one PCCC command and decodes the data of its reply. With anomaly reports on, a reply that does not decode
     * gives a report.
     */
    private <R> CompletionStage<R> execute(int function, Octets.Writer arguments, Function<CipData, R> decoder) {
        int transaction = transactions.incrementAndGet() & 0xFFFF;
        CipData data = new Octets.Writer().u8(REQUESTOR_ID_OCTETS).u16(vendorId).u32(serialNumber)
                .u8(COMMAND).u8(0).u16(transaction).u8(function).bytes(arguments.toBytes()).toData();
        ServiceRequest request = new ServiceRequest(new ServiceCode(EXECUTE_PCCC),
                CipPath.of(new ClassId(PCCC_CLASS), new InstanceId(1)), data);
        return channel.send(request).thenApply(reply -> ReportingChannel.decode(channel, EXECUTE_PCCC, reply,
                r -> decoder.apply(result(r.requireSuccess(), transaction))));
    }

    private static CipData result(CipData reply, int transaction) {
        Octets.Reader r = Octets.Reader.of(reply);
        // The requestor id is skipped, not compared: a device can put its own. Its length counts itself.
        int id = r.u8();
        if (id == 0) {
            throw new MalformedMessageException("requestor id length is 0");
        }
        r.skip(id - 1);
        if (r.u8() != (COMMAND | REPLY_BIT)) {
            throw new MalformedMessageException("not a reply to the PCCC command");
        }
        int status = r.u8();
        if (r.u16() != transaction) {
            throw new MalformedMessageException("PCCC reply to another transaction");
        }
        if (status == EXTENDED_STATUS) {
            throw new PcccException(status, OptionalInt.of(r.u8()));
        }
        if (status != 0) {
            throw new PcccException(status, OptionalInt.empty());
        }
        return r.rest();
    }

    private static void exactly(CipData data, int octets) {
        if (data.length() != octets) {
            throw new MalformedMessageException("PCCC data length differs from the request");
        }
    }
}
