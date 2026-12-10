package bio.cosy.featurecloud.orchestration.api.orchestration.container.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class ContainerNetworkDTO {

    private String name;

    private String ipAddress;
}
