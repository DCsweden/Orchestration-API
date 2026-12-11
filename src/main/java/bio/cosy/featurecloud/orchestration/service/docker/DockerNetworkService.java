package bio.cosy.featurecloud.orchestration.service.docker;

import bio.cosy.featurecloud.orchestration.api.orchestration.OrchestrationEntityStatus;
import bio.cosy.featurecloud.orchestration.api.orchestration.network.ContainerRunNetworkAO;
import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.config.ContainerRuntime;
import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationNetworkService;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.CreateNetworkResponse;
import com.github.dockerjava.api.exception.DockerException;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.ContainerNetwork;
import com.github.dockerjava.api.model.Network;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;
import io.smallrye.common.annotation.Identifier;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Default;
import jakarta.inject.Inject;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@ApplicationScoped
@Default
@Identifier("docker")
public class DockerNetworkService implements OrchestrationNetworkService {

    private static final Set<String> PREDEFINED_NETWORKS = Set.of("bridge", "host", "none");

    // fl-<owner container id>-network-<uuid>, see createDedicatedNetworkAndConnect
    private static final Pattern DEDICATED_NETWORK = Pattern.compile("^fl-([0-9a-f]{64})-network-");

    @Inject
    DockerClient dockerClient;

    @Inject
    ContainerConfig containerConfig;

    @Inject
    ContainerRunNetworkAO containerRunNetworkAO;

    void onStartup(@Observes StartupEvent event) {
        if (containerConfig.runtime() != ContainerRuntime.DOCKER) {
            return;
        }
        if (!containerConfig.network().cleanupOrphans()) {
            Log.info("Orphaned dedicated network cleanup is disabled");
            return;
        }
        try {
            removeOrphanedDedicatedNetworks();
        } catch (Exception ex) {
            // Docker being unreachable must not keep the API from starting
            Log.warnf(ex, "Failed to remove orphaned dedicated networks: %s", ex.getMessage());
        }
    }

    /**
     * Finds all Docker networks that match the configured network names
     *
     * @return List of matching Docker networks
     */
    public List<Network> findNetworksByConfiguredNames() {
        var networkNames = containerConfig.network().names();
        if (networkNames.isPresent() && !networkNames.get().isEmpty()) {
            List<Network> networks = dockerClient.listNetworksCmd()
                    .withNameFilter(networkNames.get().toArray(new String[0]))
                    .exec();
            if (networks.isEmpty()) {
                Log.warnf("No Docker network matches the configured names: %s", networkNames.get());
            }
            Log.infof("Found %d Docker networks matching configured names: %s", networks.size(), networkNames.get());
            return networks;
        } else {
            Log.warn("No Docker network names configured, using default behavior");
        }
        return List.of();
    }

    /**
     * Connects a container to a specific Docker network
     *
     * @param containerId ID of the container to connect
     * @param networkName Name of the network to connect to
     */
    public void connectContainerToNetwork(String containerId, String networkName) {
        connectContainerToNetwork(containerId, networkName, List.of());
    }

    /**
     * Connects a container to a specific Docker network, optionally registering additional DNS
     * aliases for it on that network.
     *
     * @param containerId ID of the container to connect
     * @param networkName Name of the network to connect to
     * @param aliases     extra DNS names the container should answer to on that network
     */
    public void connectContainerToNetwork(String containerId, String networkName, List<String> aliases) {
        try {
            Log.infof("Connecting container %s to network %s (aliases=%s)", containerId, networkName, aliases);
            var cmd = dockerClient.connectToNetworkCmd()
                    .withContainerId(containerId)
                    .withNetworkId(networkName);
            if (!aliases.isEmpty()) {
                cmd.withContainerNetwork(new ContainerNetwork().withAliases(aliases));
            }
            cmd.exec();
        } catch (DockerException ex) {
            String msg = ex.getMessage();
            if (msg != null
                    && msg.contains("Status 403")
                    && msg.toLowerCase(Locale.ROOT).contains("already exists")) {
                Log.debugf("Container %s is already connected to network %s (ignored): %s", containerId, networkName, msg);
            } else {
                Log.errorf(ex, "Failed to connect container %s to network %s: %s", containerId, networkName, msg);
                throw ex;
            }
        }
    }

