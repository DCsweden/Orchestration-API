package bio.cosy.flnet.orchestration.service.interfaces;

import bio.cosy.flnet.orchestration.api.info.ContainerRuntimeInfoDTO;
import bio.cosy.flnet.orchestration.api.info.RuntimeResourcesDTO;

public interface OrchestrationInfoService extends OrchestrationService {

    RuntimeResourcesDTO loadResources();

    ContainerRuntimeInfoDTO loadInfo();
}
