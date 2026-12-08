package bio.cosy.featurecloud.orchestration.api.orchestration.container;

import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.config.PipelineConfig;
import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.service.*;
import tools.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.model.Container;
import io.quarkus.logging.Log;
import io.quarkus.runtime.ShutdownEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;
import tools.jackson.core.JacksonException;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@ApplicationScoped
public class ContainerPipelineBO {

    @Inject
    DockerAppService dockerAppService;

    @Inject
    DockerPullService dockerPullService;

    @Inject
    DockerNetworkService dockerNetworkService;

    @Inject
    DockerCleanupService dockerCleanupService;

    @Inject
    PipelineConfig config;

    @Inject
    ObjectMapper objectMapper;

    @Inject
    ContainerConfig containerConfig;

    private final Set<String> startedContainers = ConcurrentHashMap.newKeySet();


    void onShutdown(@Observes ShutdownEvent ev) {
        if (!containerConfig.autoStop()) {
            Log.info("Auto-stop is disabled, skipping container shutdown");
            return;
        }
        for (String container : startedContainers) {
            try {
                stopContainer(container, true);
            } catch (NotFoundException e) {
                Log.warnf("Container %s is already stopped or removed; skipping shutdown cleanup", container);
            } catch (Exception e) {
                Log.errorf(e, "Failed to stop container %s during shutdown", container);
            }
        }
    }

    public CreateContainerResponse startPipeline(StartPipelineDTO createDTO) {
        Log.infof("Starting container process for pipeline ID: %d",
                createDTO.getPipelineId());
        enrichConfig(createDTO);
        createDTO.setAppImage(pipelineImage(createDTO.getAppImage(), config.imagePrefix(), config.imageTag()));
        ensureNotRunningAlready(createDTO);
        try {
            Log.infof("Loading pipeline image: %s", createDTO.getAppImage());
            dockerPullService.loadPipelineImage(createDTO.getAppImage());
        } catch (NotFoundException e) {
            Log.errorf("Failed to load Docker image %s: %s", createDTO.getAppImage(), e.getMessage());
            throw new NotFoundException(e.getMessage());
        } catch (Exception e) {
            Log.errorf("Failed to load Docker image %s: %s", createDTO.getAppImage(), e.getMessage());
            throw new IllegalStateException("Failed to pull Docker image " + createDTO.getAppImage() + ": " + e.getMessage(), e);
        }

        CreateContainerResponse response = dockerAppService.createPipeline(createDTO, config.hostRemove());

        // A remote build pulls and pushes images, a local one only reports back to the learning API on the host
        if (createDTO.getRunMode() == PipelineRunMode.LOCAL_BUILD) {
            dockerNetworkService.connectContainerToNetworks(response.getId(),
                    new ContainerNetworkAccess(false, true, false));
        } else {
            dockerNetworkService.connectContainerToNetworks(response.getId(),
                    new ContainerNetworkAccess(true, false, false));
        }

        startedContainers.add(response.getId());
        dockerAppService.startContainer(response.getId());
        Log.infof("Container started successfully with ID: %s", response.getId());
        return response;
    }

    private String pipelineImage(String requested, String prefix, String tag) {
        String image = prefix + ":" + tag;
        if (!image.equals(requested)) {
            Log.infof("Pipeline image %s requested, starting %s", requested, image);
        }
        return image;
    }

    private void enrichConfig(StartPipelineDTO createDTO) {
        addEnv(createDTO, "RUN_MODE", createDTO.getRunMode().name());
        if (createDTO.getRunMode() == PipelineRunMode.LOCAL_BUILD) {
            addEnv(createDTO, "USE_BUILDX", false);
            addEnv(createDTO, "DOCKER_LOGIN", false);
            addEnv(createDTO, "REPO_PATH", config.repoPath());
            return;
        }
        if (config.dockerPassword().isEmpty() && config.dockerLogin()) {
            Log.errorf("Pipeline configuration is missing required Docker registry password. Please set PIPELINE_DOCKER_PASSWORD environment variable.");
            throw new BadRequestException("Pipeline configuration is missing required Docker registry password. Please set PIPELINE_DOCKER_PASSWORD environment variable.");
        }
        if (config.dockerRegistry().isEmpty()) {
            Log.errorf("Pipeline configuration is missing required Docker registry. Please set PIPELINE_DOCKER_REGISTRY environment variable.");
            throw new BadRequestException("Pipeline configuration is missing required Docker registry. Please set PIPELINE_DOCKER_REGISTRY environment variable.");
        }
        addEnv(createDTO, "USE_BUILDX", config.useBuildx());
        addEnv(createDTO, "BUILDX_PLATFORMS", toJsonArray(config.buildxPlatforms()));
        addEnv(createDTO, "BUILDX_SBOM", config.buildxSbom());
        addEnv(createDTO, "BUILDX_NO_DEFAULT_OCI_ARTIFACT", config.buildxNoDefaultOciArtifacts().orElse(true));
        addOptionalEnv(createDTO, "BUILDX_PROVENANCE_MODE", config.buildxProvenanceMode());
        addEnv(createDTO, "COSIGN_SIGN", config.cosignSign());
        addEnv(createDTO, "DOCKER_LOGIN", config.dockerLogin());
        addEnv(createDTO, "DOCKER_REGISTRY", config.dockerRegistry().get());
        addEnv(createDTO, "DOCKER_GROUP", config.dockerGroup());
        addEnv(createDTO, "DOCKER_USERNAME", config.dockerUsername());
        addEnv(createDTO, "DOCKER_PASSWORD", config.dockerPassword().orElse(""));
        // only needed to clone private tool repositories
        addOptionalEnv(createDTO, "REPO_TOKEN", config.repoToken());
        addEnv(createDTO, "REPO_PATH", config.repoPath());
    }

    private void addEnv(StartPipelineDTO dto, String key, Object value) {
        dto.addEnvironment(key + "=" + value);
    }

    private void addOptionalEnv(StartPipelineDTO dto, String key, Optional<?> value) {
        value.ifPresent(v -> dto.addEnvironment(key + "=" + v));
    }

    public void forgetContainer(String containerId) {
        startedContainers.remove(containerId);
    }

    private void ensureNotRunningAlready(StartPipelineDTO createDTO) {
        Log.debugf("Checking if pipeline %d  already exists",
                createDTO.getPipelineId());

        Optional<Container> currentContainer = dockerAppService.findByLabels(LabelsHelper.createLabelsForPipeline(createDTO.getPipelineId()));
        Optional<Container> nameContainer = dockerAppService.findOwnedByName(createDTO.getContainerName());

        if (currentContainer.isEmpty() && nameContainer.isEmpty()) {
            Log.debug("No existing container found, proceeding with creation");
            return;
        }

        if (currentContainer.isPresent()) {
            dockerCleanupService.cleanupContainer(currentContainer.get().getId(), true, true, true);
        }
        if (nameContainer.isPresent()) {
            dockerCleanupService.cleanupContainer(nameContainer.get().getId(), true, true, true);
        }
    }

    public void stopContainer(String containerId, boolean hardCleanup) {
        Log.debugf("Checking if container %s already run and if stop",
                containerId);

        Container container = dockerAppService.getById(containerId);
        if (container == null) {
            Log.warnf("Container with ID %s not found", containerId);
            return;
        }
        dockerCleanupService.cleanupContainer(containerId, true, hardCleanup, true);
    }

    private String toJsonArray(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException e) {
            throw new BadRequestException("Failed to serialize pipeline configuration value", e);
        }
    }
}
