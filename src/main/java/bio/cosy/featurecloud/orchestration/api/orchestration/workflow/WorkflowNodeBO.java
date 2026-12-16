package bio.cosy.featurecloud.orchestration.api.orchestration.workflow;

import bio.cosy.featurecloud.orchestration.service.OrchestrationCleanupFacade;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.ContainerLifecycleBO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.ContainerRunAO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.ContainerRunEntity;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.ContainerRunType;
import bio.cosy.featurecloud.orchestration.api.orchestration.image.ContainerRunImageEntity;
import bio.cosy.featurecloud.orchestration.api.orchestration.workflow.actions.WorkflowNodeInputActionDTO;
import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;
import bio.cosy.featurecloud.orchestration.docker.VolumeType;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.service.OrchestrationAppFacade;
import bio.cosy.featurecloud.orchestration.service.OrchestrationNetworkExternalDBFacade;
import bio.cosy.featurecloud.orchestration.service.OrchestrationNetworkFacade;
import bio.cosy.featurecloud.orchestration.service.OrchestrationPullFacade;
import bio.cosy.featurecloud.orchestration.service.OrchestrationVolumeFacade;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.ContainerDTO;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;

import java.util.List;

@ApplicationScoped
public class WorkflowNodeBO {

    @Inject
    OrchestrationVolumeFacade orchestrationVolumeFacade;

    @Inject
    OrchestrationAppFacade orchestrationAppFacade;

    @Inject
    OrchestrationPullFacade orchestrationPullFacade;

    @Inject
    ContainerRunAO containerRunAO;

    @Inject
    ContainerLifecycleBO containerLifecycleBO;

    @Inject
    OrchestrationCleanupFacade orchestrationCleanupFacade;

    @Inject
    OrchestrationNetworkFacade orchestrationNetworkFacade;

    @Inject
    OrchestrationNetworkExternalDBFacade orchestrationNetworkExternalDBFacade;

    public ContainerDTO startContainer(StartWorkflowNodeDTO createDTO) {
        Log.infof("Starting workflow node: %d in workflow: %d",
                createDTO.getWorkflowNodeId(), createDTO.getWorkflowId());

        ContainerNetworkAccess access = ContainerNetworkAccess.of(
                createDTO.getNeedsInternetAccess(),
                createDTO.getNeedsHostAccess(),
                createDTO.getNeedsFederatedLearningAccess());
        // Checked before anything is created so a misconfigured orchestrator does not leave a
        // started container behind that can never reach what it needs
        orchestrationNetworkFacade.ensureAccessIsConfigured(access);
        orchestrationNetworkExternalDBFacade.ensureExternalSourceIsAllowed(createDTO.getExternalSource());
        containerLifecycleBO.removeLeftovers(
                orchestrationAppFacade.findByLabels(LabelsHelper.createLabelsForWorkflowNode(createDTO.getWorkflowId(), createDTO.getWorkflowNodeId())),
                createDTO.getContainerName());
        ContainerRunImageEntity image = orchestrationPullFacade.loadApplicationImage(createDTO.getAppImage());

        ContainerDTO response;
        ContainerRunEntity run = containerRunAO.create(createDTO.getContainerName(), ContainerRunType.WORKFLOW_NODE,
                image.getId(), createDTO.getExecutionAttemptId());

        try {
            Log.info("Volumes required for this container - preparing input and output volumes");
            String outputVolumeName = ensureOutputVolume(createDTO);
            //First output, then input to ensure data consistency
            String inputVolumeName = ensureInputVolume(createDTO);
            containerRunAO.linkVolumes(run.getId(), List.of(outputVolumeName, inputVolumeName));
            response = orchestrationAppFacade.startApplication(createDTO, inputVolumeName, outputVolumeName);
            containerRunAO.setContainerId(run.getId(), response.getId());

            orchestrationNetworkFacade.connectContainerToNetworks(response.getId(), access);
            orchestrationNetworkExternalDBFacade.connectExternalSource(response.getId(), createDTO.getExternalSource());
        } catch (Exception e) {
            Log.errorf(e, "Failed to start container for workflow %d node %d (image %s, name %s): %s",
                    createDTO.getWorkflowId(), createDTO.getWorkflowNodeId(),
                    createDTO.getAppImage(), createDTO.getContainerName(), e.getMessage());
            containerLifecycleBO.abortStart(run.getId(), createDTO.getContainerName());
            throw e;
        }

        Log.infof("Container started successfully with ID: %s", response.getId());
        containerLifecycleBO.markStarted(run.getId(), response.getId(), true);
        return response;
    }

    //All previous containers must be runned to ensure data consistency,
    private String ensureInputVolume(StartWorkflowNodeDTO createDTO) {
        Log.infof("Setting up input volume for workflow %d node %d", createDTO.getWorkflowId(), createDTO.getWorkflowNodeId());
        String newVolumeName = orchestrationVolumeFacade.createVolume(createDTO.getWorkflowId(), VolumeType.INPUT, createDTO.getInputVolumeName()).getName();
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
        if (orchestrationVolumeFacade.findVolume(prevVolumeName).isEmpty()) {
            throw new NotFoundException("Previous output volume not found: " + prevVolumeName);
        }
        try {
            Log.infof("Moving data from previous output volume %s to new input volume %s", prevVolumeName, newVolumeName);
            orchestrationVolumeFacade.moveFileToVolume(prevVolumeName, newVolumeName, prevInput.getOriginalFileName(), prevInput.getNewFileName());
        } catch (Exception e) {
            Log.errorf(e, "Failed to move data between volumes: %s", e.getMessage());
            throw new BadRequestException("Could not copy input file " + prevInput.getOriginalFileName()
                    + " from workflow node " + prevInput.getInputNodeId(), e);
        }
    }

    private String ensureOutputVolume(StartWorkflowNodeDTO createDTO) {
        Log.infof("Setting up output volume for workflow %d node %d", createDTO.getWorkflowId(), createDTO.getWorkflowNodeId());
        String newVolumeName = orchestrationVolumeFacade.createVolume(createDTO.getWorkflowId(), VolumeType.OUTPUT, createDTO.getOutputVolumeName()).getName();
        Log.infof("Created output volume: %s", newVolumeName);
        return newVolumeName;
    }

    public void stopContainerStep(String step, boolean removeVolumes) {
        orchestrationAppFacade.listByLabels(LabelsHelper.createLabelsForStepSearch(step))
                .forEach(container -> orchestrationCleanupFacade.cleanupContainer(container.getId(), removeVolumes));
    }
}
