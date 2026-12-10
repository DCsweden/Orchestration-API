package bio.cosy.featurecloud.orchestration.config;

public enum ContainerRuntime {
    DOCKER,
    KUBERNETES;

    public String identifier() {
        return name().toLowerCase();
    }
}
