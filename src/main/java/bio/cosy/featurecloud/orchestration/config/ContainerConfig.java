package bio.cosy.featurecloud.orchestration.config;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import io.smallrye.config.WithName;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

@ConfigMapping(prefix = "container")
public interface ContainerConfig {

    @WithName("auto-stop")
    @WithDefault("true")
    boolean autoStop();

    Optional<String> name();

    @WithName("runtime")
    @WithDefault("docker")
    ContainerRuntime runtime();

    Host host();

    Memory memory();

    Cpu cpu();

    Enable enable();

    Network network();

    Volume volume();


    @WithName("log-container-logs")
    @WithDefault("true")
    Boolean logContainerLogs();

    @WithName("file-transfer-volume")
    FileTransferVolume fileTransferVolume();

    @WithName("file-transfer")
    FileTransfer fileTransfer();

    @WithName("pull-timeout")
    @WithDefault("15m")
    Duration pullTimeout();

    // Platform images started like apps but pulled from ghcr, e.g. the runner of custom ETL code; exact names, any tag
    @WithName("runtime-images")
    @WithDefault("ghcr.io/fedlearnnet/python-tool-api/code-transformer-runtime")
    List<String> runtimeImages();

    // Name prefixes of images built by local-only pipelines, e.g. custom ETL code; started only when present locally
    @WithName("local-image-prefixes")
    @WithDefault("fl-net/code/")
    List<String> localImagePrefixes();

    interface Host {

        @WithName("override")
        Optional<String> override();
    }

    interface Memory {
        @WithName("limit")
        Optional<Long> limit();

        @WithName("swap")
        Optional<Long> swap();
    }

    interface Cpu {
        @WithName("shares")
        Optional<Integer> shares();
    }

    interface Enable {
        @WithName("autokill")
        Optional<Boolean> autokill();

        @WithName("oomkill-disable")
        Optional<Boolean> oomkillDisable();
    }

    interface Network {

        //Pre-existing docker networks every started container is attached to.
        @WithName("names")
        Optional<List<String>> names();

        //Learning API container attached to the dedicated network created for every started
        // container. Required format: <container>:<port>, e.g. local-learning-api:8080.
        @WithName("learning")
        Optional<String> learning();

        // only attached when the started container asked for
        // federated learning access. Required format: <container>:<port>, e.g. controller:8001.
        @WithName("controller")
        Optional<String> controller();

        @WithName("relay")
        Optional<String> relay();

        // external databases a TRE app may reach: a container joined to its network, e.g. neo4j, or an
        // address outside docker, e.g. 10.0.5.12:5432, relayed by a forwarder container
        @WithName("external-sources")
        Optional<List<String>> externalSources();

        // relays one address outside docker to the internal network of a TRE app
        @WithName("forwarder-image")
        @WithDefault("alpine/socat:1.8.1.1")
        String forwarderImage();

        // Attach containers to the configured non-internal networks even when they were started
        //without internet access. Only meant for local/dev setups.
        @WithName("always-bridge")
        @WithDefault("false")
        boolean alwaysBridge();

        // Remove dedicated networks whose container is gone on startup
        @WithName("cleanup-orphans")
        @WithDefault("true")
        boolean cleanupOrphans();
    }

    // Volumes orch creates, e.g. workflow input/output
    interface Volume {
        // docker: size quota, skipped when the volume root has no quota support; kubernetes: PVC storage request
        @WithDefault("10G")
        String size();

        // kubernetes only: storage class of the PVC, cluster default when unset
        Optional<String> storageClass();
    }

    interface FileTransferVolume {
        @WithName("name")
        Optional<String> name();

        @WithName("path")
        Optional<String> path();
    }

    interface FileTransfer {
        @WithName("grant-users")
        Optional<List<String>> grantUsers();

        @WithName("grant-group")
        Optional<List<String>> grantGroup();
    }
}
