package bio.cosy.flnet.orchestration.service;

import bio.cosy.flnet.orchestration.api.info.ContainerRuntimeInfoDTO;
import bio.cosy.flnet.orchestration.api.info.RuntimeResourcesDTO;
import bio.cosy.flnet.orchestration.service.interfaces.OrchestrationInfoService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;

@ApplicationScoped
@Typed(OrchestrationInfoFacade.class)
public class OrchestrationInfoFacade extends RuntimeFacade<OrchestrationInfoService> implements OrchestrationInfoService {

    @Override
    public RuntimeResourcesDTO loadResources() {
        return runtime.loadResources();
    }

    @Override
    public ContainerRuntimeInfoDTO loadInfo() {
        return runtime.loadInfo();
    }
}
