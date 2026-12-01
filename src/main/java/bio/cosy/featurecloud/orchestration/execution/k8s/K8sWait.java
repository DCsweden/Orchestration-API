package bio.cosy.featurecloud.orchestration.execution.k8s;

import io.fabric8.kubernetes.api.model.ContainerStatus;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.client.KubernetesClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Waits for the helper Pods and Jobs that a request blocks on (file transfers
 * and copies), and gives up as soon as their container is stuck in a state
 * that doesn't resolve by itself, such as an image that can't be pulled.
 *
 * <p>local-learning-api stops waiting for orch-api after a few minutes, so a
 * request must not outlive that by waiting out a timeout that can't succeed.
 */
final class K8sWait {

    /** Container waiting reasons that only a change of the spec or the registry can resolve. */
    static final Set<String> STUCK_REASONS = Set.of(
            "ImagePullBackOff", "InvalidImageName", "ErrImageNeverPull",
            "CreateContainerConfigError", "CreateContainerError");

    private static final long POLL_MILLIS = 500;

    private K8sWait() {
    }

    /** Waits until the Pod runs. Throws if it fails, gets stuck or the timeout passes. */
    static void podRunning(KubernetesClient client, String namespace, String podName, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            Pod pod = client.pods().inNamespace(namespace).withName(podName).get();
            if (pod != null && pod.getStatus() != null) {
                String phase = pod.getStatus().getPhase();
                if ("Running".equals(phase)) {
                    return;
                }
                if ("Failed".equals(phase) || "Succeeded".equals(phase)) {
                    throw new IllegalStateException("Pod " + podName + " ended (" + phase + ") before it ran");
                }
                stuckReason(pod).ifPresent(reason -> {
                    throw new IllegalStateException("Pod " + podName + " cannot start: " + reason);
                });
            }
            sleepUntil(deadline, "Pod " + podName + " did not run within " + timeout);
        }
    }

    /**
     * Waits until the Job succeeds or fails and returns whether it succeeded.
     * Throws if its Pod gets stuck or the timeout passes.
     */
    static boolean jobFinished(KubernetesClient client, String namespace, String jobName, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            Job job = client.batch().v1().jobs().inNamespace(namespace).withName(jobName).get();
            if (job != null && job.getStatus() != null) {
                if (job.getStatus().getSucceeded() != null && job.getStatus().getSucceeded() > 0) {
                    return true;
                }
                if (job.getStatus().getFailed() != null && job.getStatus().getFailed() > 0) {
                    return false;
                }
            }
            for (Pod pod : client.pods().inNamespace(namespace).withLabel("job-name", jobName).list().getItems()) {
                stuckReason(pod).ifPresent(reason -> {
                    throw new IllegalStateException("Job " + jobName + " cannot start: " + reason);
                });
            }
            sleepUntil(deadline, "Job " + jobName + " did not finish within " + timeout);
        }
    }

    /** The reason, and message if any, when one of the Pod's containers is stuck. */
    static Optional<String> stuckReason(Pod pod) {
        if (pod.getStatus() == null) {
            return Optional.empty();
        }
        List<ContainerStatus> statuses = new ArrayList<>();
        if (pod.getStatus().getInitContainerStatuses() != null) {
            statuses.addAll(pod.getStatus().getInitContainerStatuses());
        }
        if (pod.getStatus().getContainerStatuses() != null) {
            statuses.addAll(pod.getStatus().getContainerStatuses());
        }
        for (ContainerStatus status : statuses) {
            var waiting = status.getState() == null ? null : status.getState().getWaiting();
            if (waiting != null && STUCK_REASONS.contains(waiting.getReason())) {
                return Optional.of(waiting.getMessage() == null
                        ? waiting.getReason()
                        : waiting.getReason() + ": " + waiting.getMessage());
            }
        }
        return Optional.empty();
    }

    private static void sleepUntil(long deadline, String timeoutMessage) {
        if (System.nanoTime() >= deadline) {
            throw new IllegalStateException(timeoutMessage);
        }
        try {
            Thread.sleep(POLL_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting", e);
        }
    }
}
