package com.monindo.protocol.ethip.client.logix;

import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.TagName;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One tag of a program of a controller. The names come from the network.
 *
 * <p>The record holds no Symbol instance: an instance number of a program tag belongs to its program, and
 * {@link SymbolInstance} addresses controller-scope tags. Read and write the tag with {@link #tagName()}.
 *
 * <p>The list of program tags is not official. Rockwell does not document it; other client libraries use it.
 *
 * @param program    program name, without the {@code Program:} prefix
 * @param name       tag name in the program
 * @param symbolType symbol type word, with the bits that {@link TagInfo} describes
 */
public record ProgramTag(String program, String name, int symbolType) {

    static final String PREFIX = "Program:";

    /**
     * Checks that each name is one plain name, so that {@link #tagName()} names this tag and no other.
     *
     * @throws IllegalArgumentException if {@code program} or {@code name} is not one plain name
     * @throws NullPointerException     if a field is {@code null}
     */
    public ProgramTag {
        Objects.requireNonNull(program, "program");
        Objects.requireNonNull(name, "name");
        if (!isProgramName(program)) {
            throw new IllegalArgumentException("not a program name: " + program);
        }
        if (!isMemberName(name)) {
            throw new IllegalArgumentException("not a tag name in a program");
        }
    }

    static boolean isProgramName(String program) {
        return isOneSymbol(PREFIX + program);
    }

    static boolean isMemberName(String name) {
        return name.indexOf(':') < 0 && isOneSymbol(name);
    }

    private static boolean isOneSymbol(String text) {
        try {
            return new TagName(text).segments().equals(List.<CipPath.Segment>of(new CipPath.Symbol(text)));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Returns the full name of the tag, for example {@code Program:Main.Count}.
     *
     * @return the name to read and write the tag with
     */
    public TagName tagName() {
        return new TagName(PREFIX + program + "." + name);
    }

    /**
     * Returns whether the tag is a structure.
     *
     * @return {@code true} for a structure or an array of structures
     */
    public boolean isStructure() {
        return asTagInfo().isStructure();
    }

    /**
     * Returns the number of array dimensions.
     *
     * @return 0 for a single value
     */
    public int dimensions() {
        return asTagInfo().dimensions();
    }

    /**
     * Returns the template id of a structure tag.
     *
     * @return the id, or empty for an atomic tag
     */
    public Optional<Integer> templateId() {
        return asTagInfo().templateId();
    }

    /**
     * Returns the data type of an atomic tag.
     *
     * @return the type, or empty for a structure or a type that this library does not know
     */
    public Optional<CipType> type() {
        return asTagInfo().type();
    }

    private TagInfo asTagInfo() {
        return new TagInfo(name, 0, symbolType);
    }
}
