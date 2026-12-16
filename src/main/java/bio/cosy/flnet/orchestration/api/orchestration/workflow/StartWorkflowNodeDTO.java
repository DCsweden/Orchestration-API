package bio.cosy.flnet.orchestration.api.orchestration.workflow;

import bio.cosy.flnet.orchestration.api.orchestration.workflow.actions.WorkflowNodeInputActionDTO;
import bio.cosy.flnet.orchestration.base.BaseStartDTO;
import bio.cosy.flnet.orchestration.helper.ContainerNames;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.ArrayList;
import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
public class StartWorkflowNodeDTO extends BaseStartDTO {

    @NotNull(message = "workflowNodeId cannot be null")
    private Long workflowNodeId;

    @NotNull(message = "workflowId cannot be null")
    private Long workflowId;

    private List<WorkflowNodeInputActionDTO> inputs = new ArrayList<>();

    private Boolean isFistNode = false;
    private Boolean isLastNode = false;

    //Network settings
    private Boolean needsInternetAccess = false;
    private Boolean needsHostAccess = false;
    private Boolean needsFederatedLearningAccess = false;

    private Boolean enableRemoteResultSaving = false;

    // container of an external database joined to the app's network
    private String externalSource;

    public String getContainerName() {
        return ContainerNames.workflowNodeContainer(workflowId, workflowNodeId);
    }

    public String getInputVolumeName() {
        return ContainerNames.inputVolume(workflowId, workflowNodeId);
    }

    public String getOutputVolumeName() {
        return ContainerNames.outputVolume(workflowId, workflowNodeId);
    }
}
