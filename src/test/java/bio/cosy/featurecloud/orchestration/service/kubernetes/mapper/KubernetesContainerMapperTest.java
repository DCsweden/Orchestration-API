package bio.cosy.featurecloud.orchestration.service.kubernetes.mapper;

import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.ContainerDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.ContainerState;
import io.fabric8.kubernetes.api.model.ContainerStatus;
import io.fabric8.kubernetes.api.model.ContainerStatusBuilder;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KubernetesContainerMapperTest {

    KubernetesContainerMapper mapper = new KubernetesContainerMapperImpl();

    // still pulling: not finished, so the run cleanup keeps it
    @Test
    void pendingPodIsNotFinished() {
        ContainerDTO pulling = mapper.mapPodToDTO(pod(List.of(waiting("app", "ContainerCreating")), List.of()));

        assertEquals(ContainerState.CREATED, pulling.getState());
        assertFalse(pulling.getState().isFinished());
    }

    @Test
    void failedPullIsDead() {
        ContainerDTO app = mapper.mapPodToDTO(pod(List.of(waiting("app", "ImagePullBackOff")), List.of()));
        ContainerDTO init = mapper.mapPodToDTO(pod(List.of(waiting("app", "PodInitializing")),
                List.of(waiting("isolation", "ErrImagePull"))));

        assertEquals(ContainerState.DEAD, app.getState());
        assertEquals("ImagePullBackOff", app.getStatus());
        assertTrue(app.getState().isFinished());
        assertEquals(ContainerState.DEAD, init.getState());
        assertEquals("ErrImagePull", init.getStatus());
    }

    private static Pod pod(List<ContainerStatus> containers, List<ContainerStatus> initContainers) {
        return new PodBuilder()
                .withNewMetadata().withName("pod").endMetadata()
                .withNewSpec().addNewContainer().withName("app").withImage("image").endContainer().endSpec()
                .withNewStatus()
                .withPhase("Pending")
                .withContainerStatuses(containers)
                .withInitContainerStatuses(initContainers)
                .endStatus()
                .build();
    }

    private static ContainerStatus waiting(String name, String reason) {
        return new ContainerStatusBuilder().withName(name).withNewState().withNewWaiting().withReason(reason).endWaiting().endState().build();
    }
}
