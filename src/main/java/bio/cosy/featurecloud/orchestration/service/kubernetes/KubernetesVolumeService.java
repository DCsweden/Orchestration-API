package bio.cosy.featurecloud.orchestration.service.kubernetes;

import bio.cosy.featurecloud.orchestration.api.orchestration.volume.dto.VolumeDTO;
import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.docker.DockerVolumeType;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationVolumeService;
import bio.cosy.featurecloud.orchestration.service.kubernetes.mapper.KubernetesVolumeMapper;
import io.fabric8.kubernetes.api.model.PersistentVolumeClaim;
import io.fabric8.kubernetes.api.model.PersistentVolumeClaimBuilder;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.Quantity;
import io.fabric8.kubernetes.api.model.Volume;
import io.fabric8.kubernetes.api.model.VolumeBuilder;
import io.fabric8.kubernetes.api.model.VolumeMount;
import io.fabric8.kubernetes.api.model.VolumeMountBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.ExecWatch;
import io.fabric8.kubernetes.client.dsl.PodResource;
import io.fabric8.kubernetes.client.dsl.Resource;
import io.quarkus.logging.Log;
import io.smallrye.common.annotation.Identifier;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.commons.io.FileUtils;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static bio.cosy.featurecloud.orchestration.service.OrchestrationVolumeFacade.VOLUME_PATH;

@ApplicationScoped
@Identifier("kubernetes")
public class KubernetesVolumeService implements OrchestrationVolumeService {

    private static final String UTILITY_IMAGE = "alpine:latest";

    private static final String HELPER_CONTAINER = "helper";

    @Inject
    KubernetesClient kubernetesClient;

    @Inject
    ContainerConfig containerConfig;

    @Inject
    KubernetesVolumeMapper volumeMapper;

    @Override
    public List<VolumeDTO> findVolumes(Map<String, String> labels, boolean unusedOnly) {
        Set<String> mounted = unusedOnly ? mountedClaims() : Set.of();
        return kubernetesClient.persistentVolumeClaims().withLabels(labels).list().getItems().stream()
                .filter(claim -> !mounted.contains(claim.getMetadata().getName()))
                .map(volumeMapper::mapClaimToDTO)
                .toList();
    }

    @Override
    public Optional<VolumeDTO> findVolume(String name) {
        return Optional.ofNullable(claimOf(name).get()).map(volumeMapper::mapClaimToDTO);
    }

    @Override
    public VolumeDTO createVolume(String name, Map<String, String> labels) {
        PersistentVolumeClaim existing = claimOf(name).get();
        if (existing != null) {
            return volumeMapper.mapClaimToDTO(existing);
        }
        PersistentVolumeClaim claim = new PersistentVolumeClaimBuilder()
                .withNewMetadata()
                .withName(KubernetesAppService.resourceNameOf(name))
                .withLabels(labels)
                .addToAnnotations(KubernetesVolumeMapper.NAME_KEY, name)
                .endMetadata()
                .withNewSpec()
                .withAccessModes("ReadWriteOnce")
                .withStorageClassName(containerConfig.volume().storageClass().orElse(null))
                .withNewResources()
                .addToRequests("storage", new Quantity(containerConfig.volume().size()))
                .endResources()
                .endSpec()
                .build();
        return volumeMapper.mapClaimToDTO(kubernetesClient.persistentVolumeClaims().resource(claim).create());
    }

    @Override
    public boolean removeVolume(String name) {
        return !claimOf(name).delete().isEmpty();
    }

    @Override
    public void runInVolumes(Map<String, String> volumesByPath, String command) throws Exception {
        String podName = startHelper(volumesByPath);
        try {
            exec(podName, command);
        } finally {
            removeHelper(podName);
        }
    }

    @Override
    public void runWithUpload(Map<String, String> volumesByPath, Path file, String command) throws Exception {
        String podName = startHelper(volumesByPath);
        try {
            String target = VOLUME_PATH.get(DockerVolumeType.DATA) + "/" + file.getFileName();
            if (!helper(podName).file(target).upload(file)) {
                throw new IllegalStateException("Upload of " + file + " to helper pod " + podName + " failed");
            }
            exec(podName, command);
        } finally {
            removeHelper(podName);
        }
    }

