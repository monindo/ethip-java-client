package com.monindo.protocol.ethip.client.pccc;

import com.monindo.protocol.ethip.EthipException;
import java.io.Serial;
import java.util.OptionalInt;

/**
 * The controller refused a PCCC command: the PCCC reply has a status other than 0. The CIP request succeeded, so
 * the command reached the controller.
 *
 * <p>A status of 0xF0 means that the extended status tells the cause. Frequent extended statuses:
 * <table class="striped">
 * <caption>Frequent extended statuses</caption>
 * <thead>
 * <tr><th scope="col">Value</th><th scope="col">Meaning</th></tr>
 * </thead>
 * <tbody>
 * <tr><th scope="row">0x06</th><td>The address points to nothing usable, for example a file that does not
 *     exist.</td></tr>
 * <tr><th scope="row">0x07</th><td>The file has the wrong size, for example a read past its end.</td></tr>
 * <tr><th scope="row">0x0B</th><td>Access denied.</td></tr>
 * <tr><th scope="row">0x11</th><td>Illegal data type.</td></tr>
 * <tr><th scope="row">0x17</th><td>The types do not match.</td></tr>
 * </tbody>
 * </table>
 * A controller can use another code: the exception keeps it as it is.
 */
public final class PcccException extends EthipException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** The STS octet of the reply. */
    private final int status;
    /** The EXT STS octet of the reply, or -1 when the reply has none. */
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
