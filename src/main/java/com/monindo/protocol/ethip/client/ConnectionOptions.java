package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipPath;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * The parameters of a class 3 connection. Start from {@link #defaults()} and change what you need.
 *
 * <p>The device closes the connection when no request arrives for {@code rpi * (4 << timeoutMultiplier)}: 64
 * seconds with the defaults. Send a request before that time, or open the connection again.
 *
 * @param size              connection size in octets, 16 to {@link #MAX_SIZE}: the largest request or reply on the
 *                          connection. Above 511, the client asks for a large connection.
 * @param rpi               requested packet interval, 1 microsecond to 1 hour; the device uses it to time the
 *                          connection out
 * @param timeoutMultiplier 0 to 7: the device closes the connection after {@code rpi * (4 << value)} without request
 * @param serial            connection serial number, 0 to 0xFFFF; empty to let the client choose
 * @param key               electronic key: the device that the connection expects; empty, the default, to send none
 */
public record ConnectionOptions(int size, Duration rpi, int timeoutMultiplier, OptionalInt serial,
        Optional<CipPath.ElectronicKey> key) {

    /** Largest connection size that the client asks for, in octets. */
    public static final int MAX_SIZE = 4_002;

    /**
     * Checks the ranges.
     *
     * @throws IllegalArgumentException if a value is out of range
     * @throws NullPointerException     if {@code rpi}, {@code serial} or {@code key} is {@code null}
     */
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
     * Creates options without an electronic key.
     *
     * @param size              connection size in octets, 16 to {@link #MAX_SIZE}
     * @param rpi               requested packet interval, 1 microsecond to 1 hour
     * @param timeoutMultiplier 0 to 7
     * @param serial            connection serial number, 0 to 0xFFFF; empty to let the client choose
     * @throws IllegalArgumentException if a value is out of range
     */
    public ConnectionOptions(int size, Duration rpi, int timeoutMultiplier, OptionalInt serial) {
        this(size, rpi, timeoutMultiplier, serial, Optional.empty());
    }

    /**
     * Returns the default options: 500 octets, an interval of 2 seconds and multiplier 3, so that the device closes
     * the connection after 64 seconds without request. No serial number and no electronic key.
     *
     * @return the defaults
     */
    public static ConnectionOptions defaults() {
        return new ConnectionOptions(500, Duration.ofSeconds(2), 3, OptionalInt.empty());
    }

    /**
     * Returns these options with another size.
     *
     * @param newSize connection size in octets, 16 to {@link #MAX_SIZE}
     * @return the options
     * @throws IllegalArgumentException if {@code newSize} is out of range
     */
    public ConnectionOptions withSize(int newSize) {
        return new ConnectionOptions(newSize, rpi, timeoutMultiplier, serial, key);
    }

    /**
     * Returns these options with an electronic key. The device refuses the connection when it is not the device of
     * the key. The client sends no key by default, and never removes or changes a key to make a refused connection
     * work.
     *
     * @param expected the key, for example {@code CipPath.ElectronicKey.of(identity)}
     * @return the options
     */
    public ConnectionOptions withKey(CipPath.ElectronicKey expected) {
        return new ConnectionOptions(size, rpi, timeoutMultiplier, serial, Optional.of(expected));
    }
}
