package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.AttributeId;
import java.util.Objects;

/**
 * One attribute to read with Get_Attribute_List. The reply does not give the length of each value, so the caller
 * gives it: the documentation of the object tells the size of each attribute. A wrong size makes the whole reply
 * fail to decode.
 *
 * @param attribute attribute id
 * @param size      size of the value in octets, 1 to 4000
 */
public record AttributeSpec(AttributeId attribute, int size) {

    /**
     * Checks the fields.
     *
     * @throws IllegalArgumentException if {@code size} is not 1 to 4000
     * @throws NullPointerException     if {@code attribute} is {@code null}
     */
    public AttributeSpec {
        Objects.requireNonNull(attribute, "attribute");
        if (size < 1 || size > 4_000) {
            throw new IllegalArgumentException("size out of range: " + size);
        }
    }
}
