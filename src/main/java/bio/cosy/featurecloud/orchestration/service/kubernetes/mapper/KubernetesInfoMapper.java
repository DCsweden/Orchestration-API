package bio.cosy.featurecloud.orchestration.service.kubernetes.mapper;

import bio.cosy.featurecloud.orchestration.api.info.ContainerRuntimeDetailDTO;
import bio.cosy.featurecloud.orchestration.api.info.ContainerRuntimeInfoDTO;
import bio.cosy.featurecloud.orchestration.api.info.RuntimeResourcesDTO;
import bio.cosy.featurecloud.orchestration.helper.QuarkusMappingConfig;
import io.fabric8.kubernetes.api.model.Node;
import io.fabric8.kubernetes.api.model.NodeSystemInfo;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.Quantity;
import io.fabric8.kubernetes.api.model.metrics.v1beta1.NodeMetrics;
import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.VersionInfo;
import org.mapstruct.AfterMapping;
import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.Named;
import org.mapstruct.NullValueCheckStrategy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Mapper(config = QuarkusMappingConfig.class, nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface KubernetesInfoMapper {

    @Mapping(target = "runtime", constant = "KUBERNETES")
    @Mapping(target = "version", source = "version.gitVersion")
    @Mapping(target = "name", source = "nodes", qualifiedByName = "nodeNamesOf")
    @Mapping(target = "nodes", expression = "java(nodes.size())")
    @Mapping(target = "operatingSystem", source = "nodes", qualifiedByName = "osImagesOf")
    @Mapping(target = "kernelVersion", source = "nodes", qualifiedByName = "kernelVersionsOf")
    @Mapping(target = "architecture", source = "nodes", qualifiedByName = "architecturesOf")
    @Mapping(target = "cores", source = "nodes", qualifiedByName = "coresOf")
    @Mapping(target = "memoryBytes", source = "nodes", qualifiedByName = "memoryOf")
    @Mapping(target = "containersRunning", source = "pods", qualifiedByName = "runningOf")
    // pods can not be paused
    @Mapping(target = "containersPaused", ignore = true)
    @Mapping(target = "containersStopped", source = "pods", qualifiedByName = "finishedOf")
    @Mapping(target = "containersTotal", expression = "java(pods.size())")
    @Mapping(target = "images", source = "nodes", qualifiedByName = "imagesOf")
    @Mapping(target = "details", ignore = true)
    ContainerRuntimeInfoDTO mapClusterToDTO(VersionInfo version, List<Node> nodes, List<Pod> pods, @Context Config config);


    default RuntimeResourcesDTO mapCapacityToDTO(List<Node> nodes) {
        return new RuntimeResourcesDTO(coresOf(nodes), memoryOf(nodes), null, null, false);
    }

    @AfterMapping
    default void withDetails(List<Node> nodes, List<Pod> pods, @MappingTarget ContainerRuntimeInfoDTO dto, @Context Config config) {
        List<ContainerRuntimeDetailDTO> details = dto.getDetails();
        details.add(new ContainerRuntimeDetailDTO("System overview", "API server", config.getMasterUrl()));
        details.add(new ContainerRuntimeDetailDTO("System overview", "Namespace", config.getNamespace()));
        details.add(new ContainerRuntimeDetailDTO("Containers & images", "Pending pods", String.valueOf(phaseCount(pods, "Pending"))));
        details.add(new ContainerRuntimeDetailDTO("Security & runtime", "Container runtime",
                joined(nodes, NodeSystemInfo::getContainerRuntimeVersion)));
        details.add(new ContainerRuntimeDetailDTO("Security & runtime", "Kubelet version",
                joined(nodes, NodeSystemInfo::getKubeletVersion)));
    }

    @Named("nodeNamesOf")
    default String nodeNamesOf(List<Node> nodes) {
        String names = nodes.stream().map(node -> node.getMetadata().getName()).collect(Collectors.joining(", "));
        return names.isEmpty() ? null : names;
    }

    @Named("osImagesOf")
    default String osImagesOf(List<Node> nodes) {
        return joined(nodes, NodeSystemInfo::getOsImage);
    }

    @Named("kernelVersionsOf")
    default String kernelVersionsOf(List<Node> nodes) {
        return joined(nodes, NodeSystemInfo::getKernelVersion);
    }

    @Named("architecturesOf")
    default String architecturesOf(List<Node> nodes) {
        return joined(nodes, NodeSystemInfo::getArchitecture);
    }

    @Named("coresOf")
    default Integer coresOf(List<Node> nodes) {
        return allocatable(nodes, "cpu").intValue();
    }

    @Named("memoryOf")
    default Long memoryOf(List<Node> nodes) {
        return allocatable(nodes, "memory").longValue();
    }

    @Named("runningOf")
    default Integer runningOf(List<Pod> pods) {
        return phaseCount(pods, "Running");
    }

    @Named("finishedOf")
    default Integer finishedOf(List<Pod> pods) {
        return phaseCount(pods, "Succeeded") + phaseCount(pods, "Failed");
    }

    // distinct images present on the nodes
    @Named("imagesOf")
    default Integer imagesOf(List<Node> nodes) {
        return (int) nodes.stream()
                .flatMap(node -> node.getStatus().getImages() == null ? Stream.empty() : node.getStatus().getImages().stream())
                .map(image -> image.getNames() == null || image.getNames().isEmpty() ? null : image.getNames().getFirst())
                .filter(Objects::nonNull)
                .distinct()
                .count();
    }

    @Named("usedCoresOf")
    default Double usedCoresOf(List<NodeMetrics> metrics) {
        return metrics.stream().map(metric -> amountOf(metric.getUsage(), "cpu")).reduce(BigDecimal.ZERO, BigDecimal::add).doubleValue();
    }

    @Named("usedMemoryOf")
    default Long usedMemoryOf(List<NodeMetrics> metrics) {
        return metrics.stream().map(metric -> amountOf(metric.getUsage(), "memory")).reduce(BigDecimal.ZERO, BigDecimal::add).longValue();
    }

    private static BigDecimal allocatable(List<Node> nodes, String resource) {
        return nodes.stream().map(node -> amountOf(node.getStatus().getAllocatable(), resource)).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static int phaseCount(List<Pod> pods, String phase) {
        return (int) pods.stream().filter(pod -> pod.getStatus() != null && phase.equals(pod.getStatus().getPhase())).count();
    }

    // distinct values of all nodes, usually one
    private static String joined(List<Node> nodes, Function<NodeSystemInfo, String> field) {
        String text = nodes.stream()
                .map(node -> node.getStatus().getNodeInfo())
                .filter(Objects::nonNull)
                .map(field)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.joining(", "));
        return text.isEmpty() ? null : text;
    }

    private static BigDecimal amountOf(Map<String, Quantity> quantities, String resource) {
        if (quantities == null || !quantities.containsKey(resource)) {
            return BigDecimal.ZERO;
        }
        return quantities.get(resource).getNumericalAmount();
    }
}
