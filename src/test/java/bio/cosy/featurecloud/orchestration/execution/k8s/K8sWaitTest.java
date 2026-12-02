package bio.cosy.featurecloud.orchestration.execution.k8s;

import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.batch.v1.JobBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * N6 in FedLearnNet/Orchestration-API#30: a request must not wait out its
 * whole timeout for a Pod that can never start, because local-learning-api
 * gives up after a few minutes.
 */
@EnableKubernetesMockClient(crud = true)
class K8sWaitTest {

    private static final String NS = "clinic";
    private static final Duration LONG = Duration.ofMinutes(2);

    KubernetesClient client;

    @Test
    void aPodThatCannotPullItsImageFailsAtOnce() {
        client.pods().inNamespace(NS).resource(stuckPod("transfer", "ImagePullBackOff")).create();

        long start = System.nanoTime();
        var error = assertThrows(IllegalStateException.class,
                () -> K8sWait.podRunning(client, NS, "transfer", LONG));

        assertTrue(error.getMessage().contains("ImagePullBackOff"), error.getMessage());
        assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(10)) < 0,
                "must not wait out the timeout");
    }

    @Test
    void aJobWhosePodIsStuckFailsAtOnce() {
        client.batch().v1().jobs().inNamespace(NS).resource(new JobBuilder()
                .withNewMetadata().withName("copy").endMetadata().build()).create();
        Pod pod = stuckPod("copy-abcde", "CreateContainerConfigError");
        pod.getMetadata().getLabels().put("job-name", "copy");
        client.pods().inNamespace(NS).resource(pod).create();

        var error = assertThrows(IllegalStateException.class,
                () -> K8sWait.jobFinished(client, NS, "copy", LONG));

        assertTrue(error.getMessage().contains("CreateContainerConfigError"), error.getMessage());
    }

    @Test
    void aPodThatIsOnlyPullingKeepsWaitingUntilTheTimeout() {
        // ContainerCreating resolves by itself, so it is waited for, not failed.
        client.pods().inNamespace(NS).resource(stuckPod("slow", "ContainerCreating")).create();

        var error = assertThrows(IllegalStateException.class,
                () -> K8sWait.podRunning(client, NS, "slow", Duration.ofSeconds(1)));

        assertTrue(error.getMessage().contains("did not run within"), error.getMessage());
    }

    private static Pod stuckPod(String name, String reason) {
        return new PodBuilder()
                .withNewMetadata().withName(name).addToLabels("app", "test").endMetadata()
                .withNewStatus()
                    .withPhase("Pending")
                    .addNewContainerStatus()
                        .withName("main")
                        .withNewState().withNewWaiting().withReason(reason).withMessage("test").endWaiting().endState()
                    .endContainerStatus()
                .endStatus()
                .build();
    }
}
