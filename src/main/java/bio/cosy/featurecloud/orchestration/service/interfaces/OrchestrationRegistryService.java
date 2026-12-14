package bio.cosy.featurecloud.orchestration.service.interfaces;

public interface OrchestrationRegistryService extends OrchestrationService {
    boolean imageExistsInRegistry(String imageName);
}
