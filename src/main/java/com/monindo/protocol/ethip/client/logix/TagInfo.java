package com.monindo.protocol.ethip.client.logix;

import com.monindo.protocol.ethip.CipType;
import java.util.Objects;
import java.util.Optional;

/**
 * One tag of a controller, from its Symbol object. The name comes from the network.
 *
 * @param name       tag name
 * @param instanceId Symbol instance id
 * @param symbolType symbol type word
 */
public record TagInfo(String name, long instanceId, int symbolType) {

    /** Checks the fields. */
    public TagInfo {
        Objects.requireNonNull(name, "name");
    }

    /**
     * Returns whether the tag is a structure.
     *
     * @return {@code true} for a structure or an array of structures
     */
    public boolean isStructure() {
        return (symbolType & 0x8000) != 0;
    }

    /**
     * Returns the number of array dimensions.
     *
     * @return 0 for a single value
     */
    public int dimensions() {
        return (symbolType >>> 13) & 3;
    }

    /**
     * Returns the template id of a structure tag.
     *
     * @return the id, or empty for an atomic tag
     */
    public Optional<Integer> templateId() {
        return isStructure() ? Optional.of(symbolType & 0x0FFF) : Optional.empty();
    }

    /**
     * Returns the data type of an atomic tag.
     *
     * @return the type, or empty for a structure or a type that this library does not know
     */
    public Optional<CipType> type() {
        return isStructure() ? Optional.empty() : CipType.ofCode(symbolType & 0xFF);
    }
}
