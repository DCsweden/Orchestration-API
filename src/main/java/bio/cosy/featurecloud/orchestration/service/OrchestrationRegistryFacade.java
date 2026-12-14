package bio.cosy.featurecloud.orchestration.service;

import bio.cosy.featurecloud.orchestration.api.orchestration.RegistryImagesDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.RegistryRepositoryDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.image.ContainerImageBO;
import bio.cosy.featurecloud.orchestration.config.PipelineConfig;
import bio.cosy.featurecloud.orchestration.docker.client.config.DockerRuntimeConfig;
import bio.cosy.featurecloud.orchestration.docker.registry.DockerRegistryRestClient;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationRegistryService;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.WebApplicationException;
import org.eclipse.microprofile.rest.client.inject.RestClient;

import java.util.ArrayList;
import java.util.Locale;

@ApplicationScoped
@Typed(OrchestrationRegistryFacade.class)
public class OrchestrationRegistryFacade extends OrchestrationRuntime<OrchestrationRegistryService> implements OrchestrationRegistryService {

    @Inject
    @RestClient
    DockerRegistryRestClient registryClient;

    @Inject
    DockerRuntimeConfig dockerRuntimeConfig;

    @Inject
    ContainerImageBO containerImageBO;

    @Inject
    PipelineConfig pipelineConfig;

    public RegistryImagesDTO getRegistryImages() {
        String registry = registryName();
        try {
            var repositories = new ArrayList<RegistryRepositoryDTO>();
            var names = registryClient.listAllRepositories();
            for (String name : names) {
                validateRepository(name);
                var tags = registryClient.listAllTags(name);
                repositories.add(new RegistryRepositoryDTO(name, tags));
            }
            return new RegistryImagesDTO(registry, repositories);
        } catch (ProcessingException e) {
            throw new WebApplicationException("Could not read the Docker registry catalogue", e, 502);
        }
    }

    public String resolveToolImage(String slug, String commitHash) {
        if (slug == null || !slug.matches("[a-z0-9]+(?:-[a-z0-9]+)*")) {
            throw new BadRequestException("Invalid tool slug");
        }
        if (commitHash == null || !commitHash.matches("(?i)(?:[0-9a-f]{40}|[0-9a-f]{64})")) {
            throw new BadRequestException("A full Git commit hash is required");
        }
        String registry = pipelineConfig.dockerRegistry().filter(value -> !value.isBlank())
                .orElseThrow(() -> new IllegalStateException("Pipeline Docker registry is not configured"))
                .replaceFirst("^https?://", "").replaceAll("/+$", "");
        String group = pipelineConfig.dockerGroup().replaceAll("^/+|/+$", "");
        return registry + "/" + (group.isEmpty() ? "" : group + "/") + slug + ":" + commitHash.toLowerCase(Locale.ROOT);
    }

    @Override
    public boolean imageExistsInRegistry(String imageName) {
        if (imageName == null || imageName.isBlank()) {
            throw new BadRequestException("Image name must not be blank");
        }
        if (!containerImageBO.isRegistryOf(imageName, "private")) {
            Log.errorf("Docker image %s is not from an allowed registry", imageName);
            throw new ForbiddenException("Docker image registry not allowed: " + imageName);
        }
        return runtime.imageExistsInRegistry(imageName);
    }

    // Docker repository names only, e.g. flnet/tools/my-tool: no '..' part, space, '?' or capital in the tags URL
    private void validateRepository(String name) {
        if (!name.matches("[a-z0-9]+(?:(?:[._-]+|/)[a-z0-9]+)*")) {
            throw new BadRequestException("Invalid registry repository name");
        }
    }

    private String registryName() {
        var config = dockerRuntimeConfig.namedDockerClients().get("private");
        if (config == null || !config.enabled() || config.registryUrl().isEmpty()) {
            throw new WebApplicationException("Private Docker registry is not configured", 503);
        }
        return config.registryUrl().orElseThrow().replaceFirst("^https?://", "").replaceAll("/+$", "");
    }
}
