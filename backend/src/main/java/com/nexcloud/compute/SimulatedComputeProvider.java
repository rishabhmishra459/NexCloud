package com.nexcloud.compute;

import org.springframework.stereotype.Component;

/** Creates no infrastructure. The API and UI label these instances SIMULATED. */
@Component
class SimulatedComputeProvider implements ComputeProvider {
    @Override
    public String name() { return "SIMULATED"; }

    @Override
    public void execute(Operation operation, ComputeInstance instance) {
        // Intentionally empty: the delayed job is the simulation.
    }
}
