package bio.cosy.featurecloud.orchestration.service.kubernetes;

import bio.cosy.featurecloud.orchestration.api.orchestration.image.ImagePullState;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationPullService;
import io.quarkus.logging.Log;
import io.smallrye.common.annotation.Identifier;
import jakarta.enterprise.context.ApplicationScoped;

// Kubernetes has no pull ahead of time: the kubelet pulls the image when the pod starts.
// Every image is accepted here; a failed pull shows up later as ErrImagePull or ImagePullBackOff on the pod.
// Images are never built on kubernetes, so none is available locally.
@ApplicationScoped
@Identifier("kubernetes")
public class KubernetesPullService implements OrchestrationPullService {

    @Override
    public ImagePullState pull(String imageName, String registry) {
        Log.infof("Image %s from %s is pulled by the kubelet on pod start", imageName, registry);
        return ImagePullState.ON_POD_START;
    }

    @Override
    public boolean isAvailableLocally(String imageName, String registry) {
        return false;
    }
}
