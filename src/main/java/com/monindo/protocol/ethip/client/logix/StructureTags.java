package com.monindo.protocol.ethip.client.logix;

/**
 * Which structure tags a tag list holds. The tags of elementary types are always in the list.
 *
 * @see LogixClient#listTags(StructureTags)
 * @see LogixClient#listProgramTags(String, StructureTags)
 */
public enum StructureTags {

    /** Only tags of user-defined structures. */
    USER_DEFINED,

    /**
     * Also tags of the structures that the controller defines, for example STRING, TIMER and COUNTER. The list can
     * then hold tags that no user created.
     */
    ALL
}
