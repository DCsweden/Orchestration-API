package bio.cosy.featurecloud.orchestration.service.kubernetes;

import bio.cosy.featurecloud.orchestration.helper.RegexHelper;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationNetworkExternalDBService;
import io.fabric8.kubernetes.api.model.HostAlias;
import io.fabric8.kubernetes.api.model.IntOrString;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicyPeer;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicyPeerBuilder;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicyPortBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.logging.Log;
import io.smallrye.common.annotation.Identifier;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.List;

@ApplicationScoped
@Identifier("kubernetes")
public class KubernetesNetworkExternalDBService implements OrchestrationNetworkExternalDBService {

    @Inject
    KubernetesClient kubernetesClient;

    @Inject
    @Identifier("kubernetes")
    KubernetesNetworkService kubernetesNetworkService;

    @Override
    public void connectExternalSource(String containerId, String externalSource) {
        if (!RegexHelper.isEndpoint(externalSource)) {
            NetworkPolicyPeer service = kubernetesNetworkService.peerOf(externalSource)
                    .orElseThrow(() -> new IllegalStateException("External source " + externalSource + " is no service with a selector"));
            kubernetesNetworkService.allowEgress(containerId, service, List.of());
            Log.infof("Pod %s reaches external source %s", containerId, externalSource);
            return;
        }
        // resolved once on creation, the policy has to allow the same address
        String address = kubernetesClient.pods().withName(containerId).get().getSpec().getHostAliases().stream()
                .filter(alias -> alias.getHostnames().contains(EXTERNAL_SOURCE_ALIAS))
                .map(HostAlias::getIp)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Pod " + containerId + " has no " + EXTERNAL_SOURCE_ALIAS + " host alias"));
        int port = Integer.parseInt(externalSource.substring(externalSource.lastIndexOf(':') + 1));
        NetworkPolicyPeer peer = new NetworkPolicyPeerBuilder()
                .withNewIpBlock().withCidr(address + (address.contains(":") ? "/128" : "/32")).endIpBlock()
                .build();
        kubernetesNetworkService.allowEgress(containerId, peer,
                List.of(new NetworkPolicyPortBuilder().withProtocol("TCP").withPort(new IntOrString(port)).build()));
        Log.infof("Pod %s reaches external source %s as %s (%s)", containerId, externalSource, EXTERNAL_SOURCE_ALIAS, address);
    }

    @Override
    public void removeForwarder(String containerId) {
        Log.debugf("Pod %s has no forwarder", containerId);
    }

    @Override
    public void removeOrphanedForwarders() {
        // no forwarders on kubernetes
    }
}
