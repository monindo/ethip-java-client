package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.ServiceCode;
import java.util.Objects;

/**
 * One CIP request. A service can change the state of a device: the application chooses the service.
 *
 * @param service service code
 * @param path    object, instance and attribute
 * @param data    request data
 */
public record ServiceRequest(ServiceCode service, CipPath path, CipData data) {

    /** Checks the fields. */
    public ServiceRequest {
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(data, "data");
    }
}
