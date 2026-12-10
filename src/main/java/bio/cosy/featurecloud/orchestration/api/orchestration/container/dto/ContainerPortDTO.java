package bio.cosy.featurecloud.orchestration.api.orchestration.container.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class ContainerPortDTO {

    private Integer privatePort;

    // null when not published on the host
    private Integer publicPort;

    // tcp, udp or sctp
    private String protocol;
}
