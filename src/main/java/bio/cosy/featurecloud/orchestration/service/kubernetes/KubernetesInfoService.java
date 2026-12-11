package bio.cosy.featurecloud.orchestration.service.kubernetes;

import bio.cosy.featurecloud.orchestration.api.info.RuntimeResourcesDTO;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationInfoService;
import io.fabric8.kubernetes.api.model.Node;
import io.fabric8.kubernetes.api.model.Quantity;
import io.fabric8.kubernetes.api.model.metrics.v1beta1.NodeMetrics;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.logging.Log;
import io.smallrye.common.annotation.Identifier;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@ApplicationScoped
@Identifier("kubernetes")
public class KubernetesInfoService implements OrchestrationInfoService {

    @Inject
    KubernetesClient kubernetesClient;

    @Override
    public RuntimeResourcesDTO loadResources() {
        List<Node> nodes = kubernetesClient.nodes().list().getItems();
        BigDecimal cores = BigDecimal.ZERO;
        BigDecimal memory = BigDecimal.ZERO;
        for (Node node : nodes) {
            Map<String, Quantity> allocatable = node.getStatus().getAllocatable();
            cores = cores.add(amountOf(allocatable, "cpu"));
            memory = memory.add(amountOf(allocatable, "memory"));
        }
        RuntimeResourcesDTO resources = new RuntimeResourcesDTO(cores.intValue(), memory.longValue(), null, null, false);
        try {
            BigDecimal usedCores = BigDecimal.ZERO;
            BigDecimal usedMemory = BigDecimal.ZERO;
            for (NodeMetrics metrics : kubernetesClient.top().nodes().metrics().getItems()) {
                usedCores = usedCores.add(amountOf(metrics.getUsage(), "cpu"));
                usedMemory = usedMemory.add(amountOf(metrics.getUsage(), "memory"));
            }
            resources.setUsedCores(usedCores.doubleValue());
            resources.setUsedMemoryBytes(usedMemory.longValue());
        } catch (Exception e) {
            // metrics-server is optional, capacity is still valid
            Log.warnf("No node metrics available: %s", e.getMessage());
        }
        return resources;
    }

    private static BigDecimal amountOf(Map<String, Quantity> quantities, String resource) {
        if (quantities == null || !quantities.containsKey(resource)) {
            return BigDecimal.ZERO;
        }
        return quantities.get(resource).getNumericalAmount();
    }
}
