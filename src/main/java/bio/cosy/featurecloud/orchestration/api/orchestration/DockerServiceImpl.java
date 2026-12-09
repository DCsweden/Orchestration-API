package bio.cosy.featurecloud.orchestration.api.orchestration;

import bio.cosy.featurecloud.orchestration.service.DockerCleanupService;
import bio.cosy.featurecloud.orchestration.service.DockerOrchestration;
import bio.cosy.featurecloud.orchestration.service.DockerRegistryService;
import com.github.dockerjava.api.exception.NotModifiedException;
import com.github.dockerjava.api.model.Info;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;

import static jakarta.ws.rs.core.Response.Status.INTERNAL_SERVER_ERROR;

@ApplicationScoped
public class DockerServiceImpl implements DockerService {

    @Inject
    DockerOrchestration dockerOrchestration;

    @Inject
    DockerCleanupService dockerCleanupService;

    @Inject
    DockerRegistryService dockerRegistryService;

    @Override
    public Info getInfo() {
        return dockerOrchestration.getInfo();
    }

    @Override
    public RegistryImagesDTO getRegistryImages() {
        return dockerRegistryService.getRegistryImages();
    }

    @Override
    public boolean imageExistsInRegistry(String name) {
        return dockerRegistryService.imageExistsInRegistry(name);
    }

    @Override
    public String resolveToolImage(String slug, String commitHash) {
        return dockerRegistryService.resolveToolImage(slug, commitHash);
    }

    @Override
    public Response removeLocalImage(String name) {
        dockerCleanupService.removeImage(name);
        return Response.noContent().build();
    }

    @Override
    public Response cleanupWorkflow(Long workflowId) {
        try {
            dockerCleanupService.cleanupWorkflow(workflowId);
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
            dockerCleanupService.cleanupWorkflowNode(workflowNodeId);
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
