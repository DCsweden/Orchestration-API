package bio.cosy.featurecloud.orchestration.api.orchestration.container;

import bio.cosy.featurecloud.orchestration.service.OrchestrationCleanupFacade;
import bio.cosy.featurecloud.orchestration.api.orchestration.image.ContainerRunImageEntity;
import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.service.OrchestrationAppFacade;
import bio.cosy.featurecloud.orchestration.service.OrchestrationNetworkFacade;
import bio.cosy.featurecloud.orchestration.service.OrchestrationPullFacade;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.ContainerDTO;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.context.ManagedExecutor;

import java.util.List;

@ApplicationScoped
public class ContainerAppBO {

    @Inject
    OrchestrationAppFacade orchestrationAppFacade;

    @Inject
    OrchestrationPullFacade orchestrationPullFacade;

    @Inject
    OrchestrationNetworkFacade orchestrationNetworkFacade;

    @Inject
    ContainerRunAO containerRunAO;

    @Inject
    ContainerLifecycleBO containerLifecycleBO;

    @Inject
    OrchestrationCleanupFacade orchestrationCleanupFacade;

    @Inject
    ManagedExecutor executor;

    public ContainerDTO startContainer(StartAppDTO createDTO) {
        Log.infof("Starting container for application %d in group %d", createDTO.getIdentifier(), createDTO.getGroupId());

        ContainerNetworkAccess access = ContainerNetworkAccess.of(
                createDTO.getNeedsInternetAccess(), createDTO.getNeedsHostAccess(), false);
        orchestrationNetworkFacade.ensureAccessIsConfigured(access);
        containerLifecycleBO.removeLeftovers(
                orchestrationAppFacade.findByLabels(LabelsHelper.createGroupLabels(createDTO.getIdentifier(), createDTO.getGroupId())),
                createDTO.getContainerName());
        ContainerRunImageEntity image = orchestrationPullFacade.loadApplicationImage(createDTO.getAppImage());

        ContainerRunEntity run = containerRunAO.create(createDTO.getContainerName(), ContainerRunType.APP,
                image.getId(), createDTO.getExecutionAttemptId());
        ContainerDTO response;
        try {
            response = orchestrationAppFacade.startApplication(createDTO);
            containerRunAO.setContainerId(run.getId(), response.getId());
            orchestrationNetworkFacade.connectContainerToNetworks(response.getId(), access);
        } catch (RuntimeException e) {
            containerLifecycleBO.abortStart(run.getId(), createDTO.getContainerName());
            throw e;
        }
        containerLifecycleBO.markStarted(run.getId(), response.getId(), true);

        Log.infof("Container started successfully with ID: %s", response.getId());
        return response;
    }

    public void stopContainers(List<String> containerIds, boolean removeVolumes) {
        executor.execute(() -> containerIds.forEach(containerId -> {
            try {
                orchestrationCleanupFacade.cleanupContainer(containerId, removeVolumes);
            } catch (Exception e) {
                Log.errorf("Failed to stop container %s: %s", containerId, e.getMessage());
            }
        }));
    }
}
