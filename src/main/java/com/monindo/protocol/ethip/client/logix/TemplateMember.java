package com.monindo.protocol.ethip.client.logix;

import java.util.Objects;

/**
 * One member of a structure.
 *
 * @param name   member name, as the controller sent it
 * @param type   type word, with the same bits as the symbol type of {@link TagInfo}: a nested structure has bit 15
 *               and its template id
 * @param info   array size for an array, bit number for a BOOL
 * @param offset offset of the member in the structure, in octets
 */
public record TemplateMember(String name, int type, int info, long offset) {

    /**
     * Checks the fields.
     *
     * @throws NullPointerException if a field is {@code null}
     */
    public TemplateMember {
        Objects.requireNonNull(name, "name");
    }
}
