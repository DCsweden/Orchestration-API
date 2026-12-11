package bio.cosy.featurecloud.orchestration.api.info;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class RuntimeResourcesDTO {

    private Integer cores;

    private Long memoryBytes;

    private Double usedCores;

    private Long usedMemoryBytes;

    private boolean hostLocal;
}
