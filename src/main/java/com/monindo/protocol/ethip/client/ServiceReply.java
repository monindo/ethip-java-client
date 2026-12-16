package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipException;
import com.monindo.protocol.ethip.CipStatus;
import java.util.Objects;

/**
 * One CIP reply, whatever its status.
 *
 * @param status general and extended status
 * @param data   reply data
 */
public record ServiceReply(CipStatus status, CipData data) {

    /** Checks the fields. */
    public ServiceReply {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(data, "data");
    }

    /**
     * Returns the data of a successful reply.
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
