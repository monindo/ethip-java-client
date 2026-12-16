package com.monindo.protocol.ethip.client.logix;

import java.util.List;
import java.util.Objects;

/**
 * The definition of a structure.
 *
 * @param id            template instance id
 * @param name          structure name
 * @param handle        structure handle, as in a read reply
 * @param structureSize size of one structure in octets
 * @param members       members in definition order, hidden members included
 */
public record Template(int id, String name, int handle, long structureSize, List<TemplateMember> members) {

    /** Checks the fields. */
    public Template {
        Objects.requireNonNull(name, "name");
        members = List.copyOf(members);
    }
}
