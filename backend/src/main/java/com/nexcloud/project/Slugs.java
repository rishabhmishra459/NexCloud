package com.nexcloud.project;

import java.util.Locale;

public final class Slugs {
    private Slugs() { }

    /** A readable, collision-resistant id. The random suffix avoids revealing other tenants' names. */
    public static String of(String name, String suffix) {
        String base = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (base.isEmpty()) base = "project";
        if (base.length() > 30) base = base.substring(0, 30).replaceAll("-+$", "");
        return base + "-" + suffix;
    }
}
