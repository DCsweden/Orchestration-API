import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.ServiceBuilder;
import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import org.testcontainers.k3s.K3sContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.Map;
import java.util.concurrent.TimeUnit;

public class K3sTestResource implements QuarkusTestResourceLifecycleManager {

    static final String LEARNING_API = "learning";

    private K3sContainer k3s;

    @Override
    public Map<String, String> start() {
        k3s = new K3sContainer(DockerImageName.parse("rancher/k3s:v1.35.11-k3s1"));
        k3s.start();
        Config config = Config.fromKubeconfig(k3s.getKubeConfigYaml());
        startLearningApi(config);
        return Map.of(
                "container.network.learning", LEARNING_API + ":8080",
                "quarkus.kubernetes-client.api-server-url", config.getMasterUrl(),
                "quarkus.kubernetes-client.ca-cert-data", config.getCaCertData(),
                "quarkus.kubernetes-client.client-cert-data", config.getClientCertData(),
                "quarkus.kubernetes-client.client-key-data", config.getClientKeyData(),
                "quarkus.kubernetes-client.client-key-algo", config.getClientKeyAlgo(),
                "quarkus.kubernetes-client.namespace", "default");
    }

    // apps wait for it before they start
    private static void startLearningApi(Config config) {
        Map<String, String> labels = Map.of("app", LEARNING_API);
        try (KubernetesClient client = new KubernetesClientBuilder().withConfig(config).build()) {
            client.pods().inNamespace("default").resource(new PodBuilder()
                    .withNewMetadata().withName(LEARNING_API).withLabels(labels).endMetadata()
                    .withNewSpec()
                    .addNewContainer()
                    .withName("server")
                    .withImage("busybox:1.37")
                    .withCommand("httpd", "-f", "-p", "8080")
                    .endContainer()
                    .endSpec()
                    .build()).create();
            client.services().inNamespace("default").resource(new ServiceBuilder()
                    .withNewMetadata().withName(LEARNING_API).endMetadata()
                    .withNewSpec().withSelector(labels).addNewPort().withPort(8080).endPort().endSpec()
                    .build()).create();
            client.pods().inNamespace("default").withName(LEARNING_API).waitUntilReady(2, TimeUnit.MINUTES);
        }
    }

    @Override
    public void stop() {
        if (k3s != null) {
            k3s.stop();
        }
    }
}
