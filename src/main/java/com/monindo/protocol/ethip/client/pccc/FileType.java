package com.monindo.protocol.ethip.client.pccc;

import com.monindo.protocol.ethip.CipType;
import java.util.Optional;

/**
 * The kinds of data file that the client reads and writes. The letters of the kind start the text of a
 * {@link DataAddress}, for example {@code N} in {@code N7:0}.
 */
public enum FileType {
    /** {@code N} file, signed 16-bit integers. */
    INTEGER("N", 0x89, 2, CipType.INT),
    /** {@code F} file, 32-bit floating point numbers. */
    FLOAT("F", 0x8A, 4, CipType.REAL),
    /** {@code B} file, words of 16 bits. */
    BINARY("B", 0x85, 2, CipType.UINT),
    /** {@code L} file, signed 32-bit integers. */
    LONG("L", 0x91, 4, CipType.DINT),
    /** {@code ST} file, strings of at most 82 characters. */
    STRING("ST", 0x8D, 84, null);

    private final String prefix;
    private final int code;
    private final int elementOctets;
    private final CipType dataType;

    FileType(String prefix, int code, int elementOctets, CipType dataType) {
        this.prefix = prefix;
        this.code = code;
        this.elementOctets = elementOctets;
        this.dataType = dataType;
    }

    /**
     * Returns the letters that start an address of this kind.
     *
     * @return for example {@code N}
     */
    public String prefix() {
        return prefix;
    }

    /**
     * Returns the type of one element.
     *
     * @return the type, or empty for strings
     */
    public Optional<CipType> dataType() {
        return Optional.ofNullable(dataType);
    }

    int code() {
        return code;
    }

    int elementOctets() {
        return elementOctets;
    }
}
