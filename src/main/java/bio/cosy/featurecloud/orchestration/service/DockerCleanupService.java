package bio.cosy.featurecloud.orchestration.service;

import bio.cosy.featurecloud.orchestration.helper.NamingService;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.model.Container;
import bio.cosy.featurecloud.orchestration.docker.DockerLabels;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.NotFoundException;
import io.quarkus.logging.Log;
import java.util.List;

@ApplicationScoped
public class DockerCleanupService {

    @Inject
    DockerAppService dockerAppService;

    @Inject
    DockerNetworkService dockerNetworkService;

    @Inject
    DockerNetworkExternalDBService dockerNetworkExternalDBService;

    @Inject
    DockerVolumeService dockerVolumeService;

    @Inject
    DockerClient dockerClient;

    public void removeImage(String name) {
        try {
            dockerClient.removeImageCmd(name).withForce(true).exec();
            Log.infof("Removed image %s", name);
        } catch (Exception e) {
            Log.warnf("Failed to remove image %s: %s", name, e.getMessage());
        }
    }

    // stops and removes the container with its dedicated networks; its named volumes only when asked
    public void cleanupContainer(String containerId, boolean removeVolumes) {
        Container container;
        try {
            container = dockerAppService.getById(containerId);
        } catch (NotFoundException e) {
            Log.warnf("Skipping cleanup: container=%s system_name=%s is already removed", containerId, NamingService.getSystemName());
            dockerNetworkService.removeDedicatedNetworksOf(containerId);
            return;
        }
        // Check ownership even for direct cleanup requests and even when volumes are kept.
        if (!LabelsHelper.isOwned(container.getLabels())) {
            Log.warnf("Refusing cleanup: container=%s expectedSystem=%s actualSystem=%s", containerId,
                    NamingService.getSystemName(), container.getLabels() == null ? null
                            : container.getLabels().get(DockerLabels.SYSTEM_NAME.toString()));
            return;
        }
        Log.infof("Cleaning up container=%s names=%s state=%s labels=%s (removeVolumes=%s)",
                containerId, java.util.Arrays.toString(container.getNames()), container.getState(), container.getLabels(),
                removeVolumes);

        if ("running".equalsIgnoreCase(container.getState())) {
            dockerAppService.stopContainer(containerId);
        }

        // dedicated networks first, while the container can still be inspected
        dockerNetworkExternalDBService.removeForwarder(containerId);
        dockerNetworkService.removeDedicatedNetwork(containerId);

        if (!dockerAppService.removeApplication(containerId)) {
            throw new IllegalStateException("Failed to remove container " + containerId
                    + " for system_name=" + NamingService.getSystemName() + "; retaining its volumes");
        }

        if (removeVolumes && container.getMounts() != null) {
            container.getMounts().forEach(mount -> {
                if (mount.getName() != null) { // Filter out anonymous/bind mounts where name is null
                    Log.infof("Removing volume: %s", mount.getName());
                    dockerVolumeService.removeVolume(mount.getName());
                }
            });
        }
    }

    public void cleanupWorkflow(Long workflowId) {
        List<Container> containers = dockerAppService.listByLabels(LabelsHelper.createLabelsWorkflow(workflowId));
        for (Container container : containers) {
            cleanupContainer(container.getId(), true);
        }
        // Volumes no container mounts, e.g. inputs of a node that never started
        dockerVolumeService.cleanupWorkflowVolumes(workflowId);
    }

    public void cleanupWorkflowNode(Long workflowNodeId) {
        List<Container> containers = dockerAppService.listByLabels(LabelsHelper.createLabelsForWorkflowNode(workflowNodeId));
        for (Container container : containers) {
            cleanupContainer(container.getId(), false);
        }
    }
}
