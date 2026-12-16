package bio.cosy.flnet.orchestration.service.docker.mapper;

import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.*;
import bio.cosy.flnet.orchestration.api.orchestration.container.dto.*;
import bio.cosy.flnet.orchestration.helper.QuarkusMappingConfig;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.model.Container;
import com.github.dockerjava.api.model.ContainerMount;
import com.github.dockerjava.api.model.ContainerNetwork;
import com.github.dockerjava.api.model.ContainerPort;
import org.apache.commons.lang3.StringUtils;
import org.mapstruct.*;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

@Mapper(config = QuarkusMappingConfig.class, nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface DockerContainerMapper {

    @Mapping(target = "name", source = "names", qualifiedByName = "firstName")
    @Mapping(target = "state", source = "state", qualifiedByName = "stateOf")
    @Mapping(target = "networks", source = "networkSettings.networks", qualifiedByName = "networksOf")
    @Mapping(target = "exitCode", ignore = true)
    ContainerDTO mapContainerToDTO(Container container);

    @Mapping(target = "name", source = "name", qualifiedByName = "stripSlash")
    @Mapping(target = "created", source = "created", qualifiedByName = "epochSecondsOf")
    @Mapping(target = "image", source = "config.image")
    @Mapping(target = "command", source = "config.cmd", qualifiedByName = "joined")
    @Mapping(target = "labels", source = "config.labels")
    @Mapping(target = "state", source = "state.status", qualifiedByName = "stateOf")
    @Mapping(target = "status", source = "state.status")
    @Mapping(target = "networks", source = "networkSettings.networks", qualifiedByName = "networksOf")
    @Mapping(target = "exitCode", ignore = true)
    @Mapping(target = "ports", ignore = true)
    ContainerDTO mapInspectToDTO(InspectContainerResponse container);

    @Mapping(target = "id", source = "response.id")
    @Mapping(target = "name", source = "name")
    @Mapping(target = "image", source = "image")
    @Mapping(target = "labels", source = "labels")
    @Mapping(target = "state", source = "state")
    @Mapping(target = "command", ignore = true)
    @Mapping(target = "created", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "exitCode", ignore = true)
    @Mapping(target = "ports", ignore = true)
    @Mapping(target = "mounts", ignore = true)
    @Mapping(target = "networks", ignore = true)
    ContainerDTO mapCreatedToDTO(CreateContainerResponse response, String name, String image,
                                 Map<String, String> labels, ContainerState state);

    @Mapping(target = "protocol", source = "type")
    ContainerPortDTO mapPortToDTO(ContainerPort port);

    @Mapping(target = "readWrite", source = "rw")
    ContainerMountDTO mapMountToDTO(ContainerMount mount);

    @Mapping(target = "destination", source = "destination.path")
    @Mapping(target = "readWrite", source = "RW")
    ContainerMountDTO mapInspectMountToDTO(InspectContainerResponse.Mount mount);

    @AfterMapping
    default void withExitCode(InspectContainerResponse container, @MappingTarget ContainerDTO dto) {
        if (container.getState() != null && !dto.getState().isAlive()) {
            dto.setExitCode(container.getState().getExitCodeLong());
        }
    }

    @Named("stateOf")
    default ContainerState stateOf(String dockerState) {
        if (StringUtils.isBlank(dockerState)) {
            return ContainerState.UNKNOWN;
        }
        return switch (dockerState.toLowerCase()) {
            case "created" -> ContainerState.CREATED;
            case "running" -> ContainerState.RUNNING;
            case "paused" -> ContainerState.PAUSED;
            case "restarting" -> ContainerState.RESTARTING;
            case "removing" -> ContainerState.REMOVING;
            case "exited" -> ContainerState.EXITED;
            case "dead" -> ContainerState.DEAD;
            default -> ContainerState.UNKNOWN;
        };
    }

    @Named("networksOf")
    default List<ContainerNetworkDTO> networksOf(Map<String, ContainerNetwork> networks) {
        if (networks == null) {
            return List.of();
        }
        return networks.entrySet().stream()
                .map(entry -> new ContainerNetworkDTO(entry.getKey(),
                        entry.getValue() == null ? null : entry.getValue().getIpAddress()))
                .toList();
    }

    @Named("firstName")
    default String firstName(String[] names) {
        return names == null || names.length == 0 ? null : stripSlash(names[0]);
    }

    @Named("stripSlash")
    default String stripSlash(String name) {
        return StringUtils.removeStart(name, "/");
    }

    @Named("joined")
    default String joined(String[] parts) {
        return parts == null ? null : String.join(" ", parts);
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
