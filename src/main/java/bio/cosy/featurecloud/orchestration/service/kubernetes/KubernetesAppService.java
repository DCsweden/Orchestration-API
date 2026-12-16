package bio.cosy.featurecloud.orchestration.service.kubernetes;

import bio.cosy.featurecloud.orchestration.helper.RegexHelper;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.StartAppDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.StartPipelineDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.ContainerDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.workflow.StartWorkflowNodeDTO;
import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;
import bio.cosy.featurecloud.orchestration.docker.ContainerLabels;
import bio.cosy.featurecloud.orchestration.docker.VolumeType;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static bio.cosy.featurecloud.orchestration.service.OrchestrationVolumeFacade.VOLUME_PATH;
import static bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationNetworkExternalDBService.EXTERNAL_SOURCE_ALIAS;

@ApplicationScoped
@Identifier("kubernetes")
public class KubernetesAppService implements OrchestrationAppService {

    private static final int REMOVAL_WAIT_SECONDS = 30;
    // like docker stop; below the wait, the pod default of 30 s is not
    private static final long STOP_GRACE_SECONDS = 10;
    private static final int MAX_NAME_LENGTH = 63;

    // "-" plus the 5 characters the API server appends to generateName
    private static final int GENERATED_SUFFIX_LENGTH = 6;
    private static final String APP_ID_ENV = "APP_ID=";
    private static final String APP_CONTAINER = "app";
    private static final String ISOLATION_CONTAINER = "isolation";
    // needs sh and nc
    private static final String ISOLATION_IMAGE = "busybox:1.37";
    private static final int ISOLATION_TIMEOUT_SECONDS = 120;
    private static final long NOBODY = 65534L;
    // the runtime default without NET_RAW, MKNOD, SETFCAP, SETPCAP, SYS_CHROOT and AUDIT_WRITE
    private static final List<String> ROOT_IMAGE_CAPABILITIES = List.of(
            "CHOWN", "DAC_OVERRIDE", "FOWNER", "FSETID", "SETUID", "SETGID", "NET_BIND_SERVICE", "KILL");
    // logs only exist once the app has started, which waits for the image pull
    private static final int LOG_WAIT_HOURS = 24;

