package bio.cosy.featurecloud.orchestration.api.orchestration.container;

import bio.cosy.featurecloud.orchestration.api.orchestration.OrchestrationEntityStatus;
import bio.cosy.featurecloud.orchestration.service.OrchestrationAppFacade;
import bio.cosy.featurecloud.orchestration.service.OrchestrationCleanupFacade;
import bio.cosy.featurecloud.orchestration.service.OrchestrationNetworkFacade;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.ContainerDTO;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.context.ManagedExecutor;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

@ApplicationScoped
public class ContainerRunCleanupBO {

    @Inject
    ContainerRunAO containerRunAO;

    @Inject
    ContainerLifecycleBO containerLifecycleBO;

    @Inject
    OrchestrationAppFacade orchestrationAppFacade;

    @Inject
    OrchestrationCleanupFacade orchestrationCleanupFacade;

    @Inject
    OrchestrationNetworkFacade orchestrationNetworkFacade;

    @Inject
    ManagedExecutor executor;

    private final AtomicBoolean running = new AtomicBoolean();

    public boolean cleanupClosedRunsInBackground(OpenRunsDTO openRuns) {
        if (!running.compareAndSet(false, true)) {
            Log.info("Run cleanup is already running, skipping this call");
            return false;
        }
        Uni.createFrom().item(() -> {
                    cleanupClosedRuns(openRuns);
                    return true;
                })
                .runSubscriptionOn(executor)
                .eventually(() -> running.set(false))
                .subscribe().with(done -> Log.info("Run cleanup finished"),
                        failure -> Log.errorf(failure, "Run cleanup failed: %s", failure.getMessage()));
        return true;
    }

    private void cleanupClosedRuns(OpenRunsDTO openRuns) {
        Set<String> openContainers = new HashSet<>(openRuns.getContainerIds());
        Set<Long> openAttempts = openRuns.getExecutionAttemptIds() == null
                ? Set.of() : new HashSet<>(openRuns.getExecutionAttemptIds());

        List<ContainerRunEntity> runs = containerRunAO.findStarted();
        Log.infof("Run cleanup: %d tracked runs, %d open containers, %d open attempts",
                runs.size(), openContainers.size(), openAttempts.size());
        for (ContainerRunEntity run : runs) {
            try {
                if (openContainers.contains(run.getContainerId()) || openAttempts.contains(run.getExecutionAttemptId())) {
                    syncOpenRun(run);
                } else {
                    closeRun(run);
                }
            } catch (Exception e) {
                Log.warnf(e, "Run cleanup failed for run %d (container %s): %s", run.getId(), run.getContainerId(), e.getMessage());
            }
        }
        orchestrationNetworkFacade.removeOrphanedTrackedNetworks();
    }

    private void closeRun(ContainerRunEntity run) {
        if (run.getStatus() == OrchestrationEntityStatus.INIT) {
            if (run.getCreatedAt().before(new Date())) {
                Log.infof("Aborting closed run %d (%s), its start was interrupted", run.getId(), run.getName());
                containerLifecycleBO.abortStart(run.getId(), run.getName());
            }
            return;
        }
        Log.infof("Removing container %s of closed run %d", run.getContainerId(), run.getId());
        orchestrationCleanupFacade.cleanupContainer(run.getContainerId(), true);
    }

    private void syncOpenRun(ContainerRunEntity run) {
        if (run.getStatus() == OrchestrationEntityStatus.INIT) {
            return;
        }
        String containerId = run.getContainerId();
        Optional<ContainerDTO> container = orchestrationAppFacade.findInspected(containerId);
        if (container.isEmpty()) {
            Log.warnf("Container %s of open run %d is gone", containerId, run.getId());
            containerLifecycleBO.markGone(containerId);
            return;
        }
        if (!container.get().getState().isFinished()) {
            return;
        }
        if (run.getStatus() == OrchestrationEntityStatus.STARTED) {
            Long exitCode = container.get().getExitCode();
            Log.infof("Container %s of run %d ended (%s, %s) with %s unobserved",
                    containerId, run.getId(), container.get().getState(), container.get().getStatus(), exitCode);
            containerLifecycleBO.finish(containerId, exitCode == null ? null : exitCode.intValue(), false);
        }
    }
}
