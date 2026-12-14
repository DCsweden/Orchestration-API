import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.Map;

// plain http registry without login, like the private one
public class RegistryTestResource implements QuarkusTestResourceLifecycleManager {

    private GenericContainer<?> registry;

    @Override
    public Map<String, String> start() {
        registry = new GenericContainer<>(DockerImageName.parse("registry:2")).withExposedPorts(5000);
        registry.start();
        String address = registry.getHost() + ":" + registry.getMappedPort(5000);
        return Map.of(
                "orch.docker.\"private\".registry-url", address,
                "quarkus.rest-client.docker-registry.url", "http://" + address
        );
    }

    @Override
    public void stop() {
        if (registry != null) {
            registry.stop();
        }
    }
}
