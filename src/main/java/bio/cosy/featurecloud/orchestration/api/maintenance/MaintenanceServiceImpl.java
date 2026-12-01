package bio.cosy.featurecloud.orchestration.api.maintenance;

import io.smallrye.mutiny.Multi;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
public class MaintenanceServiceImpl implements MaintenanceService {

    @Inject
    MaintenanceProgressBO progressBO;

    @ConfigProperty(name = "orch.execution-backend", defaultValue = "docker")
    String executionBackend;

    @Override
    public Multi<MaintenanceStatusDTO> status() {
        return progressBO.progress();
    }

    @Override
    public Multi<MaintenanceStatusDTO> start(MaintenanceMode mode, String version, boolean all, String backup) {
        // Backup, restore and upgrade drive Docker directly (containers, volumes, the updater image).
        if ("kubernetes".equals(executionBackend)) {
            throw new WebApplicationException(Response.status(Response.Status.NOT_IMPLEMENTED)
                    .type(MediaType.TEXT_PLAIN_TYPE)
                    .entity("Maintenance (" + mode + ") is not supported on the Kubernetes execution backend yet.")
                    .build());
        }
        return progressBO.start(mode, version, all, backup);
    }
}
