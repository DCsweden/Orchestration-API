package bio.cosy.featurecloud.orchestration.service.docker;

import bio.cosy.featurecloud.orchestration.helper.RegexHelper;
import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationNetworkExternalDBService;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.PullImageResultCallback;
import com.github.dockerjava.api.exception.DockerException;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Network;
import io.quarkus.logging.Log;
import io.smallrye.common.annotation.Identifier;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

@ApplicationScoped
@Identifier("docker")
public class DockerNetworkExternalDBService implements OrchestrationNetworkExternalDBService {
    public static final String EXTERNAL_SOURCE_ALIAS = "flnet-db";

    @Inject
    DockerClient dockerClient;

    @Inject
    DockerNetworkService dockerNetworkService;

    @Inject
    ContainerConfig containerConfig;


    @Override
    public void connectExternalSource(String containerId, String externalSource) {
        boolean address = RegexHelper.isEndpoint(externalSource);
        String participant = address ? startForwarder(containerId, externalSource) : externalSource;
        List<String> aliases = address ? List.of(EXTERNAL_SOURCE_ALIAS) : List.of();
        String prefix = "fl-" + containerId + "-network-";
        for (Network network : dockerClient.listNetworksCmd().exec()) {
            if (network.getName() != null && network.getName().startsWith(prefix)) {
                dockerNetworkService.connectContainerToNetwork(participant, network.getId(), aliases);
            }
        }
    }

    @Override
    public void removeForwarder(String containerId) {
        try {
            dockerClient.removeContainerCmd(forwarderName(containerId)).withForce(true).exec();
            Log.infof("Removed the forwarder of container %s", containerId);
        } catch (NotFoundException ex) {
            Log.debugf("Container %s has no forwarder", containerId);
        } catch (DockerException ex) {
            Log.warnf("Failed to remove the forwarder of container %s: %s", containerId, ex.getMessage());
        }
    }

    @Override
    public void removeOrphanedForwarders() {
        for (var container : dockerClient.listContainersCmd().withShowAll(true).exec()) {
            for (String name : Objects.requireNonNullElse(container.getNames(), new String[0])) {
                RegexHelper.forwarderOwner(name)
                        .filter(owner -> !dockerNetworkService.containerExists(owner))
                        .ifPresent(this::removeForwarder);
            }
        }
    }

    private String startForwarder(String containerId, String address) {
        String image = containerConfig.network().forwarderImage();
        String port = address.substring(address.lastIndexOf(':') + 1);
        var create = dockerClient.createContainerCmd(image)
                .withName(forwarderName(containerId))
                .withCmd("TCP-LISTEN:" + port + ",fork,reuseaddr", "TCP:" + address)
                .withHostConfig(HostConfig.newHostConfig().withNetworkMode("bridge"));
        String forwarderId;
        try {
            forwarderId = create.exec().getId();
        } catch (NotFoundException ex) {
            pullForwarderImage(image);
            forwarderId = create.exec().getId();
        }
        dockerClient.startContainerCmd(forwarderId).exec();
        Log.infof("Started forwarder %s to %s for container %s", forwarderId, address, containerId);
        return forwarderId;
    }

    private void pullForwarderImage(String image) {
        Log.infof("Pulling forwarder image %s", image);
        try (PullImageResultCallback pull = dockerClient.pullImageCmd(image).exec(new PullImageResultCallback())) {
            pull.awaitCompletion(containerConfig.pullTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Forwarder image " + image + " is not available", ex);
        }
    }

    private static String forwarderName(String containerId) {
        return "fl-" + containerId + "-db-forwarder";
    }

}
