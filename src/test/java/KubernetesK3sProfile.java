import io.quarkus.test.junit.QuarkusTestProfile;

import java.util.Map;

public class KubernetesK3sProfile implements QuarkusTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of("container.runtime", "kubernetes");
    }
}
