package bio.cosy.flnet.orchestration.service.interfaces;

import bio.cosy.flnet.orchestration.docker.ContainerNetworkAccess;

import java.util.Set;

public interface OrchestrationNetworkService extends OrchestrationService {

    void ensureIsolation();

    void connectContainerToNetworks(String containerId, ContainerNetworkAccess access, Set<String> participants);

    void removeDedicatedNetwork(String containerId);

    void removeDedicatedNetworksOf(String containerId);

    int removeOrphanedTrackedNetworks();

    int removeOrphanedDedicatedNetworks();
}
