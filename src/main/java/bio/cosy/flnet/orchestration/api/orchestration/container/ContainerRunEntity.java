package bio.cosy.flnet.orchestration.api.orchestration.container;

import bio.cosy.flnet.orchestration.api.logging.ContainerLogEntity;
import bio.cosy.flnet.orchestration.api.orchestration.OrchestrationEntityStatus;
import bio.cosy.flnet.orchestration.api.orchestration.image.ContainerRunImageEntity;
import bio.cosy.flnet.orchestration.api.orchestration.network.ContainerRunNetworkEntity;
import bio.cosy.flnet.orchestration.api.orchestration.volume.ContainerRunVolumeEntity;
import bio.cosy.flnet.orchestration.base.BaseEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.util.HashSet;
import java.util.Set;

@Setter
@Getter
@Entity
@Table(name = "container_runs")
public class ContainerRunEntity extends BaseEntity {

    @Column(name = "name", nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "type")
    private ContainerRunType type;

    @Column(name = "container_id")
    private String containerId;

    @Enumerated(EnumType.STRING)
    private OrchestrationEntityStatus status;

    @Column(name = "execution_attempt_id")
    private Long executionAttemptId;

    @Column(name = "exit_code")
    private Integer exitCode;

    @Column(name = "removed")
    private Boolean removed;

    @ManyToOne(cascade = CascadeType.REFRESH)
    @JoinColumn(name = "image_id")
    private ContainerRunImageEntity image;

    @ManyToMany
    @JoinTable(
            name = "container_linked_networks",
            joinColumns = @JoinColumn(name = "container_run_id"),
            inverseJoinColumns = @JoinColumn(name = "network_id"))
    private Set<ContainerRunNetworkEntity> networks = new HashSet<>();

    @ManyToMany
    @JoinTable(
            name = "container_linked_volumes",
            joinColumns = @JoinColumn(name = "container_run_id"),
            inverseJoinColumns = @JoinColumn(name = "volume_id"))
    private Set<ContainerRunVolumeEntity> volumes = new HashSet<>();

    @OneToMany(mappedBy = "containerRun", cascade = CascadeType.ALL)
    private Set<ContainerLogEntity> logs;

    public boolean isActive() {
        return status != null && status.isActive();
    }
}
