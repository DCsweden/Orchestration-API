package bio.cosy.featurecloud.orchestration.api.orchestration.container;

import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.service.DockerAppService;
import bio.cosy.featurecloud.orchestration.service.DockerNetworkService;
import bio.cosy.featurecloud.orchestration.service.DockerPullService;
import com.github.dockerjava.api.command.CreateContainerResponse;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.context.ManagedExecutor;

import java.util.List;

@ApplicationScoped
public class ContainerAppBO {

    @Inject
    DockerAppService dockerAppService;

    @Inject
    DockerPullService dockerPullService;

    @Inject
    DockerNetworkService dockerNetworkService;

    @Inject
    ContainerRunAO containerRunAO;

    @Inject
    ContainerLifecycleBO containerLifecycleBO;

    @Inject
    ManagedExecutor executor;

    public CreateContainerResponse startContainer(StartAppDTO createDTO) {
        Log.infof("Starting container for application %d in group %d", createDTO.getIdentifier(), createDTO.getGroupId());

        ContainerNetworkAccess access = ContainerNetworkAccess.of(
                createDTO.getNeedsInternetAccess(), createDTO.getNeedsHostAccess(), false);
        dockerNetworkService.ensureAccessIsConfigured(access);
        containerLifecycleBO.removeLeftovers(
                dockerAppService.findByLabels(LabelsHelper.createGroupLabels(createDTO.getIdentifier(), createDTO.getGroupId())),
                createDTO.getContainerName());
        dockerPullService.loadApplicationImage(createDTO.getAppImage());

        ContainerRunEntity run = containerRunAO.create(createDTO);
        CreateContainerResponse response = dockerAppService.startApplication(createDTO);
        dockerNetworkService.connectContainerToNetworks(response.getId(), access);
        containerLifecycleBO.markStarted(run.getId(), response.getId());

        Log.infof("Container started successfully with ID: %s", response.getId());
        return response;
    }

    public void stopContainers(List<String> containerIds, boolean removeVolumes) {
        executor.execute(() -> containerIds.forEach(containerId -> {
            try {
                containerLifecycleBO.stopContainer(containerId, removeVolumes);
            } catch (Exception e) {
                Log.errorf("Failed to stop container %s: %s", containerId, e.getMessage());
            }
        }));
    }
}
