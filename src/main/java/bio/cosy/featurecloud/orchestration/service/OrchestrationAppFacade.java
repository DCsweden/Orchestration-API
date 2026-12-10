package bio.cosy.featurecloud.orchestration.service;

import bio.cosy.featurecloud.orchestration.api.orchestration.container.StartAppDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.StartPipelineDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.ContainerDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.workflow.StartWorkflowNodeDTO;
import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import io.quarkus.logging.Log;
import io.smallrye.common.annotation.Identifier;
import io.smallrye.mutiny.Multi;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import jakarta.ws.rs.NotFoundException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@ApplicationScoped
@Typed(OrchestrationAppFacade.class)
public class OrchestrationAppFacade implements OrchestrationAppService {

    @Inject
    @Any
    Instance<OrchestrationAppService> runtimes;

    @Inject
    ContainerConfig containerConfig;

    OrchestrationAppService runtime;

    // container.runtime picks the implementation with the same @Identifier
    @PostConstruct
    void selectRuntime() {
        String identifier = containerConfig.runtime().identifier();
        runtime = runtimes.select(Identifier.Literal.of(identifier)).get();
        Log.infof("Container runtime: %s", identifier);
    }

    @Override
    public void loadApplicationImage(String imageName) throws Exception {
        runtime.loadApplicationImage(imageName);
    }

    @Override
    public ContainerDTO startApplication(StartAppDTO dto) {
        return runtime.startApplication(dto);
    }

    @Override
    public ContainerDTO startApplication(StartWorkflowNodeDTO dto, String inputVolumeName, String outputVolumeName) {
        return runtime.startApplication(dto, inputVolumeName, outputVolumeName);
    }

    @Override
    public ContainerDTO createPipeline(StartPipelineDTO dto, Boolean hostRemove) {
        return runtime.createPipeline(dto, hostRemove);
    }

    @Override
    public String startFlnet(String image, String directory, Map<String, String> labels, List<String> command) {
        return runtime.startFlnet(image, directory, labels, command);
    }

    @Override
    public void startContainer(String containerId) {
        runtime.startContainer(containerId);
    }

    @Override
    public void stopContainer(String containerId) {
        runtime.stopContainer(containerId);
    }

    @Override
    public boolean removeApplication(String containerId) {
        return runtime.removeApplication(containerId);
    }

    public List<ContainerDTO> listOwned() {
        return runtime.listByLabels(LabelsHelper.createLabels());
    }

    @Override
    public List<ContainerDTO> listByLabels(Map<String, String> labels) {
        return runtime.listByLabels(labels);
    }

    public Optional<ContainerDTO> findByLabels(Map<String, String> labels) {
        return runtime.listByLabels(labels).stream().findFirst();
    }

    @Override
    public Optional<ContainerDTO> findById(String containerId) {
        return runtime.findById(containerId);
    }

    public ContainerDTO loadById(String containerId) {
        return runtime.findById(containerId)
                .orElseThrow(() -> new NotFoundException("Container with ID " + containerId + " not found"));
    }

    @Override
    public Optional<ContainerDTO> findInspected(String containerId) {
        return runtime.findInspected(containerId);
    }

    @Override
    public Optional<ContainerDTO> findOwnedByName(String name) {
        return runtime.findOwnedByName(name);
    }

    @Override
    public Multi<String> streamLogs(String containerId) {
        return runtime.streamLogs(containerId);
    }
}
