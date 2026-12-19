package com.monindo.protocol.ethip.client.logix;

import com.monindo.protocol.ethip.CipType;
import java.util.Objects;
import java.util.Optional;

/**
 * One controller-scope tag, from the Symbol object of the controller. {@link LogixClient#listTags()} gives them.
 * The name comes from the controller: treat it as untrusted text.
 *
 * <p>The symbol type word holds the type of the tag:
 * <ul>
 * <li>bit 15: the tag is a structure ({@link #isStructure()});</li>
 * <li>bits 13 and 14: the number of array dimensions, 0 to 3 ({@link #dimensions()});</li>
 * <li>bit 12: a system tag;</li>
 * <li>bits 0 to 11: the template id of a structure ({@link #templateId()}), or the type code of an elementary type
 *     ({@link #type()}).</li>
 * </ul>
 *
 * @param name       tag name, to use in a {@link com.monindo.protocol.ethip.TagName}
 * @param instanceId Symbol instance id, to use in {@link SymbolInstance#of(long)}
 * @param symbolType symbol type word, as the controller sent it
 */
public record TagInfo(String name, long instanceId, int symbolType) {

    /**
     * Checks the fields.
     *
     * @throws NullPointerException if a field is {@code null}
     */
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
     * @return the id for {@link LogixClient#readTemplate(int)}, or empty for an atomic tag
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
