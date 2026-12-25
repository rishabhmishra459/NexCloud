package com.nexcloud;

import static org.junit.jupiter.api.Assertions.*;

import com.nexcloud.auth.PasswordRules;
import com.nexcloud.compute.InstanceStatus;
import com.nexcloud.iam.AccessPolicy;
import com.nexcloud.project.Slugs;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RulesTest {
    @Test
    void stateMachineRejectsIllegalTransitions() {
        assertTrue(InstanceStatus.RUNNING.canBecome(InstanceStatus.STOPPING));
        assertFalse(InstanceStatus.RUNNING.canBecome(InstanceStatus.STARTING));
        assertFalse(InstanceStatus.PROVISIONING.canBecome(InstanceStatus.DELETING));
        for (InstanceStatus s : InstanceStatus.values()) assertFalse(InstanceStatus.DELETED.canBecome(s));
    }

    @Test
    void accessIsDeniedByDefaultAndCannotEscalate() {
        assertEquals(AccessPolicy.Decision.HIDE, AccessPolicy.decide(Set.of(), "project.read"));
        assertEquals(AccessPolicy.Decision.DENY, AccessPolicy.decide(Set.of("project.read"), "project.delete"));
        assertEquals(AccessPolicy.Decision.ALLOW, AccessPolicy.decide(Set.of("project.read"), "project.read"));
        assertFalse(AccessPolicy.canGrant(Set.of("project.read"), Set.of("project.read", "billing.manage")));
    }

    @Test
    void weakPasswordsAreRejected() {
        assertNotNull(PasswordRules.problem("short", "a@example.com"));
        assertNotNull(PasswordRules.problem("aaaaaaaaaaaaaaaa", "a@example.com"));
        assertNotNull(PasswordRules.problem("priya-is-my-name-1", "priya@example.com"));
        assertNotNull(PasswordRules.problem("x".repeat(80), "a@example.com"));
        assertNull(PasswordRules.problem("orbit-lantern-quartz-7", "a@example.com"));
    }

    @Test
    void slugsAreSafe() {
        assertEquals("my-app-ab12", Slugs.of("  My App!! ", "ab12"));
        assertEquals("project-ab12", Slugs.of("***", "ab12"));
    }
}
