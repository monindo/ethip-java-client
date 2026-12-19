package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.ServiceCode;
import java.util.Objects;

/**
 * One CIP request: a service, the path of the object that executes it, and the request data. The service decides
 * whether the request changes the state of the device: the application chooses it.
 * {@snippet class=JavadocSnippetsTest region=send}
 *
 * @param service service code
 * @param path    object, instance and attribute
 * @param data    request data, in the octets that the service defines; {@link CipData#empty()} for none
 */
public record ServiceRequest(ServiceCode service, CipPath path, CipData data) {

    /**
     * Checks the fields.
     *
     * @throws NullPointerException if a field is {@code null}
     */
    public ServiceRequest {
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(data, "data");
    }
}
