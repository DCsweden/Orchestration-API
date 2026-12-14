package bio.cosy.featurecloud.orchestration.service.docker;

import bio.cosy.featurecloud.orchestration.api.orchestration.volume.dto.VolumeDTO;
import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.docker.DockerVolumeType;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.service.docker.mapper.DockerVolumeMapper;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationVolumeService;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.InspectVolumeResponse;
import com.github.dockerjava.api.command.WaitContainerResultCallback;
import com.github.dockerjava.api.exception.DockerException;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Mount;
import com.github.dockerjava.api.model.MountType;
import io.quarkus.logging.Log;
import io.smallrye.common.annotation.Identifier;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Default;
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
import java.util.Objects;
import java.util.Optional;

import static bio.cosy.featurecloud.orchestration.service.OrchestrationVolumeFacade.VOLUME_PATH;

@ApplicationScoped
@Default
@Identifier("docker")
public class DockerVolumeService implements OrchestrationVolumeService {

    private static final String UTILITY_IMAGE = "alpine:latest";

    @Inject
    ContainerConfig containerConfig;

    @Inject
    DockerClient dockerClient;

    @Inject
    DockerAppService dockerAppService;

    @Inject
    DockerVolumeMapper volumeMapper;

    // the local driver limits the size only where the volume root supports quotas
    private volatile boolean quotaSupported = true;

    @Override
    public List<VolumeDTO> findVolumes(Map<String, String> labels, boolean unusedOnly) {
        var command = dockerClient.listVolumesCmd().withFilter("label", LabelsHelper.toFilters(labels));
        if (unusedOnly) {
            command.withDanglingFilter(true);
        }
        List<InspectVolumeResponse> volumes = Objects.requireNonNullElse(command.exec().getVolumes(), List.of());
        return volumes.stream().map(volumeMapper::mapVolumeToDTO).toList();
    }

    @Override
    public Optional<VolumeDTO> findVolume(String name) {
        try {
            return Optional.of(volumeMapper.mapVolumeToDTO(dockerClient.inspectVolumeCmd(name).exec()));
        } catch (NotFoundException e) {
            return Optional.empty();
        }
    }

    @Override
    public VolumeDTO createVolume(String name, Map<String, String> labels) {
        if (quotaSupported) {
            try {
                return createVolume(name, labels, Map.of("size", containerConfig.volume().size()));
            } catch (DockerException e) {
                if (!StringUtils.contains(e.getMessage(), "no quota support")) {
                    throw e;
                }
                // asked once, the answer does not change while the daemon runs
                quotaSupported = false;
                Log.warnf("Docker volumes are not limited to %s, the volume root has no quota support", containerConfig.volume().size());
            }
        }
        return createVolume(name, labels, Map.of());
    }

    private VolumeDTO createVolume(String name, Map<String, String> labels, Map<String, String> options) {
        return volumeMapper.mapCreatedToDTO(dockerClient.createVolumeCmd().withName(name).withLabels(labels).withDriverOpts(options).exec());
    }

    @Override
    public boolean removeVolume(String name) {
        try {
            dockerClient.removeVolumeCmd(name).exec();
            return true;
        } catch (NotFoundException e) {
            return false;
        }
    }

    @Override
    public void runInVolumes(Map<String, String> volumesByPath, String command) throws Exception {
        runCopy(volumeMounts(volumesByPath), command);
    }

    @Override
    public void runWithUpload(Map<String, String> volumesByPath, Path file, String command) throws Exception {
        List<Mount> mounts = volumeMounts(volumesByPath);
        if (!usesTransferVolume()) {
            mounts.add(hostMount(file.getParent().toAbsolutePath().toString(), VOLUME_PATH.get(DockerVolumeType.DATA)));
            runCopy(mounts, command);
            return;
        }
        Path staged = Paths.get(containerConfig.fileTransferVolume().path().orElseThrow()).resolve(file.getFileName().toString());
        Files.createDirectories(staged.getParent());
        Files.move(file, staged, StandardCopyOption.REPLACE_EXISTING);
        chmodReadableForAll(staged);
        try {
            mounts.add(transferMount());
            runCopy(mounts, command);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    @Override
    public void runWithDownload(Map<String, String> volumesByPath, Path directory, String command) throws Exception {
        List<Mount> mounts = volumeMounts(volumesByPath);
        String dirName = directory.getFileName().toString();
        if (!usesTransferVolume()) {
            mounts.add(hostMount(directory.toAbsolutePath().toString(), VOLUME_PATH.get(DockerVolumeType.DATA) + "/" + dirName));
            runCopy(mounts, command);
            return;
        }
        Path staged = Paths.get(containerConfig.fileTransferVolume().path().orElseThrow(), dirName);
        try {
            Files.createDirectories(staged);
            mounts.add(transferMount());
            runCopy(mounts, command);
            FileUtils.copyDirectory(staged.toFile(), directory.toFile());
        } finally {
            FileUtils.deleteQuietly(staged.toFile());
        }
    }

    public static Mount volumeMount(String volumeName, DockerVolumeType type) {
        return volumeMount(volumeName, VOLUME_PATH.get(type));
    }

    private static Mount volumeMount(String volumeName, String path) {
        return new Mount()
                .withType(MountType.VOLUME)
                .withSource(volumeName)
                .withTarget(path);
    }

    private static List<Mount> volumeMounts(Map<String, String> volumesByPath) {
        List<Mount> mounts = new ArrayList<>();
        volumesByPath.forEach((path, volumeName) -> mounts.add(volumeMount(volumeName, path)));
        return mounts;
    }

    private static Mount hostMount(String hostPath, String path) {
        return new Mount()
                .withType(MountType.BIND)
                .withSource(hostPath)
                .withTarget(path)
                .withReadOnly(false);
    }

    // the transfer volume holds the staged files at its root
    private Mount transferMount() {
        return volumeMount(containerConfig.fileTransferVolume().name().orElseThrow(), VOLUME_PATH.get(DockerVolumeType.DATA));
    }

    private boolean usesTransferVolume() {
        ContainerConfig.FileTransferVolume volume = containerConfig.fileTransferVolume();
        if (volume.name().isPresent() != volume.path().isPresent()) {
            throw new IllegalStateException("container.file-transfer-volume needs both name and path, or neither");
        }
        return volume.name().isPresent();
    }

    private void runCopy(List<Mount> mounts, String command) throws Exception {
        dockerAppService.loadApplicationImage(UTILITY_IMAGE);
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
            Log.infof("Copy finished: container=%s exitCode=%d", containerId, exitCode);
            if (exitCode != 0) {
                logContainerOutput(containerId);
                throw new IllegalStateException("Copy failed with exit code " + exitCode + ": " + command);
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

    private void chmodReadableForAll(Path p) {
        try {
            if (Files.getFileAttributeView(p, PosixFileAttributeView.class) == null) return;
            Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rw-rw-rw-"));
        } catch (Exception ignored) {
            // best-effort
        }
    }
}
