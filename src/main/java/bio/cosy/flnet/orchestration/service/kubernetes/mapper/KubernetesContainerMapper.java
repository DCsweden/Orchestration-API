package bio.cosy.flnet.orchestration.service.kubernetes.mapper;

import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.*;
import bio.cosy.flnet.orchestration.api.orchestration.container.dto.*;
import bio.cosy.flnet.orchestration.api.orchestration.container.dto.ContainerState;
import bio.cosy.flnet.orchestration.helper.QuarkusMappingConfig;
import io.fabric8.kubernetes.api.model.*;
import org.apache.commons.lang3.StringUtils;
import org.mapstruct.*;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Mapper(config = QuarkusMappingConfig.class, nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface KubernetesContainerMapper {

    String CONTAINER_NAME_KEY = "featurecloud.container.name";

    // the kubelet retries these forever, the app never starts
    Set<String> START_FAILURES = Set.of("ErrImagePull", "ImagePullBackOff", "InvalidImageName", "ErrImageNeverPull",
            "CreateContainerConfigError");

    @Mapping(target = "id", source = "metadata.name")
    @Mapping(target = "name", source = "metadata", qualifiedByName = "nameOf")
    @Mapping(target = "labels", source = "metadata.labels")
    @Mapping(target = "created", source = "metadata.creationTimestamp", qualifiedByName = "epochSecondsOf")
    @Mapping(target = "image", source = "spec.containers", qualifiedByName = "imageOf")
    @Mapping(target = "command", source = "spec.containers", qualifiedByName = "commandOf")
    @Mapping(target = "ports", source = "spec.containers", qualifiedByName = "portsOf")
    @Mapping(target = "mounts", source = "spec", qualifiedByName = "mountsOf")
    @Mapping(target = "networks", source = "status.podIP", qualifiedByName = "networksOf")
    @Mapping(target = "state", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "exitCode", ignore = true)
    ContainerDTO mapPodToDTO(Pod pod);

    @Mapping(target = "privatePort", source = "containerPort")
    @Mapping(target = "publicPort", source = "hostPort")
    @Mapping(target = "protocol", source = "protocol", qualifiedByName = "lowerCase")
    ContainerPortDTO mapPortToDTO(io.fabric8.kubernetes.api.model.ContainerPort port);

    List<ContainerPortDTO> mapPortsToDTOs(List<io.fabric8.kubernetes.api.model.ContainerPort> ports);

    @AfterMapping
    default void withState(Pod pod, @MappingTarget ContainerDTO dto) {
        PodStatus status = pod.getStatus();
        ContainerStatus containerStatus = status == null || status.getContainerStatuses() == null
                ? null : status.getContainerStatuses().stream().findFirst().orElse(null);
        Optional<String> startFailure = startFailureOf(status);
        dto.setState(startFailure.isPresent() ? ContainerState.DEAD : stateOf(pod, containerStatus));
        dto.setStatus(startFailure.orElseGet(() -> statusOf(status, containerStatus)));
        if (containerStatus != null && containerStatus.getState() != null && containerStatus.getState().getTerminated() != null) {
            Integer exitCode = containerStatus.getState().getTerminated().getExitCode();
            dto.setExitCode(exitCode == null ? null : exitCode.longValue());
        }
    }

    default ContainerState stateOf(Pod pod, ContainerStatus containerStatus) {
        if (pod.getMetadata() != null && pod.getMetadata().getDeletionTimestamp() != null) {
            return ContainerState.REMOVING;
        }
        String phase = pod.getStatus() == null ? null : pod.getStatus().getPhase();
        if (phase == null) {
            return ContainerState.UNKNOWN;
        }
        return switch (phase) {
            case "Pending" -> ContainerState.CREATED;
            case "Running" -> isRestarting(containerStatus) ? ContainerState.RESTARTING : ContainerState.RUNNING;
            case "Succeeded", "Failed" -> ContainerState.EXITED;
            default -> ContainerState.UNKNOWN;
        };
    }

    default String statusOf(PodStatus status, ContainerStatus containerStatus) {
        if (status == null) {
            return null;
        }
        if (StringUtils.isNotBlank(status.getReason())) {
            return status.getReason();
        }
        if (containerStatus != null && containerStatus.getState() != null) {
            if (containerStatus.getState().getWaiting() != null) {
                return containerStatus.getState().getWaiting().getReason();
            }
            if (containerStatus.getState().getTerminated() != null) {
                return containerStatus.getState().getTerminated().getReason();
            }
        }
        return status.getPhase();
    }

    // of the app or of an init container
    default Optional<String> startFailureOf(PodStatus status) {
        if (status == null || hasEnded(status)) {
            return Optional.empty();
        }
        return Stream.concat(
                        status.getInitContainerStatuses() == null ? Stream.empty() : status.getInitContainerStatuses().stream(),
                        status.getContainerStatuses() == null ? Stream.empty() : status.getContainerStatuses().stream())
                .map(ContainerStatus::getState)
                .filter(state -> state != null && state.getWaiting() != null)
                .map(state -> state.getWaiting().getReason())
                .filter(START_FAILURES::contains)
                .findFirst();
    }

    private static boolean hasEnded(PodStatus status) {
        return "Succeeded".equals(status.getPhase()) || "Failed".equals(status.getPhase());
    }

    default boolean isRestarting(ContainerStatus containerStatus) {
        return containerStatus != null && containerStatus.getState() != null
                && containerStatus.getState().getWaiting() != null
                && containerStatus.getRestartCount() != null && containerStatus.getRestartCount() > 0;
    }

    @Named("nameOf")
    default String nameOf(ObjectMeta metadata) {
        if (metadata.getAnnotations() != null && metadata.getAnnotations().containsKey(CONTAINER_NAME_KEY)) {
            return metadata.getAnnotations().get(CONTAINER_NAME_KEY);
        }
        return metadata.getName();
    }

    @Named("imageOf")
    default String imageOf(List<io.fabric8.kubernetes.api.model.Container> containers) {
        return containers.stream().findFirst().map(io.fabric8.kubernetes.api.model.Container::getImage).orElse(null);
    }

    @Named("commandOf")
    default String commandOf(List<io.fabric8.kubernetes.api.model.Container> containers) {
        return containers.stream().findFirst()
                .map(container -> Stream.concat(
                                container.getCommand() == null ? Stream.empty() : container.getCommand().stream(),
                                container.getArgs() == null ? Stream.empty() : container.getArgs().stream())
                        .collect(Collectors.joining(" ")))
                .filter(StringUtils::isNotBlank)
                .orElse(null);
    }

    @Named("portsOf")
    default List<ContainerPortDTO> portsOf(List<io.fabric8.kubernetes.api.model.Container> containers) {
        if (containers == null) {
            return List.of();
        }
        return containers.stream().findFirst()
                .map(container -> container.getPorts() == null ? List.<ContainerPortDTO>of() : mapPortsToDTOs(container.getPorts()))
                .orElse(List.of());
    }

    @Named("mountsOf")
    default List<ContainerMountDTO> mountsOf(PodSpec spec) {
        if (spec == null || spec.getContainers() == null) {
            return List.of();
        }
        Map<String, Volume> volumes = spec.getVolumes() == null ? Map.of()
                : spec.getVolumes().stream().collect(Collectors.toMap(Volume::getName, Function.identity(), (first, second) -> first));
        return spec.getContainers().stream().findFirst()
                .filter(container -> container.getVolumeMounts() != null)
                .map(container -> container.getVolumeMounts().stream()
                        .map(mount -> {
                            Volume volume = volumes.get(mount.getName());
                            String claimName = volume == null || volume.getPersistentVolumeClaim() == null
                                    ? null : volume.getPersistentVolumeClaim().getClaimName();
                            return new ContainerMountDTO(claimName, mount.getName(), mount.getMountPath(),
                                    !Boolean.TRUE.equals(mount.getReadOnly()));
                        })
                        .toList())
                .orElse(List.of());
    }

    @Named("networksOf")
    default List<ContainerNetworkDTO> networksOf(String podIp) {
        return podIp == null ? List.of() : List.of(new ContainerNetworkDTO("pod", podIp));
    }

    @Named("lowerCase")
    default String lowerCase(String value) {
        return StringUtils.lowerCase(value);
    }

    @Named("epochSecondsOf")
    default Long epochSecondsOf(String created) {
        if (StringUtils.isBlank(created)) {
            return null;
        }
        try {
            return Instant.parse(created).getEpochSecond();
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
