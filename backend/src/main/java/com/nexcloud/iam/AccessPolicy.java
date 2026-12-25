package com.nexcloud.iam;

import java.util.Set;

/** The authorization rules, free of framework code so they are trivial to test. Default is deny. */
public final class AccessPolicy {
    public enum Decision { ALLOW, DENY, HIDE }

    private AccessPolicy() { }

    /** HIDE (answered as 404) when the user has no grant at all, so other tenants' ids are not confirmed. */
    public static Decision decide(Set<String> effective, String required) {
        if (effective.isEmpty()) return Decision.HIDE;
        return effective.contains(required) ? Decision.ALLOW : Decision.DENY;
    }

    /** Nobody may hand out, or take away, a role holding more than they hold themselves. */
    public static boolean canGrant(Set<String> actor, Set<String> role) {
        return actor.containsAll(role);
    }
}
