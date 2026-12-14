package bio.cosy.featurecloud.orchestration.service.docker;

import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationCleanupService;
import com.github.dockerjava.api.DockerClient;
import io.quarkus.logging.Log;
import io.smallrye.common.annotation.Identifier;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Default;
import jakarta.inject.Inject;

@ApplicationScoped
@Default
@Identifier("docker")
public class DockerCleanupService implements OrchestrationCleanupService {


    @Inject
    DockerClient dockerClient;

    @Override
    public boolean removeImage(String name) {
        try {
            dockerClient.removeImageCmd(name).withForce(true).exec();
            Log.infof("Removed image %s", name);
            return true;
        } catch (com.github.dockerjava.api.exception.NotFoundException e) {
            Log.infof("Image %s is already removed", name);
            return true;
        } catch (Exception e) {
            Log.warnf("Failed to remove image %s: %s", name, e.getMessage());
        }
        return false;
    }
}
