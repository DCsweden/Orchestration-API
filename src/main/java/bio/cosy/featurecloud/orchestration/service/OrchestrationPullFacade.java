package bio.cosy.featurecloud.orchestration.service;

import bio.cosy.featurecloud.orchestration.api.orchestration.image.ContainerImageBO;
import bio.cosy.featurecloud.orchestration.api.orchestration.image.ContainerRunImageEntity;
import bio.cosy.featurecloud.orchestration.api.orchestration.image.ImagePullState;
import bio.cosy.featurecloud.orchestration.config.PipelineConfig;
import bio.cosy.featurecloud.orchestration.config.UpdaterConfig;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationPullService;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.InternalServerErrorException;
import jakarta.ws.rs.WebApplicationException;

@ApplicationScoped
@Typed(OrchestrationPullFacade.class)
public class OrchestrationPullFacade extends OrchestrationRuntime<OrchestrationPullService> implements OrchestrationPullService {

    @Inject
    PipelineConfig pipelineConfig;

    @Inject
    UpdaterConfig updaterConfig;

    @Inject
    ContainerImageBO containerImageBO;

    @Override
    public ImagePullState pull(String imageName, String registry) throws Exception {
        return runtime.pull(imageName, registry);
    }

    @Override
    public boolean isAvailableLocally(String imageName, String registry) {
        return runtime.isAvailableLocally(imageName, registry);
    }

    public ContainerRunImageEntity loadApplicationImage(String imageName) {
        try {
            return loadAllowedApplicationImage(imageName);
        } catch (Exception e) {
            throw pullFailure(imageName, e);
        }
    }

    public ContainerRunImageEntity loadPipelineImage(String imageName) {
        try {
            return loadOwnImage(imageName, pipelineConfig.imagePrefix());
        } catch (Exception e) {
            throw pullFailure(imageName, e);
        }
    }

    public ContainerRunImageEntity loadUpdaterImage(String imageName) {
        try {
            return loadOwnImage(imageName, updaterConfig.imagePrefix());
        } catch (WebApplicationException e) {
            throw e;
        } catch (Exception e) {
            throw new InternalServerErrorException("Could not pull image " + imageName + ", details are in the orch-api log", e);
        }
    }

    private ContainerRunImageEntity loadAllowedApplicationImage(String imageName) throws Exception {
        if (containerImageBO.isRegistryOf(imageName, "private")) {
            return pullAndRecord(imageName, "private");
        } else if (containerImageBO.isRegistryOf(imageName, "ghcr") && containerConfig.runtimeImages().stream()
                .anyMatch(runtimeImage -> containerImageBO.isImage(imageName, runtimeImage))) {
            return pullAndRecord(imageName, "ghcr");
        } else if (containerConfig.localImagePrefixes().stream().anyMatch(imageName::startsWith)) {
            // built by a local-only pipeline: never pulled, so a registry can not serve an image of the same name
            if (!runtime.isAvailableLocally(imageName, "private")) {
                throw new IllegalStateException("Locally built image not found: " + imageName);
            }
            return containerImageBO.savePulled(imageName, "private", ImagePullState.LOCAL);
        } else {
            containerImageBO.saveError(imageName, "unknown", false, "Image is not from an allowed registry");
            Log.errorf("Image %s is not from an allowed registry", imageName);
            throw new ForbiddenException("Image registry not allowed: " + imageName);
        }
    }

    // an image of FL-Net itself: exactly the configured prefix, with any tag or digest
    private ContainerRunImageEntity loadOwnImage(String imageName, String prefix) throws Exception {
        if (containerImageBO.isImage(imageName, prefix)) {
            if (containerImageBO.isRegistryOf(imageName, "ghcr")) {
                return pullAndRecord(imageName, "ghcr");
            }
            if (containerImageBO.isRegistryOf(imageName, "private")) {
                return pullAndRecord(imageName, "private");
            }
        }
        Log.errorf("Image %s is not an allowed image", imageName);
        throw new ForbiddenException("Image not allowed: " + imageName);
    }

    private ContainerRunImageEntity pullAndRecord(String imageName, String registry) throws Exception {
        try {
            return containerImageBO.savePulled(imageName, registry, runtime.pull(imageName, registry));
        } catch (Exception e) {
            Log.errorf("Failed to pull image %s: %s", imageName, e.getMessage());
            containerImageBO.saveError(imageName, registry, false, e.getMessage());
            throw e;
        }
    }

    private RuntimeException pullFailure(String imageName, Exception e) {
        if (e instanceof WebApplicationException refusal) {
            return refusal;
        }
        return new IllegalStateException("Failed to pull image " + imageName + ": " + e.getMessage(), e);
    }
}
