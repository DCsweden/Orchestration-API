package bio.cosy.featurecloud.orchestration.api.orchestration;

import bio.cosy.featurecloud.orchestration.api.info.ContainerRuntimeInfoDTO;
import io.quarkus.security.Authenticated;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;


@Path("/docker")
@Produces("application/json")
@Consumes("application/json")
@Authenticated
@Tag(name = "Docker", description = "Service for getting docker info")
public interface DockerService {

    @GET
    @Path("info")
    @Operation(summary = "Docker host or Kubernetes cluster info")
    @APIResponse(responseCode = "200", description = "info")
    ContainerRuntimeInfoDTO getInfo();

    @GET
    @Path("registry/images")
    @Operation(summary = "List repositories and tags in the configured private registry")
    RegistryImagesDTO getRegistryImages();

    @GET
    @Path("image/exists")
    @Operation(summary = "Check whether an application image exists in its registry")
    boolean imageExistsInRegistry(@QueryParam("name") String name);

    @GET
    @Path("image/resolve")
    @Produces("text/plain")
    @Operation(summary = "Resolve a tool image in the configured build registry")
    String resolveToolImage(@QueryParam("slug") String slug, @QueryParam("commitHash") String commitHash);


    @DELETE
    @Path("image")
    @Operation(summary = "Remove a locally container image")
    Response removeLocalImage(@QueryParam("name") String name);

    @DELETE
    @Path("workflow/{workflowId}/cleanup")
    @Operation(summary = "Cleanup workflow")
    Response cleanupWorkflow(@PathParam("workflowId") Long workflowId);

    @DELETE
    @Path("workflow/node/{workflowNodeId}/cleanup")
    @Operation(summary = "Cleanup workflow")
    Response cleanupWorkflowNode(@PathParam("workflowNodeId") Long workflowNodeId);

}
