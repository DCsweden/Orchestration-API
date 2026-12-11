package bio.cosy.featurecloud.orchestration.service.interfaces;

import bio.cosy.featurecloud.orchestration.api.orchestration.image.ImagePullState;

// image pulls of one container runtime; registry policy and image records stay in OrchestrationPullFacade
public interface OrchestrationPullService extends OrchestrationService {

    // registry is the config name, "private" or "ghcr"; true when a local copy is used after a failed pull
    ImagePullState pull(String imageName, String registry) throws Exception;

    boolean isAvailableLocally(String imageName, String registry);
}
