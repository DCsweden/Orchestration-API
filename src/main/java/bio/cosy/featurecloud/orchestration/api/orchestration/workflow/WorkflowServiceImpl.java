package bio.cosy.featurecloud.orchestration.api.orchestration.workflow;

import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.CreateContainerResponseDTO;
import bio.cosy.featurecloud.orchestration.service.OrchestrationCleanupFacade;
import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.docker.DockerVolumeType;
import bio.cosy.featurecloud.orchestration.helper.ContainerNetworkEnv;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import io.vertx.core.http.HttpServerRequest;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;

import static bio.cosy.featurecloud.orchestration.service.OrchestrationVolumeFacade.VOLUME_PATH;

@ApplicationScoped
public class WorkflowServiceImpl implements WorkflowService {

    @Inject
    WorkflowNodeBO workflowNodeBO;

    @Inject
    OrchestrationCleanupFacade orchestrationCleanupFacade;

    @Inject
    HttpServerRequest request;

    @Inject
    ContainerConfig containerConfig;

    @Inject
    ContainerNetworkEnv containerNetworkEnv;

    @Override
    public CreateContainerResponseDTO startWorkflow(StartWorkflowNodeDTO createDTO, boolean changeUrl, String path, Integer port) {
        String host = containerConfig.host().override().orElse(request.remoteAddress().host());
        if (changeUrl) {
            containerNetworkEnv.getNetworkEnvVariables(port, path, host,
                            createDTO.getNeedsFederatedLearningAccess())
                    .forEach(createDTO::addEnvironment);
            createDTO.addEnv("DATA_DIR", VOLUME_PATH.get(DockerVolumeType.INPUT));
            createDTO.addEnv("ENABLE_LOCAL_RESULT_SAVING", true);
            createDTO.addEnv("ENABLE_REMOTE_RESULT_SAVING", Boolean.TRUE.equals(createDTO.getEnableRemoteResultSaving()));
            createDTO.addEnv("OUTPUT_DIR", VOLUME_PATH.get(DockerVolumeType.OUTPUT));
            createDTO.addEnv("SEND_CONSOLE_LOG", true);
            createDTO.addEnv("DEV_MODE", false);
        }
        return new CreateContainerResponseDTO(workflowNodeBO.startContainer(createDTO).getId());
    }

    @Override
    public Response cleanupWorkflow(String containerId, boolean cleanup, boolean runInBackground) {
        return cleanup(() -> orchestrationCleanupFacade.cleanupContainer(containerId, cleanup), runInBackground);
    }

    @Override
    public Response cleanupWorkflowStep(String appId, boolean cleanup, boolean runInBackground) {
        return cleanup(() -> workflowNodeBO.stopContainerStep(appId, cleanup), runInBackground);
    }

    private Response cleanup(Runnable stop, boolean runInBackground) {
        if (!runInBackground) {
            stop.run();
            return Response.ok().build();
        }
        Uni.createFrom().voidItem()
                .invoke(stop)
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .subscribe().with(
                        ignored -> {
                        },
                        failure -> Log.error("Background cleanup failed", failure));
        return Response.accepted().build();
    }
}
