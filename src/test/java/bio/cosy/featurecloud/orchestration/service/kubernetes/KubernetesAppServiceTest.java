package bio.cosy.featurecloud.orchestration.service.kubernetes;

import bio.cosy.featurecloud.orchestration.api.orchestration.container.StartAppDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.StartPipelineDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.ContainerDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.workflow.StartWorkflowNodeDTO;
import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.docker.ContainerLabels;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.helper.NamingService;
import bio.cosy.featurecloud.orchestration.service.kubernetes.mapper.KubernetesContainerMapperImpl;
import io.fabric8.kubernetes.api.model.Container;
import io.fabric8.kubernetes.api.model.ContainerStatus;
import io.fabric8.kubernetes.api.model.ContainerStatusBuilder;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.quarkus.runtime.configuration.DurationConverter;
import io.smallrye.config.SmallRyeConfigBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnableKubernetesMockClient(crud = true)
class KubernetesAppServiceTest {

    KubernetesClient client;

    KubernetesAppService service;

    @BeforeAll
    static void initSystemName() throws Exception {
        // normally set on startup
        Field systemName = NamingService.class.getDeclaredField("systemName");
        systemName.setAccessible(true);
        systemName.set(null, "TestSys_1");
    }

    @BeforeEach
    void setUp() {
        service = new KubernetesAppService();
        service.kubernetesClient = client;
        service.containerMapper = new KubernetesContainerMapperImpl();
        service.containerConfig = new SmallRyeConfigBuilder()
                .withConverter(Duration.class, 100, new DurationConverter())
                .withMapping(ContainerConfig.class)
                .withDefaultValue("container.memory.limit", "1073741824")
                .withDefaultValue("container.cpu.shares", "2048")
                .withDefaultValue("container.network.learning", "learning:8080")
                .build()
                .getConfigMapping(ContainerConfig.class);
    }

    // pod spec only; network isolation is tested against k3s in NetworkKubernetesTest
    @Test
    void startsAnAppWithoutApiAccessAndWithLimits() {
        ContainerDTO started = service.startApplication(app(1L));

        // random suffix per pod, the container name stays findable
        assertTrue(started.getId().startsWith("testsys-1-fc-g7-id1-"));
        assertEquals(started.getId(), service.findOwnedByName(started.getName()).orElseThrow().getId());
        Pod pod = client.pods().withName(started.getId()).get();
        Container container = pod.getSpec().getContainers().getFirst();
        assertEquals("ghcr.io/fl/app:1", container.getImage());
        assertEquals("Never", pod.getSpec().getRestartPolicy());
        assertFalse(pod.getSpec().getAutomountServiceAccountToken());
        assertFalse(pod.getSpec().getEnableServiceLinks());
        assertEquals("1073741824", container.getResources().getLimits().get("memory").toString());
        assertEquals("2000m", container.getResources().getRequests().get("cpu").toString());
        assertEquals("0", container.getResources().getRequests().get("memory").toString());
        assertEquals("a=b=c", container.getEnv().getFirst().getName() + "=" + container.getEnv().getFirst().getValue());
        assertTrue(LabelsHelper.isOwned(started.getLabels()));
        assertNotNull(started.getLabels().get(KubernetesNetworkService.POD_LABEL));
        assertEquals("RuntimeDefault", pod.getSpec().getSecurityContext().getSeccompProfile().getType());
        assertFalse(container.getSecurityContext().getAllowPrivilegeEscalation());
        assertEquals(List.of("ALL"), container.getSecurityContext().getCapabilities().getDrop());
        assertFalse(container.getSecurityContext().getCapabilities().getAdd().contains("NET_RAW"));
    }

    @Test
    void holdsIsolatedAppsUntilTheirPolicyIsEnforced() {
        Pod isolated = client.pods().withName(service.startApplication(app(5L)).getId()).get();
        StartAppDTO internetApp = app(6L);
        internetApp.setNeedsInternetAccess(true);
        Pod open = client.pods().withName(service.startApplication(internetApp).getId()).get();

        Container check = isolated.getSpec().getInitContainers().getFirst();
        assertEquals("busybox:1.37", check.getImage());
        assertTrue(check.getEnv().stream().anyMatch(env -> "LEARNING_HOST".equals(env.getName()) && "learning".equals(env.getValue())));
        assertTrue(check.getEnv().stream().anyMatch(env -> "LEARNING_PORT".equals(env.getName()) && "8080".equals(env.getValue())));
        assertTrue(check.getSecurityContext().getRunAsNonRoot());
        assertTrue(open.getSpec().getInitContainers().isEmpty());
        // a fresh label per pod
        assertNotEquals(isolated.getMetadata().getLabels().get(KubernetesNetworkService.POD_LABEL),
                open.getMetadata().getLabels().get(KubernetesNetworkService.POD_LABEL));
    }