    /**
     * Removes every network that was created exclusively for the given container. The configured
     * shared networks and docker's own predefined networks are kept, everything else is emptied of
     * its remaining participants and then deleted.
     *
     * @param containerId ID of the container whose dedicated networks should be removed
     */
    @Override
    public void removeDedicatedNetwork(String containerId) {
        Log.infof("Removing dedicated networks for container %s", containerId);
        try {
            removeAttachedDedicatedNetworks(containerId);
        } catch (NotFoundException ex) {
            // Auto-removed containers vanish right after the stop, their networks are found by name below
            Log.infof("Container %s is already removed, removing its dedicated networks by name", containerId);
        }
        removeDedicatedNetworksOf(containerId);
    }

    private void removeAttachedDedicatedNetworks(String containerId) {
        var inspect = dockerClient.inspectContainerCmd(containerId).exec();
        var networkSettings = inspect.getNetworkSettings();
        if (networkSettings == null || networkSettings.getNetworks() == null) {
            Log.debugf("Container %s has no networks attached, nothing to remove", containerId);
            return;
        }
        var dedicatedNetworks = new LinkedHashMap<>(networkSettings.getNetworks());
        // We need to skip the configured networks, they are meant for reuse
        for (Network network : findNetworksByConfiguredNames()) {
            dedicatedNetworks.remove(network.getName());
        }
        // ...and docker's predefined networks, which can neither be ours nor be removed
        dedicatedNetworks.keySet().removeIf(name -> PREDEFINED_NETWORKS.contains(name.toLowerCase(Locale.ROOT)));

        for (String networkName : dedicatedNetworks.keySet()) {
            Log.infof("Removing dedicated network %s from container %s", networkName, containerId);
            removeNetwork(networkName);
        }
    }

    @Override
    public void removeDedicatedNetworksOf(String containerId) {
        String prefix = "fl-" + containerId + "-network-";
        for (Network network : dockerClient.listNetworksCmd().exec()) {
            if (network.getName() != null && network.getName().startsWith(prefix)) {
                removeNetwork(network.getName());
            }
        }
    }

    public int removeOrphanedDedicatedNetworks() {
        int removed = 0;
        for (Network network : dockerClient.listNetworksCmd().exec()) {
            Matcher matcher = DEDICATED_NETWORK.matcher(Objects.requireNonNullElse(network.getName(), ""));
            if (matcher.find() && !containerExists(matcher.group(1)) && removeNetwork(network.getName())) {
                removed++;
            }
        }
        Log.infof("Removed %d orphaned dedicated networks", removed);
        return removed;
    }

    @Override
    public int removeOrphanedTrackedNetworks() {
        int removed = 0;
        for (String networkName : containerRunNetworkAO.findOrphanedNames()) {
            Matcher matcher = DEDICATED_NETWORK.matcher(networkName);
            if (matcher.find() && containerExists(matcher.group(1))) {
                continue;
            }
            if (removeNetwork(networkName)) {
                removed++;
            }
        }
        Log.infof("Removed %d orphaned tracked networks", removed);
        return removed;
    }

    public boolean containerExists(String containerId) {
        try {
            dockerClient.inspectContainerCmd(containerId).exec();
            return true;
        } catch (NotFoundException ex) {
            return false;
        }
    }

    private boolean removeNetwork(String networkName) {
        try {
            // Participants such as the learning API still hold endpoints and block the removal
            disconnectAllContainers(networkName);
            dockerClient.removeNetworkCmd(networkName).exec();
            containerRunNetworkAO.updateStatus(networkName, OrchestrationEntityStatus.STOPPED, true);
            Log.infof("Removed dedicated network %s", networkName);
            return true;
        } catch (NotFoundException ex) {
            containerRunNetworkAO.updateStatus(networkName, OrchestrationEntityStatus.STOPPED, true);
            Log.debugf("Dedicated network %s is already removed", networkName);
            return false;
        } catch (DockerException ex) {
            containerRunNetworkAO.updateStatus(networkName, OrchestrationEntityStatus.FAILED, false);
            Log.warnf("Failed to remove dedicated network %s: %s", networkName, ex.getMessage());
            return false;
        }
    }

    private void disconnectAllContainers(String networkName) {
        Map<String, Network.ContainerNetworkConfig> containers;
        try {
            containers = dockerClient.inspectNetworkCmd().withNetworkId(networkName).exec().getContainers();
        } catch (DockerException ex) {
            Log.warnf("Could not inspect network %s before removal: %s", networkName, ex.getMessage());
            return;
        }
        if (containers == null) {
            return;
        }
        for (String attachedContainerId : containers.keySet()) {
            try {
                dockerClient.disconnectFromNetworkCmd()
                        .withContainerId(attachedContainerId)
                        .withNetworkId(networkName)
                        .withForce(true)
                        .exec();
            } catch (DockerException ex) {
                Log.warnf("Failed to disconnect container %s from network %s: %s",
                        attachedContainerId, networkName, ex.getMessage());
            }
        }
    }

