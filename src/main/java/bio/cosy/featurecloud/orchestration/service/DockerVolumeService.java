package bio.cosy.featurecloud.orchestration.service;


import bio.cosy.featurecloud.orchestration.api.orchestration.volume.ContainerRunVolumeAO;
import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.docker.DockerLabels;
import bio.cosy.featurecloud.orchestration.docker.DockerVolumeType;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.helper.NamingService;
import bio.cosy.featurecloud.orchestration.service.docker.DockerAppService;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.CreateVolumeResponse;
import com.github.dockerjava.api.command.InspectVolumeResponse;
import com.github.dockerjava.api.command.WaitContainerResultCallback;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Mount;
import com.github.dockerjava.api.model.MountType;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.StringUtils;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@ApplicationScoped
public class DockerVolumeService {

    public static final Map<DockerVolumeType, String> VOLUME_PATH = Map.of(
            DockerVolumeType.INPUT, "/mnt/input",
            DockerVolumeType.OUTPUT, "/mnt/output",
            DockerVolumeType.DATA, "/mnt/data"
    );

    private static final String UTILITY_IMAGE = "alpine:latest";

    @Inject
    ContainerConfig containerConfig;

    @Inject
    DockerClient dockerClient;

    @Inject
    DockerAppService dockerAppService;

    @Inject
    ContainerRunVolumeAO containerRunVolumeAO;


    public List<InspectVolumeResponse> listVolumes() {
        Log.info("Listing all FeatureCloud volumes");
        List<InspectVolumeResponse> volumes = dockerClient.listVolumesCmd()
                .withFilter("label", LabelsHelper.toFilters(LabelsHelper.createLabels()))
                .exec()
                .getVolumes();

        Log.infof("Found %d FeatureCloud volumes", volumes.size());
        return volumes;
    }

    public void cleanupWorkflowVolumes(Long workflowId) {
        Log.infof("Searching for volume in workflow %d", workflowId);
        Map<String, String> serviceLabels = LabelsHelper.createLabelsWorkflow(workflowId);
        List<String> filters = LabelsHelper.toFilters(serviceLabels);
        Log.infof("Finding workflow volumes for cleanup: labels=%s", serviceLabels);

        List<InspectVolumeResponse> volumes = dockerClient.listVolumesCmd()
                .withDanglingFilter(true)
                .withFilter("label", filters)
                .exec()
                .getVolumes();

        if (volumes != null && !volumes.isEmpty()) {
            for (InspectVolumeResponse volume : volumes) {
                Log.infof("Found volume %s for workflow %d", volume.getName(), workflowId);
                removeVolume(volume.getName());
                Log.infof("volume %s for workflow %d removed", volume.getName(), workflowId);
            }
        } else {
            Log.infof("No volumes found for workflow %d", workflowId);
        }
    }


    public InspectVolumeResponse getVolume(String name) {
        Log.infof("Inspecting volume: %s", name);
        InspectVolumeResponse volume = dockerClient.inspectVolumeCmd(name).exec();
        Log.debugf("Volume details: name=%s, driver=%s", volume.getName(), volume.getDriver());
        return volume;
    }

    public void removeVolume(String name) {
        try {
            InspectVolumeResponse volume = dockerClient.inspectVolumeCmd(name).exec();
            if (!LabelsHelper.isOwned(volume.getLabels())) {
                Log.warnf("Refusing volume removal: volume=%s expectedSystem=%s actualSystem=%s", name,
                        NamingService.getSystemName(), volume.getLabels() == null ? null
                                : volume.getLabels().get(DockerLabels.SYSTEM_NAME.toString()));
                return;
            }
            Log.infof("Removing volume=%s system_name=%s", name, NamingService.getSystemName());
            dockerClient.removeVolumeCmd(name)
                    .exec();
            containerRunVolumeAO.markRemoved(name);
            Log.infof("Successfully removed volume: %s", name);
        } catch (NotFoundException e) {
            containerRunVolumeAO.markRemoved(name);
            Log.warnf("Volume %s is already removed (system_name=%s)", name, NamingService.getSystemName());
        } catch (Exception e) {
            containerRunVolumeAO.markRemovalFailed(name);
            Log.warnf("Failed to remove volume %s: %s", name, e.getMessage());
        }
    }

    public void removeAllVolumes() {
        Log.info("Removing all FeatureCloud volumes");
        List<InspectVolumeResponse> volumes = listVolumes();
        Log.infof("Found %d volumes to remove", volumes.size());

        for (InspectVolumeResponse vol : volumes) {
            removeVolume(vol.getName());
        }

        Log.info("Volume cleanup completed");
    }


