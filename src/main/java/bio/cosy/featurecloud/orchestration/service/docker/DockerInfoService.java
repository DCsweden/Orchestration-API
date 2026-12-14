package bio.cosy.featurecloud.orchestration.service.docker;

import bio.cosy.featurecloud.orchestration.api.info.ContainerRuntimeInfoDTO;
import bio.cosy.featurecloud.orchestration.api.info.RuntimeResourcesDTO;
import bio.cosy.featurecloud.orchestration.service.docker.mapper.DockerInfoMapper;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationInfoService;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.model.*;
import io.smallrye.common.annotation.Identifier;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@ApplicationScoped
@Identifier("docker")
public class DockerInfoService implements OrchestrationInfoService {

    private static final Duration STATS_TIMEOUT = Duration.ofSeconds(5);

    @Inject
    DockerClient dockerClient;

    @Inject
    DockerInfoMapper infoMapper;

    @Override
    public ContainerRuntimeInfoDTO loadInfo() {
        return infoMapper.mapInfoToDTO(getInfo());
    }

    private Info getInfo() {
        return dockerClient.infoCmd().exec();
    }

    @Override
    public RuntimeResourcesDTO loadResources() {
        Info info = getInfo();
        List<Statistics> stats = loadRunningContainerStats();
        int cores = info.getNCPU() != null ? info.getNCPU() : Runtime.getRuntime().availableProcessors();
        double usedCores = stats.stream().mapToDouble(stat -> containerCpuCores(stat, cores)).sum();
        long usedMemory = stats.stream().mapToLong(this::containerMemoryBytes).sum();
        return new RuntimeResourcesDTO(info.getNCPU(), info.getMemTotal(), usedCores, usedMemory, true);
    }

    /**
     * One-shot stats of all running containers, requested in parallel.
     * Containers not answering within the timeout are skipped.
     */
    private List<Statistics> loadRunningContainerStats() {
        List<DockerStatsCallback> callbacks = dockerClient.listContainersCmd().exec().stream()
                .map(container -> dockerClient.statsCmd(container.getId())
                        .withNoStream(true)
                        .exec(new DockerStatsCallback()))
                .toList();
        long deadline = System.nanoTime() + STATS_TIMEOUT.toNanos();
        List<Statistics> result = new ArrayList<>();
        for (DockerStatsCallback callback : callbacks) {
            try {
                long remaining = Math.max(0, deadline - System.nanoTime());
                if (callback.awaitCompletion(remaining, TimeUnit.NANOSECONDS) && callback.getStatistics() != null) {
                    result.add(callback.getStatistics());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } finally {
                closeQuietly(callback);
            }
        }
        return result;
    }

    private double containerCpuCores(Statistics stats, int fallbackCores) {
        CpuStatsConfig cpu = stats.getCpuStats();
        CpuStatsConfig preCpu = stats.getPreCpuStats();
        if (cpu == null || preCpu == null || cpu.getCpuUsage() == null || preCpu.getCpuUsage() == null
                || cpu.getCpuUsage().getTotalUsage() == null || preCpu.getCpuUsage().getTotalUsage() == null
                || cpu.getSystemCpuUsage() == null || preCpu.getSystemCpuUsage() == null) {
            return 0;
        }
        long cpuDelta = cpu.getCpuUsage().getTotalUsage() - preCpu.getCpuUsage().getTotalUsage();
        long systemDelta = cpu.getSystemCpuUsage() - preCpu.getSystemCpuUsage();
        if (cpuDelta <= 0 || systemDelta <= 0) {
            return 0;
        }
        long onlineCpus = cpu.getOnlineCpus() != null ? cpu.getOnlineCpus() : fallbackCores;
        return (double) cpuDelta / systemDelta * onlineCpus;
    }

    private long containerMemoryBytes(Statistics stats) {
        MemoryStatsConfig memory = stats.getMemoryStats();
        if (memory == null || memory.getUsage() == null) {
            return 0;
        }
        long usage = memory.getUsage();
        StatsConfig details = memory.getStats();
        if (details != null) {
            Long inactiveFile = details.getInactiveFile() != null ? details.getInactiveFile() : details.getTotalInactiveFile();
            if (inactiveFile != null && inactiveFile < usage) {
                return usage - inactiveFile;
            }
        }
        return usage;
    }

    private void closeQuietly(DockerStatsCallback callback) {
        try {
            callback.close();
        } catch (IOException ignored) {
        }
    }
}
