package bio.cosy.featurecloud.orchestration.api.orchestration.container;

import bio.cosy.featurecloud.orchestration.service.OrchestrationAppFacade;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.ContainerDTO;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.Optional;

@ApplicationScoped
public class ContainerRunBO {

    @Inject
    OrchestrationAppFacade orchestrationAppFacade;

    @Inject
    ContainerRunAO ao;

    @Transactional
    public Optional<String> findContainerIdByDatabaseOrLabel(Long runId, String containerName) {
        return ao.findByIdOptional(runId)
                .map(ContainerRunEntity::getContainerId)
                .or(() -> orchestrationAppFacade.findOwnedByName(containerName).map(ContainerDTO::getId));
    }


}
