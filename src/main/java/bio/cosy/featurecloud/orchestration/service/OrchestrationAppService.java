package bio.cosy.featurecloud.orchestration.service;

import bio.cosy.featurecloud.orchestration.api.orchestration.container.StartAppDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.StartPipelineDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.ContainerDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.workflow.StartWorkflowNodeDTO;
import io.smallrye.mutiny.Multi;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface OrchestrationAppService {

    void loadApplicationImage(String imageName) throws Exception;

    ContainerDTO startApplication(StartAppDTO dto);

    ContainerDTO startApplication(StartWorkflowNodeDTO dto, String inputVolumeName, String outputVolumeName);

    ContainerDTO createPipeline(StartPipelineDTO dto, Boolean hostRemove);

    String startFlnet(String image, String directory, Map<String, String> labels, List<String> command);

    void startContainer(String containerId);

    void stopContainer(String containerId);

    boolean removeApplication(String containerId);

    List<ContainerDTO> listByLabels(Map<String, String> labels);

    Optional<ContainerDTO> findById(String containerId);

    Optional<ContainerDTO> findInspected(String containerId);

    Optional<ContainerDTO> findOwnedByName(String name);

    Multi<String> streamLogs(String containerId);
}
