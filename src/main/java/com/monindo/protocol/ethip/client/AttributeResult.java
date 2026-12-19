package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.AttributeId;
import com.monindo.protocol.ethip.CipData;
import java.util.Objects;

/**
 * One attribute of a Get_Attribute_List reply. Each attribute has its own status: one attribute can fail while the
 * others succeed.
 *
 * @param attribute attribute id
 * @param status    CIP general status of this attribute, 0 for success; for example 0x14 when the object does not
 *                  have the attribute
 * @param value     the value, empty when the status is not 0
 */
public record AttributeResult(AttributeId attribute, int status, CipData value) {

    /**
     * Checks the fields.
     *
     * @throws NullPointerException if a field is {@code null}
     */
    public AttributeResult {
        Objects.requireNonNull(attribute, "attribute");
        Objects.requireNonNull(value, "value");
    }
}
