package bio.cosy.featurecloud.orchestration.api.info;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class ContainerRuntimeDetailDTO {

    private String section;

    private String label;

    private String value;
}
