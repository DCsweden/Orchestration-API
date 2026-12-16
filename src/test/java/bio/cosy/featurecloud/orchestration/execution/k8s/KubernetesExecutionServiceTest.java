package bio.cosy.featurecloud.orchestration.execution.k8s;

import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;
import bio.cosy.featurecloud.orchestration.docker.DockerLabels;
import bio.cosy.featurecloud.orchestration.helper.NamingService;
import io.fabric8.kubernetes.api.model.IntOrString;
import io.fabric8.kubernetes.api.model.PersistentVolumeClaimBuilder;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.ServiceBuilder;
import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.api.model.batch.v1.JobBuilder;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicyBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Map;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The parts of the Kubernetes backend that decide what a run may reach and
 * what cleanup removes, against fabric8's in-memory API server. Plain JUnit,
 * no Quarkus or cluster needed.
 */
@EnableKubernetesMockClient(crud = true)
class KubernetesExecutionServiceTest {

    private static final String NS = "clinic";
    private static final String SYSTEM = "clinic1";

    KubernetesClient client;

    private KubernetesExecutionService service;

    @BeforeEach
    void setUp() throws Exception {
        setSystemName(SYSTEM);
        service = new KubernetesExecutionService();
        service.client = client;
        service.configuredNamespace = Optional.of(NS);
        service.networkIsolationEnabled = true;
        service.containerConfig = containerConfig("local-learning-api:8080", "controller:8001");

        client.services().inNamespace(NS).resource(new ServiceBuilder()
                .withNewMetadata().withName("local-learning-api").endMetadata()
                .withNewSpec()
                    .withSelector(Map.of("app.kubernetes.io/name", "local-learning-api"))
                    .addNewPort().withPort(8080).withTargetPort(new IntOrString("http")).endPort()
                .endSpec().build()).create();
        client.services().inNamespace(NS).resource(new ServiceBuilder()
                .withNewMetadata().withName("controller").endMetadata()
                .withNewSpec()
                    .withSelector(Map.of("app.kubernetes.io/name", "controller"))
                    .addNewPort().withPort(8000).endPort()
                    .addNewPort().withPort(8001).withTargetPort(new IntOrString(8001)).endPort()
                .endSpec().build()).create();
    }

    @Test
    void peerComesFromTheConfiguredServiceNotFromHardcodedLabels() {
        var peer = service.resolvePeer("local-learning-api:8080", "container.network.learning");
        assertEquals(Map.of("app.kubernetes.io/name", "local-learning-api"), peer.podSelector());
        // The Service's target port, which is what the Pod actually listens on.
        assertEquals(new IntOrString("http"), peer.port());
        assertTrue(peer.sameNamespace());
    }

    @Test
    void peerInAnotherNamespaceIsSelectedByNamespaceToo() {
        client.services().inNamespace("shared").resource(new ServiceBuilder()
                .withNewMetadata().withName("controller").endMetadata()
                .withNewSpec().withSelector(Map.of("app", "ctl")).addNewPort().withPort(8001).endPort().endSpec()
                .build()).create();
        var peer = service.resolvePeer("controller.shared.svc.cluster.local:8001", "container.network.controller");
        assertFalse(peer.sameNamespace());
        assertEquals("shared", peer.asPolicyPeer().getNamespaceSelector().getMatchLabels().get("kubernetes.io/metadata.name"));
    }

    @Test
    void misconfiguredPeersFailBeforeAnythingIsCreated() {
        assertThrows(IllegalStateException.class,
                () -> service.resolvePeer("no-such-service:8080", "container.network.learning"));
        assertThrows(IllegalStateException.class,
                () -> service.resolvePeer("local-learning-api:9999", "container.network.learning"));

        service.containerConfig = containerConfig("local-learning-api:8080", null);
        // Learning API alone is fine; federated learning without a controller is not.
        service.ensureNetworkAccessConfigured(ContainerNetworkAccess.of(false, false, false));
        assertThrows(IllegalStateException.class,
                () -> service.ensureNetworkAccessConfigured(ContainerNetworkAccess.of(false, false, true)));
    }

