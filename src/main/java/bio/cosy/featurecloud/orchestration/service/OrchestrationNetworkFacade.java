package bio.cosy.featurecloud.orchestration.service;

import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationNetworkService;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import org.apache.commons.lang3.StringUtils;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

@ApplicationScoped
@Typed(OrchestrationNetworkFacade.class)
public class OrchestrationNetworkFacade extends OrchestrationRuntime<OrchestrationNetworkService> implements OrchestrationNetworkService {

    /**
     * Fails fast when the requested access cannot be granted with the current configuration, so
     * that a container is never created just to be left without the network it needs.
     *
     * @param access the network capabilities the container is about to be started with
     */
    public void ensureAccessIsConfigured(ContainerNetworkAccess access) {
        requireLearningApiReachable();
        if (access.federatedLearning()) {
            resolveController();
        }
    }

    // participants from the configuration
    public void connectContainerToNetworks(String containerId, ContainerNetworkAccess access) {
        connectContainerToNetworks(containerId, access, participantsOf(access));
    }

    @Override
    public void connectContainerToNetworks(String containerId, ContainerNetworkAccess access, Set<String> participants) {
        runtime.connectContainerToNetworks(containerId, access, participants);
    }

    @Override
    public void removeDedicatedNetwork(String containerId) {
        runtime.removeDedicatedNetwork(containerId);
    }

    @Override
    public void removeDedicatedNetworksOf(String containerId) {
        runtime.removeDedicatedNetworksOf(containerId);
    }

    @Override
    public int removeOrphanedTrackedNetworks() {
        return runtime.removeOrphanedTrackedNetworks();
    }

    private Set<String> participantsOf(ContainerNetworkAccess access) {
        Set<String> participants = new LinkedHashSet<>();
        // Only when the API is named for the dedicated network; otherwise the container reaches it
        // over the configured networks and the dedicated one just isolates this container.
        learningApi().ifPresent(participants::add);
        if (access.federatedLearning()) {
            participants.add(resolveController());
            relay().ifPresent(participants::add);
        }
        return participants;
    }

    private void requireLearningApiReachable() {
        if (learningApi().isPresent()) {
            return;
        }
        if (hasConfiguredNetworks()) {
            Log.debug("'container.network.learning' is not configured; containers reach the learning API "
                    + "through the configured networks instead");
            return;
        }
        throw new IllegalStateException("Container requires learning api: neither "
                + "'container.network.learning' nor 'container.network.names' is configured, so a started "
                + "container would have no way to reach the learning API.");
    }

    private boolean hasConfiguredNetworks() {
        return containerConfig.network().names()
                .filter(names -> names.stream().anyMatch(StringUtils::isNotBlank))
                .isPresent();
    }

    private Optional<String> learningApi() {
        return containerConfig.network().learning()
                .filter(StringUtils::isNotBlank)
                .map(value -> resolveContainerName(value, "container.network.learning"));
    }

    private Optional<String> relay() {
        return containerConfig.network().relay()
                .filter(participant -> !participant.isBlank())
                .map(value -> resolveContainerName(value, "container.network.relay"));
    }

    private String resolveController() {
        return containerConfig.network().controller()
                .filter(participant -> !participant.isBlank())
                .map(value -> resolveContainerName(value, "container.network.controller"))
                .orElseThrow(() -> new IllegalStateException("Container requires federated learning access but "
                        + "'container.network.controller' is not configured. "));
    }

    static String resolveContainerName(String endpoint, String property) {
        if (endpoint.matches("[a-zA-Z0-9][a-zA-Z0-9_.-]*:[0-9]{1,5}")) {
            int separator = endpoint.indexOf(':');
            int port = Integer.parseInt(endpoint.substring(separator + 1));
            if (port >= 1 && port <= 65535) {
                return endpoint.substring(0, separator);
            }
        }
        throw new IllegalStateException("Invalid container endpoint '" + endpoint + "' configured for " + property
                + ". Expected format: <container>:<port> with valid port number.");
    }
}
