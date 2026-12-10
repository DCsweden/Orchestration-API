package bio.cosy.featurecloud.orchestration.api.orchestration.volume;

import bio.cosy.featurecloud.orchestration.docker.DockerVolumeType;
import bio.cosy.featurecloud.orchestration.execution.VolumeAdminService;
import bio.cosy.featurecloud.orchestration.execution.VolumeExecutionService;
import bio.cosy.featurecloud.orchestration.helper.ContainerNames;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@ApplicationScoped
public class VolumeServiceHelper {

    @Inject
    VolumeAdminService volumeAdminService;

    @Inject
    VolumeExecutionService volumeExecutionService;

    public Response moveIntoVolume(String name, Path file, String fileName) {
        Log.infof("Uploading file %s to volume %s", fileName, name);
        try {
            volumeAdminService.uploadFile(name, file, fileName);
            return Response.noContent().build();
        } catch (Exception e) {
            Log.errorf(e, "Upload of %s into volume %s failed", fileName, name);
            return Response.status(Response.Status.BAD_REQUEST).build();
        }
    }

    // created before the copy: the backend would create a missing volume without the workflow labels,
    // so the workflow cleanup would not find it, and labels cannot be added later
    public String createWorkflowVolume(Long workflowId, Long workflowNodeId, DockerVolumeType type) {
        String name = type == DockerVolumeType.INPUT
                ? ContainerNames.inputVolume(workflowId, workflowNodeId)
                : ContainerNames.outputVolume(workflowId, workflowNodeId);
        return volumeExecutionService.ensureVolume(workflowId, type, name);
    }

    public void deleteQuietly(Path file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            Log.warnf("Could not delete temp file %s", file);
        }
    }
}
