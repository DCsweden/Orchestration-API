package bio.cosy.featurecloud.orchestration.service.docker;

import bio.cosy.featurecloud.orchestration.api.orchestration.image.ImagePullState;
import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.docker.client.NamedDockerClient;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationPullService;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.PullImageResultCallback;
import com.github.dockerjava.api.exception.NotFoundException;
import io.quarkus.logging.Log;
import io.smallrye.common.annotation.Identifier;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@ApplicationScoped
@Identifier("docker")
public class DockerPullService implements OrchestrationPullService {

    @Inject
    @NamedDockerClient("private")
    DockerClient dockerClientPrivate;

    @Inject
    @NamedDockerClient("ghcr")
    DockerClient dockerClientGhcr;

    @Inject
    ContainerConfig containerConfig;

    @Override
    public ImagePullState pull(String imageName, String registry) throws Exception {
        DockerClient client = clientOf(registry);
        Log.infof("Try Pulling Docker image: %s at %s", imageName, registry);
        try (PullImageResultCallback pull = client.pullImageCmd(imageName).exec(new PullImageResultCallback())) {
            if (!pull.awaitCompletion(containerConfig.pullTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                throw new TimeoutException("Pull of " + imageName + " did not finish within " + containerConfig.pullTimeout());
            }
            Log.infof("Successfully pulled Docker image: %s", imageName);
            return ImagePullState.PULLED;
        } catch (Exception e) {
            if (isAvailableLocally(imageName, registry)) {
                Log.warnf("Failed to pull Docker image %s, using the locally available image: %s", imageName, e.getMessage());
                return ImagePullState.LOCAL;
            }
            throw e;
        }
    }

    @Override
    public boolean isAvailableLocally(String imageName, String registry) {
        try {
            clientOf(registry).inspectImageCmd(imageName).exec();
            return true;
        } catch (NotFoundException e) {
            return false;
        }
    }

    private DockerClient clientOf(String registry) {
        return switch (registry) {
            case "private" -> dockerClientPrivate;
            case "ghcr" -> dockerClientGhcr;
            default -> throw new IllegalArgumentException("Unknown registry config: " + registry);
        };
    }
}
