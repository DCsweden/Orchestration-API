package bio.cosy.featurecloud.orchestration.service;

import bio.cosy.featurecloud.orchestration.api.orchestration.volume.ContainerRunVolumeAO;
import bio.cosy.featurecloud.orchestration.api.orchestration.volume.dto.VolumeDTO;
import bio.cosy.featurecloud.orchestration.docker.DockerLabels;
import bio.cosy.featurecloud.orchestration.docker.DockerVolumeType;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.helper.NamingService;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationVolumeService;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import jakarta.ws.rs.NotFoundException;
import org.apache.commons.lang3.StringUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@ApplicationScoped
@Typed(OrchestrationVolumeFacade.class)
public class OrchestrationVolumeFacade extends OrchestrationRuntime<OrchestrationVolumeService> implements OrchestrationVolumeService {

    public static final Map<DockerVolumeType, String> VOLUME_PATH = Map.of(
            DockerVolumeType.INPUT, "/mnt/input",
            DockerVolumeType.OUTPUT, "/mnt/output",
            DockerVolumeType.DATA, "/mnt/data"
    );

    @Inject
    ContainerRunVolumeAO containerRunVolumeAO;

    public List<VolumeDTO> listVolumes() {
        Log.info("Listing all FeatureCloud volumes");
        List<VolumeDTO> volumes = runtime.findVolumes(LabelsHelper.createLabels(), false);
        Log.infof("Found %d FeatureCloud volumes", volumes.size());
        return volumes;
    }

    public void cleanupWorkflowVolumes(Long workflowId) {
        Map<String, String> labels = LabelsHelper.createLabelsWorkflow(workflowId);
        Log.infof("Finding workflow volumes for cleanup: labels=%s", labels);
        List<VolumeDTO> volumes = runtime.findVolumes(labels, true);
        if (volumes.isEmpty()) {
            Log.infof("No volumes found for workflow %d", workflowId);
        }
        for (VolumeDTO volume : volumes) {
            Log.infof("Found volume %s for workflow %d", volume.getName(), workflowId);
            removeVolume(volume.getName());
        }
    }

    public VolumeDTO getVolume(String name) {
        Log.infof("Inspecting volume: %s", name);
        return runtime.findVolume(name).orElseThrow(() -> new NotFoundException("Volume " + name + " does not exist"));
    }

    @Override
    public boolean removeVolume(String name) {
        try {
            Optional<VolumeDTO> volume = runtime.findVolume(name);
            if (volume.isPresent() && !LabelsHelper.isOwned(volume.get().getLabels())) {
                Log.warnf("Refusing volume removal: volume=%s expectedSystem=%s actualSystem=%s", name,
                        NamingService.getSystemName(), volume.get().getLabels() == null ? null
                                : volume.get().getLabels().get(DockerLabels.SYSTEM_NAME.toString()));
                return false;
            }
            Log.infof("Removing volume=%s system_name=%s", name, NamingService.getSystemName());
            if (volume.isEmpty() || !runtime.removeVolume(name)) {
                Log.warnf("Volume %s is already removed (system_name=%s)", name, NamingService.getSystemName());
            } else {
                Log.infof("Successfully removed volume: %s", name);
            }
            containerRunVolumeAO.markRemoved(name);
            return true;
        } catch (Exception e) {
            containerRunVolumeAO.markRemovalFailed(name);
            Log.warnf("Failed to remove volume %s: %s", name, e.getMessage());
            return false;
        }
    }

    public void removeAllVolumes() {
        Log.info("Removing all FeatureCloud volumes");
        List<VolumeDTO> volumes = listVolumes();
        for (VolumeDTO volume : volumes) {
            removeVolume(volume.getName());
        }
        Log.info("Volume cleanup completed");
    }

    public VolumeDTO createVolume(String volumeName) {
        Log.infof("Creating new volume with name: %s", volumeName);
        return createVolume(volumeName, LabelsHelper.createLabels());
    }

    public VolumeDTO createVolume(Long workflowId, DockerVolumeType dockerVolumeType, String name) {
        Log.infof("Creating new %s volume '%s' for workflow: %d", dockerVolumeType, name, workflowId);
        Map<String, String> labels = LabelsHelper.createLabelsWorkflow(workflowId);
        labels.put(DockerLabels.FEATURE_CLOUD_VOLUME_TYPE.toString(), dockerVolumeType.toString());
        return createVolume(name, labels);
    }

    @Override
    public VolumeDTO createVolume(String name, Map<String, String> labels) {
        containerRunVolumeAO.findOrCreate(name);
        try {
            VolumeDTO volume = runtime.createVolume(name, labels);
            containerRunVolumeAO.markCreated(name);
            return volume;
        } catch (RuntimeException e) {
            containerRunVolumeAO.markCreationFailed(name);
            throw e;
        }
    }

    public void moveDataFromInputToOutput(String volumeName, String outputVolumeName) throws Exception {
        requireVolumeName(volumeName);
        Log.infof("Moving data from volume '%s' to output volume '%s'", volumeName, outputVolumeName);
        runtime.runInVolumes(inputAndOutput(volumeName, outputVolumeName),
                buildCopyCommand(VOLUME_PATH.get(DockerVolumeType.INPUT) + "/.", VOLUME_PATH.get(DockerVolumeType.OUTPUT) + "/"));
    }

