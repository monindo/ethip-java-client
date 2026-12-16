package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.AttributeId;
import java.util.Objects;

/**
 * One attribute of a Get_Attribute_List. The reply does not give value lengths, so the caller does.
 *
 * @param attribute attribute id
 * @param size      size of the value in octets
 */
public record AttributeSpec(AttributeId attribute, int size) {

    /** Checks the fields. */
    public AttributeSpec {
        Objects.requireNonNull(attribute, "attribute");
        if (size < 1 || size > 4_000) {
            throw new IllegalArgumentException("size out of range: " + size);
        }
    }
}