    /**
     * Connects a container to all configured Docker networks and creates a dedicated network.
     *
     * @param containerId ID of the container to connect
     * @param access       the network capabilities the container was started with
     * @param participants containers that join the dedicated network
     */
    @Override
    public void connectContainerToNetworks(String containerId, ContainerNetworkAccess access, Set<String> participants) {
        boolean internalOnly = access.internalOnly();
        Log.infof(
                "Connecting container %s to networks (internet=%s, host=%s, federatedLearning=%s, internalOnly=%s)",
                containerId, access.internet(), access.host(), access.federatedLearning(), internalOnly
        );
        if (access.hostAccessWidensNetwork()) {
            Log.warnf("Container %s asked for host access without internet access - its networks have to "
                            + "stay routable for host.docker.internal to resolve, which also exposes the internet",
                    containerId);
        }
        removeUnwantedNetworks(containerId);

        List<Network> networks = findNetworksByConfiguredNames();

        if (networks.isEmpty()) {
            Log.debug("No networks found to connect container to based on configured network names, continuing with dedicated network creation");
        }

        // Add networks based on the given networks configuration
        for (Network network : networks) {

            // Skip external networks when the container may not reach anything outside its bridge
            if (internalOnly && !Boolean.TRUE.equals(network.getInternal())) {
                if (!containerConfig.network().alwaysBridge()) {
                    Log.infof(
                            "Skipping network %s (%s) because it allows internet",
                            network.getName(),
                            network.getId()
                    );
                    continue;
                }
                Log.infof(
                        "Network %s (%s) allows internet but always-bridge is enabled, connecting anyway",
                        network.getName(),
                        network.getId()
                );
            }

            connectContainerToNetwork(containerId, network.getId());
        }

        // Create networks based on the given network participants configuration
        createDedicatedNetworkAndConnect(containerId, access, participants);
    }


    public void createDedicatedNetworkAndConnect(String containerId, ContainerNetworkAccess access, Set<String> participants) {
        boolean internalOnly = access.internalOnly();
        // Network names are capped at 128 chars, we cut to 125 chars
        // Note: Linux kernel has a limit of 15 chars for the network interface name,
        // Docker may use the 15 char prefix of the network name
        // This is why the UUID is realtively early in the network name
        String networkName = "fl-" + containerId + "-network-" + UUID.randomUUID();
        if (networkName.length() > 125) {
            networkName = networkName.substring(0, 125);
        }

        Log.infof("Creating dedicated network '%s' (internalOnly=%s)", networkName, internalOnly);

        // recorded first, so a crash during the creation still leaves a row the cleanup finds
        containerRunNetworkAO.create(networkName, containerId);
        CreateNetworkResponse created;
        try {
            created = dockerClient.createNetworkCmd()
                    .withName(networkName)
                    .withDriver("bridge")
                    .withAttachable(true)
                    .withInternal(internalOnly)
                    .withCheckDuplicate(true)
                    .exec();
        } catch (Exception ex) {
            containerRunNetworkAO.updateStatus(networkName, OrchestrationEntityStatus.FAILED, true);
            Log.errorf(ex, "Failed to create dedicated network '%s'", networkName);
            throw ex;
        }
        containerRunNetworkAO.updateStatus(networkName, OrchestrationEntityStatus.STARTED, false);

        String networkId = created.getId();
        Log.infof("Created dedicated network '%s' with id %s", networkName, networkId);
        try {
            connectContainerToNetwork(containerId, networkId);
            for (String participant : participants) {
                connectContainerToNetwork(participant, networkId);
            }
        } catch (RuntimeException ex) {
            // Nothing tears the network down once the start failed, so do it here
            removeNetwork(networkName);
            throw ex;
        }
    }


    private void removeUnwantedNetworks(String containerId) {
        var inspect = dockerClient.inspectContainerCmd(containerId).exec();
        var networkSettings = inspect.getNetworkSettings();
        var networks = networkSettings != null ? networkSettings.getNetworks() : null;

        if (networks != null) {
            for (String netName : networks.keySet()) {
                if ("none".equalsIgnoreCase(netName)) {
                    dockerClient.disconnectFromNetworkCmd()
                            .withContainerId(containerId)
                            .withNetworkId(netName)
                            .exec();
                }
            }
        }
    }

}
