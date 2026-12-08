import bio.cosy.featurecloud.orchestration.api.orchestration.container.ContainerAppBO;
import bio.cosy.featurecloud.orchestration.api.orchestration.workflow.WorkflowNodeBO;
import bio.cosy.featurecloud.orchestration.docker.DockerLabels;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.service.DockerAppService;
import bio.cosy.featurecloud.orchestration.service.DockerCleanupService;
import bio.cosy.featurecloud.orchestration.service.DockerVolumeService;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Volume;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
@QuarkusTestResource(LearningApiTestResource.class)
class DockerOwnershipTest {

    private static final long WORKFLOW = 700015L;
    private static final long NODE = 700003L;
    private static final String STEP = "ownership-regression";

    @Inject
    DockerClient docker;
    @Inject
    DockerAppService apps;
    @Inject
    DockerCleanupService cleanup;
    @Inject
    DockerVolumeService volumes;
    @Inject
    ContainerAppBO appBO;
    @Inject
    WorkflowNodeBO workflowBO;

    @Test
    void appCompletionRemovesContainerButKeepsOutputsForLaterSteps() {
        assertCompletionCleanup(false);
    }

    @Test
    void workflowStepCompletionRemovesContainerButKeepsOutputsForLaterSteps() {
        assertCompletionCleanup(true);
    }

    private void assertCompletionCleanup(boolean workflowStep) {
        String volume = "orch-completion-" + UUID.randomUUID();
        String container = null;
        try {
            docker.createVolumeCmd().withName(volume).withLabels(appLabels()).exec();
            container = docker.createContainerCmd("busybox:1.37")
                    .withLabels(appLabels()).withCmd("sleep", "300")
                    .withHostConfig(HostConfig.newHostConfig().withNetworkMode("none")
                            .withBinds(new Bind(volume, new Volume("/output"))))
                    .exec().getId();
            docker.startContainerCmd(container).exec();

            if (workflowStep) {
                workflowBO.stopContainer(container, false);
            } else {
                appBO.stopContainer(container, false);
            }

            String removed = container;
            assertThrows(NotFoundException.class, () -> docker.inspectContainerCmd(removed).exec());
            assertNotNull(docker.inspectVolumeCmd(volume).exec());
            cleanup.cleanupWorkflow(WORKFLOW);
            assertThrows(NotFoundException.class, () -> docker.inspectVolumeCmd(volume).exec());
        } finally {
            if (container != null) {
                removeTestContainer(container);
            }
            try {
                docker.removeVolumeCmd(volume).exec();
            } catch (NotFoundException ignored) {
                // Final workflow cleanup already removed the retained outputs.
            }
        }
    }

    @Test
    void lookupsExcludeOtherSystemsAndUnlabelledContainers() {
        List<String> created = new ArrayList<>();
        try {
            String own = createContainer(labels(), false, created);
            String other = createContainer(foreignLabels(), false, created);
            Map<String, String> unlabelled = labels();
            unlabelled.remove(DockerLabels.SYSTEM_NAME.toString());
            createContainer(unlabelled, false, created);

            assertEquals(List.of(own), apps.listByLabels(LabelsHelper.createLabelsWorkflow(WORKFLOW)).stream().map(c -> c.getId()).toList());
            assertEquals(List.of(own), apps.listByLabels(LabelsHelper.createLabelsForWorkflowNode(NODE)).stream().map(c -> c.getId()).toList());
            assertEquals(own, apps.findByLabels(LabelsHelper.createLabelsForWorkflowNode(WORKFLOW, NODE)).orElseThrow().getId());
            assertEquals(own, apps.findByLabels(LabelsHelper.createGroupLabels(NODE, WORKFLOW)).orElseThrow().getId());
            assertEquals(own, apps.findByLabels(LabelsHelper.createLabelsForPipeline(WORKFLOW)).orElseThrow().getId());
            assertEquals(List.of(own), apps.listByLabels(LabelsHelper.createLabelsForStepSearch(STEP)).stream().map(c -> c.getId()).toList());
            String foreignName = docker.inspectContainerCmd(other).exec().getName().substring(1);
            assertTrue(apps.findOwnedByName(foreignName).isEmpty());
            assertTrue(apps.listOwned().stream().noneMatch(c -> c.getId().equals(other)));
        } finally {
            created.forEach(this::removeTestContainer);
        }
    }

