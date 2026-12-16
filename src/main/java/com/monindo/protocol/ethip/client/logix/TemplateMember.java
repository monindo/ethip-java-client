package com.monindo.protocol.ethip.client.logix;

import java.util.Objects;

/**
 * One member of a structure.
 *
 * @param name   member name
 * @param type   type word, as in a symbol type
 * @param info   array size for an array, bit number for a BOOL
 * @param offset offset of the member in the structure, in octets
 */
public record TemplateMember(String name, int type, int info, long offset) {

    /** Checks the fields. */
    public TemplateMember {
        Objects.requireNonNull(name, "name");
    }
}