    @Test
    void cleanupRemovesTheRunItsPolicyAndItsVolumes() {
        createRun("run-1", SYSTEM, "run-1-volume-input", "run-1-volume-output");

        service.cleanupContainer("run-1", true, true, true);

        assertNull(client.batch().v1().jobs().inNamespace(NS).withName("run-1").get());
        assertNull(client.network().v1().networkPolicies().inNamespace(NS).withName("run-1").get());
        assertNull(client.persistentVolumeClaims().inNamespace(NS).withName("run-1-volume-input").get());
        assertNull(client.persistentVolumeClaims().inNamespace(NS).withName("run-1-volume-output").get());
    }

    @Test
    void softCleanupOnlyStopsTheRun() {
        createRun("run-2", SYSTEM, "run-2-volume-output");

        service.cleanupContainer("run-2", false, false, false);

        Job job = client.batch().v1().jobs().inNamespace(NS).withName("run-2").get();
        assertNotNull(job);
        assertTrue(job.getSpec().getSuspend());
        assertNotNull(client.persistentVolumeClaims().inNamespace(NS).withName("run-2-volume-output").get());
    }

    @Test
    void runsOfAnotherDeploymentAreLeftAlone() {
        createRun("run-3", "someone-else", "run-3-volume-output");

        service.cleanupContainer("run-3", true, true, true);

        assertNotNull(client.batch().v1().jobs().inNamespace(NS).withName("run-3").get());
        assertNotNull(client.persistentVolumeClaims().inNamespace(NS).withName("run-3-volume-output").get());
    }

    @Test
    void toolsGetNoApiTokenAndNoServiceLinks() {
        prepareForStart(Optional.empty());
        var run = service.startApplication(app(false));

        var pod = client.batch().v1().jobs().inNamespace(NS).withName(run.id()).get().getSpec().getTemplate().getSpec();
        assertEquals(Boolean.FALSE, pod.getAutomountServiceAccountToken());
        assertEquals(Boolean.FALSE, pod.getEnableServiceLinks());
    }

    @Test
    void cleanupByNameLeavesAPolicyItDoesNotOwn() {
        // A namespace's own policy, sharing no Job: the name alone must not be enough.
        client.network().v1().networkPolicies().inNamespace(NS).resource(new NetworkPolicyBuilder()
                .withNewMetadata().withName("default-deny").endMetadata()
                .withNewSpec().withNewPodSelector().endPodSelector().withPolicyTypes("Ingress", "Egress").endSpec()
                .build()).create();

        service.cleanupContainer("default-deny", true, true, true);

        assertNotNull(client.network().v1().networkPolicies().inNamespace(NS).withName("default-deny").get());
    }

    @Test
    void cleanupOfARemovedRunStillRemovesItsOwnPolicy() {
        createRun("run-gone", SYSTEM);
        client.batch().v1().jobs().inNamespace(NS).withName("run-gone").delete();

        service.cleanupContainer("run-gone", true, true, true);

        assertNull(client.network().v1().networkPolicies().inNamespace(NS).withName("run-gone").get());
    }

    @Test
    void aRunStartsSuspendedAndIsReleasedOnlyOnceIsolated() {
        prepareForStart(Optional.empty());
        var run = service.startApplication(app(false));

        Job job = client.batch().v1().jobs().inNamespace(NS).withName(run.id()).get();
        assertNotNull(job);
        assertFalse(job.getSpec().getSuspend(), "released after its Service and NetworkPolicy exist");
        assertNotNull(client.network().v1().networkPolicies().inNamespace(NS).withName(run.id()).get());
        assertNotNull(client.services().inNamespace(NS).withName(KubernetesExecutionService.serviceNameFor(run.id())).get());
    }

