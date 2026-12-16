package bio.cosy.featurecloud.orchestration.api.info;

import bio.cosy.featurecloud.orchestration.config.ContainerRuntime;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

// Info on the whole container runtime orch runs on, not a single container
@Data
public class ContainerRuntimeInfoDTO {

    private ContainerRuntime runtime;

    private String version;

    // docker host name; kubernetes node names
    private String name;

    // docker: always 1 (the host); kubernetes: cluster nodes
    private Integer nodes;

    private String operatingSystem;

    private String kernelVersion;

    private String architecture;

    private Integer cores;

    private Long memoryBytes;

    // container counts include ones not started by orch, e.g. local-learning-api
    // docker: all containers on the host; kubernetes: pods of the namespace
    private Integer containersRunning;

    // null where the runtime has no paused state
    private Integer containersPaused;

    private Integer containersStopped;

    private Integer containersTotal;

    private Integer images;

    private List<ContainerRuntimeDetailDTO> details = new ArrayList<>();
}
