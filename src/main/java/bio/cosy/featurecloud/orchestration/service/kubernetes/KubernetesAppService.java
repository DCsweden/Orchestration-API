package bio.cosy.featurecloud.orchestration.service.kubernetes;

import bio.cosy.featurecloud.orchestration.helper.RegexHelper;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.StartAppDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.StartPipelineDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.ContainerDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.workflow.StartWorkflowNodeDTO;
import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.docker.DockerLabels;
import bio.cosy.featurecloud.orchestration.docker.DockerVolumeType;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationAppService;
import bio.cosy.featurecloud.orchestration.service.kubernetes.mapper.KubernetesContainerMapper;
import io.fabric8.kubernetes.api.model.*;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.KubernetesClientTimeoutException;
import io.fabric8.kubernetes.client.dsl.LogWatch;
import io.quarkus.logging.Log;
import io.smallrye.common.annotation.Identifier;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.commons.lang3.StringUtils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static bio.cosy.featurecloud.orchestration.service.OrchestrationVolumeFacade.VOLUME_PATH;
import static bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationNetworkExternalDBService.EXTERNAL_SOURCE_ALIAS;

@ApplicationScoped
@Identifier("kubernetes")
public class KubernetesAppService implements OrchestrationAppService {

    private static final int REMOVAL_WAIT_SECONDS = 30;
    private static final int MAX_NAME_LENGTH = 63;

    // "-" plus the 5 characters the API server appends to generateName
    private static final int GENERATED_SUFFIX_LENGTH = 6;
    private static final String APP_ID_ENV = "APP_ID=";
    private static final String APP_CONTAINER = "app";

    @Inject
    KubernetesClient kubernetesClient;

    @Inject
    ContainerConfig containerConfig;

    @Inject
    KubernetesContainerMapper containerMapper;

    @Override
    public ContainerDTO startApplication(StartAppDTO dto) {
        Log.infof("Creating pod for group %d in id %d", dto.getGroupId(), dto.getIdentifier());
        Map<String, String> labels = LabelsHelper.createGroupLabels(dto.getIdentifier(), dto.getGroupId());
        return createPod(dto.getContainerName(), dto.getAppImage(), labels, dto.getEnvironments(), List.of(), List.of(), List.of());
    }

    @Override
    public ContainerDTO startApplication(StartWorkflowNodeDTO dto, String inputVolumeName, String outputVolumeName) {
        Log.infof("Creating pod for node %d in workflow %d", dto.getWorkflowNodeId(), dto.getWorkflowId());

        List<Volume> volumes = new ArrayList<>();
        List<VolumeMount> mounts = new ArrayList<>();
        if (StringUtils.isNotBlank(inputVolumeName)) {
            addClaim(volumes, mounts, inputVolumeName, DockerVolumeType.INPUT);
        }
        if (StringUtils.isNotBlank(outputVolumeName)) {
            addClaim(volumes, mounts, outputVolumeName, DockerVolumeType.OUTPUT);
        }

        Map<String, String> labels = LabelsHelper.createLabelsForWorkflowNode(dto.getWorkflowId(), dto.getWorkflowNodeId());
        dto.getEnvironments().stream()
                .filter(env -> env.startsWith(APP_ID_ENV))
                .findFirst()
                .ifPresent(env -> labels.put(DockerLabels.FEATURE_CLOUD_WORKFLOW_STEP.toString(), env.substring(APP_ID_ENV.length())));

        // TRE only: pods are not re-created, so the flnet-db alias of the external source is set now
        List<HostAlias> hostAliases = RegexHelper.hostOfEndpoint(dto.getExternalSource())
                .map(host -> List.of(new HostAliasBuilder().withIp(addressOf(host)).withHostnames(EXTERNAL_SOURCE_ALIAS).build()))
                .orElse(List.of());
        return createPod(dto.getContainerName(), dto.getAppImage(), labels, dto.getEnvironments(), volumes, mounts, hostAliases);
    }

    @Override
    public ContainerDTO createPipeline(StartPipelineDTO dto, Boolean hostRemove) {
        throw new UnsupportedOperationException("Pipelines build images through the docker socket; not available on kubernetes");
    }

