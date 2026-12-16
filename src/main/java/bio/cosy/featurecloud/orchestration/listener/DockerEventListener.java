package bio.cosy.featurecloud.orchestration.listener;

import bio.cosy.featurecloud.orchestration.api.orchestration.container.ContainerLifecycleBO;
import bio.cosy.featurecloud.orchestration.docker.ContainerLabels;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.model.Event;
import com.github.dockerjava.api.model.EventType;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.Multi;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.commons.lang3.StringUtils;

import java.io.Closeable;
import java.io.IOException;
import java.util.Map;

import static bio.cosy.featurecloud.orchestration.docker.LabelsHelper.PIPELINE_VERSION;

@ApplicationScoped
public class DockerEventListener {

    @Inject
    DockerClient dockerClient;

    @Inject
    ContainerLifecycleBO containerLifecycleBO;

    public Multi<Event> events() {
        return Multi.createFrom().emitter(emitter -> {
            try {
                // Every container of this system, so app runs record their exit code too
                Map<String, String> labels = LabelsHelper.createLabels();
                dockerClient.eventsCmd()
                        .withEventTypeFilter(EventType.CONTAINER)
                        .withLabelFilter(labels)
                        //TODO ONLY FOR NOW
                        .withEventFilter("die", "destroy")
                        .exec(new ResultCallback.Adapter<Event>() {
                            @Override
                            public void onStart(Closeable stream) {
                                super.onStart(stream);
                                emitter.onTermination(() -> {
                                    try {
                                        close();
                                    } catch (IOException e) {
                                        Log.warn("Failed to close Docker event stream", e);
                                    }
                                });
                            }

                            @Override
                            public void onNext(Event event) {
                                if (event != null) {
                                    emitter.emit(event);
                                }
                            }

                            @Override
                            public void onError(Throwable failure) {
                                if (!emitter.isCancelled()) {
                                    emitter.fail(failure);
                                }
                            }

                            @Override
                            public void onComplete() {
                                onError(new IOException("Docker event stream ended"));
                            }
                        });
            } catch (Exception e) {
                emitter.fail(e);
            }
        });
    }

    public void dispatch(Event event) {
        if (event == null || event.getActor() == null) {
            return;
        }
        String id = event.getActor().getId();
        if (StringUtils.isEmpty(id)) {
            id = event.getId();
        }
        if (StringUtils.isEmpty(id)) {
            return;
        }
        try {
            if ("destroy".equals(event.getAction()) || "destroy".equals(event.getStatus())) {
                containerLifecycleBO.markGone(id);
                return;
            }
            Map<String, String> attributes = event.getActor().getAttributes() == null
                    ? Map.of() : event.getActor().getAttributes();
            containerLifecycleBO.finish(id, exitCodeOf(attributes),
                    PIPELINE_VERSION.equals(attributes.get(ContainerLabels.FEATURE_CLOUD_PIPELINE_VERSION.toString())));
        } catch (Exception e) {
            Log.errorf(e, "Handling Docker event %s of container %s failed", event.getAction(), id);
        }
    }

    private static Integer exitCodeOf(Map<String, String> attributes) {
        try {
            return attributes.containsKey("exitCode") ? Integer.valueOf(attributes.get("exitCode")) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

}
