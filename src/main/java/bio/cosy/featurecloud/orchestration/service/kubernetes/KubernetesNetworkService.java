package bio.cosy.featurecloud.orchestration.service.kubernetes;

import bio.cosy.featurecloud.orchestration.docker.ContainerNetworkAccess;
import bio.cosy.featurecloud.orchestration.docker.ContainerLabels;
import bio.cosy.featurecloud.orchestration.helper.NamingService;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationNetworkService;
import io.fabric8.kubernetes.api.model.IntOrString;
import io.fabric8.kubernetes.api.model.ObjectMeta;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.Service;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicy;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicyBuilder;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicyPeer;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicyPeerBuilder;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicyPort;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicySpecBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.NonDeletingOperation;
import io.quarkus.logging.Log;
import io.smallrye.common.annotation.Identifier;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

// NetworkPolicies in place of dedicated networks; enforced only by a CNI with policy support (k3s, Calico, Cilium)
@ApplicationScoped
@Identifier("kubernetes")
public class KubernetesNetworkService implements OrchestrationNetworkService {

    static final String ISOLATION_POLICY = "fl-isolation";
    static final String POD_LABEL = "featurecloud.pod";
    // CoreDNS on k3s, EKS, GKE and AKS
    static final Map<String, String> DNS_NAMESPACE = Map.of("kubernetes.io/metadata.name", "kube-system");
    static final Map<String, String> DNS_PODS = Map.of("k8s-app", "kube-dns");

    @Inject
    KubernetesClient kubernetesClient;

    @Override
    public void ensureIsolation() {
        NetworkPolicy policy = new NetworkPolicyBuilder()
                .withNewMetadata().withName(isolationPolicyName()).endMetadata()
                .withNewSpec()
                .withNewPodSelector()
                .addToMatchLabels(ContainerLabels.SYSTEM_NAME.toString(), NamingService.getSystemName())
                .endPodSelector()
                .withPolicyTypes("Ingress", "Egress")
                .addNewEgress()
                .addNewTo()
                .withNewNamespaceSelector().withMatchLabels(DNS_NAMESPACE).endNamespaceSelector()
                .withNewPodSelector().withMatchLabels(DNS_PODS).endPodSelector()
                .endTo()
                .addNewPort().withProtocol("UDP").withPort(new IntOrString(53)).endPort()
                .addNewPort().withProtocol("TCP").withPort(new IntOrString(53)).endPort()
                .endEgress()
                .endSpec()
                .build();
        kubernetesClient.network().networkPolicies().resource(policy).createOr(NonDeletingOperation::update);
    }

    @Override
    public void connectContainerToNetworks(String containerId, ContainerNetworkAccess access, Set<String> participants) {
        Log.infof("Isolating pod %s (internet=%s, host=%s, federatedLearning=%s, participants=%s)",
                containerId, access.internet(), access.host(), access.federatedLearning(), participants);
        Pod pod = kubernetesClient.pods().withName(containerId).get();
        String podLabel = Optional.ofNullable(pod).map(Pod::getMetadata).map(ObjectMeta::getLabels)
                .map(labels -> labels.get(POD_LABEL))
                .orElseThrow(() -> new IllegalStateException("Pod " + containerId + " is gone or has no " + POD_LABEL + " label"));

        List<NetworkPolicyPeer> peers = participants.stream()
                .map(participant -> peerOf(participant).orElseThrow(() -> new IllegalStateException("Participant " + participant
                        + " is no service with a selector in namespace " + kubernetesClient.getNamespace())))
                .toList();
        NetworkPolicySpecBuilder spec = new NetworkPolicySpecBuilder()
                .withNewPodSelector().addToMatchLabels(POD_LABEL, podLabel).endPodSelector()
                .withPolicyTypes("Ingress", "Egress");
        // a rule without peers would allow everything
        if (!peers.isEmpty()) {
            spec.addNewIngress().withFrom(peers).endIngress().addNewEgress().withTo(peers).endEgress();
        }
        if (!access.internalOnly()) {
            spec.addNewEgress().addNewTo().withNewIpBlock().withCidr("0.0.0.0/0").endIpBlock().endTo().endEgress();
        }
        NetworkPolicy policy = new NetworkPolicyBuilder()
                .withNewMetadata()
                .withName(policyNameOf(containerId))
                // removed together with the pod
                .addNewOwnerReference()
                .withApiVersion("v1").withKind("Pod")
                .withName(containerId).withUid(pod.getMetadata().getUid())
                .endOwnerReference()
                .endMetadata()
                .withSpec(spec.build())
                .build();
        kubernetesClient.network().networkPolicies().resource(policy).createOr(NonDeletingOperation::update);
    }

    // participants are services of the namespace, their pods are the peers
    Optional<NetworkPolicyPeer> peerOf(String participant) {
        Service service = kubernetesClient.services().withName(participant).get();
        Map<String, String> selector = service == null ? null : service.getSpec().getSelector();
        if (selector == null || selector.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new NetworkPolicyPeerBuilder().withNewPodSelector().withMatchLabels(selector).endPodSelector().build());
    }

    // on top of the participants, e.g. an external source
    void allowEgress(String containerId, NetworkPolicyPeer peer, List<NetworkPolicyPort> ports) {
        kubernetesClient.network().networkPolicies().withName(policyNameOf(containerId))
                .edit(policy -> new NetworkPolicyBuilder(policy).editSpec()
                        .addNewEgress().withTo(peer).withPorts(ports).endEgress()
                        .endSpec().build());
    }

    @Override
    public void removeDedicatedNetwork(String containerId) {
        removeDedicatedNetworksOf(containerId);
    }

    @Override
    public void removeDedicatedNetworksOf(String containerId) {
        kubernetesClient.network().networkPolicies().withName(policyNameOf(containerId)).delete();
    }

    // the owner reference removes the policy of a removed pod
    @Override
    public int removeOrphanedTrackedNetworks() {
        return 0;
    }

    @Override
    public int removeOrphanedDedicatedNetworks() {
        return 0;
    }

    // one per system, several orch-apis may share a namespace
    static String isolationPolicyName() {
        return KubernetesAppService.resourceNameOf(ISOLATION_POLICY + "-" + NamingService.getSystemName());
    }

    static String policyNameOf(String containerId) {
        return containerId + "-network";
    }
}
