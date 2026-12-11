package bio.cosy.featurecloud.orchestration.api.orchestration.container;

import bio.cosy.featurecloud.orchestration.api.orchestration.image.ContainerRunImageEntity;
import bio.cosy.featurecloud.orchestration.config.PipelineConfig;
import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.service.OrchestrationAppFacade;
import bio.cosy.featurecloud.orchestration.service.OrchestrationNetworkFacade;
import bio.cosy.featurecloud.orchestration.service.OrchestrationPullFacade;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.ContainerDTO;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;

@ApplicationScoped
public class ContainerPipelineBO {

    @Inject
    OrchestrationAppFacade orchestrationAppFacade;

    @Inject
    OrchestrationPullFacade orchestrationPullFacade;

    @Inject
    OrchestrationNetworkFacade orchestrationNetworkFacade;

    @Inject
    ContainerLifecycleBO containerLifecycleBO;

    @Inject
    ContainerRunAO containerRunAO;

    @Inject
    PipelineConfig config;
    

    public ContainerDTO startPipeline(StartPipelineDTO createDTO) {
        Log.infof("Starting container process for pipeline ID: %d",
                createDTO.getPipelineId());
        enrichConfig(createDTO);
        createDTO.setAppImage(pipelineImage(createDTO.getAppImage(), config.imagePrefix(), config.imageTag()));
        containerLifecycleBO.removeLeftovers(
                orchestrationAppFacade.findByLabels(LabelsHelper.createLabelsForPipeline(createDTO.getPipelineId())),
                createDTO.getContainerName());
        ContainerRunImageEntity image = orchestrationPullFacade.loadPipelineImage(createDTO.getAppImage());

        ContainerRunEntity run = containerRunAO.create(createDTO.getContainerName(), ContainerRunType.PIPELINE,
                image.getId(), createDTO.getExecutionAttemptId());
        ContainerDTO response;
        try {
            response = orchestrationAppFacade.createPipeline(createDTO, config.hostRemove());
            containerRunAO.setContainerId(run.getId(), response.getId());

            if (createDTO.getRunMode() == PipelineRunMode.LOCAL_BUILD) {
                orchestrationNetworkFacade.connectContainerToNetworks(response.getId(),
                        new ContainerNetworkAccess(false, true, false));
            } else {
                orchestrationNetworkFacade.connectContainerToNetworks(response.getId(),
                        new ContainerNetworkAccess(true, false, false));
            }

            orchestrationAppFacade.startContainer(response.getId());
        } catch (RuntimeException e) {
            containerLifecycleBO.abortStart(run.getId(), createDTO.getContainerName());
            throw e;
        }
        containerLifecycleBO.markStarted(run.getId(), response.getId(), false);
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
        createDTO.addEnv("RUN_MODE", createDTO.getRunMode().name());
        if (createDTO.getRunMode() == PipelineRunMode.LOCAL_BUILD) {
            createDTO.addEnv("USE_BUILDX", false);
            createDTO.addEnv("DOCKER_LOGIN", false);
            createDTO.addEnv("REPO_PATH", config.repoPath());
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
        createDTO.addEnv("USE_BUILDX", config.useBuildx());
        createDTO.addJsonArrayEnv("BUILDX_PLATFORMS", config.buildxPlatforms());
        createDTO.addEnv("BUILDX_SBOM", config.buildxSbom());
        createDTO.addEnv("BUILDX_NO_DEFAULT_OCI_ARTIFACT", config.buildxNoDefaultOciArtifacts().orElse(true));

        createDTO.addOptionalEnv("BUILDX_PROVENANCE_MODE", config.buildxProvenanceMode());
        createDTO.addEnv("COSIGN_SIGN", config.cosignSign());
        createDTO.addEnv("DOCKER_LOGIN", config.dockerLogin());
        createDTO.addEnv("DOCKER_REGISTRY", config.dockerRegistry().get());

        createDTO.addEnv("DOCKER_GROUP", config.dockerGroup());
        createDTO.addEnv("DOCKER_USERNAME", config.dockerUsername());
        createDTO.addEnv("DOCKER_PASSWORD", config.dockerPassword().orElse(""));

        // only needed to clone private tool repositories
        createDTO.addOptionalEnv("REPO_TOKEN", config.repoToken());
        createDTO.addEnv("REPO_PATH", config.repoPath());
    }

}
