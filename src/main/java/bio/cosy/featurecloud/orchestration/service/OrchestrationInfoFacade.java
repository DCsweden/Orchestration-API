package bio.cosy.featurecloud.orchestration.service;

import bio.cosy.featurecloud.orchestration.api.info.ContainerRuntimeInfoDTO;
import bio.cosy.featurecloud.orchestration.api.info.RuntimeResourcesDTO;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationInfoService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;

@ApplicationScoped
@Typed(OrchestrationInfoFacade.class)
public class OrchestrationInfoFacade extends OrchestrationRuntime<OrchestrationInfoService> implements OrchestrationInfoService {

    @Override
    public RuntimeResourcesDTO loadResources() {
        return runtime.loadResources();
    }

    @Override
    public ContainerRuntimeInfoDTO loadInfo() {
        return runtime.loadInfo();
    }
}
