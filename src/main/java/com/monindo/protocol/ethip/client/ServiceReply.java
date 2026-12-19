package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipException;
import com.monindo.protocol.ethip.CipStatus;
import java.util.Objects;

/**
 * One CIP reply, whatever its status. A method that returns a {@code ServiceReply} does not fail when the device
 * refuses the request: read {@link #status()}, or call {@link #requireSuccess()}.
 * {@snippet class=JavadocSnippetsTest region=send}
 *
 * @param status general and extended status
 * @param data   reply data; for a refusal, it is often empty
 */
public record ServiceReply(CipStatus status, CipData data) {

    /**
     * Checks the fields.
     *
     * @throws NullPointerException if a field is {@code null}
     */
    public ServiceReply {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(data, "data");
    }

    /**
     * Returns the data of a successful reply, or throws when the device refused the request.
     *
     * @return the data
     * @throws CipException when the general status is not 0
     */
    public CipData requireSuccess() {
        if (!status.isSuccess()) {
            throw new CipException(status);
        }
        return data;
    }
}
