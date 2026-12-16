package bio.cosy.flnet.orchestration.api.orchestration.network;

import bio.cosy.flnet.orchestration.api.orchestration.OrchestrationEntityStatus;
import bio.cosy.flnet.orchestration.api.orchestration.container.ContainerRunEntity;
import bio.cosy.flnet.orchestration.base.BaseEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.util.Set;

@Setter
@Getter
@Entity
@Table(name = "container_run_networks")
public class ContainerRunNetworkEntity extends BaseEntity {

    @Column(name = "removed")
    private Boolean removed;

    @Column(name = "name", nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    private OrchestrationEntityStatus status;

    @ManyToMany(mappedBy = "networks")
    private Set<ContainerRunEntity> containerRuns;
}
