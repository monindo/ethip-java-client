package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipPath;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * The parameters of a class 3 connection.
 *
 * @param size              connection size in octets, 16 to 4002; above 511 a large connection is opened
 * @param rpi               requested packet interval, used by the device to time the connection out
 * @param timeoutMultiplier 0 to 7: the device closes the connection after {@code rpi * (4 << value)} without request
 * @param serial            connection serial number; empty to let the client choose
 * @param key               electronic key: the device that the connection expects; empty, the default, to send none
 */
public record ConnectionOptions(int size, Duration rpi, int timeoutMultiplier, OptionalInt serial,
        Optional<CipPath.ElectronicKey> key) {

    /** Largest connection size that the client asks for. */
    public static final int MAX_SIZE = 4_002;

    /** Checks the ranges. */
    public ConnectionOptions {
        Objects.requireNonNull(rpi, "rpi");
        Objects.requireNonNull(serial, "serial");
        Objects.requireNonNull(key, "key");
        if (size < 16 || size > MAX_SIZE || timeoutMultiplier < 0 || timeoutMultiplier > 7
                || rpi.toNanos() < 1_000 || rpi.toSeconds() > 3_600) {
            throw new IllegalArgumentException("connection option out of range");
        }
        serial.ifPresent(s -> {
            if (s < 0 || s > 0xFFFF) {
                throw new IllegalArgumentException("serial out of range");
            }
        });
    }

    /**
     * Options without an electronic key.
     *
     * @param size              connection size in octets
     * @param rpi               requested packet interval
     * @param timeoutMultiplier 0 to 7
     * @param serial            connection serial number; empty to let the client choose
     */
    public ConnectionOptions(int size, Duration rpi, int timeoutMultiplier, OptionalInt serial) {
        this(size, rpi, timeoutMultiplier, serial, Optional.empty());
    }

    /**
     * 500 octets, 2 s, multiplier 3 (64 s without request).
     *
     * @return the defaults
     */
    public static ConnectionOptions defaults() {
        return new ConnectionOptions(500, Duration.ofSeconds(2), 3, OptionalInt.empty());
    }

    /**
     * These options with another size.
     *
     * @param newSize connection size in octets
     * @return the options
     */
    public ConnectionOptions withSize(int newSize) {
        return new ConnectionOptions(newSize, rpi, timeoutMultiplier, serial, key);
    }

    /**
     * These options with an electronic key. The device refuses the connection when it is not the device of the key.
     *
     * @param expected the key, for example {@code CipPath.ElectronicKey.of(identity)}
     * @return the options
     */
    public ConnectionOptions withKey(CipPath.ElectronicKey expected) {
        return new ConnectionOptions(size, rpi, timeoutMultiplier, serial, Optional.of(expected));
    }
}
