package com.vela.marketing;

import java.util.*;

/** How a marketing message reaches a client. */
public enum Channel {
    IN_APP, EMAIL, SMS, WHATSAPP;

    /** "IN_APP,EMAIL" to a set (unknown names are ignored). */
    public static EnumSet<Channel> parse(String csv) {
        EnumSet<Channel> out = EnumSet.noneOf(Channel.class);
        if (csv == null) return out;
        for (String s : csv.split(",")) {
            try {
                if (!s.isBlank()) out.add(Channel.valueOf(s.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return out;
    }

    public static EnumSet<Channel> of(Collection<String> names) {
        return parse(names == null ? null : String.join(",", names));
    }

    public static String csv(Set<Channel> set) {
        return set.stream().sorted().map(Enum::name).reduce((a, b) -> a + "," + b).orElse("");
    }
}
