package bio.cosy.featurecloud.orchestration.service.interfaces;

public interface OrchestrationNetworkExternalDBService extends OrchestrationService {

    void connectExternalSource(String containerId, String externalSource);

    void removeForwarder(String containerId);

    void removeOrphanedForwarders();
}
