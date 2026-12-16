package bio.cosy.flnet.orchestration.api.orchestration.container;

import bio.cosy.flnet.orchestration.base.BaseStartDTO;
import bio.cosy.flnet.orchestration.helper.ContainerNames;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
public class StartAppDTO extends BaseStartDTO {

    @NotNull(message = "identifier cannot be null")
    private Long identifier;

    @NotNull(message = "groupId cannot be null")
    private Long groupId;

    private Boolean needsInternetAccess = false;
    private Boolean needsHostAccess = false;

    public String getContainerName() {
        return ContainerNames.appContainer(groupId, identifier);
    }
}
