import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.service.OrchestrationNetworkFacade;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationNetworkExternalDBService;
import io.fabric8.kubernetes.api.model.HostAlias;
import io.fabric8.kubernetes.api.model.HostAliasBuilder;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.ServiceBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.ExecWatch;
import io.quarkus.test.common.WithTestResource;
import io.smallrye.common.annotation.Identifier;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusTest
@TestProfile(KubernetesK3sProfile.class)
@WithTestResource(K3sTestResource.class)
public class NetworkKubernetesTest {

    private static final String INTERNET = "http://example.com";
    private static final String SERVER = "echo ok > /tmp/index.html && httpd -f -p 8080 -h /tmp";

    @Inject
    OrchestrationNetworkFacade orchestrationNetworkFacade;

    @Inject
    KubernetesClient kubernetesClient;

    // past the allow-list of the facade
    @Inject
    @Identifier("kubernetes")
    OrchestrationNetworkExternalDBService externalDBService;

    @Test
    public void testPodOnlyReachesItsParticipants() throws Exception {
        startServer("participant", Map.of("app", "participant"), true, List.of());
        startServer("outsider", Map.of("app", "outsider"), true, List.of());
        String databaseIp = startServer("database", Map.of("app", "database"), false, List.of()).getStatus().getPodIP();
        String app = "fl-app";
        // set on creation by the app service for an external source address
        HostAlias database = new HostAliasBuilder().withIp(databaseIp).withHostnames("flnet-db").build();
        // set on creation by the app service
        Map<String, String> appLabels = new HashMap<>(LabelsHelper.createLabels());
        appLabels.put("featurecloud.pod", "fl-app-run");
        String appIp = startServer(app, appLabels, false, List.of(database)).getStatus().getPodIP();

        // without policies everything is reachable; other tests on this cluster may have isolated it already
        kubernetesClient.network().networkPolicies().list().getItems().stream()
                .filter(policy -> policy.getMetadata().getName().startsWith("fl-isolation"))
                .forEach(policy -> kubernetesClient.network().networkPolicies().resource(policy).delete());
        assertTrue(eventually(app, "http://outsider:8080", true));
        assertTrue(eventually(app, INTERNET, true));

        orchestrationNetworkFacade.ensureIsolation();
        orchestrationNetworkFacade.connectContainerToNetworks(app, new ContainerNetworkAccess(false, false, false), Set.of("participant"));

        assertTrue(eventually(app, "http://participant:8080", true));
        assertTrue(eventually(app, "http://outsider:8080", false));
        assertTrue(eventually(app, "http://flnet-db:8080", false));
        assertTrue(eventually(app, INTERNET, false));
        assertTrue(eventually("outsider", "http://" + appIp + ":8080", false));
        assertTrue(eventually("participant", "http://" + appIp + ":8080", true));

        // external sources, as a service and as an address
        externalDBService.connectExternalSource(app, "outsider");
        externalDBService.connectExternalSource(app, "db.example.org:8080");
        assertTrue(eventually(app, "http://outsider:8080", true));
        assertTrue(eventually(app, "http://flnet-db:8080", true));
        assertTrue(eventually(app, INTERNET, false));

        orchestrationNetworkFacade.connectContainerToNetworks(app, new ContainerNetworkAccess(true, false, false), Set.of("participant"));
        assertTrue(eventually(app, INTERNET, true));

        orchestrationNetworkFacade.removeDedicatedNetwork(app);
        assertNull(kubernetesClient.network().networkPolicies().withName(app + "-network").get());
        assertTrue(eventually(app, "http://participant:8080", false));
    }

    private Pod startServer(String name, Map<String, String> labels, boolean service, List<HostAlias> hostAliases) {
        kubernetesClient.pods().resource(new PodBuilder()
                .withNewMetadata()
                .withName(name)
                .withLabels(labels)
                .endMetadata()
                .withNewSpec()
                .withHostAliases(hostAliases)
                .addNewContainer()
                .withName("server")
                .withImage("busybox:latest")
                .withCommand("sh", "-c", SERVER)
                .endContainer()
                .endSpec()
                .build()).create();
        if (service) {
            kubernetesClient.services().resource(new ServiceBuilder()
                    .withNewMetadata().withName(name).endMetadata()
                    .withNewSpec().withSelector(labels).addNewPort().withPort(8080).endPort().endSpec()
                    .build()).create();
        }
        return kubernetesClient.pods().withName(name).waitUntilReady(2, TimeUnit.MINUTES);
    }

    // policies are applied asynchronously by the CNI
    private boolean eventually(String podName, String url, boolean reachable) throws Exception {
        for (int attempt = 0; attempt < 20; attempt++) {
            if (reaches(podName, url) == reachable) {
                return true;
            }
            Thread.sleep(500);
        }
        return false;
    }

    private boolean reaches(String podName, String url) throws Exception {
        try (ExecWatch watch = kubernetesClient.pods().withName(podName)
                .writingError(OutputStream.nullOutputStream())
                .exec("wget", "-q", "-T", "2", "-O", "/dev/null", url)) {
            return Integer.valueOf(0).equals(watch.exitCode().get());
        }
    }
}
