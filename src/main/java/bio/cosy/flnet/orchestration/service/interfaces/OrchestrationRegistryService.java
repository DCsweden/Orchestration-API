package bio.cosy.flnet.orchestration.service.interfaces;

public interface OrchestrationRegistryService extends OrchestrationService {
    boolean imageExistsInRegistry(String imageName);
}
