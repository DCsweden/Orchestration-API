package bio.cosy.featurecloud.orchestration.docker.client.config;

import io.quarkus.runtime.annotations.ConfigDocMapKey;
import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithParentName;

import java.util.Map;

// orch.docker.* for the default client, orch.docker."<name>".* for a named one, e.g. "private" or "ghcr"
@ConfigMapping(prefix = "orch.docker")
@ConfigRoot(phase = ConfigPhase.BUILD_AND_RUN_TIME_FIXED)
public interface DockerRuntimeConfig {

    String DEFAULT_CLIENT_NAME = "<default>";

    @WithParentName
    DockerClientRuntimeConfig defaultDockerClient();

    // injected with @NamedDockerClient("<name>")
    @WithParentName
    @ConfigDocMapKey("docker-client-name")
    Map<String, DockerClientRuntimeConfig> namedDockerClients();
}
