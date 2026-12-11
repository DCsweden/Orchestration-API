package bio.cosy.featurecloud.orchestration.service.interfaces;

import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;

import java.util.Set;

// networks of one container runtime; config checks and participants stay in OrchestrationNetworkFacade
public interface OrchestrationNetworkService extends OrchestrationService {

    // participants: learning api, controller and relay the container may reach
    void connectContainerToNetworks(String containerId, ContainerNetworkAccess access, Set<String> participants);

    // container may already be gone
    void removeDedicatedNetwork(String containerId);

    // by name only, for containers that are known to be gone
    void removeDedicatedNetworksOf(String containerId);

    int removeOrphanedTrackedNetworks();
}
