package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.AttributeId;
import com.monindo.protocol.ethip.CipData;
import java.util.Objects;

/**
 * One attribute of a Get_Attribute_List reply.
 *
 * @param attribute attribute id
 * @param status    status of this attribute, 0 for success
 * @param value     the value, empty when the status is not 0
 */
public record AttributeResult(AttributeId attribute, int status, CipData value) {

    /** Checks the fields. */
    public AttributeResult {
        Objects.requireNonNull(attribute, "attribute");
        Objects.requireNonNull(value, "value");
    }
}
