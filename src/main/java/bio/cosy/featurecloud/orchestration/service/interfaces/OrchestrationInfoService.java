package bio.cosy.featurecloud.orchestration.service.interfaces;

import bio.cosy.featurecloud.orchestration.api.info.RuntimeResourcesDTO;

public interface OrchestrationInfoService extends OrchestrationService {

    RuntimeResourcesDTO loadResources();
}
