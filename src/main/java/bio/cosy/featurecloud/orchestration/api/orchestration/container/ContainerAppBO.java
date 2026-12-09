package bio.cosy.featurecloud.orchestration.api.orchestration.container;

import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;
import bio.cosy.featurecloud.orchestration.execution.AppExecutionService;
import bio.cosy.featurecloud.orchestration.execution.AppInstance;
import bio.cosy.featurecloud.orchestration.execution.AppRun;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.context.ManagedExecutor;

import java.util.List;

@ApplicationScoped
public class ContainerAppBO {

    @Inject
    AppExecutionService appExecutionService;

    @Inject
    ContainerRunAO containerRunAO;

    @Inject
    ContainerLifecycleBO containerLifecycleBO;

    @Inject
    ManagedExecutor executor;

    public AppRun startContainer(StartAppDTO createDTO) {
        Log.infof("Starting container for application %d in group %d", createDTO.getIdentifier(), createDTO.getGroupId());

        ContainerNetworkAccess access = ContainerNetworkAccess.of(
                createDTO.getNeedsInternetAccess(), createDTO.getNeedsHostAccess(), false);
        appExecutionService.ensureNetworkAccessConfigured(access);
        containerLifecycleBO.removeLeftovers(
                appExecutionService.getCurrentContainer(createDTO.getIdentifier(), createDTO.getGroupId()).map(AppInstance::id),
                createDTO.getContainerName());
        appExecutionService.ensureImageAvailable(createDTO.getAppImage());

        ContainerRunEntity run = containerRunAO.create(createDTO);
        AppRun response = appExecutionService.startApplication(createDTO);
        appExecutionService.connectNetworks(response.id(), access);
        containerLifecycleBO.markStarted(run.getId(), response.id());

        Log.infof("Container started successfully with ID: %s", response.id());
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
