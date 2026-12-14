package bio.cosy.featurecloud.orchestration.api.orchestration.network.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class NetworkDTO {

    private String id;

    private String name;

    private boolean internal;
}
