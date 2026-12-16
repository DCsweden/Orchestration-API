package bio.cosy.flnet.orchestration.api.logging;

import bio.cosy.flnet.orchestration.config.ContainerConfig;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.OnOverflow;

import static bio.cosy.flnet.orchestration.api.orchestration.container.ContainerServiceImpl.LOG_CHANNEL;

@ApplicationScoped
public class ContainerLogBO {

    @Inject
    ContainerConfig containerConfig;

    @Inject
    ContainerLogAO containerLogAO;

    @Inject
    @Channel(LOG_CHANNEL)
    @OnOverflow(OnOverflow.Strategy.DROP)
    Emitter<ContainerLogDTO> logEmitter;

    public void storeLog(Long runId, String containerId, String log) {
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
