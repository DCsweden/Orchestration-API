package bio.cosy.featurecloud.orchestration.service.interfaces;

import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;

import java.util.Set;

public interface OrchestrationNetworkService extends OrchestrationService {

    void ensureIsolation();

    void connectContainerToNetworks(String containerId, ContainerNetworkAccess access, Set<String> participants);

    void removeDedicatedNetwork(String containerId);

    void removeDedicatedNetworksOf(String containerId);

    int removeOrphanedTrackedNetworks();

    int removeOrphanedDedicatedNetworks();
}
