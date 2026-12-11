package bio.cosy.featurecloud.orchestration.service.docker;

import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.model.Statistics;
import lombok.Getter;


@Getter
public class DockerStatsCallback extends ResultCallback.Adapter<Statistics> {

    private volatile Statistics statistics;

    @Override
    public void onNext(Statistics statistics) {
        this.statistics = statistics;
    }
}
