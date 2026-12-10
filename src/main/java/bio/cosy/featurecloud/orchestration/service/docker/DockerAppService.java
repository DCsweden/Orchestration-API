package bio.cosy.featurecloud.orchestration.service.docker;

import bio.cosy.featurecloud.orchestration.api.orchestration.container.StartAppDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.StartPipelineDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.ContainerDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.ContainerState;
import bio.cosy.featurecloud.orchestration.api.orchestration.workflow.StartWorkflowNodeDTO;
import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.docker.DockerLabels;
import bio.cosy.featurecloud.orchestration.docker.DockerVolumeType;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.service.OrchestrationAppService;
import bio.cosy.featurecloud.orchestration.service.docker.mapper.DockerContainerMapper;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.command.PullImageResultCallback;
import com.github.dockerjava.api.exception.ConflictException;
import com.github.dockerjava.api.model.*;
import io.quarkus.logging.Log;
import io.smallrye.common.annotation.Identifier;
import io.smallrye.mutiny.Multi;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Default;
import jakarta.inject.Inject;
import org.apache.commons.lang3.StringUtils;

import java.util.*;

import static bio.cosy.featurecloud.orchestration.service.DockerVolumeService.volumeMount;

@ApplicationScoped
@Default
@Identifier("docker")
public class DockerAppService implements OrchestrationAppService {

    private static final int REMOVAL_WAIT_SECONDS = 30;
    private static final String DOCKER_SOCKET = "/var/run/docker.sock";
    private static final String APP_ID_ENV = "APP_ID=";

    @Inject
    DockerClient dockerClient;

    @Inject
    ContainerConfig containerConfig;

    @Inject
    DockerContainerMapper containerMapper;


    @Override
    public void loadApplicationImage(String imageName) throws Exception {
        Log.infof("Pulling Docker image: %s", imageName);
        try {
            dockerClient.pullImageCmd(imageName)
                    .exec(new PullImageResultCallback())
                    .awaitCompletion();
            Log.infof("Successfully pulled Docker image: %s", imageName);
        } catch (Exception e) {
            Log.errorf("Failed to pull Docker image %s: %s", imageName, e.getMessage());
            throw e;
        }
    }

    @Override
    public boolean removeApplication(String containerId) {
        Log.infof("Removing container with ID: %s", containerId);
        try {
            dockerClient.removeContainerCmd(containerId).exec();
            Log.infof("Successfully removed container: %s", containerId);
            return true;
        } catch (com.github.dockerjava.api.exception.NotFoundException e) {
            Log.warnf("Container %s is already removed", containerId);
            return true;
        } catch (ConflictException e) {
            if (e.getMessage() == null || !e.getMessage().contains("already in progress")) {
                Log.errorf(e, "Failed to remove container %s: %s", containerId, e.getMessage());
                return false;
            }
            Log.warnf("Removal of container %s is already in progress, waiting for it", containerId);
            return awaitRemoved(containerId);
        } catch (Exception e) {
            Log.errorf(e, "Failed to remove container %s: %s", containerId, e.getMessage());
            return false;
        }
    }

