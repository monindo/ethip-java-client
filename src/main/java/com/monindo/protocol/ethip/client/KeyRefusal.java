package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipException;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipStatus;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.support.Diagnostics;
import java.util.Optional;

/** The failure of a Forward_Open that a device refused because of the electronic key: it says what to change. */
final class KeyRefusal {

    private static final int CONNECTION_FAILURE = 0x01;

    private KeyRefusal() {
    }

    /**
     * The failure of a refused connection.
     *
     * @param status  the status of the device
     * @param key     the key of the request
     * @param setting the method that sets the key
     * @param sink    receives the diagnostic of a refused key
     * @param peer    the device
     */
    static CipException of(CipStatus status, Optional<CipPath.ElectronicKey> key, String setting, Diagnostics sink,
            String peer) {
        if (key.isEmpty() || status.general() != CONNECTION_FAILURE) {
            return new CipException(status);
        }
        String reason = reason(status);
        if (reason.isEmpty()) {
            return new CipException(status);
        }
        CipPath.ElectronicKey k = key.get();
        String revision = k.revisionMajor() + "." + k.revisionMinor() + (k.compatible() ? " compatible" : "");
        sink.emit(DiagnosticEvent.Type.SECURITY_REFUSED, peer, "device refused the electronic key (" + reason
                + "); change " + setting + " or remove the key");
        return new CipException(status, "the device refused the electronic key (" + reason + "). Key sent: vendor "
                + k.vendorId() + ", device type " + k.deviceType() + ", product code " + k.productCode()
                + ", revision " + revision + ". Read what the device is with EthipClient.identify, then change "
                + setting + ": set a field to 0 to accept every value, set compatible, or send no key");
    }

    private static String reason(CipStatus status) {
        for (int word : status.extended()) {
            switch (word) {
                case 0x0114 -> {
                    return "wrong vendor or product";
                }
                case 0x0115 -> {
                    return "wrong device type";
                }
                case 0x0116 -> {
                    return "wrong revision";
                }
                // Devices that cannot read a key answer that the path holds an invalid segment.
                case 0x0315 -> {
                    return "it does not read keys";
                }
                default -> {
                    // Another cause.
                }
            }
        }
        return "";
    }
}
