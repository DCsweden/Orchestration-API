package bio.cosy.featurecloud.orchestration.api.orchestration.image;


import bio.cosy.featurecloud.orchestration.api.orchestration.container.ContainerRunEntity;
import bio.cosy.featurecloud.orchestration.base.BaseEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.util.Date;
import java.util.Set;

@Setter
@Getter
@Entity
@Table(name = "container_run_images",
        uniqueConstraints = @UniqueConstraint(name = "unique_image_name", columnNames = {"name"})
)
public class ContainerRunImageEntity extends BaseEntity {
    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "removed")
    private Boolean removed;

    @Column(name = "local_only")
    private Boolean localOnly;

    @Enumerated(EnumType.STRING)
    @Column(name = "pull_state")
    private ImagePullState pullState;

    @Column(name = "registry")
    private String registry;

    @Column(name = "last_checked")
    private Date lastChecked;

    @Column(name = "error", columnDefinition = "TEXT")
    private String error;

    @OneToMany(mappedBy = "image")
    private Set<ContainerRunEntity> containerRuns;
}