    private boolean awaitRemoved(String containerId) {
        for (int second = 0; second < REMOVAL_WAIT_SECONDS; second++) {
            try {
                dockerClient.inspectContainerCmd(containerId).exec();
            } catch (com.github.dockerjava.api.exception.NotFoundException e) {
                Log.infof("Container %s was removed", containerId);
                return true;
            }
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        Log.errorf("Container %s was not removed within %d s", containerId, REMOVAL_WAIT_SECONDS);
        return false;
    }

    @Override
    public void stopContainer(String containerId) {
        Log.infof("Stopping container: %s", containerId);
        try {
            dockerClient.stopContainerCmd(containerId).exec();
            Log.infof("Container stopped successfully: %s", containerId);
        } catch (com.github.dockerjava.api.exception.NotModifiedException e) {
            Log.warnf("Container %s is already stopped", containerId);
        } catch (com.github.dockerjava.api.exception.NotFoundException e) {
            Log.warnf("Container %s is already removed", containerId);
        } catch (Exception e) {
            Log.errorf(e, "Failed to stop container %s", containerId);
            throw e;
        }
    }

    @Override
    public List<ContainerDTO> listByLabels(Map<String, String> labels) {
        List<Container> containers = dockerClient.listContainersCmd()
                .withLabelFilter(labels)
                .withShowAll(true)
                .exec();
        Log.debugf("Found %d containers for labels=%s", containers.size(), labels);
        return containers.stream().map(containerMapper::mapContainerToDTO).toList();
    }

    @Override
    public Optional<ContainerDTO> findOwnedByName(String name) {
        return dockerClient.listContainersCmd()
                .withNameFilter(List.of(name))
                .withLabelFilter(LabelsHelper.createLabels())
                .withShowAll(true)
                .exec()
                .stream()
                .filter(container -> container.getNames() != null
                        && Arrays.asList(container.getNames()).contains("/" + name))
                .findFirst()
                .map(containerMapper::mapContainerToDTO);
    }

    @Override
    public Optional<ContainerDTO> findInspected(String containerId) {
        try {
            return Optional.of(containerMapper.mapInspectToDTO(dockerClient.inspectContainerCmd(containerId).exec()));
        } catch (com.github.dockerjava.api.exception.NotFoundException e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<ContainerDTO> findById(String containerId) {
        return dockerClient.listContainersCmd()
                .withIdFilter(List.of(containerId))
                .withShowAll(true)
                .exec()
                .stream()
                .findFirst()
                .map(containerMapper::mapContainerToDTO);
    }

    @Override
    public ContainerDTO startApplication(StartWorkflowNodeDTO dto, String inputVolumeName, String outputVolumeName) {
        Log.infof("Creating container for node %d in workflow %d", dto.getWorkflowNodeId(), dto.getWorkflowId());

        List<Mount> mounts = new ArrayList<>();
        if (StringUtils.isNotBlank(inputVolumeName)) {
            mounts.add(volumeMount(inputVolumeName, DockerVolumeType.INPUT));
        }
        if (StringUtils.isNotBlank(outputVolumeName)) {
            mounts.add(volumeMount(outputVolumeName, DockerVolumeType.OUTPUT));
        }
        // without "none" docker attaches the default bridge with internet access; dedicated networks follow later
        HostConfig hostConfig = limitedHostConfig(dto.getNeedsHostAccess())
                .withMounts(mounts)
                .withNetworkMode("none");

        Map<String, String> labels = LabelsHelper.createLabelsForWorkflowNode(dto.getWorkflowId(), dto.getWorkflowNodeId());
        dto.getEnvironments().stream()
                .filter(env -> env.startsWith(APP_ID_ENV))
                .findFirst()
                .ifPresent(env -> labels.put(DockerLabels.FEATURE_CLOUD_WORKFLOW_STEP.toString(), env.substring(APP_ID_ENV.length())));

        return createAndStart(dto.getAppImage(), dto.getContainerName(), labels, dto.getEnvironments(), hostConfig);
    }

    @Override
    public ContainerDTO startApplication(StartAppDTO dto) {
        Log.infof("Creating container for group %d in id %d", dto.getGroupId(), dto.getIdentifier());

        HostConfig hostConfig = limitedHostConfig(dto.getNeedsHostAccess());
        containerConfig.enable().autokill().ifPresent(hostConfig::withAutoRemove);

        Map<String, String> labels = LabelsHelper.createGroupLabels(dto.getIdentifier(), dto.getGroupId());
        return createAndStart(dto.getAppImage(), dto.getContainerName(), labels, dto.getEnvironments(), hostConfig);
    }

    @Override
    public ContainerDTO createPipeline(StartPipelineDTO dto, Boolean hostRemove) {
        Log.infof("Creating container for pipeline %d", dto.getPipelineId());

        HostConfig hostConfig = limitedHostConfig(false)
                .withMounts(List.of(new Mount()
                        .withType(MountType.BIND)
                        .withSource(DOCKER_SOCKET)
                        .withTarget(DOCKER_SOCKET)))
                .withAutoRemove(hostRemove == null || hostRemove);

        Map<String, String> labels = LabelsHelper.createLabelsForPipeline(dto.getPipelineId());
        Log.infof("Creating container image=%s name=%s labels=%s", dto.getAppImage(), dto.getContainerName(), labels);
        CreateContainerResponse response = dockerClient.createContainerCmd(dto.getAppImage())
                .withLabels(labels)
                .withUser("0:0")
                .withName(dto.getContainerName())
                .withEnv(dto.getEnvironments())
                .withHostConfig(hostConfig)
                .exec();
        return containerMapper.mapCreatedToDTO(response, dto.getContainerName(), dto.getAppImage(),
                labels, ContainerState.CREATED);
    }

    @Override
    public String startFlnet(String image, String directory, Map<String, String> labels, List<String> command) {
        HostConfig hostConfig = HostConfig.newHostConfig()
                .withBinds(new Bind(DOCKER_SOCKET, new Volume(DOCKER_SOCKET)), new Bind(directory, new Volume(directory)))
                .withAutoRemove(true);
        String containerId = dockerClient.createContainerCmd(image)
                .withLabels(labels)
                .withCmd(command)
                .withHostConfig(hostConfig)
                .exec()
                .getId();
        startContainer(containerId);
        return containerId;
    }

    @Override
    public void startContainer(String containerId) {
        Log.infof("Starting container with ID: %s", containerId);
        dockerClient.startContainerCmd(containerId).exec();
        Log.infof("Container %s successfully started and running", containerId);
    }

    // limits from container.memory, container.cpu and container.enable
    private HostConfig limitedHostConfig(Boolean needsHostAccess) {
        HostConfig hostConfig = HostConfig.newHostConfig();
        if (Boolean.TRUE.equals(needsHostAccess)) {
            hostConfig.withExtraHosts("host.docker.internal:host-gateway");
        }
        containerConfig.memory().limit().ifPresent(hostConfig::withMemory);
        containerConfig.memory().swap().ifPresent(hostConfig::withMemorySwap);
        containerConfig.cpu().shares().ifPresent(hostConfig::withCpuShares);
        containerConfig.enable().oomkillDisable().ifPresent(hostConfig::withOomKillDisable);
        return hostConfig;
    }

    private ContainerDTO createAndStart(String image, String name, Map<String, String> labels,
                                        List<String> environments, HostConfig hostConfig) {
        Log.infof("Creating container image=%s name=%s labels=%s", image, name, labels);
        CreateContainerResponse container = dockerClient.createContainerCmd(image)
                .withLabels(labels)
                .withName(name)
                .withEnv(environments)
                .withHostConfig(hostConfig)
                .exec();
        startContainer(container.getId());
        return containerMapper.mapCreatedToDTO(container, name, image, labels, ContainerState.RUNNING);
    }

    @Override
    public Multi<String> streamLogs(String id) {
        Log.infof("Retrieving logs from container: %s", id);
        return Multi.createFrom().emitter(emitter -> {
            try {
                Log.debug("Setting up log streaming connection");
                dockerClient.logContainerCmd(id)
                        .withFollowStream(true)
                        .withSince(200)
                        .withStdOut(true)
                        .withStdErr(true)
                        .exec(new ResultCallback.Adapter<Frame>() {
                            @Override
                            public void onNext(Frame frame) {
                                if (frame != null) {
                                    emitter.emit(new String(frame.getPayload()));
                                }
                            }

                            @Override
                            public void onComplete() {
                                Log.infof("Log streaming completed for container: %s", id);
                                emitter.complete();
                            }

                            @Override
                            public void onError(Throwable throwable) {
                                Log.errorf("Error streaming logs from container %s: %s", id, throwable.getMessage());
                                emitter.fail(throwable);
                            }
                        });
            } catch (Exception e) {
                Log.errorf("Failed to set up log streaming for container %s: %s", id, e.getMessage());
                emitter.fail(e);
            }
        });
    }
}