    @Test
    void aRunThatCannotBeIsolatedIsDeletedNotStarted() {
        prepareForStart(Optional.empty());
        var first = service.startApplication(app(false));
        // Leave its Service and NetworkPolicy behind (the mock server has no
        // garbage collector), so isolating the second start fails with 409.
        client.batch().v1().jobs().inNamespace(NS).withName(first.id()).delete();

        assertThrows(RuntimeException.class, () -> service.startApplication(app(false)));
        assertNull(client.batch().v1().jobs().inNamespace(NS).withName(first.id()).get(),
                "a run that couldn't be isolated must not exist, let alone run");
    }

    @Test
    void internetAccessNeverReachesTheCloudMetadataService() {
        prepareForStart(Optional.of(List.of("10.0.0.0/8")));
        var run = service.startApplication(app(true));
        assertEquals(PublicCidrs.excluding(List.of("169.254.0.0/16", "10.0.0.0/8")), internetBlocks(run.id()));

        client.batch().v1().jobs().inNamespace(NS).withName(run.id()).delete();
        client.network().v1().networkPolicies().inNamespace(NS).withName(run.id()).delete();
        client.services().inNamespace(NS).withName(KubernetesExecutionService.serviceNameFor(run.id())).delete();

        prepareForStart(Optional.empty());
        var unconfigured = service.startApplication(app(true));
        List<String> blocks = internetBlocks(unconfigured.id());
        assertEquals(PublicCidrs.excluding(List.of("169.254.0.0/16")), blocks);
        assertTrue(blocks.contains("169.255.0.0/16") && !blocks.contains("0.0.0.0/0"));
    }

    // The EKS VPC CNI lets an ipBlock's except override other allow rules,
    // which cut internet-enabled runs off from local-learning-api.
    @Test
    void internetAccessUsesNoExcept() {
        prepareForStart(Optional.of(List.of("10.50.0.0/16", "172.20.0.0/16")));
        var run = service.startApplication(app(true));
        var policy = client.network().v1().networkPolicies().inNamespace(NS).withName(run.id()).get();
        assertTrue(policy.getSpec().getEgress().stream()
                .flatMap(rule -> rule.getTo() == null ? java.util.stream.Stream.empty() : rule.getTo().stream())
                .filter(peer -> peer.getIpBlock() != null)
                .allMatch(peer -> peer.getIpBlock().getExcept() == null || peer.getIpBlock().getExcept().isEmpty()));
    }

    @Test
    void jobsOfAnotherDeploymentAreInvisible() {
        createRun("foreign", "someone-else");
        assertThrows(jakarta.ws.rs.NotFoundException.class, () -> service.getById("foreign"));
        assertTrue(service.getByName("foreign").isEmpty());
    }

    @Test
    void theAddressIsQualifiedOnlyWhenLearningApiIsInAnotherNamespace() {
        String job = "run-9";
        assertEquals(KubernetesExecutionService.serviceNameFor(job), service.addressFor(job));

        service.containerConfig = containerConfig("local-learning-api.shared:8080", "controller:8001");
        assertEquals(KubernetesExecutionService.serviceNameFor(job) + "." + NS, service.addressFor(job));
    }

    @Test
    void containerNameMustBeALowercaseDnsLabelOnKubernetes() throws Exception {
        service.executionBackend = "kubernetes";
        service.validateSystemName(null);

        setSystemName("Clinic_1");
        assertThrows(IllegalStateException.class, () -> service.validateSystemName(null));

        service.executionBackend = "docker";
        service.validateSystemName(null);
        setSystemName(SYSTEM);
    }

    @Test
    void aRunWaitsUntilItsIsolationIsInForce() {
        prepareForStart(Optional.empty());
        var run = service.startApplication(app(false));
        var check = isolationCheck(run.id());
        assertEquals("busybox:1.36", check.getImage());
        Map<String, String> env = env(check);
        assertEquals("local-learning-api", env.get("LEARNING_HOST"));
        assertEquals("8080", env.get("LEARNING_PORT"));
        // orch-api itself must become unreachable before the tool starts
        assertEquals("10.42.0.5", env.get("BLOCKED_HOST"));
        assertEquals("8080", env.get("BLOCKED_PORT"));
        assertFalse(check.getSecurityContext().getAllowPrivilegeEscalation());
        assertTrue(check.getSecurityContext().getRunAsNonRoot());
    }

