package bio.cosy.featurecloud.orchestration.service.kubernetes;

import bio.cosy.featurecloud.orchestration.api.info.ContainerRuntimeInfoDTO;
import bio.cosy.featurecloud.orchestration.api.info.RuntimeResourcesDTO;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationInfoService;
import bio.cosy.featurecloud.orchestration.service.kubernetes.mapper.KubernetesInfoMapper;
import io.fabric8.kubernetes.api.model.Node;
import io.fabric8.kubernetes.api.model.metrics.v1beta1.NodeMetrics;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.logging.Log;
import io.smallrye.common.annotation.Identifier;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.List;

@ApplicationScoped
@Identifier("kubernetes")
public class KubernetesInfoService implements OrchestrationInfoService {

    @Inject
    KubernetesClient kubernetesClient;

    @Inject
    KubernetesInfoMapper infoMapper;

    @Override
    public RuntimeResourcesDTO loadResources() {
        RuntimeResourcesDTO resources = infoMapper.mapCapacityToDTO(kubernetesClient.nodes().list().getItems());
        try {
            List<NodeMetrics> metrics = kubernetesClient.top().nodes().metrics().getItems();
            resources.setUsedCores(infoMapper.usedCoresOf(metrics));
            resources.setUsedMemoryBytes(infoMapper.usedMemoryOf(metrics));
        } catch (Exception e) {
            Log.warnf("No node metrics available: %s", e.getMessage());
        }
        return resources;
    }

    @Override
    public ContainerRuntimeInfoDTO loadInfo() {
        List<Node> nodes = kubernetesClient.nodes().list().getItems();
        return infoMapper.mapClusterToDTO(kubernetesClient.getKubernetesVersion(), nodes,
                kubernetesClient.pods().list().getItems(), kubernetesClient.getConfiguration());
    }
}
