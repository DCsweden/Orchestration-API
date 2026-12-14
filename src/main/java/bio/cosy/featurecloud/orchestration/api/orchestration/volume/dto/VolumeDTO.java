package bio.cosy.featurecloud.orchestration.api.orchestration.volume.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class VolumeDTO {

    private String name;

    private Map<String, String> labels;

    // docker volume driver or kubernetes storage class
    private String driver;

    private String mountpoint;

    private Map<String, String> options;
}
