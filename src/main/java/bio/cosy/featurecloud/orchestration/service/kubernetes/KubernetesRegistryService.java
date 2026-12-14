package bio.cosy.featurecloud.orchestration.service.kubernetes;

import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationRegistryService;
import io.smallrye.common.annotation.Identifier;
import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
@Identifier("kubernetes")
public class KubernetesRegistryService implements OrchestrationRegistryService {


    @Override
    public boolean imageExistsInRegistry(String imageName) {
        //TODO
        return false;
    }
}
