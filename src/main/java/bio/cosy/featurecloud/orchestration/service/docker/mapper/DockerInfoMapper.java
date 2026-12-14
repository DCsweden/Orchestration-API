package bio.cosy.featurecloud.orchestration.service.docker.mapper;

import bio.cosy.featurecloud.orchestration.api.info.ContainerRuntimeDetailDTO;
import bio.cosy.featurecloud.orchestration.api.info.ContainerRuntimeInfoDTO;
import bio.cosy.featurecloud.orchestration.helper.QuarkusMappingConfig;
import com.github.dockerjava.api.model.Info;
import org.mapstruct.AfterMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.NullValueCheckStrategy;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Mapper(config = QuarkusMappingConfig.class, nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface DockerInfoMapper {

    @Mapping(target = "runtime", constant = "docker")
    @Mapping(target = "version", source = "serverVersion")
    @Mapping(target = "nodes", constant = "1")
    @Mapping(target = "cores", expression = "java(info.getNCPU())")
    @Mapping(target = "memoryBytes", source = "memTotal")
    @Mapping(target = "containersTotal", source = "containers")
    @Mapping(target = "details", ignore = true)
    ContainerRuntimeInfoDTO mapInfoToDTO(Info info);

    @AfterMapping
    default void withDetails(Info info, @MappingTarget ContainerRuntimeInfoDTO dto) {
        List<ContainerRuntimeDetailDTO> details = dto.getDetails();
        details.add(detail("System overview", "OS type", info.getOsType()));
        details.add(detail("System overview", "System time", info.getSystemTime()));
        details.add(detail("Hardware & limits", "Memory limit", info.getMemoryLimit()));
        details.add(detail("Hardware & limits", "Swap limit", info.getSwapLimit()));
        details.add(detail("Hardware & limits", "OOM kill disable", info.getOomKillDisable()));
        details.add(detail("Hardware & limits", "Goroutines", info.getNGoroutines()));
        details.add(detail("Hardware & limits", "File descriptors", info.getNFd()));
        details.add(detail("Security & runtime", "Security options", info.getSecurityOptions()));
        details.add(detail("Security & runtime", "Isolation mode", info.getIsolation()));
        details.add(detail("Security & runtime", "Runtimes", info.getRuntimes() == null ? null : info.getRuntimes().keySet()));
        details.add(detail("Networking & proxies", "IPv4 forwarding", info.getIPv4Forwarding()));
        details.add(detail("Networking & proxies", "HTTP proxy", info.getHttpProxy()));
        details.add(detail("Networking & proxies", "HTTPS proxy", info.getHttpsProxy()));
        details.add(detail("Networking & proxies", "No proxy", info.getNoProxy()));
        details.add(detail("Storage & drivers", "Docker root dir", info.getDockerRootDir()));
        details.add(detail("Storage & drivers", "Storage driver", info.getDriver()));
        details.add(detail("Storage & drivers", "Logging driver", info.getLoggingDriver()));
        details.add(detail("Storage & drivers", "Driver status", info.getDriverStatuses() == null ? null
                : info.getDriverStatuses().stream().map(line -> String.join(": ", line)).toList()));
        details.add(detail("Registry & plugins", "Registry address", info.getIndexServerAddress()));
        details.add(detail("Registry & plugins", "Insecure registries",
                info.getRegistryConfig() == null ? null : info.getRegistryConfig().getInsecureRegistryCIDRs()));
        Map<String, List<String>> plugins = info.getPlugins() == null ? Map.of() : info.getPlugins();
        for (String type : List.of("Authorization", "Volume", "Log", "Network")) {
            details.add(detail("Registry & plugins", type + " plugins", plugins.get(type)));
        }
    }

    default ContainerRuntimeDetailDTO detail(String section, String label, Object value) {
        String text = switch (value) {
            case null -> null;
            case Boolean flag -> flag ? "Yes" : "No";
            case Collection<?> values -> values.isEmpty() ? null
                    : values.stream().map(String::valueOf).collect(Collectors.joining(", "));
            default -> String.valueOf(value);
        };
        return new ContainerRuntimeDetailDTO(section, label, text);
    }
}
