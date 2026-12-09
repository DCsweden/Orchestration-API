package bio.cosy.featurecloud.orchestration.api.orchestration.workflow;

import bio.cosy.featurecloud.orchestration.api.orchestration.workflow.actions.WorkflowNodeInputActionDTO;
import bio.cosy.featurecloud.orchestration.helper.ContainerNames;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class StartWorkflowNodeDTO {

    @NotNull(message = "workflowNodeId cannot be null")
    private Long workflowNodeId;

    @NotBlank(message = "appImage cannot be blank")
    private String appImage;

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

    private List<String> environments = new ArrayList<>();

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


    public void addEnvironment(String env) {
        if (env != null && !env.isBlank()) {
            environments.add(env);
        }
    }
}