    @Override
    public String startFlnet(String image, String directory, Map<String, String> labels, List<String> command) {
        throw new UnsupportedOperationException("FL-Net maintenance runs through the docker socket; not available on kubernetes");
    }

    @Override
    public void startContainer(String containerId) {
        Log.debugf("Pod %s started on creation", containerId);
    }

    @Override
    public void stopContainer(String containerId) {
        Log.infof("Stopping pod: %s", containerId);
        Pod pod = kubernetesClient.pods().withName(containerId).get();
        if (pod == null) {
            Log.warnf("Pod %s is already removed", containerId);
            return;
        }
        String phase = pod.getStatus() == null ? null : pod.getStatus().getPhase();
        if ("Succeeded".equals(phase) || "Failed".equals(phase)) {
            Log.warnf("Pod %s is already stopped", containerId);
            return;
        }
        Long deadline = pod.getSpec().getActiveDeadlineSeconds();
        if (deadline != null && deadline <= 1) {
            Log.warnf("Pod %s is already stopping", containerId);
            return;
        }
        kubernetesClient.pods().withName(containerId)
                .edit(current -> new PodBuilder(current).editSpec().withActiveDeadlineSeconds(1L).endSpec().build());
        Log.infof("Pod %s stops at its deadline", containerId);
    }

    @Override
    public boolean removeApplication(String containerId) {
        Log.infof("Removing pod with ID: %s", containerId);
        try {
            List<StatusDetails> deleted = kubernetesClient.pods().withName(containerId).delete();
            if (deleted.isEmpty()) {
                Log.warnf("Pod %s is already removed", containerId);
                return true;
            }
            kubernetesClient.pods().withName(containerId)
                    .waitUntilCondition(Objects::isNull, REMOVAL_WAIT_SECONDS, TimeUnit.SECONDS);
            Log.infof("Successfully removed pod: %s", containerId);
            return true;
        } catch (KubernetesClientTimeoutException e) {
            Log.errorf("Pod %s was not removed within %d s", containerId, REMOVAL_WAIT_SECONDS);
            return false;
        } catch (KubernetesClientException e) {
            Log.errorf(e, "Failed to remove pod %s: %s", containerId, e.getMessage());
            return false;
        }
    }

    @Override
    public List<ContainerDTO> listByLabels(Map<String, String> labels) {
        List<Pod> pods = kubernetesClient.pods().withLabels(labels).list().getItems();
        Log.debugf("Found %d pods for labels=%s", pods.size(), labels);
        return pods.stream().map(containerMapper::mapPodToDTO).toList();
    }

    @Override
    public Optional<ContainerDTO> findById(String containerId) {
        return Optional.ofNullable(kubernetesClient.pods().withName(containerId).get()).map(containerMapper::mapPodToDTO);
    }

    @Override
    public Optional<ContainerDTO> findInspected(String containerId) {
        return findById(containerId);
    }

    @Override
    public Optional<ContainerDTO> findOwnedByName(String name) {
        return kubernetesClient.pods().withLabel(KubernetesContainerMapper.NAME_KEY, resourceNameOf(name)).list().getItems().stream()
                .map(containerMapper::mapPodToDTO)
                .filter(container -> LabelsHelper.isOwned(container.getLabels()))
                .findFirst();
    }

    @Override
    public Multi<String> streamLogs(String containerId) {
        Log.infof("Retrieving logs from pod: %s", containerId);
        return Multi.createFrom().emitter(emitter -> {
            LogWatch watch;
            try {
                watch = kubernetesClient.pods().withName(containerId).watchLog();
            } catch (KubernetesClientException e) {
                Log.errorf("Failed to set up log streaming for pod %s: %s", containerId, e.getMessage());
                emitter.fail(e);
                return;
            }
            emitter.onTermination(watch::close);
            Infrastructure.getDefaultWorkerPool().execute(() -> {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(watch.getOutput(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        emitter.emit(line + "\n");
                    }
                    Log.infof("Log streaming completed for pod: %s", containerId);
                    emitter.complete();
                } catch (IOException e) {
                    Log.errorf("Error streaming logs from pod %s: %s", containerId, e.getMessage());
                    emitter.fail(e);
                }
            });
        });
    }

