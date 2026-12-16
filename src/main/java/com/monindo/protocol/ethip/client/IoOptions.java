package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * The parameters of an I/O (class 1) connection to the Assembly object of a device. The device documentation gives
 * the connection points and the sizes.
 */
public final class IoOptions {

    /** Largest data size in one direction: a larger datagram is fragmented on an Ethernet network. */
    public static final int MAX_DATA_OCTETS = 1_400;
    private static final Duration SHORTEST_RPI = Duration.ofMillis(1);
    private static final Duration LONGEST_RPI = Duration.ofSeconds(10);
    private static final int MAX_CONFIGURATION_OCTETS = 400;

    /** What the connection may do. */
    public enum Type {
        /** Writes the output assembly and reads the input assembly. */
        EXCLUSIVE_OWNER,
        /** Reads the input assembly and sends a heartbeat. */
        INPUT_ONLY,
        /** Listens to the multicast data that another connection already causes. */
        LISTEN_ONLY
    }

    /** The priority of the connection. Networks that schedule traffic use it. */
    public enum Priority {
        /** Low. */
        LOW,
        /** High. */
        HIGH,
        /** Scheduled, the usual value for I/O. */
        SCHEDULED,
        /** Urgent. */
        URGENT
    }

    private final Builder values;

    private IoOptions(Builder values) {
        this.values = values;
    }

    /**
     * Starts the options of an exclusive-owner connection. The output has a run/idle header, the input none.
     *
     * @param outputPoint connection point that the client writes
     * @param outputSize  its size in octets
     * @param inputPoint  connection point that the client reads
     * @param inputSize   its size in octets
     * @return the builder
     */
    public static Builder exclusiveOwner(int outputPoint, int outputSize, int inputPoint, int inputSize) {
        Builder b = new Builder(Type.EXCLUSIVE_OWNER, outputPoint, size(outputSize), inputPoint, inputSize);
        b.outputRunIdle = true;
        return b;
    }

    /**
     * Starts the options of an input-only connection.
     *
     * @param heartbeatPoint connection point that the heartbeat names
     * @param inputPoint     connection point that the client reads
     * @param inputSize      its size in octets
     * @return the builder
     */
    public static Builder inputOnly(int heartbeatPoint, int inputPoint, int inputSize) {
        return new Builder(Type.INPUT_ONLY, heartbeatPoint, 0, inputPoint, inputSize);
    }

    /**
     * Starts the options of a listen-only connection. It is always multicast.
     *
     * @param heartbeatPoint connection point that the heartbeat names
     * @param inputPoint     connection point that the client reads
     * @param inputSize      its size in octets
     * @return the builder
     */
    public static Builder listenOnly(int heartbeatPoint, int inputPoint, int inputSize) {
        Builder b = new Builder(Type.LISTEN_ONLY, heartbeatPoint, 0, inputPoint, inputSize);
        b.multicast = true;
        return b;
    }

    private static int size(int octets) {
        if (octets < 0 || octets > MAX_DATA_OCTETS) {
            throw new IllegalArgumentException("data size out of range");
        }
        return octets;
    }

    private static int point(int point) {
        if (point < 1 || point > 0xFFFF) {
            throw new IllegalArgumentException("connection point out of range");
        }
        return point;
    }

    private static Duration interval(Duration rpi) {
        Objects.requireNonNull(rpi, "rpi");
        if (rpi.compareTo(SHORTEST_RPI) < 0 || rpi.compareTo(LONGEST_RPI) > 0) {
            throw new IllegalArgumentException("packet interval out of range: 1 ms to 10 s");
        }
        return rpi;
    }

    /** Collects the options. */
    public static final class Builder {

        private final Type type;
        private final int outputPoint;
        private final int outputSize;
        private final int inputPoint;
        private final int inputSize;
        private int configurationInstance;
        private CipData configurationData = CipData.empty();
        private Duration outputInterval = Duration.ofMillis(20);
        private Duration inputInterval = Duration.ofMillis(20);
        private int timeoutMultiplier = 2;
        private boolean outputRunIdle;
        private boolean inputRunIdle;
        private boolean multicast;
        private Priority priority = Priority.SCHEDULED;
        private CipPath.ElectronicKey electronicKey;

        private Builder(Type type, int outputPoint, int outputSize, int inputPoint, int inputSize) {
            this.type = type;
            this.outputPoint = point(outputPoint);
            this.outputSize = outputSize;
            this.inputPoint = point(inputPoint);
            this.inputSize = size(inputSize);
        }

        private Builder(Builder o) {
            this(o.type, o.outputPoint, o.outputSize, o.inputPoint, o.inputSize);
            configurationInstance = o.configurationInstance;
            configurationData = o.configurationData;
            outputInterval = o.outputInterval;
            inputInterval = o.inputInterval;
            timeoutMultiplier = o.timeoutMultiplier;
            outputRunIdle = o.outputRunIdle;
            inputRunIdle = o.inputRunIdle;
            multicast = o.multicast;
            priority = o.priority;
            electronicKey = o.electronicKey;
        }

