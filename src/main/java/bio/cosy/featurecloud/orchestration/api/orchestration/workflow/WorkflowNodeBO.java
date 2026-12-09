package bio.cosy.featurecloud.orchestration.api.orchestration.workflow;

import bio.cosy.featurecloud.orchestration.api.orchestration.container.ContainerLifecycleBO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.ContainerRunAO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.ContainerRunEntity;
import bio.cosy.featurecloud.orchestration.api.orchestration.workflow.actions.WorkflowNodeInputActionDTO;
import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;
import bio.cosy.featurecloud.orchestration.docker.DockerVolumeType;
import bio.cosy.featurecloud.orchestration.execution.AppExecutionService;
import bio.cosy.featurecloud.orchestration.execution.AppInstance;
import bio.cosy.featurecloud.orchestration.execution.AppRun;
import bio.cosy.featurecloud.orchestration.execution.VolumeExecutionService;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;

@ApplicationScoped
public class WorkflowNodeBO {

    @Inject
    AppExecutionService appExecutionService;

    @Inject
    VolumeExecutionService volumeExecutionService;

    @Inject
    ContainerRunAO containerRunAO;

    @Inject
    ContainerLifecycleBO containerLifecycleBO;

    public AppRun startContainer(StartWorkflowNodeDTO createDTO) {
        Log.infof("Starting workflow node: %d in workflow: %d",
                createDTO.getWorkflowNodeId(), createDTO.getWorkflowId());

        ContainerNetworkAccess access = ContainerNetworkAccess.of(
                createDTO.getNeedsInternetAccess(),
                createDTO.getNeedsHostAccess(),
                createDTO.getNeedsFederatedLearningAccess());
        // Checked before anything is created so a misconfigured orchestrator does not leave a
        // started container behind that can never reach what it needs
        appExecutionService.ensureNetworkAccessConfigured(access);
        appExecutionService.ensureExternalSourceSupported(createDTO.getExternalSource());
        containerLifecycleBO.removeLeftovers(
                appExecutionService.getCurrentWorkflowNode(createDTO.getWorkflowId(), createDTO.getWorkflowNodeId()).map(AppInstance::id),
                createDTO.getContainerName());
        appExecutionService.ensureImageAvailable(createDTO.getAppImage());

        AppRun response;
        ContainerRunEntity run = containerRunAO.create(createDTO);

        try {
            Log.info("Volumes required for this container - preparing input and output volumes");
            String outputVolumeName = ensureOutputVolume(createDTO);
            //First output, then input to ensure data consistency
            String inputVolumeName = ensureInputVolume(createDTO);
            response = appExecutionService.startApplication(createDTO, inputVolumeName, outputVolumeName);

            appExecutionService.connectNetworks(response.id(), access);
            appExecutionService.connectExternalSource(response.id(), createDTO.getExternalSource());
        } catch (Exception e) {
            Log.errorf(e, "Failed to start container for workflow %d node %d (image %s, name %s): %s",
                    createDTO.getWorkflowId(), createDTO.getWorkflowNodeId(),
                    createDTO.getAppImage(), createDTO.getContainerName(), e.getMessage());
            throw e;
        }

        Log.infof("Container started successfully with ID: %s", response.id());
        containerLifecycleBO.markStarted(run.getId(), response.id());
        return response;
    }

    //All previous containers must be runned to ensure data consistency,
    private String ensureInputVolume(StartWorkflowNodeDTO createDTO) {
        Log.infof("Setting up input volume for workflow %d node %d", createDTO.getWorkflowId(), createDTO.getWorkflowNodeId());
        String newVolumeName = volumeExecutionService.ensureVolume(createDTO.getWorkflowId(), DockerVolumeType.INPUT, createDTO.getInputVolumeName());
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
        String prevVolumeName = prevInput.getOutputVolumeName(workflowId);
        if (!volumeExecutionService.volumeExists(prevVolumeName)) {
            throw new NotFoundException("Previous output volume not found: " + prevVolumeName);
        }
        try {
            Log.infof("Moving data from previous output volume %s to new input volume %s", prevVolumeName, newVolumeName);
            volumeExecutionService.copyBetweenVolumes(prevVolumeName, prevInput.getOriginalFileName(), newVolumeName, prevInput.getNewFileName());
        } catch (Exception e) {
            Log.errorf(e, "Failed to move data between volumes: %s", e.getMessage());
            throw new BadRequestException("Could not copy input file " + prevInput.getOriginalFileName()
                    + " from workflow node " + prevInput.getInputNodeId(), e);
        }
    }

    private String ensureOutputVolume(StartWorkflowNodeDTO createDTO) {
        Log.infof("Setting up output volume for workflow %d node %d", createDTO.getWorkflowId(), createDTO.getWorkflowNodeId());
        String newVolumeName = volumeExecutionService.ensureVolume(createDTO.getWorkflowId(), DockerVolumeType.OUTPUT, createDTO.getOutputVolumeName());
        Log.infof("Created output volume: %s", newVolumeName);
        return newVolumeName;
    }

    public void stopContainerStep(String step, boolean removeVolumes) {
        appExecutionService.getByStepLabel(step)
                .forEach(container -> containerLifecycleBO.stopContainer(container.id(), removeVolumes));
    }
}
