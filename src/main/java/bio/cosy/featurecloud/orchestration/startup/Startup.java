package bio.cosy.featurecloud.orchestration.startup;

import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.service.OrchestrationNetworkExternalDBFacade;
import bio.cosy.featurecloud.orchestration.service.OrchestrationNetworkFacade;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

@ApplicationScoped
public class Startup {

    @Inject
    ContainerConfig containerConfig;

    @Inject
    OrchestrationNetworkFacade orchestrationNetworkFacade;

    @Inject
    OrchestrationNetworkExternalDBFacade orchestrationNetworkExternalDBFacade;

    void onStartup(@Observes StartupEvent event) {
        if (!containerConfig.network().cleanupOrphans()) {
            Log.info("Orphaned dedicated network cleanup is disabled");
            return;
        }
        try {
            orchestrationNetworkFacade.removeOrphanedDedicatedNetworks();
        } catch (Exception ex) {
            // an unreachable runtime must not keep the API from starting
            Log.warnf(ex, "Failed to remove orphaned dedicated networks: %s", ex.getMessage());
        }
        try {
            orchestrationNetworkExternalDBFacade.removeOrphanedForwarders();
        } catch (Exception ex) {
            Log.warnf(ex, "Failed to remove orphaned forwarders: %s", ex.getMessage());
        }
    }

}
