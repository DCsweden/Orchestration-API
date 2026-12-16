package bio.cosy.flnet.orchestration.api.logging;

import bio.cosy.flnet.orchestration.base.BaseDTO;
import io.quarkus.hibernate.orm.panache.common.ProjectedFieldName;
import io.quarkus.runtime.annotations.RegisterForReflection;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@RegisterForReflection
public class ContainerLogDTO extends BaseDTO {

    private Long executionAttemptId;
    private String appImage;

    private String containerName;

    private String containerId;

    String log;

    public ContainerLogDTO(
            @ProjectedFieldName("containerRun.executionAttemptId") Long executionAttemptId,
            @ProjectedFieldName("containerRun.image.name") String appImage,
            @ProjectedFieldName("containerRun.name") String containerName,
            @ProjectedFieldName("containerRun.containerId") String containerId,
            String log
    ) {
        this.executionAttemptId = executionAttemptId;
        this.appImage = appImage;
        this.containerName = containerName;
        this.containerId = containerId;
        this.log = log;
    }
}
