package com.monindo.protocol.ethip.client.logix;

import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.codec.TagCodec;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The address of a controller tag by the instance of its Symbol object, with array indices and structure members.
 * It takes the place of a {@link TagName}. Controllers support it from version 21.
 *
 * <p>The instance of a controller-scope tag is {@link TagInfo#instanceId()}. Read the tag list again when the
 * program of the controller changes.
 *
 * @param instanceId Symbol instance, 1 to 65535
 * @param members    element and member segments after the instance, in order
 */
public record SymbolInstance(long instanceId, List<CipPath.Segment> members) {

    /**
     * Checks the range and the segments.
     *
     * @throws IllegalArgumentException if {@code instanceId} is not 1 to 65535, or if a segment is not an element
     *                                  index or a member name
     */
    public SymbolInstance {
        if (instanceId < 1 || instanceId > 0xFFFF) {
            throw new IllegalArgumentException("symbol instance out of range: " + instanceId);
        }
        members = List.copyOf(members);
        for (CipPath.Segment segment : members) {
            boolean index = segment instanceof CipPath.Logical l && l.type() == CipPath.LogicalType.MEMBER;
            if (!index && !(segment instanceof CipPath.Symbol)) {
                throw new IllegalArgumentException("not an element or member segment: " + segment);
            }
        }
    }

    /**
     * Returns the address of a whole tag.
     *
     * @param instanceId Symbol instance, 1 to 65535, from {@link TagInfo#instanceId()}
     * @return the address
     * @throws IllegalArgumentException if {@code instanceId} is out of range
     */
    public static SymbolInstance of(long instanceId) {
        return new SymbolInstance(instanceId, List.of());
    }

    /**
     * Returns the address of one array element. For an array of two or three dimensions, call it once for each
     * index.
     *
     * @param index element index
     * @return the longer address
     */
    public SymbolInstance element(long index) {
        return then(new CipPath.Logical(CipPath.LogicalType.MEMBER, index));
    }

    /**
     * Returns the address of one structure member.
     *
     * @param name member name, without a dot or an index
     * @return the longer address
     * @throws IllegalArgumentException if {@code name} is not one plain member name
     */
    public SymbolInstance member(String name) {
        Objects.requireNonNull(name, "name");
        CipPath.Symbol segment = new CipPath.Symbol(name);
        if (!new TagName(name).segments().equals(List.of(segment))) {
            throw new IllegalArgumentException("not a member name: " + name);
        }
        return then(segment);
    }

    /**
     * Returns the path of the tag: the Symbol class, the instance, then the element and member segments.
     *
     * @return the segments
     */
    public List<CipPath.Segment> segments() {
        List<CipPath.Segment> all = new ArrayList<>();
        all.add(new CipPath.Logical(CipPath.LogicalType.CLASS, TagCodec.SYMBOL_CLASS));
        all.add(new CipPath.Logical(CipPath.LogicalType.INSTANCE, instanceId));
        all.addAll(members);
        return List.copyOf(all);
    }

    private SymbolInstance then(CipPath.Segment segment) {
        List<CipPath.Segment> all = new ArrayList<>(members);
        all.add(segment);
        return new SymbolInstance(instanceId, all);
    }
}
