package bio.cosy.featurecloud.orchestration.service.interfaces;

public interface OrchestrationCleanupService extends OrchestrationService {

    boolean removeImage(String name);

}
