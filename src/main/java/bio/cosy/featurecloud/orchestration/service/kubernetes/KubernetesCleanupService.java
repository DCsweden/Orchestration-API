package bio.cosy.featurecloud.orchestration.service.kubernetes;

import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationCleanupService;
import io.quarkus.logging.Log;
import io.smallrye.common.annotation.Identifier;
import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
@Identifier("kubernetes")
public class KubernetesCleanupService implements OrchestrationCleanupService {

    @Override
    public boolean removeImage(String name) {
        // Kubernetes has no API to delete an image from a node: the kubelet garbage collects unused images itself.
        Log.infof("Image %s is left to the kubelet garbage collection", name);
        return true;
    }
}
