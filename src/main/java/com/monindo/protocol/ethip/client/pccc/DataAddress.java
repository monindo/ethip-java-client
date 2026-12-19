package com.monindo.protocol.ethip.client.pccc;

import java.util.Objects;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The address of one element of a data file, or of one bit of an element, for example {@code N7:0}, {@code F8:1},
 * {@code B3:0/5} or {@code ST9:0}.
 *
 * @param type    kind of the file
 * @param file    file number, 0 to 65535
 * @param element element number, 0 to 65535
 * @param bit     bit of the element, or empty for the whole element; {@code N} and {@code B} files have bits 0 to 15,
 *                {@code L} files have bits 0 to 31
 */
public record DataAddress(FileType type, int file, int element, OptionalInt bit) {

    private static final Pattern SYNTAX =
            Pattern.compile("(ST|N|F|B|L)([0-9]{1,5}):([0-9]{1,5})(?:/([0-9]{1,2}))?");

    /**
     * Checks the ranges.
     *
     * @throws IllegalArgumentException if a number is out of range, or if the file type has no such bit
     * @throws NullPointerException     if {@code type} or {@code bit} is {@code null}
     */
    public DataAddress {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(bit, "bit");
        if (file < 0 || file > 0xFFFF || element < 0 || element > 0xFFFF) {
            throw new IllegalArgumentException("file or element number out of range");
        }
        if (bit.isPresent()) {
            boolean hasBits = type == FileType.INTEGER || type == FileType.BINARY || type == FileType.LONG;
            if (!hasBits || bit.getAsInt() < 0 || bit.getAsInt() >= 8 * type.elementOctets()) {
                throw new IllegalArgumentException("no such bit in a " + type.prefix() + " file");
            }
        }
    }

    /**
     * Reads an address from its text: the file letters, the file number, a colon, the element number, and for a bit
     * a slash and the bit number.
     *
     * @param text for example {@code N7:0} or {@code B3:0/5}; upper case
     * @return the address
     * @throws IllegalArgumentException when the text is not an address
     */
    public static DataAddress parse(String text) {
        Matcher m = SYNTAX.matcher(Objects.requireNonNull(text, "text"));
        if (!m.matches()) {
            throw new IllegalArgumentException("not a data file address: " + text);
        }
        FileType type = switch (m.group(1)) {
            case "N" -> FileType.INTEGER;
            case "F" -> FileType.FLOAT;
            case "B" -> FileType.BINARY;
            case "L" -> FileType.LONG;
            default -> FileType.STRING;
        };
        OptionalInt bit = m.group(4) == null ? OptionalInt.empty() : OptionalInt.of(Integer.parseInt(m.group(4)));
        return new DataAddress(type, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), bit);
    }

    /**
     * Returns the text form of the address.
     *
     * @return for example {@code B3:0/5}
     */
    @Override
    public String toString() {
        return type.prefix() + file + ':' + element + (bit.isPresent() ? "/" + bit.getAsInt() : "");
    }
}
