package com.monindo.protocol.ethip.client.pccc;

import com.monindo.protocol.ethip.EthipException;
import java.io.Serial;
import java.util.OptionalInt;

/** A PCCC reply with a non-zero status. The CIP request succeeded, but the controller refused the command. */
public final class PcccException extends EthipException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final int status;
    private final int extended;

    /**
     * Creates the failure.
     *
     * @param status         the STS octet
     * @param extendedStatus the EXT STS octet, which follows a status of 0xF0
     */
    public PcccException(int status, OptionalInt extendedStatus) {
        super("PCCC status 0x" + Integer.toHexString(status)
                + (extendedStatus.isPresent()
                        ? ", extended status 0x" + Integer.toHexString(extendedStatus.getAsInt()) : ""));
        this.status = status;
        this.extended = extendedStatus.orElse(-1);
    }

    /**
     * Returns the status of the reply.
     *
     * @return the STS octet
     */
    public int status() {
        return status;
    }

    /**
     * Returns the extended status of the reply.
     *
     * @return the EXT STS octet, or empty when the reply has none
     */
    public OptionalInt extendedStatus() {
        return extended < 0 ? OptionalInt.empty() : OptionalInt.of(extended);
    }
}