    private ContainerDTO createPod(String name, String image, Map<String, String> labels, List<String> environments,
                                   List<Volume> volumes, List<VolumeMount> mounts, List<HostAlias> hostAliases) {
        String labelName = resourceNameOf(name);
        // like docker ids: a replaced container never shares the id of its successor
        String generateName = StringUtils.stripEnd(StringUtils.left(labelName, MAX_NAME_LENGTH - GENERATED_SUFFIX_LENGTH), "-") + "-";
        Log.infof("Creating pod image=%s name=%s labels=%s", image, generateName, labels);
        Map<String, String> podLabels = new HashMap<>(labels);
        podLabels.put(KubernetesContainerMapper.NAME_KEY, labelName);
        Pod pod = new PodBuilder()
                .withNewMetadata()
                .withGenerateName(generateName)
                .withLabels(podLabels)
                .withAnnotations(Map.of(KubernetesContainerMapper.NAME_KEY, name))
                .endMetadata()
                .withNewSpec()
                .withRestartPolicy("Never")
                // apps get no kubernetes API access and no service env vars
                .withAutomountServiceAccountToken(false)
                .withEnableServiceLinks(false)
                .withHostAliases(hostAliases)
                .withVolumes(volumes)
                .addNewContainer()
                .withName(APP_CONTAINER)
                .withImage(image)
                .withImagePullPolicy("IfNotPresent")
                .withEnv(envVarsOf(environments))
                .withVolumeMounts(mounts)
                .withResources(limitedResources())
                .endContainer()
                .endSpec()
                .build();
        return containerMapper.mapPodToDTO(kubernetesClient.pods().resource(pod).create());
    }

    private void addClaim(List<Volume> volumes, List<VolumeMount> mounts, String volumeName, DockerVolumeType type) {
        String volume = type.toString().toLowerCase();
        volumes.add(new VolumeBuilder()
                .withName(volume)
                .withNewPersistentVolumeClaim()
                .withClaimName(resourceNameOf(volumeName))
                .endPersistentVolumeClaim()
                .build());
        mounts.add(new VolumeMountBuilder()
                .withName(volume)
                .withMountPath(VOLUME_PATH.get(type))
                .build());
    }

    private ResourceRequirements limitedResources() {
        Map<String, Quantity> limits = new HashMap<>();
        Map<String, Quantity> requests = new HashMap<>();
        containerConfig.memory().limit().ifPresent(limit -> {
            limits.put("memory", new Quantity(String.valueOf(limit)));
            // docker reserves nothing; without a request the whole limit is reserved and the pod may never be scheduled
            requests.put("memory", new Quantity("0"));
        });
        containerConfig.cpu().shares().ifPresent(shares -> requests.put("cpu", new Quantity(shares * 1000 / 1024 + "m")));
        return new ResourceRequirementsBuilder().withLimits(limits).withRequests(requests).build();
    }

    private static String addressOf(String host) {
        try {
            return InetAddress.getByName(host).getHostAddress();
        } catch (UnknownHostException e) {
            throw new IllegalStateException("External source host " + host + " does not resolve", e);
        }
    }

    private static List<EnvVar> envVarsOf(List<String> environments) {
        if (environments == null) {
            return List.of();
        }
        return environments.stream()
                .map(env -> {
                    int separator = env.indexOf('=');
                    return separator < 0 ? new EnvVar(env, "", null)
                            : new EnvVar(env.substring(0, separator), env.substring(separator + 1), null);
                })
                .toList();
    }

    // DNS-1123 label: lowercase alphanumerics and "-", at most 63 characters
    static String resourceNameOf(String name) {
        String normalized = RegexHelper.toResourceChars(name.toLowerCase());
        normalized = StringUtils.left(normalized, MAX_NAME_LENGTH);
        return StringUtils.strip(normalized, "-");
    }
}
