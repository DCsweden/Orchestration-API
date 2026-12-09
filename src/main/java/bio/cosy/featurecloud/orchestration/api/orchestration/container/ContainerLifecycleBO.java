package bio.cosy.featurecloud.orchestration.api.orchestration.container;

import bio.cosy.featurecloud.orchestration.api.logging.ContainerLogAO;
import bio.cosy.featurecloud.orchestration.api.logging.ContainerLogDTO;
import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.execution.AppExecutionService;
import bio.cosy.featurecloud.orchestration.execution.AppInstance;
import io.quarkus.logging.Log;
import io.quarkus.runtime.ShutdownEvent;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.OnOverflow;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import static bio.cosy.featurecloud.orchestration.api.orchestration.container.ContainerServiceImpl.LOG_CHANNEL;

@ApplicationScoped
public class ContainerLifecycleBO {

    @Inject
    AppExecutionService appExecutionService;

    @Inject
    ContainerRunAO containerRunAO;

    @Inject
    ContainerLogAO containerLogAO;

    @Inject
    ContainerConfig containerConfig;

    @Inject
    @Channel(LOG_CHANNEL)
    @OnOverflow(OnOverflow.Strategy.DROP)
    Emitter<ContainerLogDTO> logEmitter;

    private final Set<String> startedContainers = ConcurrentHashMap.newKeySet();

    void onShutdown(@Observes ShutdownEvent ev) {
        if (!containerConfig.autoStop()) {
            Log.info("Auto-stop is disabled, skipping container shutdown");
            return;
        }
        for (String containerId : startedContainers) {
            try {
                stopContainer(containerId, true);
            } catch (Exception e) {
                Log.errorf(e, "Failed to stop container %s during shutdown", containerId);
            }
        }
    }

    public void removeLeftovers(Optional<String> idByLabels, String containerName) {
        Stream.concat(idByLabels.stream(), appExecutionService.getByName(containerName).map(AppInstance::id).stream())
                .distinct()
                .forEach(containerId -> {
                    Log.infof("Removing leftover container %s (name %s)", containerId, containerName);
                    appExecutionService.cleanupContainer(containerId, true);
                });
    }

    public void track(String containerId) {
        startedContainers.add(containerId);
    }

    public void forget(String containerId) {
        startedContainers.remove(containerId);
    }

    public void markStarted(Long runId, String containerId) {
        track(containerId);
        containerRunAO.updateStatus(runId, containerId, ContainerRunStatus.STARTED);
        appExecutionService.getLogById(containerId)
                .emitOn(Infrastructure.getDefaultExecutor())
                .subscribe()
                .with(log -> storeLog(runId, containerId, log),
                        failure -> Log.errorf("Log stream of container %s failed: %s", containerId, failure.getMessage()),
                        () -> Log.infof("Log stream of container %s has ended", containerId));
    }

    public void stopContainer(String containerId, boolean removeVolumes) {
        appExecutionService.cleanupContainer(containerId, removeVolumes);
        forget(containerId);
    }

    private void storeLog(Long runId, String containerId, String log) {
        if (containerConfig.logContainerLogs()) {
            Log.infof("Container %s log: %s", containerId, log);
        }
        ContainerLogDTO logDTO = containerLogAO.createLogTransactional(runId, log);
        if (logDTO == null) {
            return;
        }
        try {
            logEmitter.send(logDTO);
        } catch (Exception e) {
            Log.debug("Log not published, the SSE client is gone", e);
        }
    }
}
