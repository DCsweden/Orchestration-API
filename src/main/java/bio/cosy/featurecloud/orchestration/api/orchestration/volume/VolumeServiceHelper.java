package bio.cosy.featurecloud.orchestration.api.orchestration.volume;

import bio.cosy.featurecloud.orchestration.service.DockerVolumeService;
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
    DockerVolumeService dockerVolumeService;

    public Response moveIntoVolume(String name, Path file, String fileName) {
        Log.infof("Uploading file %s to volume %s", fileName, name);
        try {
            dockerVolumeService.moveDataToWorkspace(name, file, fileName);
            return Response.noContent().build();
        } catch (Exception e) {
            Log.errorf(e, "Upload of %s into volume %s failed", fileName, name);
            return Response.status(Response.Status.BAD_REQUEST).build();
        }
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
