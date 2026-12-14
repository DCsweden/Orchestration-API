package bio.cosy.featurecloud.orchestration.service;

import bio.cosy.featurecloud.orchestration.api.orchestration.container.StartAppDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.ContainerDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.image.ContainerRunImageEntity;
import bio.cosy.featurecloud.orchestration.api.orchestration.image.ImagePullState;
import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.kubernetes.client.WithKubernetesTestServer;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

@QuarkusTest
@TestProfile(KubernetesRuntimeProfile.class)
@WithKubernetesTestServer(crud = true)
class OrchestrationAppFacadeKubernetesTest {

    @Inject
    OrchestrationAppFacade orchestrationAppFacade;

    @Inject
    OrchestrationPullFacade orchestrationPullFacade;

    @Inject
    OrchestrationNetworkFacade orchestrationNetworkFacade;

    @Inject
    KubernetesClient kubernetesClient;

    // a network policy in place of the dedicated network
    @Test
    void isolatesAndReleasesPods() {
        ContainerNetworkAccess access = ContainerNetworkAccess.of(true, false, false);
        kubernetesClient.pods().resource(new PodBuilder()
                .withNewMetadata().withName("fl-test-pod").endMetadata()
                .withNewSpec().addNewContainer().withName("app").withImage("busybox").endContainer().endSpec()
                .build()).create();

        orchestrationNetworkFacade.ensureAccessIsConfigured(access);
        orchestrationNetworkFacade.connectContainerToNetworks("fl-test-pod", access);
        assertNotNull(kubernetesClient.network().networkPolicies().withName("fl-isolation").get());
        assertNotNull(kubernetesClient.network().networkPolicies().withName("fl-test-pod-network").get());

        orchestrationNetworkFacade.removeDedicatedNetwork("fl-test-pod");
        assertNull(kubernetesClient.network().networkPolicies().withName("fl-test-pod-network").get());
        assertEquals(0, orchestrationNetworkFacade.removeOrphanedTrackedNetworks());
    }

    // docker would fail on this image; the kubelet pulls later, so it is only checked and recorded
    @Test
    void acceptsAllowedImagesWithoutPulling() {
        ContainerRunImageEntity image = orchestrationPullFacade.loadApplicationImage("fl-net-test/never-pulled:1");

        assertEquals("fl-net-test/never-pulled:1", image.getName());
        assertEquals("private", image.getRegistry());
        assertEquals(ImagePullState.ON_POD_START, image.getPullState());
        assertFalse(image.getLocalOnly());
    }

    @Test
    void startsAppsAsPodsWhenKubernetesIsConfigured() {
        StartAppDTO app = new StartAppDTO();
        app.setIdentifier(1L);
        app.setGroupId(2L);
        app.setAppImage("ghcr.io/fl/app:1");

        ContainerDTO started = orchestrationAppFacade.startApplication(app);

        assertNotNull(kubernetesClient.pods().withName(started.getId()).get());
        assertEquals(1, orchestrationAppFacade.listOwned().size());
    }
}