    @Test
    void anInternetRunChecksOrchApiOnlyWhenInternalCidrsAreSet() {
        prepareForStart(Optional.empty());
        var open = service.startApplication(app(true));
        assertFalse(env(isolationCheck(open.id())).containsKey("BLOCKED_HOST"),
                "without internal CIDRs an internet run may reach orch-api, so that can't prove isolation");
        deleteRun(open.id());

        prepareForStart(Optional.of(List.of("10.42.0.0/16")));
        var scoped = service.startApplication(app(true));
        assertEquals("10.42.0.5", env(isolationCheck(scoped.id())).get("BLOCKED_HOST"));
    }

    @Test
    void aLearningApiWithoutPortFailsBeforeAnythingIsCreated() {
        service.containerConfig = containerConfig("local-learning-api", null);
        var error = assertThrows(IllegalStateException.class,
                () -> service.ensureNetworkAccessConfigured(ContainerNetworkAccess.of(false, false, false)));
        assertTrue(error.getMessage().contains("<host>:<port>"));
    }

    @Test
    void aRunWhoseIsolationIsNeverConfirmedSaysWhy() {
        prepareForStart(Optional.empty());
        var run = service.startApplication(app(false));
        client.pods().inNamespace(NS).resource(new PodBuilder()
                .withNewMetadata().withName(run.id() + "-x").withLabels(Map.of("job-name", run.id())).endMetadata()
                .withNewStatus()
                    .withPhase("Failed")
                    .addNewInitContainerStatus().withName(KubernetesExecutionService.ISOLATION_CHECK_CONTAINER)
                        .withNewState().withNewTerminated().withExitCode(1)
                            .withMessage("network isolation not confirmed within 120s\n")
                        .endTerminated().endState()
                    .endInitContainerStatus()
                    .addNewContainerStatus().withName(KubernetesExecutionService.TOOL_CONTAINER)
                        .withNewState().withNewWaiting().withReason("PodInitializing").endWaiting().endState()
                    .endContainerStatus()
                .endStatus()
                .build()).create();

        var error = assertThrows(IllegalStateException.class,
                () -> service.getLogById(run.id()).collect().asList().await().atMost(Duration.ofSeconds(10)));
        assertEquals("No logs for Job " + run.id() + ": Pod " + run.id() + "-x failed before its tool started: "
                + "network isolation not confirmed within 120s", error.getMessage());
        assertEquals("FallbackToLogsOnError", isolationCheck(run.id()).getTerminationMessagePolicy());
    }

    @Test
    void noIsolationNoWait() {
        prepareForStart(Optional.empty());
        service.networkIsolationEnabled = false;
        var run = service.startApplication(app(false));
        var job = client.batch().v1().jobs().inNamespace(NS).withName(run.id()).get();
        var init = job.getSpec().getTemplate().getSpec().getInitContainers();
        assertTrue(init == null || init.isEmpty());
    }

    @Test
    void dnsOnlyReachesTheClusterDnsPods() {
        prepareForStart(Optional.empty());
        var run = service.startApplication(app(false));
        var policy = client.network().v1().networkPolicies().inNamespace(NS).withName(run.id()).get();
        var dnsRules = policy.getSpec().getEgress().stream()
                .filter(rule -> rule.getPorts() != null && rule.getPorts().stream()
                        .anyMatch(port -> port.getPort() != null && port.getPort().getIntVal() != null && port.getPort().getIntVal() == 53))
                .toList();
        assertEquals(1, dnsRules.size());
        var to = dnsRules.get(0).getTo();
        assertEquals(1, to.size(), "port 53 without a target would reach any DNS server");
        assertEquals("kube-system", to.get(0).getNamespaceSelector().getMatchLabels().get("kubernetes.io/metadata.name"));
        assertEquals(Map.of("k8s-app", "kube-dns"), to.get(0).getPodSelector().getMatchLabels());

        // OpenShift: other namespace, labels and port
        service.dnsNamespace = "openshift-dns";
        service.dnsPodLabels = List.of("dns.operator.openshift.io/daemonset-dns=default");
        service.dnsPorts = List.of(5353);
        var openshift = service.dnsRule();
        assertEquals("openshift-dns", openshift.getTo().get(0).getNamespaceSelector().getMatchLabels().get("kubernetes.io/metadata.name"));
        assertEquals(5353, openshift.getPorts().get(0).getPort().getIntVal());

        assertThrows(IllegalStateException.class,
                () -> KubernetesExecutionService.labelMap(List.of("k8s-app"), "orch.kubernetes.dns.pod-labels"));
        assertThrows(IllegalStateException.class,
                () -> KubernetesExecutionService.labelMap(List.of(), "orch.kubernetes.dns.pod-labels"));
    }

