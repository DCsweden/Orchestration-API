package bio.cosy.featurecloud.orchestration.service.interfaces;

import bio.cosy.featurecloud.orchestration.api.orchestration.volume.dto.VolumeDTO;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface OrchestrationVolumeService extends OrchestrationService {

    List<VolumeDTO> findVolumes(Map<String, String> labels, boolean unusedOnly);

    Optional<VolumeDTO> findVolume(String name);

    VolumeDTO createVolume(String name, Map<String, String> labels);

    boolean removeVolume(String name);

    void runInVolumes(Map<String, String> volumesByPath, String command) throws Exception;

    void runWithUpload(Map<String, String> volumesByPath, Path file, String command) throws Exception;

    void runWithDownload(Map<String, String> volumesByPath, Path directory, String command) throws Exception;
}
