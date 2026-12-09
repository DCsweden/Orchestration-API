package bio.cosy.featurecloud.orchestration.api.orchestration.workflow;

import bio.cosy.featurecloud.orchestration.api.orchestration.container.ContainerLifecycleBO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.ContainerRunAO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.ContainerRunEntity;
import bio.cosy.featurecloud.orchestration.api.orchestration.workflow.actions.WorkflowNodeInputActionDTO;
import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;
import bio.cosy.featurecloud.orchestration.docker.DockerVolumeType;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.service.DockerAppService;
import bio.cosy.featurecloud.orchestration.service.DockerNetworkExternalDBService;
import bio.cosy.featurecloud.orchestration.service.DockerNetworkService;
import bio.cosy.featurecloud.orchestration.service.DockerPullService;
import bio.cosy.featurecloud.orchestration.service.DockerVolumeService;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.command.InspectVolumeResponse;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;

@ApplicationScoped
public class WorkflowNodeBO {

    @Inject
    DockerVolumeService dockerVolumeService;

    @Inject
    DockerAppService dockerAppService;

    @Inject
    DockerPullService dockerPullService;

    @Inject
    ContainerRunAO containerRunAO;

    @Inject
    ContainerLifecycleBO containerLifecycleBO;

    @Inject
    DockerNetworkService dockerNetworkService;

    @Inject
    DockerNetworkExternalDBService dockerNetworkExternalDBService;

    public CreateContainerResponse startContainer(StartWorkflowNodeDTO createDTO) {
        Log.infof("Starting workflow node: %d in workflow: %d",
                createDTO.getWorkflowNodeId(), createDTO.getWorkflowId());

        ContainerNetworkAccess access = ContainerNetworkAccess.of(
                createDTO.getNeedsInternetAccess(),
                createDTO.getNeedsHostAccess(),
                createDTO.getNeedsFederatedLearningAccess());
        // Checked before anything is created so a misconfigured orchestrator does not leave a
        // started container behind that can never reach what it needs
        dockerNetworkService.ensureAccessIsConfigured(access);
        containerLifecycleBO.removeLeftovers(
                dockerAppService.findByLabels(LabelsHelper.createLabelsForWorkflowNode(createDTO.getWorkflowId(), createDTO.getWorkflowNodeId())),
                createDTO.getContainerName());
        dockerPullService.loadApplicationImage(createDTO.getAppImage());

        CreateContainerResponse response;
        ContainerRunEntity run = containerRunAO.create(createDTO);

        try {
            Log.info("Volumes required for this container - preparing input and output volumes");
            String outputVolumeName = ensureOutputVolume(createDTO);
            //First output, then input to ensure data consistency
            String inputVolumeName = ensureInputVolume(createDTO);
            response = dockerAppService.startApplication(createDTO, inputVolumeName, outputVolumeName);

            dockerNetworkService.connectContainerToNetworks(response.getId(), access);
            dockerNetworkExternalDBService.connectExternalSource(response.getId(), createDTO.getExternalSource());
        } catch (Exception e) {
            Log.errorf(e, "Failed to start container for workflow %d node %d (image %s, name %s): %s",
                    createDTO.getWorkflowId(), createDTO.getWorkflowNodeId(),
                    createDTO.getAppImage(), createDTO.getContainerName(), e.getMessage());
            throw e;
        }

        Log.infof("Container started successfully with ID: %s", response.getId());
        containerLifecycleBO.markStarted(run.getId(), response.getId());
        return response;
    }

    //All previous containers must be runned to ensure data consistency,
    private String ensureInputVolume(StartWorkflowNodeDTO createDTO) {
        Log.infof("Setting up input volume for workflow %d node %d", createDTO.getWorkflowId(), createDTO.getWorkflowNodeId());
        String newVolumeName = dockerVolumeService.createVolume(createDTO.getWorkflowId(), DockerVolumeType.INPUT, createDTO.getInputVolumeName()).getName();
        Log.infof("Created input volume: %s", newVolumeName);

        if (createDTO.getIsFistNode()) {
            Log.debug("First workflow step - no data migration needed for input volume");
            return newVolumeName;
        }

        ensurePreviousVolumes(createDTO);
        return newVolumeName;
    }

    private void ensurePreviousVolumes(StartWorkflowNodeDTO createDTO) {

        for (WorkflowNodeInputActionDTO inputAction : createDTO.getInputs()) {
            ensurePreviousVolume(createDTO.getInputVolumeName(), inputAction, createDTO.getWorkflowId());
        }
    }

    private void ensurePreviousVolume(String newVolumeName, WorkflowNodeInputActionDTO prevInput, Long workflowId) {
        Log.infof("Checking previous output volume %s for data migration to new input volume %s",
                prevInput.getOutputVolumeName(workflowId), newVolumeName);
        String prevVolumeName = prevInput.getOutputVolumeName(workflowId);
        InspectVolumeResponse volume = dockerVolumeService.getVolume(prevVolumeName);
        if (volume == null) {
            Log.warnf("Previous output volume %s not found for data migration", prevVolumeName);
            throw new NotFoundException("Previous output volume not found: " + prevVolumeName);
        }

        try {
            Log.infof("Moving data from previous output volume %s to new input volume %s", prevVolumeName, newVolumeName);
            dockerVolumeService.moveFileToVolume(prevVolumeName, newVolumeName, prevInput.getOriginalFileName(), prevInput.getNewFileName());
        } catch (Exception e) {
            Log.errorf("Failed to move data between volumes: %s", e.getMessage());
            throw new BadRequestException(e.getMessage());
        }
        if (prevInput.isLastUsage()) {
            //Log.infof("Removing previous output volume: %s", prevVolumeName);
            //^dockerVolumeService.removeVolume(prevVolumeName);
        }
    }

    private String ensureOutputVolume(StartWorkflowNodeDTO createDTO) {
        Log.infof("Setting up output volume for workflow %d node %d", createDTO.getWorkflowId(), createDTO.getWorkflowNodeId());
        String newVolumeName = dockerVolumeService.createVolume(createDTO.getWorkflowId(), DockerVolumeType.OUTPUT, createDTO.getOutputVolumeName()).getName();
        Log.infof("Created output volume: %s", newVolumeName);
        return newVolumeName;
    }

    public void stopContainerStep(String step, boolean removeVolumes) {
        dockerAppService.listByLabels(LabelsHelper.createLabelsForStepSearch(step))
                .forEach(container -> containerLifecycleBO.stopContainer(container.getId(), removeVolumes));
    }
}
