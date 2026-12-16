package com.monindo.protocol.ethip.client.logix;

import com.monindo.protocol.ethip.CipStatus;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.TagValue;
import java.util.Objects;
import java.util.Optional;

/**
 * The outcome of one tag of a grouped read.
 *
 * @param name   the tag
 * @param status CIP status of this tag
 * @param value  the value when the status is success
 */
public record TagResult(TagName name, CipStatus status, Optional<TagValue> value) {

    /** Checks the fields. */
    public TagResult {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(value, "value");
    }
}
