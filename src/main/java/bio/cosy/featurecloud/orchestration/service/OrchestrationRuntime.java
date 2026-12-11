package bio.cosy.featurecloud.orchestration.service;

import bio.cosy.featurecloud.orchestration.config.ContainerConfig;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationService;
import io.quarkus.logging.Log;
import io.smallrye.common.annotation.Identifier;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

public abstract class OrchestrationRuntime<T extends OrchestrationService> {

    @Inject
    @Any
    Instance<T> runtimes;

    @Inject
    protected ContainerConfig containerConfig;

    protected T runtime;

    @PostConstruct
    void selectRuntime() {
        String identifier = containerConfig.runtime().identifier();
        Instance<T> selected = runtimes.select(Identifier.Literal.of(identifier));
        if (!selected.isResolvable()) {
            throw new IllegalStateException("No implementation with @Identifier(\"" + identifier + "\") for "
                    + getClass().getSimpleName() + " of container runtime " + identifier);
        }
        runtime = selected.get();
        Log.infof("Container runtime: %s for %s", identifier, getClass().getSimpleName());
    }
}
