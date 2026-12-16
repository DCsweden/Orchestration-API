package bio.cosy.featurecloud.orchestration.api.orchestration.container.dto;

public enum ContainerState {
    CREATED,
    RUNNING,
    PAUSED,
    RESTARTING,
    REMOVING,
    EXITED,
    DEAD,
    UNKNOWN;

    public boolean isAlive() {
        return this == RUNNING || this == RESTARTING || this == PAUSED;
    }

    // a created container may still be pulling its image
    public boolean isFinished() {
        return this == EXITED || this == DEAD;
    }
}