    // policies are enforced asynchronously: the app starts once the learning API is reachable and the kubernetes API is not
    private static final String ISOLATION_SCRIPT = """
            end=$(($(date +%s) + ISOLATION_TIMEOUT))
            until nc -z -w 1 "$LEARNING_HOST" "$LEARNING_PORT" \\
              && ! nc -z -w 1 "$KUBERNETES_SERVICE_HOST" "$KUBERNETES_SERVICE_PORT"; do
              if [ "$(date +%s)" -ge "$end" ]; then echo "network policy not enforced within ${ISOLATION_TIMEOUT}s" >&2; exit 1; fi
              sleep 0.2
            done
            """;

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
        boolean internalOnly = ContainerNetworkAccess.of(dto.getNeedsInternetAccess(), dto.getNeedsHostAccess(), false).internalOnly();
        return createPod(dto.getContainerName(), dto.getAppImage(), labels, dto.getEnvironments(), List.of(), List.of(), List.of(),
                internalOnly);
    }

    @Override
    public ContainerDTO startApplication(StartWorkflowNodeDTO dto, String inputVolumeName, String outputVolumeName) {
        Log.infof("Creating pod for node %d in workflow %d", dto.getWorkflowNodeId(), dto.getWorkflowId());

        List<Volume> volumes = new ArrayList<>();
        List<VolumeMount> mounts = new ArrayList<>();
        if (StringUtils.isNotBlank(inputVolumeName)) {
            addClaim(volumes, mounts, inputVolumeName, VolumeType.INPUT);
        }
        if (StringUtils.isNotBlank(outputVolumeName)) {
            addClaim(volumes, mounts, outputVolumeName, VolumeType.OUTPUT);
        }

        Map<String, String> labels = LabelsHelper.createLabelsForWorkflowNode(dto.getWorkflowId(), dto.getWorkflowNodeId());
        dto.getEnvironments().stream()
                .filter(env -> env.startsWith(APP_ID_ENV))
                .findFirst()
                .ifPresent(env -> labels.put(ContainerLabels.FEATURE_CLOUD_WORKFLOW_STEP.toString(), env.substring(APP_ID_ENV.length())));

        // TRE only: pods are not re-created, so the flnet-db alias of the external source is set now
        List<HostAlias> hostAliases = RegexHelper.hostOfEndpoint(dto.getExternalSource())
                .map(host -> List.of(new HostAliasBuilder().withIp(addressOf(host)).withHostnames(EXTERNAL_SOURCE_ALIAS).build()))
                .orElse(List.of());
        boolean internalOnly = ContainerNetworkAccess.of(dto.getNeedsInternetAccess(), dto.getNeedsHostAccess(), false).internalOnly();
        return createPod(dto.getContainerName(), dto.getAppImage(), labels, dto.getEnvironments(), volumes, mounts, hostAliases,
                internalOnly);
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
            List<StatusDetails> deleted = kubernetesClient.pods().withName(containerId).withGracePeriod(STOP_GRACE_SECONDS).delete();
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
        return kubernetesClient.pods().withLabel(KubernetesContainerMapper.CONTAINER_NAME_KEY, resourceNameOf(name)).list().getItems().stream()
                .map(containerMapper::mapPodToDTO)
                .filter(container -> LabelsHelper.isOwned(container.getLabels()))
                .findFirst();
    }

    @Override
    public Multi<String> streamLogs(String containerId) {
        Log.infof("Retrieving logs from pod: %s", containerId);
        return Multi.createFrom().emitter(emitter -> {
            AtomicReference<LogWatch> watch = new AtomicReference<>();
            AtomicBoolean terminated = new AtomicBoolean();
            emitter.onTermination(() -> {
                terminated.set(true);
                Optional.ofNullable(watch.get()).ifPresent(LogWatch::close);
            });
            Infrastructure.getDefaultWorkerPool().execute(() -> {
                try {
                    Optional<String> container = loggedContainerOf(kubernetesClient.pods().withName(containerId)
                            .waitUntilCondition(KubernetesAppService::hasStartedOrEnded, LOG_WAIT_HOURS, TimeUnit.HOURS));
                    if (container.isEmpty() || terminated.get()) {
                        Log.infof("Pod %s is gone or never started, no logs", containerId);
                        emitter.complete();
                        return;
                    }
                    watch.set(kubernetesClient.pods().withName(containerId).inContainer(container.get()).watchLog());
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(watch.get().getOutput(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            emitter.emit(line + "\n");
                        }
                    }
                    Log.infof("Log streaming completed for pod: %s", containerId);
                    emitter.complete();
                } catch (IOException | KubernetesClientException e) {
                    Log.errorf("Error streaming logs from pod %s: %s", containerId, e.getMessage());
                    emitter.fail(e);
                }
            });
        });
    }

    // removed, ended, or its app container running or done
    static boolean hasStartedOrEnded(Pod pod) {
        if (pod == null || pod.getStatus() == null) {
            return pod == null;
        }
        return "Succeeded".equals(pod.getStatus().getPhase()) || "Failed".equals(pod.getStatus().getPhase())
                || stateOf(pod.getStatus().getContainerStatuses(), APP_CONTAINER)
                .filter(state -> state.getRunning() != null || state.getTerminated() != null)
                .isPresent();
    }

    // the app; the isolation check when it failed before the app could start
    static Optional<String> loggedContainerOf(Pod pod) {
        if (pod == null || pod.getStatus() == null) {
            return Optional.empty();
        }
        if (stateOf(pod.getStatus().getContainerStatuses(), APP_CONTAINER)
                .filter(state -> state.getRunning() != null || state.getTerminated() != null)
                .isPresent()) {
            return Optional.of(APP_CONTAINER);
        }
        return stateOf(pod.getStatus().getInitContainerStatuses(), ISOLATION_CONTAINER)
                .filter(state -> state.getTerminated() != null)
                .map(state -> ISOLATION_CONTAINER);
    }

    private static Optional<ContainerState> stateOf(List<ContainerStatus> statuses, String container) {
        return Optional.ofNullable(statuses).stream().flatMap(List::stream)
                .filter(status -> container.equals(status.getName()))
                .map(ContainerStatus::getState)
                .filter(Objects::nonNull)
                .findFirst();
    }

    private ContainerDTO createPod(String name, String image, Map<String, String> labels, List<String> environments,
                                   List<Volume> volumes, List<VolumeMount> mounts, List<HostAlias> hostAliases,
                                   boolean internalOnly) {
        String labelName = resourceNameOf(name);
        // like docker ids: a replaced container never shares the id of its successor
        String generateName = StringUtils.stripEnd(StringUtils.left(labelName, MAX_NAME_LENGTH - GENERATED_SUFFIX_LENGTH), "-") + "-";
        Log.infof("Creating pod image=%s name=%s labels=%s", image, generateName, labels);
        Map<String, String> podLabels = new HashMap<>(labels);
        podLabels.put(KubernetesContainerMapper.CONTAINER_NAME_KEY, labelName);
        // selected by the network policy of the pod; set now, the kubelet updates the pod right after creation
        podLabels.put(KubernetesNetworkService.POD_LABEL, UUID.randomUUID().toString());
        Pod pod = new PodBuilder()
                .withNewMetadata()
                .withGenerateName(generateName)
                .withLabels(podLabels)
                .withAnnotations(Map.of(KubernetesContainerMapper.CONTAINER_NAME_KEY, name))
                .endMetadata()
                .withNewSpec()
                .withRestartPolicy("Never")
                // apps get no kubernetes API access and no service env vars
                .withAutomountServiceAccountToken(false)
                .withEnableServiceLinks(false)
                .withNewSecurityContext()
                .withNewSeccompProfile().withType("RuntimeDefault").endSeccompProfile()
                .endSecurityContext()
                .withHostAliases(hostAliases)
                .withVolumes(volumes)
                .withInitContainers(internalOnly ? List.of(isolationContainer()) : List.of())
                .addNewContainer()
                .withName(APP_CONTAINER)
                .withImage(image)
                .withImagePullPolicy("IfNotPresent")
                .withEnv(envVarsOf(environments))
                .withVolumeMounts(mounts)
                .withResources(limitedResources())
                // root in many tool images, so no runAsNonRoot; they need these to switch to their own user
                .withSecurityContext(restrictedContext()
                        .editCapabilities().withAdd(ROOT_IMAGE_CAPABILITIES).endCapabilities()
                        .build())
                .endContainer()
                .endSpec()
                .build();
        return containerMapper.mapPodToDTO(kubernetesClient.pods().resource(pod).create());
    }

    // shares the network of the app, so it sees the same policies
    private Container isolationContainer() {
        String learning = containerConfig.network().learning()
                .filter(RegexHelper::isEndpoint)
                .orElseThrow(() -> new IllegalStateException("'container.network.learning' is required on kubernetes"));
        return new ContainerBuilder()
                .withName(ISOLATION_CONTAINER)
                .withImage(ISOLATION_IMAGE)
                .withImagePullPolicy("IfNotPresent")
                .withCommand("sh", "-c", ISOLATION_SCRIPT)
                .withEnv(new EnvVar("LEARNING_HOST", RegexHelper.hostOfEndpoint(learning).orElseThrow(), null),
                        new EnvVar("LEARNING_PORT", learning.substring(learning.lastIndexOf(':') + 1), null),
                        new EnvVar("ISOLATION_TIMEOUT", String.valueOf(ISOLATION_TIMEOUT_SECONDS), null))
                .withResources(new ResourceRequirementsBuilder()
                        .addToLimits("cpu", new Quantity("100m"))
                        .addToLimits("memory", new Quantity("32Mi"))
                        .build())
                .withSecurityContext(restrictedContext()
                        .withRunAsNonRoot(true)
                        .withRunAsUser(NOBODY)
                        .withReadOnlyRootFilesystem(true)
                        .build())
                .build();
    }

    private static SecurityContextBuilder restrictedContext() {
        return new SecurityContextBuilder()
                .withAllowPrivilegeEscalation(false)
                .withNewCapabilities().withDrop("ALL").endCapabilities();
    }

    private void addClaim(List<Volume> volumes, List<VolumeMount> mounts, String volumeName, VolumeType type) {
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
