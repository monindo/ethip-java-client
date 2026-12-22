package com.monindo.protocol.ethip.client.logix;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** A template together with the layouts of the structures that its members hold. */
record StructureLayout(Template template, Map<Integer, StructureLayout> nested) {

    /**
     * The order of tag and member names. A Logix controller ignores the case of the ASCII letters; no other character
     * is folded, so that no other name of the controller matches.
     */
    static final Comparator<String> NAMES = (a, b) -> {
        for (int i = 0; i < Math.min(a.length(), b.length()); i++) {
            int difference = lower(a.charAt(i)) - lower(b.charAt(i));
            if (difference != 0) {
                return difference;
            }
        }
        return a.length() - b.length();
    };

    private static int lower(char c) {
        return c >= 'A' && c <= 'Z' ? c + 'a' - 'A' : c;
    }

    private static final int STRUCTURE = 0x8000;
    private static final int DIMENSIONS = 0x6000;

    /** Whether the member holds the bits of BOOL members or pads the structure. */
    static boolean isHidden(TemplateMember member) {
        return member.name().startsWith("ZZZZZZZZZZ") || member.name().startsWith("__");
    }

    static boolean isStructure(TemplateMember member) {
        return (member.type() & STRUCTURE) != 0;
    }

    static int code(TemplateMember member) {
        return member.type() & 0x0FFF;
    }

    /** A BOOL uses the info word for its bit number. Controllers do not all set the dimension bits of an array. */
    static boolean isArray(TemplateMember member) {
        return (isStructure(member) || (member.type() & 0xFF) != 0xC1)
                && ((member.type() & DIMENSIONS) != 0 || member.info() > 0);
    }

    List<TemplateMember> visible() {
        List<TemplateMember> out = new ArrayList<>();
        template.members().stream().filter(m -> !isHidden(m)).forEach(out::add);
        return out;
    }

    /** Member names of a Logix controller ignore case. */
    Optional<TemplateMember> member(String name) {
        return visible().stream().filter(m -> NAMES.compare(m.name(), name) == 0).findFirst();
    }

    /** Whether this is a STRING or a user-defined string type: a length LEN and characters DATA. */
    boolean isString() {
        List<TemplateMember> members = visible();
        return members.size() == 2 && members.get(0).name().equals("LEN") && members.get(1).name().equals("DATA")
                && members.get(0).type() == 0x00C4 && members.get(0).info() == 0
                && !isStructure(members.get(1)) && (members.get(1).type() & 0xFF) == 0xC2 && isArray(members.get(1));
    }
}
