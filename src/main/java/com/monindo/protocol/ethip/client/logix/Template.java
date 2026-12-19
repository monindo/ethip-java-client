package com.monindo.protocol.ethip.client.logix;

import java.util.List;
import java.util.Objects;

/**
 * The definition of a structure, from the Template object of the controller. {@link LogixClient#readTemplate(int)}
 * gives it. Use the offsets of the members to read and change the octets of a
 * {@link com.monindo.protocol.ethip.CipValue.Structure}.
 *
 * @param id            template instance id
 * @param name          structure name, as the controller sent it
 * @param handle        structure handle, as in a read reply and in a write request
 * @param structureSize size of one structure in octets, as it goes on the network
 * @param members       members in definition order, hidden members included; the controller packs BOOL members in
 *                      hidden members
 */
public record Template(int id, String name, int handle, long structureSize, List<TemplateMember> members) {

    /**
     * Copies the members.
     *
     * @throws NullPointerException if {@code name}, {@code members} or one of its elements is {@code null}
     */
    public Template {
        Objects.requireNonNull(name, "name");
        members = List.copyOf(members);
    }
}