        /**
         * Sets the configuration instance, 0 for none, and the data to send to it. The data changes the
         * configuration of the device.
         *
         * @param instance assembly instance, 0 to 0xFFFF
         * @param data     an even number of octets, at most 400; empty to send none
         * @return this builder
         */
        public Builder configuration(int instance, CipData data) {
            Objects.requireNonNull(data, "data");
            if (instance < 0 || instance > 0xFFFF || data.length() % 2 != 0
                    || data.length() > MAX_CONFIGURATION_OCTETS) {
                throw new IllegalArgumentException("configuration out of range");
            }
            this.configurationInstance = instance;
            this.configurationData = data;
            return this;
        }

        /**
         * Sets the requested packet interval of both directions, 20 ms by default.
         *
         * @param output interval of the data that the client sends, 1 ms to 10 s
         * @param input  interval of the data that the device sends, 1 ms to 10 s
         * @return this builder
         */
        public Builder intervals(Duration output, Duration input) {
            this.outputInterval = interval(output);
            this.inputInterval = interval(input);
            return this;
        }

        /**
         * Sets how many intervals without data end the connection: {@code 4 << value}. The default is 2, sixteen
         * intervals.
         *
         * @param value 0 to 7
         * @return this builder
         */
        public Builder timeoutMultiplier(int value) {
            if (value < 0 || value > 7) {
                throw new IllegalArgumentException("timeout multiplier out of range");
            }
            this.timeoutMultiplier = value;
            return this;
        }

        /**
         * Sets which directions start their data with the 32-bit run/idle header. The device decides this format.
         *
         * @param output in the data that the client sends
         * @param input  in the data that the device sends
         * @return this builder
         */
        public Builder runIdleHeader(boolean output, boolean input) {
            this.outputRunIdle = output;
            this.inputRunIdle = input;
            return this;
        }

        /**
         * Asks for multicast input data. Some devices accept and still send to the client only.
         *
         * @param wanted true for multicast
         * @return this builder
         */
        public Builder multicast(boolean wanted) {
            if (!wanted && type == Type.LISTEN_ONLY) {
                throw new IllegalArgumentException("a listen-only connection is multicast");
            }
            this.multicast = wanted;
            return this;
        }

        /**
         * Sets the priority, scheduled by default.
         *
         * @param value the priority
         * @return this builder
         */
        public Builder priority(Priority value) {
            this.priority = Objects.requireNonNull(value, "priority");
            return this;
        }

        /**
         * Sends an electronic key: the device that the connection expects. The device refuses the connection when it
         * is another one. The client sends no key by default, and never removes or changes a key to make a refused
         * connection work.
         *
         * @param expected the key, for example {@code CipPath.ElectronicKey.of(identity)}
         * @return this builder
         */
        public Builder electronicKey(CipPath.ElectronicKey expected) {
            this.electronicKey = Objects.requireNonNull(expected, "electronicKey");
            return this;
        }

        /**
         * Creates the options.
         *
         * @return the options
         */
        public IoOptions build() {
            return new IoOptions(new Builder(this));
        }
    }

    /**
     * Returns what the connection may do.
     *
     * @return the type
     */
    public Type type() {
        return values.type;
    }

    /**
     * Returns the connection point that the client writes, or the heartbeat point.
     *
     * @return the point
     */
    public int outputPoint() {
        return values.outputPoint;
    }

    /**
     * Returns the size of the output data.
     *
     * @return octets
     */
    public int outputSize() {
        return values.outputSize;
    }

    /**
     * Returns the connection point that the client reads.
     *
     * @return the point
     */
    public int inputPoint() {
        return values.inputPoint;
    }

    /**
     * Returns the size of the input data.
     *
     * @return octets
     */
    public int inputSize() {
        return values.inputSize;
    }

    /**
     * Returns the configuration instance, 0 for none.
     *
     * @return the instance
     */
    public int configurationInstance() {
        return values.configurationInstance;
    }

    /**
     * Returns the configuration data.
     *
     * @return the data, empty for none
     */
    public CipData configurationData() {
        return values.configurationData;
    }

    /**
     * Returns the requested interval of the output data.
     *
     * @return the interval
     */
    public Duration outputInterval() {
        return values.outputInterval;
    }

    /**
     * Returns the requested interval of the input data.
     *
     * @return the interval
     */
    public Duration inputInterval() {
        return values.inputInterval;
    }

    /**
     * Returns the timeout multiplier.
     *
     * @return 0 to 7
     */
    public int timeoutMultiplier() {
        return values.timeoutMultiplier;
    }

    /**
     * Returns whether the output data has a run/idle header.
     *
     * @return true with a header
     */
    public boolean outputRunIdleHeader() {
        return values.outputRunIdle;
    }

    /**
     * Returns whether the input data has a run/idle header.
     *
     * @return true with a header
     */
    public boolean inputRunIdleHeader() {
        return values.inputRunIdle;
    }

    /**
     * Returns whether multicast input data is asked for.
     *
     * @return true for multicast
     */
    public boolean multicast() {
        return values.multicast;
    }

    /**
     * Returns the electronic key that the request carries.
     *
     * @return the key, empty for none
     */
    public Optional<CipPath.ElectronicKey> electronicKey() {
        return Optional.ofNullable(values.electronicKey);
    }

    /**
     * Returns the priority.
     *
     * @return the priority
     */
    public Priority priority() {
        return values.priority;
    }
}
