package bio.cosy.flnet.orchestration.service.interfaces;

// Image removal only; containers, networks and volumes are removed by the
// app, network and volume services
public interface OrchestrationCleanupService extends OrchestrationService {

    boolean removeImage(String name);

}