    public void moveFileToVolume(String volumeName, String outputVolumeName, String prevName, String newName) throws Exception {
        requireVolumeName(volumeName);
        Log.infof("Moving file '%s' from volume '%s' to '%s' in volume '%s'", prevName, volumeName, newName, outputVolumeName);
        runtime.runInVolumes(inputAndOutput(volumeName, outputVolumeName),
                buildCopyCommand(VOLUME_PATH.get(DockerVolumeType.INPUT) + "/" + prevName,
                        VOLUME_PATH.get(DockerVolumeType.OUTPUT) + "/" + newName));
    }

    public void moveDataToWorkspace(String volumeName, Path file, String outputFilename) throws Exception {
        requireVolumeName(volumeName);
        if (!Files.exists(file)) {
            throw new IllegalArgumentException("File does not exist: " + file.toAbsolutePath());
        }

        createVolume(volumeName);
        String fileName = file.getFileName().toString();
        Log.infof("Moving file '%s' to volume workspace '%s'", fileName, volumeName);
        runtime.runWithUpload(Map.of(VOLUME_PATH.get(DockerVolumeType.OUTPUT), volumeName), file,
                buildCopyCommand(VOLUME_PATH.get(DockerVolumeType.DATA) + "/" + fileName,
                        VOLUME_PATH.get(DockerVolumeType.OUTPUT) + "/" + outputFilename));
    }

    public void moveDataToHost(String volumeName, String hostDataPath) throws Exception {
        requireVolumeName(volumeName);

        getVolume(volumeName);
        Log.infof("Moving data from volume '%s' to host path '%s'", volumeName, hostDataPath);
        Path directory = Paths.get(hostDataPath);
        String target = VOLUME_PATH.get(DockerVolumeType.DATA) + "/" + directory.getFileName() + "/";
        runtime.runWithDownload(Map.of(VOLUME_PATH.get(DockerVolumeType.INPUT), volumeName), directory,
                "mkdir -p " + shellQuote(target) + "; " + buildCopyCommand(VOLUME_PATH.get(DockerVolumeType.INPUT) + "/.", target));
    }

    @Override
    public List<VolumeDTO> findVolumes(Map<String, String> labels, boolean unusedOnly) {
        return runtime.findVolumes(labels, unusedOnly);
    }

    @Override
    public Optional<VolumeDTO> findVolume(String name) {
        return runtime.findVolume(name);
    }

    @Override
    public void runInVolumes(Map<String, String> volumesByPath, String command) throws Exception {
        runtime.runInVolumes(volumesByPath, command);
    }

    @Override
    public void runWithUpload(Map<String, String> volumesByPath, Path file, String command) throws Exception {
        runtime.runWithUpload(volumesByPath, file, command);
    }

    @Override
    public void runWithDownload(Map<String, String> volumesByPath, Path directory, String command) throws Exception {
        runtime.runWithDownload(volumesByPath, directory, command);
    }

    private Map<String, String> inputAndOutput(String inputVolumeName, String outputVolumeName) {
        return Map.of(VOLUME_PATH.get(DockerVolumeType.INPUT), inputVolumeName,
                VOLUME_PATH.get(DockerVolumeType.OUTPUT), outputVolumeName);
    }

    private void requireVolumeName(String volumeName) {
        if (StringUtils.isBlank(volumeName)) {
            throw new IllegalArgumentException("volumeName is empty");
        }
    }

    private String buildCopyCommand(String inputPath, String outputPath) {
        if (StringUtils.isBlank(inputPath)) {
            throw new IllegalArgumentException("inputPath is empty");
        }
        if (StringUtils.isBlank(outputPath)) {
            throw new IllegalArgumentException("outputPath is empty");
        }
        return "set -e; cp -a " + shellQuote(inputPath) + " " + shellQuote(outputPath)
                + getChownUserCommand(outputPath).map(chown -> "; " + chown).orElse("");
    }

    private String shellQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private Optional<String> getChownUserCommand(String path) {
        if (path == null || path.isBlank()) {
            return Optional.empty();
        }

        List<String> users = containerConfig.fileTransfer().grantUsers()
                .map(list -> list.stream().filter(s -> s != null && !s.isBlank()).toList())
                .orElse(List.of());

        List<String> groups = containerConfig.fileTransfer().grantGroup()
                .map(list -> list.stream().filter(s -> s != null && !s.isBlank()).toList())
                .orElse(List.of());

        if (users.isEmpty()) {
            return Optional.empty();
        }
        String defaultGroup = groups.isEmpty() ? null : groups.get(0);

        List<String> parts = new ArrayList<>();
        for (int i = 0; i < users.size(); i++) {
            String u = users.get(i);

            String g = null;
            if (!groups.isEmpty()) {
                g = (i < groups.size()) ? groups.get(i) : defaultGroup;
            }
            String target = shellQuote(path);
            if (g == null || g.isBlank()) {
                parts.add("chown -R " + u + " " + target + " 2>/dev/null || true");
            } else {
                parts.add("chown -R " + u + ":" + g + " " + target + " 2>/dev/null || true");
            }
            parts.add("chmod -R 777 " + target + " 2>/dev/null || true");
        }
        String command = String.join("; ", parts);
        Log.infof("Create chown command for users %s and groups %s: %s", users, groups, command);
        return Optional.of(command);
    }
}