    // The script itself, against real ports on this machine. Needs sh and nc.
    @Test
    void theIsolationCheckScriptWaitsForTheBlock() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(new java.io.File("/bin/sh").canExecute() && onPath("nc") && onPath("date"),
                "sh, nc and date are needed");
        try (var learning = new java.net.ServerSocket(0); var orchApi = new java.net.ServerSocket(0)) {
            acceptForever(learning);
            acceptForever(orchApi);
            // orch-api still reachable: the isolation isn't in force, give up after the timeout
            assertEquals(1, runCheck(learning.getLocalPort(), "127.0.0.1", orchApi.getLocalPort(), 2));
            // orch-api unreachable, learning API reachable: start
            int closed;
            try (var probe = new java.net.ServerSocket(0)) {
                closed = probe.getLocalPort();
            }
            assertEquals(0, runCheck(learning.getLocalPort(), "127.0.0.1", closed, 5));
            // nothing to block (internet run without internal CIDRs): learning API alone suffices
            assertEquals(0, runCheck(learning.getLocalPort(), null, 0, 5));
        }
        // learning API unreachable: the network isn't ready, never start
        int closed;
        try (var probe = new java.net.ServerSocket(0)) {
            closed = probe.getLocalPort();
        }
        assertEquals(1, runCheck(closed, null, 0, 2));
    }

    private static int runCheck(int learningPort, String blockedHost, int blockedPort, int timeout) throws Exception {
        var pb = new ProcessBuilder("/bin/sh", "-c", KubernetesExecutionService.ISOLATION_CHECK_SCRIPT);
        pb.environment().put("LEARNING_HOST", "127.0.0.1");
        pb.environment().put("LEARNING_PORT", String.valueOf(learningPort));
        pb.environment().put("TIMEOUT_SECONDS", String.valueOf(timeout));
        if (blockedHost != null) {
            pb.environment().put("BLOCKED_HOST", blockedHost);
            pb.environment().put("BLOCKED_PORT", String.valueOf(blockedPort));
        }
        pb.redirectErrorStream(true);
        Process process = pb.start();
        process.getInputStream().transferTo(java.io.OutputStream.nullOutputStream());
        assertTrue(process.waitFor(timeout + 10L, java.util.concurrent.TimeUnit.SECONDS), "the check must end by itself");
        return process.exitValue();
    }

    private static void acceptForever(java.net.ServerSocket server) {
        Thread thread = new Thread(() -> {
            while (!server.isClosed()) {
                try (var socket = server.accept()) {
                    // just accept and close
                } catch (java.io.IOException e) {
                    return;
                }
            }
        });
        thread.setDaemon(true);
        thread.start();
    }

    private static boolean onPath(String command) {
        String path = System.getenv("PATH");
        return path != null && java.util.Arrays.stream(path.split(java.io.File.pathSeparator))
                .anyMatch(dir -> new java.io.File(dir, command).canExecute());
    }

    private io.fabric8.kubernetes.api.model.Container isolationCheck(String jobName) {
        var job = client.batch().v1().jobs().inNamespace(NS).withName(jobName).get();
        return job.getSpec().getTemplate().getSpec().getInitContainers().stream()
                .filter(c -> KubernetesExecutionService.ISOLATION_CHECK_CONTAINER.equals(c.getName()))
                .findFirst().orElseThrow();
    }

    private static Map<String, String> env(io.fabric8.kubernetes.api.model.Container container) {
        Map<String, String> env = new java.util.HashMap<>();
        container.getEnv().forEach(e -> env.put(e.getName(), e.getValue()));
        return env;
    }

    private void deleteRun(String name) {
        client.batch().v1().jobs().inNamespace(NS).withName(name).delete();
        client.network().v1().networkPolicies().inNamespace(NS).withName(name).delete();
        client.services().inNamespace(NS).withName(KubernetesExecutionService.serviceNameFor(name)).delete();
    }

    private List<String> internetBlocks(String policyName) {
        var policy = client.network().v1().networkPolicies().inNamespace(NS).withName(policyName).get();
        return policy.getSpec().getEgress().stream()
                .flatMap(rule -> rule.getTo() == null ? java.util.stream.Stream.empty() : rule.getTo().stream())
                .filter(peer -> peer.getIpBlock() != null)
                .map(peer -> peer.getIpBlock().getCidr())
                .toList();
    }

    private void prepareForStart(Optional<List<String>> internalCidrs) {
        service.appPort = 9000;
        service.volumeSize = "1Gi";
        service.storageClassName = Optional.empty();
        service.imagePullSecret = Optional.empty();
        service.memoryLimitBytes = Optional.empty();
        service.memoryRequestBytes = Optional.empty();
        service.cpuRequest = Optional.empty();
        service.internalCidrs = internalCidrs;
        service.selfAddress = "10.42.0.5";
    }

    private static bio.cosy.featurecloud.orchestration.api.orchestration.container.StartAppDTO app(boolean internet) {
        var dto = new bio.cosy.featurecloud.orchestration.api.orchestration.container.StartAppDTO();
        dto.setIdentifier(7L);
        dto.setGroupId(3L);
        dto.setAppImage("tool:1");
        dto.setNeedsInternetAccess(internet);
        return dto;
    }

    private void createRun(String name, String system, String... claims) {
        var spec = new JobBuilder()
                .withNewMetadata()
                    .withName(name)
                    .withLabels(Map.of(DockerLabels.SYSTEM_NAME.toString(), system))
                .endMetadata()
                .withNewSpec().withNewTemplate().withNewSpec()
                    .addNewContainer().withName("tool").withImage("tool:1").endContainer();
        for (String claim : claims) {
            spec = spec.addNewVolume().withName(claim)
                    .withNewPersistentVolumeClaim().withClaimName(claim).endPersistentVolumeClaim()
                    .endVolume();
            client.persistentVolumeClaims().inNamespace(NS).resource(new PersistentVolumeClaimBuilder()
                    .withNewMetadata().withName(claim).endMetadata().build()).create();
        }
        client.batch().v1().jobs().inNamespace(NS).resource(spec.endSpec().endTemplate().endSpec().build()).create();
        client.network().v1().networkPolicies().inNamespace(NS).resource(new NetworkPolicyBuilder()
                .withNewMetadata().withName(name)
                    .withLabels(Map.of(DockerLabels.SYSTEM_NAME.toString(), system)).endMetadata()
                .build()).create();
    }

    private static void setSystemName(String name) throws Exception {
        Field field = NamingService.class.getDeclaredField("systemName");
        field.setAccessible(true);
        field.set(null, name);
    }

    /** A ContainerConfig with only the network settings these tests read. */
    private static ContainerConfig containerConfig(String learning, String controller) {
        ContainerConfig.Network network = (ContainerConfig.Network) Proxy.newProxyInstance(
                ContainerConfig.class.getClassLoader(), new Class<?>[]{ContainerConfig.Network.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "learning" -> Optional.ofNullable(learning);
                    case "controller" -> Optional.ofNullable(controller);
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        return (ContainerConfig) Proxy.newProxyInstance(
                ContainerConfig.class.getClassLoader(), new Class<?>[]{ContainerConfig.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("network")) {
                        return network;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }
}
