package bio.cosy.featurecloud.orchestration.api.info;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class ContainerRuntimeInfoDTO {

    // docker or kubernetes
    private String runtime;

    private String version;

    // docker host name; kubernetes node names
    private String name;

    private Integer nodes;

    private String operatingSystem;

    private String kernelVersion;

    private String architecture;

    private Integer cores;

    private Long memoryBytes;

    // kubernetes: pods of the namespace
    private Integer containersRunning;

    // null where the runtime has no paused state
    private Integer containersPaused;

    private Integer containersStopped;

    private Integer containersTotal;

    private Integer images;

    private List<ContainerRuntimeDetailDTO> details = new ArrayList<>();
}
