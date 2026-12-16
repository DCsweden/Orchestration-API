package bio.cosy.flnet.orchestration.api.orchestration.container;

import bio.cosy.flnet.orchestration.api.orchestration.OrchestrationEntityStatus;
import bio.cosy.flnet.orchestration.base.BaseDTO;
import io.quarkus.hibernate.orm.panache.common.ProjectedFieldName;
import io.quarkus.runtime.annotations.RegisterForReflection;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.util.Date;

@EqualsAndHashCode(callSuper = true)
@Data
@RegisterForReflection
@NoArgsConstructor
public class ContainerRunDTO extends BaseDTO {

    private Long executionAttemptId;

    private String appImage;

    private String containerName;

    private String containerId;

    private OrchestrationEntityStatus status;

    private Integer exitCode;

    private Boolean removed;

    public ContainerRunDTO(Long id, Date createdAt, Date updatedAt, Long version,
                           Long executionAttemptId,
                           @ProjectedFieldName("image.name") String appImage,
                           @ProjectedFieldName("name") String containerName,
                           String containerId,
                           OrchestrationEntityStatus status,
                           Integer exitCode,
                           Boolean removed) {
        super(id, createdAt, updatedAt, version);
        this.executionAttemptId = executionAttemptId;
        this.appImage = appImage;
        this.containerName = containerName;
        this.containerId = containerId;
        this.status = status;
        this.exitCode = exitCode;
        this.removed = removed;
    }
}
