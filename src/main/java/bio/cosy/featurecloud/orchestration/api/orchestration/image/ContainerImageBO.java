package bio.cosy.featurecloud.orchestration.api.orchestration.image;

import bio.cosy.featurecloud.orchestration.helper.RegexHelper;
import bio.cosy.featurecloud.orchestration.docker.client.config.DockerClientRuntimeConfig;
import bio.cosy.featurecloud.orchestration.docker.client.config.DockerRuntimeConfig;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.Optional;

@ApplicationScoped
public class ContainerImageBO {

    @Inject
    DockerRuntimeConfig dockerRuntimeConfig;

    @Inject
    ContainerRunImageAO containerRunImageAO;

    public ContainerRunImageEntity savePulled(String imageName, String registry, ImagePullState pullState) {
        Optional<ContainerRunImageEntity> existing = containerRunImageAO.findAndUpdateLastCheckedByName(imageName, pullState);
        if (existing.isPresent()) {
            Log.infof("Image %s already exists in DB, skipping creation", imageName);
            return existing.get();
        }
        return containerRunImageAO.create(imageName, registry, pullState);
    }

    public void saveError(String imageName, String registry, Boolean local, String error) {
        Optional<ContainerRunImageEntity> existing = containerRunImageAO.findByName(imageName);
        if (existing.isPresent()) {
            containerRunImageAO.updateError(existing.get().getId(), error);
            return;
        }
        containerRunImageAO.createError(imageName, registry, local, error);
    }

    public boolean isImage(String imageName, String name) {
        return imageName.equals(name) || imageName.startsWith(name + ":") || imageName.startsWith(name + "@");
    }


    // nginx:alpine turns to docker.io/library/nginx:alpine
    public String addDockerHubDefaultsIfMissing(String imageName) {
        int slash = imageName.indexOf('/');
        String first = slash > 0 ? imageName.substring(0, slash) : "";
        if (first.contains(".") || first.contains(":") || first.equals("localhost")) {
            return imageName;
        }
        return "docker.io/" + (slash > 0 ? "" : "library/") + imageName;
    }

    // Ensures that the registry URL (ignoring any https/http prefix and trailing slashes)
    // is a prefix of the image string
    // -> ensures that the image belongs to the registry configured for the named docker client
    public boolean isRegistryOf(String imageName, String clientName) {
        String image = addDockerHubDefaultsIfMissing(imageName);
        return registryOf(clientName)
                .filter(url -> {
                    boolean matches = image.startsWith(url + "/");
                    if (!matches) {
                        Log.infof("Registry mismatch for Docker client '%s': image registry '%s', normalized configured registry '%s'",
                                clientName, image, url);
                    }
                    return matches;
                })
                .isPresent();
    }

    // registry-url of an enabled docker client without scheme and trailing slash, e.g. registry.example.org
    public Optional<String> registryOf(String clientName) {
        DockerClientRuntimeConfig config = dockerRuntimeConfig.namedDockerClients().get(clientName);
        if (config == null || !config.enabled()) {
            return Optional.empty();
        }
        return config.registryUrl().map(RegexHelper::stripUrl);
    }
}