    @Test
    void cleanupRemovesOwnContainerAndLeavesOtherClinicRunning() {
        List<String> created = new ArrayList<>();
        try {
            String own = createContainer(labels(), true, created);
            String other = createContainer(foreignLabels(), true, created);
            cleanup.cleanupWorkflow(WORKFLOW);
            assertThrows(NotFoundException.class, () -> docker.inspectContainerCmd(own).exec());
            assertTrue(docker.inspectContainerCmd(other).exec().getState().getRunning());

            // A direct ID must not bypass the ownership guard either.
            cleanup.cleanupContainer(other, true, true, true);
            assertTrue(docker.inspectContainerCmd(other).exec().getState().getRunning());
        } finally {
            created.forEach(this::removeTestContainer);
        }
    }

    @Test
    void workflowCleanupRemovesItsUnmountedVolumes() {
        String own = "orch-unmounted-" + UUID.randomUUID();
        String other = "orch-unmounted-other-" + UUID.randomUUID();
        try {
            docker.createVolumeCmd().withName(own).withLabels(labels()).exec();
            docker.createVolumeCmd().withName(other).withLabels(foreignLabels()).exec();

            cleanup.cleanupWorkflow(WORKFLOW);

            assertThrows(NotFoundException.class, () -> docker.inspectVolumeCmd(own).exec());
            assertNotNull(docker.inspectVolumeCmd(other).exec());
        } finally {
            for (String name : List.of(own, other)) {
                try {
                    docker.removeVolumeCmd(name).exec();
                } catch (NotFoundException ignored) {
                    // Already removed by the operation under test.
                }
            }
        }
    }

    @Test
    void volumeCleanupAndListingRespectSystemOwnership() {
        String own = "orch-own-" + UUID.randomUUID();
        String other = "orch-other-" + UUID.randomUUID();
        String unlabelled = "orch-unlabelled-" + UUID.randomUUID();
        try {
            docker.createVolumeCmd().withName(own).withLabels(labels()).exec();
            docker.createVolumeCmd().withName(other).withLabels(foreignLabels()).exec();
            Map<String, String> legacy = labels();
            legacy.remove(DockerLabels.SYSTEM_NAME.toString());
            docker.createVolumeCmd().withName(unlabelled).withLabels(legacy).exec();
            List<String> visible = volumes.listVolumes().stream().map(v -> v.getName()).toList();
            assertTrue(visible.contains(own));
            assertFalse(visible.contains(other));
            assertFalse(visible.contains(unlabelled));

            volumes.cleanupWorkflowVolumes(WORKFLOW);
            assertThrows(NotFoundException.class, () -> docker.inspectVolumeCmd(own).exec());
            volumes.removeVolume(other);
            volumes.removeVolume(unlabelled);
            assertNotNull(docker.inspectVolumeCmd(other).exec());
            assertNotNull(docker.inspectVolumeCmd(unlabelled).exec());
        } finally {
            for (String name : List.of(own, other, unlabelled)) {
                try {
                    docker.removeVolumeCmd(name).exec();
                } catch (NotFoundException ignored) {
                    // Already removed by the operation under test.
                }
            }
        }
    }

    private Map<String, String> labels() {
        Map<String, String> labels = LabelsHelper.createLabelsForWorkflowNode(WORKFLOW, NODE);
        labels.put(DockerLabels.FEATURE_CLOUD_APP_ID.toString(), Long.toString(NODE));
        labels.put(DockerLabels.FEATURE_CLOUD_GROUP_ID.toString(), Long.toString(WORKFLOW));
        labels.putAll(LabelsHelper.createLabelsForPipeline(WORKFLOW));
        labels.put(DockerLabels.FEATURE_CLOUD_WORKFLOW_STEP.toString(), STEP);
        return labels;
    }

    // Pipeline labels would let the die-event cleanup race in and drop the retained volume
    private Map<String, String> appLabels() {
        Map<String, String> labels = labels();
        labels.remove(DockerLabels.FEATURE_CLOUD_PIPELINE.toString());
        labels.remove(DockerLabels.FEATURE_CLOUD_PIPELINE_VERSION.toString());
        return labels;
    }

    private Map<String, String> foreignLabels() {
        Map<String, String> other = new HashMap<>(labels());
        other.put(DockerLabels.SYSTEM_NAME.toString(), "other-clinic-" + UUID.randomUUID());
        return other;
    }

    private String createContainer(Map<String, String> labels, boolean start, List<String> created) {
        String id = docker.createContainerCmd("busybox:1.37")
                .withLabels(labels).withCmd("sleep", "300")
                .withHostConfig(HostConfig.newHostConfig().withNetworkMode("none"))
                .exec().getId();
        created.add(id);
        if (start) {
            docker.startContainerCmd(id).exec();
        }
        return id;
    }

    private void removeTestContainer(String id) {
        try {
            docker.removeContainerCmd(id).withForce(true).exec();
        } catch (NotFoundException ignored) {
            // Already removed by the operation under test.
        }
    }
}