    public CreateVolumeResponse createVolume(String volumeName) {
        Log.infof("Creating new volume with name: %s", volumeName);
        return createTrackedVolume(volumeName, LabelsHelper.createLabels());
    }

    public CreateVolumeResponse createVolume(Long workflowId, DockerVolumeType dockerVolumeType, String name) {
        Log.infof("Creating new %s volume '%s' for workflow: %d", dockerVolumeType, name, workflowId);

        Map<String, String> labels = LabelsHelper.createLabelsWorkflow(workflowId);
        labels.put(DockerLabels.FEATURE_CLOUD_VOLUME_TYPE.toString(), dockerVolumeType.toString());

        CreateVolumeResponse volume = createTrackedVolume(name, labels);
        Log.infof("Volume '%s' created successfully for workflow %d", name, workflowId);
        return volume;
    }

    private CreateVolumeResponse createTrackedVolume(String name, Map<String, String> labels) {
        containerRunVolumeAO.findOrCreate(name);
        try {
            CreateVolumeResponse volume = dockerClient.createVolumeCmd()
                    .withName(name)
                    .withLabels(labels)
                    .exec();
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
        runCopy(List.of(volumeMount(volumeName, DockerVolumeType.INPUT), volumeMount(outputVolumeName, DockerVolumeType.OUTPUT)),
                VOLUME_PATH.get(DockerVolumeType.INPUT) + "/.",
                VOLUME_PATH.get(DockerVolumeType.OUTPUT) + "/");
    }

    public void moveFileToVolume(String volumeName, String outputVolumeName, String prevName, String newName) throws Exception {
        requireVolumeName(volumeName);
        Log.infof("Moving file '%s' from volume '%s' to '%s' in volume '%s'", prevName, volumeName, newName, outputVolumeName);
        runCopy(List.of(volumeMount(volumeName, DockerVolumeType.INPUT), volumeMount(outputVolumeName, DockerVolumeType.OUTPUT)),
                VOLUME_PATH.get(DockerVolumeType.INPUT) + "/" + prevName,
                VOLUME_PATH.get(DockerVolumeType.OUTPUT) + "/" + newName);
    }

    public void moveDataToWorkspace(String volumeName, Path file, String outputFilename) throws Exception {
        requireVolumeName(volumeName);
        if (!Files.exists(file)) {
            throw new IllegalArgumentException("File does not exist: " + file.toAbsolutePath());
        }
        // Docker would create a missing volume without labels when the transfer container mounts it,
        // so it would not be owned and could not be removed. An existing volume keeps its labels.
        createVolume(volumeName);
        String fileName = file.getFileName().toString();
        String target = VOLUME_PATH.get(DockerVolumeType.OUTPUT) + "/" + outputFilename;
        Log.infof("Moving file '%s' to volume workspace '%s'", fileName, volumeName);

        if (!usesTransferVolume()) {
            runCopy(List.of(hostMount(file.getParent().toAbsolutePath().toString()), volumeMount(volumeName, DockerVolumeType.OUTPUT)),
                    VOLUME_PATH.get(DockerVolumeType.DATA) + "/" + fileName, target);
            return;
        }
        Path staged = Paths.get(containerConfig.fileTransferVolume().path().orElseThrow()).resolve(fileName);
        Files.createDirectories(staged.getParent());
        Files.move(file, staged, StandardCopyOption.REPLACE_EXISTING);
        chmodReadableForAll(staged);
        try {
            runCopy(List.of(volumeMount(containerConfig.fileTransferVolume().name().orElseThrow(), DockerVolumeType.INPUT),
                            volumeMount(volumeName, DockerVolumeType.OUTPUT)),
                    VOLUME_PATH.get(DockerVolumeType.INPUT) + "/" + fileName, target);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    public void moveDataToHost(String volumeName, String hostDataPath) throws Exception {
        requireVolumeName(volumeName);
        // Docker can create a missing named volume when the transfer container mounts it.
        // Inspect first so a typo cannot silently export a new, empty volume.
        dockerClient.inspectVolumeCmd(volumeName).exec();
        Log.infof("Moving data from volume '%s' to host path '%s'", volumeName, hostDataPath);
        String source = VOLUME_PATH.get(DockerVolumeType.INPUT) + "/.";

        if (!usesTransferVolume()) {
            runCopy(List.of(volumeMount(volumeName, DockerVolumeType.INPUT), hostMount(hostDataPath)),
                    source, VOLUME_PATH.get(DockerVolumeType.DATA) + "/");
            return;
        }
        String dirName = Paths.get(hostDataPath).getFileName().toString();
        Path staged = Paths.get(containerConfig.fileTransferVolume().path().orElseThrow(), dirName);
        try {
            Files.createDirectories(staged);
            runCopy(List.of(volumeMount(volumeName, DockerVolumeType.INPUT),
                            volumeMount(containerConfig.fileTransferVolume().name().orElseThrow(), DockerVolumeType.OUTPUT)),
                    source, VOLUME_PATH.get(DockerVolumeType.OUTPUT) + "/" + dirName + "/");
            FileUtils.copyDirectory(staged.toFile(), Paths.get(hostDataPath).toFile());
        } finally {
            FileUtils.deleteQuietly(staged.toFile());
        }
    }

    private boolean usesTransferVolume() {
        ContainerConfig.FileTransferVolume volume = containerConfig.fileTransferVolume();
        if (volume.name().isPresent() != volume.path().isPresent()) {
            throw new IllegalStateException("container.file-transfer-volume needs both name and path, or neither");
        }
        return volume.name().isPresent();
    }

    private static void requireVolumeName(String volumeName) {
        if (StringUtils.isBlank(volumeName)) {
            throw new IllegalArgumentException("volumeName is empty");
        }
    }

    public static Mount volumeMount(String volumeName, DockerVolumeType type) {
        return new Mount()
                .withType(MountType.VOLUME)
                .withSource(volumeName)
                .withTarget(VOLUME_PATH.get(type));
    }

    private static Mount hostMount(String hostPath) {
        return new Mount()
                .withType(MountType.BIND)
                .withSource(hostPath)
                .withTarget(VOLUME_PATH.get(DockerVolumeType.DATA))
                .withReadOnly(false);
    }

    private void runCopy(List<Mount> mounts, String source, String target) throws Exception {
        dockerAppService.loadApplicationImage(UTILITY_IMAGE);
        String command = buildCopyCommand(source, target);
        Log.debugf("Copy command: %s", command);
        String containerId = dockerClient.createContainerCmd(UTILITY_IMAGE)
                .withHostConfig(HostConfig.newHostConfig().withMounts(mounts))
                .withEntrypoint("sh", "-c")
                .withCmd(command)
                .exec()
                .getId();
        try {
            dockerClient.startContainerCmd(containerId).exec();
            int exitCode = dockerClient.waitContainerCmd(containerId)
                    .exec(new WaitContainerResultCallback())
                    .awaitStatusCode();
            Log.infof("Copy %s -> %s finished: container=%s exitCode=%d", source, target, containerId, exitCode);
            if (exitCode != 0) {
                logContainerOutput(containerId);
                throw new IllegalStateException("Copy " + source + " -> " + target + " failed with exit code " + exitCode);
            }
        } finally {
            if (!dockerAppService.removeApplication(containerId)) {
                Log.warnf("Failed to remove copy container %s", containerId);
            }
        }
    }

    private void logContainerOutput(String containerId) {
        ByteArrayOutputStream logStream = new ByteArrayOutputStream();
        try {
            dockerClient.logContainerCmd(containerId)
                    .withStdOut(true)
                    .withStdErr(true)
                    .withTimestamps(true)
                    .exec(new ResultCallback.Adapter<Frame>() {
                        @Override
                        public void onNext(Frame frame) {
                            logStream.writeBytes(frame.getPayload());
                        }
                    })
                    .awaitCompletion();
            Log.errorf("Logs from failed container %s:\n%s", containerId, logStream.toString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            Log.errorf("Failed to retrieve logs for container %s: %s", containerId, e.getMessage());
        }
    }

    // one script for the sh -c entrypoint; set -e makes a failed cp the exit code, chown and chmod stay best effort
    private String buildCopyCommand(String inputPath, String outputPath) {
        if (inputPath == null || inputPath.isBlank()) {
            throw new IllegalArgumentException("inputPath is empty");
        }
        if (outputPath == null || outputPath.isBlank()) {
            throw new IllegalArgumentException("outputPath is empty");
        }

        return "set -e; cp -a " + shellQuote(inputPath) + " " + shellQuote(outputPath)
                + getChownUserCommand(outputPath).map(chown -> "; " + chown).orElse("");
    }

    private static String shellQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private void chmodReadableForAll(Path p) {
        try {
            if (Files.getFileAttributeView(p, PosixFileAttributeView.class) == null) return;
            Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rw-rw-rw-")); // 644
        } catch (Exception ignored) {
            // best-effort
        }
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
