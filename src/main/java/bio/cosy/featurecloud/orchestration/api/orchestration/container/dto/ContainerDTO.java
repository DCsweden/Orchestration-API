package bio.cosy.featurecloud.orchestration.api.orchestration.container.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Data
public class ContainerDTO {

    private String id;

    private String name;

    private String image;

    private String command;

    private Long created;

    private ContainerState state = ContainerState.UNKNOWN;

    private String status;

    private Long exitCode;

    private Map<String, String> labels = new HashMap<>();

    private List<ContainerPortDTO> ports = new ArrayList<>();

    private List<ContainerMountDTO> mounts = new ArrayList<>();

    private List<ContainerNetworkDTO> networks = new ArrayList<>();
}