    @Override
    public void runWithDownload(Map<String, String> volumesByPath, Path directory, String command) throws Exception {
        String podName = startHelper(volumesByPath);
        try {
            exec(podName, command);
            String source = VOLUME_PATH.get(DockerVolumeType.DATA) + "/" + directory.getFileName();
            for (String file : exec(podName, "cd '" + source + "' && find . -type f").lines().toList()) {
                String relative = file.substring(2);
                Path target = directory.resolve(relative).normalize();
                if (!target.startsWith(directory)) {
                    throw new IllegalStateException("File " + file + " leaves the download directory");
                }
                Files.createDirectories(target.getParent());
                try (InputStream in = helper(podName).file(source + "/" + relative).read()) {
                    FileUtils.copyInputStreamToFile(in, target.toFile());
                }
            }
        } finally {
            removeHelper(podName);
        }
    }

    private PodResource helper(String podName) {
        return kubernetesClient.pods().withName(podName);
    }

    private Resource<PersistentVolumeClaim> claimOf(String name) {
        return kubernetesClient.persistentVolumeClaims().withName(KubernetesAppService.resourceNameOf(name));
    }

    private Set<String> mountedClaims() {
        return kubernetesClient.pods().list().getItems().stream()
                .filter(pod -> pod.getSpec() != null && pod.getSpec().getVolumes() != null)
                .flatMap(pod -> pod.getSpec().getVolumes().stream())
                .filter(volume -> volume.getPersistentVolumeClaim() != null)
                .map(volume -> volume.getPersistentVolumeClaim().getClaimName())
                .collect(Collectors.toSet());
    }

    private String startHelper(Map<String, String> volumesByPath) {
        List<Volume> volumes = new ArrayList<>();
        List<VolumeMount> mounts = new ArrayList<>();
        volumes.add(new VolumeBuilder().withName("data").withNewEmptyDir().endEmptyDir().build());
        mounts.add(new VolumeMountBuilder().withName("data").withMountPath(VOLUME_PATH.get(DockerVolumeType.DATA)).build());
        volumesByPath.forEach((path, volumeName) -> {
            String volume = "volume-" + volumes.size();
            volumes.add(new VolumeBuilder()
                    .withName(volume)
                    .withNewPersistentVolumeClaim()
                    .withClaimName(KubernetesAppService.resourceNameOf(volumeName))
                    .endPersistentVolumeClaim()
                    .build());
            mounts.add(new VolumeMountBuilder().withName(volume).withMountPath(path).build());
        });
        Pod pod = new PodBuilder()
                .withNewMetadata()
                .withGenerateName("fl-volume-helper-")
                .withLabels(LabelsHelper.createLabels())
                .endMetadata()
                .withNewSpec()
                .withRestartPolicy("Never")
                .withVolumes(volumes)
                .addNewContainer()
                .withName(HELPER_CONTAINER)
                .withImage(UTILITY_IMAGE)
                .withImagePullPolicy("IfNotPresent")
                .withCommand("sh", "-c", "sleep 3600")
                .withVolumeMounts(mounts)
                .endContainer()
                .endSpec()
                .build();
        String podName = kubernetesClient.pods().resource(pod).create().getMetadata().getName();
        Log.infof("Started volume helper pod %s for %s", podName, volumesByPath);
        try {
            helper(podName).waitUntilCondition(running -> running != null && running.getStatus() != null
                            && "Running".equals(running.getStatus().getPhase()),
                    containerConfig.pullTimeout().toMillis() + TimeUnit.MINUTES.toMillis(2), TimeUnit.MILLISECONDS);
        } catch (RuntimeException e) {
            removeHelper(podName);
            throw new IllegalStateException("Volume helper pod " + podName + " did not start: " + e.getMessage(), e);
        }
        return podName;
    }

    private void removeHelper(String podName) {
        helper(podName).withGracePeriod(0).delete();
    }

    private String exec(String podName, String command) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exitCode;
        try (ExecWatch watch = helper(podName).inContainer(HELPER_CONTAINER)
                .writingOutput(out)
                .writingError(err)
                .exec("sh", "-c", command)) {
            // no timeout, like the docker copy
            exitCode = Objects.requireNonNullElse(watch.exitCode().get(), -1);
        }
        Log.infof("Volume command finished: pod=%s exitCode=%d", podName, exitCode);
        if (exitCode != 0) {
            Log.errorf("Output of failed volume command in pod %s:\n%s", podName, err.toString(StandardCharsets.UTF_8));
            throw new IllegalStateException("Volume command failed with exit code " + exitCode + ": " + command);
        }
        return out.toString(StandardCharsets.UTF_8);
    }
}
