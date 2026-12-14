package bio.cosy.featurecloud.orchestration.service;

import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationNetworkExternalDBService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import org.apache.commons.lang3.StringUtils;

import java.util.List;

@ApplicationScoped
@Typed(OrchestrationNetworkExternalDBFacade.class)
public class OrchestrationNetworkExternalDBFacade extends OrchestrationRuntime<OrchestrationNetworkExternalDBService> implements OrchestrationNetworkExternalDBService {

    @Override
    public void connectExternalSource(String containerId, String externalSource) {
        if (StringUtils.isBlank(externalSource)) {
            return;
        }
        if (!containerConfig.network().externalSources().orElse(List.of()).contains(externalSource)) {
            throw new IllegalStateException("External source '" + externalSource
                    + "' is not listed in 'container.network.external-sources'");
        }
        runtime.connectExternalSource(containerId, externalSource);
    }

    @Override
    public void removeForwarder(String containerId) {
        runtime.removeForwarder(containerId);
    }

    @Override
    public void removeOrphanedForwarders() {
        runtime.removeOrphanedForwarders();
    }
}
