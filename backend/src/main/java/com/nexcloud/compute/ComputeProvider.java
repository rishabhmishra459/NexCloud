package com.nexcloud.compute;

/**
 * Port for AWS, Azure, Google Cloud or local virtualization adapters. Returning normally means the
 * operation completed. A real adapter must be idempotent and must be called outside the database
 * transaction, which the current worker does not yet do.
 */
public interface ComputeProvider {
    enum Operation { PROVISION, START, STOP, RESTART, DELETE }

    String name();

    void execute(Operation operation, ComputeInstance instance);
}
