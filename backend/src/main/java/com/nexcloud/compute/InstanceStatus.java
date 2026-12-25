package com.nexcloud.compute;

import java.util.Set;

/** The VM state machine. No framework dependencies. */
public enum InstanceStatus {
    PROVISIONING, RUNNING, STOPPING, STOPPED, STARTING, RESTARTING, DELETING, DELETED, ERROR;

    private Set<InstanceStatus> next() {
        return switch (this) {
            case PROVISIONING, STARTING, RESTARTING -> Set.of(RUNNING, ERROR);
            case RUNNING -> Set.of(STOPPING, RESTARTING, DELETING);
            case STOPPING -> Set.of(STOPPED, ERROR);
            case STOPPED -> Set.of(STARTING, DELETING);
            case ERROR -> Set.of(DELETING);
            case DELETING -> Set.of(DELETED, ERROR);
            case DELETED -> Set.of();
        };
    }

    public boolean canBecome(InstanceStatus target) {
        return next().contains(target);
    }
}
