package com.monindo.protocol.ethip.client.logix;

import com.monindo.protocol.ethip.CipStatus;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.TagValue;
import java.util.Objects;
import java.util.Optional;

/**
 * The outcome of one tag of a grouped read ({@link LogixClient#readTags(java.util.List)}). Each tag has its own
 * status: one tag can fail while the others succeed.
 *
 * @param name   the tag
 * @param status CIP status of this tag; for example 0x05 when the tag does not exist
 * @param value  the value when the status is success, else empty
 */
public record TagResult(TagName name, CipStatus status, Optional<TagValue> value) {

    /**
     * Checks the fields.
     *
     * @throws NullPointerException if a field is {@code null}
     */
    public TagResult {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(value, "value");
    }
}
