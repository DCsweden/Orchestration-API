package bio.cosy.featurecloud.orchestration.service.interfaces;

public interface OrchestrationNetworkExternalDBService extends OrchestrationService {

    String EXTERNAL_SOURCE_ALIAS = "flnet-db";

    void connectExternalSource(String containerId, String externalSource);

    void removeForwarder(String containerId);

    void removeOrphanedForwarders();
}