    @Test
    void streamsLogsOnceTheAppHasStarted() {
        assertTrue(KubernetesAppService.hasStartedOrEnded(null));
        assertFalse(KubernetesAppService.hasStartedOrEnded(pod("Pending", waiting("app", "PodInitializing"), null)));
        assertTrue(KubernetesAppService.hasStartedOrEnded(pod("Running", running("app"), null)));
        assertTrue(KubernetesAppService.hasStartedOrEnded(pod("Failed", waiting("app", "PodInitializing"), terminated("isolation"))));

        assertEquals(Optional.of("app"), KubernetesAppService.loggedContainerOf(pod("Running", running("app"), null)));
        // the app never started, the isolation check says why
        assertEquals(Optional.of("isolation"),
                KubernetesAppService.loggedContainerOf(pod("Failed", waiting("app", "PodInitializing"), terminated("isolation"))));
        assertEquals(Optional.empty(), KubernetesAppService.loggedContainerOf(null));
    }

    @Test
    void mountsWorkflowVolumesAsClaims() {
        StartWorkflowNodeDTO node = new StartWorkflowNodeDTO();
        node.setWorkflowId(12L);
        node.setWorkflowNodeId(3L);
        node.setAppImage("ghcr.io/fl/node:1");
        node.addEnv("APP_ID", "42");

        ContainerDTO started = service.startApplication(node, node.getInputVolumeName(), node.getOutputVolumeName());

        assertEquals("42", started.getLabels().get(ContainerLabels.FEATURE_CLOUD_WORKFLOW_STEP.toString()));
        assertEquals(List.of("testsys-1-fc-w12-n3-volume-input", "testsys-1-fc-w12-n3-volume-output"),
                started.getMounts().stream().map(mount -> mount.getName()).toList());
        assertEquals(List.of("/mnt/input", "/mnt/output"),
                started.getMounts().stream().map(mount -> mount.getDestination()).toList());
    }

    @Test
    void findsPodsByLabelsAndOwnedName() {
        StartAppDTO app = app(2L);
        service.startApplication(app);
        service.startApplication(app(3L));

        assertEquals(1, service.listByLabels(LabelsHelper.createGroupLabels(2L, 7L)).size());
        assertEquals(2, service.listByLabels(LabelsHelper.createLabels()).size());
        assertTrue(service.findOwnedByName(app.getContainerName()).isPresent());
        assertTrue(service.findById("missing").isEmpty());
    }

    @Test
    void stopsThroughTheDeadlineAndRemoves() {
        String id = service.startApplication(app(4L)).getId();

        service.stopContainer(id);
        assertEquals(1L, client.pods().withName(id).get().getSpec().getActiveDeadlineSeconds());

        assertTrue(service.removeApplication(id));
        assertNull(client.pods().withName(id).get());
        assertTrue(service.removeApplication(id));
    }

    @Test
    void refusesDockerSocketContainers() {
        assertThrows(UnsupportedOperationException.class, () -> service.createPipeline(new StartPipelineDTO(), true));
        assertThrows(UnsupportedOperationException.class, () -> service.startFlnet("image", "/dir", null, null));
    }

    @Test
    void normalizesResourceNames() {
        assertEquals("abc-def-volume-input", KubernetesAppService.resourceNameOf("ABC_def_volume_input"));
        assertEquals(63, KubernetesAppService.resourceNameOf("a".repeat(80)).length());
    }

    static Pod pod(String phase, ContainerStatus app, ContainerStatus init) {
        return new PodBuilder()
                .withNewMetadata().withName("pod").endMetadata()
                .withNewStatus()
                .withPhase(phase)
                .withContainerStatuses(app)
                .withInitContainerStatuses(init == null ? List.of() : List.of(init))
                .endStatus()
                .build();
    }

    static ContainerStatus waiting(String name, String reason) {
        return new ContainerStatusBuilder().withName(name).withNewState().withNewWaiting().withReason(reason).endWaiting().endState().build();
    }

    static ContainerStatus running(String name) {
        return new ContainerStatusBuilder().withName(name).withNewState().withNewRunning().endRunning().endState().build();
    }

    static ContainerStatus terminated(String name) {
        return new ContainerStatusBuilder().withName(name).withNewState().withNewTerminated().withExitCode(1).endTerminated().endState().build();
    }

    private static StartAppDTO app(Long identifier) {
        StartAppDTO dto = new StartAppDTO();
        dto.setIdentifier(identifier);
        dto.setGroupId(7L);
        dto.setAppImage("ghcr.io/fl/app:1");
        dto.addEnv("a", "b=c");
        return dto;
    }
}
