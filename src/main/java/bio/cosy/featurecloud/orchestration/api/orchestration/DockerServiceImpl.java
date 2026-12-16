package bio.cosy.featurecloud.orchestration.api.orchestration;

import bio.cosy.featurecloud.orchestration.service.OrchestrationCleanupFacade;
import bio.cosy.featurecloud.orchestration.service.OrchestrationInfoFacade;
import bio.cosy.featurecloud.orchestration.api.info.ContainerRuntimeInfoDTO;
import bio.cosy.featurecloud.orchestration.service.OrchestrationRegistryFacade;
import com.github.dockerjava.api.exception.NotModifiedException;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;

import static jakarta.ws.rs.core.Response.Status.INTERNAL_SERVER_ERROR;

@ApplicationScoped
public class DockerServiceImpl implements DockerService {

    @Inject
    OrchestrationInfoFacade orchestrationInfoFacade;

    @Inject
    OrchestrationCleanupFacade orchestrationCleanupFacade;

    @Inject
    OrchestrationRegistryFacade orchestrationRegistryFacade;

    @Override
    public ContainerRuntimeInfoDTO getInfo() {
        return orchestrationInfoFacade.loadInfo();
    }

    @Override
    public RegistryImagesDTO getRegistryImages() {
        return orchestrationRegistryFacade.getRegistryImages();
    }

    @Override
    public boolean imageExistsInRegistry(String name) {
        return orchestrationRegistryFacade.imageExistsInRegistry(name);
    }

    @Override
    public String resolveToolImage(String slug, String commitHash) {
        return orchestrationRegistryFacade.resolveToolImage(slug, commitHash);
    }

    @Override
    public Response removeLocalImage(String name) {
        orchestrationCleanupFacade.removeImage(name);
        return Response.noContent().build();
    }

    @Override
    public Response cleanupWorkflow(Long workflowId) {
        try {
            orchestrationCleanupFacade.cleanupWorkflow(workflowId);
            return Response.ok().build();
        } catch (NotModifiedException e) {
            return Response.ok().build();
        } catch (Exception e) {
            Log.errorf(e, "Error cleaning up workflow %d: %s", workflowId, e.getMessage());
            return Response.status(INTERNAL_SERVER_ERROR)
                    .entity("Could not clean up workflow " + workflowId + ", details are in the orch-api log").build();
        }
    }

    @Override
    public Response cleanupWorkflowNode(Long workflowNodeId) {
        try {
            orchestrationCleanupFacade.cleanupWorkflowNode(workflowNodeId);
            return Response.ok().build();
        } catch (NotModifiedException e) {
            return Response.ok().build();
        } catch (Exception e) {
            Log.errorf(e, "Error cleaning up workflow node %d", workflowNodeId);
            return Response.status(INTERNAL_SERVER_ERROR)
                    .entity("Could not clean up workflow node " + workflowNodeId + ", details are in the orch-api log").build();
        }
    }
}
