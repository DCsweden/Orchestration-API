package bio.cosy.flnet.orchestration.api.orchestration;

// INIT: row written before the Docker resource is created
// STARTED: created and running
// STOPPED: stopped on request
// COMPLETED, FAILED: exited on its own, exit code 0 or not
// ABORTED: start failed, its resources were removed
// UNKNOWN: vanished from Docker without a known exit
public enum OrchestrationEntityStatus {
    INIT, STARTED, STOPPED, FAILED, COMPLETED, ABORTED, UNKNOWN;

    public boolean isActive() {
        return this == OrchestrationEntityStatus.INIT || this == OrchestrationEntityStatus.STARTED;
    }
}
