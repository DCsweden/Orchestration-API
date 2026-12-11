package bio.cosy.featurecloud.orchestration.service;

import io.quarkus.test.junit.QuarkusTestProfile;

import java.util.Map;

public class KubernetesRuntimeProfile implements QuarkusTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of("container.runtime", "kubernetes");
    }
}
