package bio.cosy.featurecloud.orchestration.api.orchestration.container;

import bio.cosy.featurecloud.orchestration.api.logging.ContainerLogAO;
import bio.cosy.featurecloud.orchestration.api.logging.ContainerLogDTO;
import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.service.DockerAppService;
import bio.cosy.featurecloud.orchestration.service.DockerCleanupService;
import com.github.dockerjava.api.model.Container;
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
    DockerAppService dockerAppService;

    @Inject
    DockerCleanupService dockerCleanupService;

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

    public void removeLeftovers(Optional<Container> byLabels, String containerName) {
        Stream.concat(byLabels.stream(), dockerAppService.findOwnedByName(containerName).stream())
                .map(Container::getId)
                .distinct()
                .forEach(containerId -> {
                    Log.infof("Removing leftover container %s (name %s)", containerId, containerName);
                    dockerCleanupService.cleanupContainer(containerId, true, true, true);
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
        dockerAppService.getLogById(containerId)
                .emitOn(Infrastructure.getDefaultExecutor())
                .subscribe()
                .with(log -> storeLog(runId, containerId, log),
                        failure -> Log.errorf("Log stream of container %s failed: %s", containerId, failure.getMessage()),
                        () -> Log.infof("Log stream of container %s has ended", containerId));
    }

    public void stopContainer(String containerId, boolean removeVolumes) {
        dockerCleanupService.cleanupContainer(containerId, true, removeVolumes, true);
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
