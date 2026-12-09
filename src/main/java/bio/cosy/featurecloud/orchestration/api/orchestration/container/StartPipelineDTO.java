package bio.cosy.featurecloud.orchestration.api.orchestration.container;

import bio.cosy.featurecloud.orchestration.helper.ContainerNames;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class StartPipelineDTO {

    @NotNull(message = "pipelineId cannot be null")
    private Long pipelineId;

    @NotBlank(message = "appImage cannot be blank")
    private String appImage;

    private List<String> environments = new ArrayList<>();

    @NotNull(message = "runMode cannot be null")
    private PipelineRunMode runMode = PipelineRunMode.ALL;

    public String getContainerName() {
        return ContainerNames.pipelineContainer(pipelineId);
    }

    public void addEnvironment(String env) {
        if (env != null && !env.isBlank()) {
            environments.add(env);
        }
    }

}
