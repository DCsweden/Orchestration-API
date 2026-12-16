package bio.cosy.flnet.orchestration.api.orchestration.container;

import bio.cosy.flnet.orchestration.api.orchestration.OrchestrationEntityStatus;
import bio.cosy.flnet.orchestration.api.orchestration.image.ContainerRunImageEntity;
import bio.cosy.flnet.orchestration.api.orchestration.network.ContainerRunNetworkEntity;
import bio.cosy.flnet.orchestration.api.orchestration.volume.ContainerRunVolumeAO;
import io.quarkus.hibernate.orm.panache.PanacheRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Optional;

@ApplicationScoped
public class ContainerRunAO implements PanacheRepository<ContainerRunEntity> {

    @Inject
    ContainerRunVolumeAO containerRunVolumeAO;

    @Transactional
    public ContainerRunEntity create(String name, ContainerRunType type, Long imageId, Long executionAttemptId) {
        ContainerRunImageEntity image = getEntityManager().getReference(ContainerRunImageEntity.class, imageId);
        ContainerRunEntity containerRunEntity = new ContainerRunEntity();
        containerRunEntity.setName(name);
        containerRunEntity.setType(type);
        containerRunEntity.setImage(image);
        containerRunEntity.setExecutionAttemptId(executionAttemptId);
        containerRunEntity.setRemoved(false);
        containerRunEntity.setStatus(OrchestrationEntityStatus.INIT);
        persist(containerRunEntity);
        return containerRunEntity;
    }

    @Transactional
    public List<ContainerRunEntity> findStarted() {
        return find("removed = ?1 AND containerId IS NOT NULL", false).list();
    }

    @Transactional
    public Optional<ContainerRunType> findTypeOfContainer(String containerId) {
        return find("containerId", containerId).firstResultOptional().map(ContainerRunEntity::getType);
    }

    @Transactional
    public void setContainerId(Long id, String containerId) {
        findByIdOptionalLocked(id)
                .ifPresent(run -> run.setContainerId(containerId));
    }

    @Transactional
    public void linkVolumes(Long id, List<String> volumeNames) {
        findByIdOptionalLocked(id)
                .ifPresent(run -> volumeNames.forEach(name ->
                        containerRunVolumeAO.findActiveByName(name).ifPresent(run.getVolumes()::add)));
    }

    @Transactional
    public void addNetwork(String containerId, ContainerRunNetworkEntity network) {
        findLockedByContainerId(containerId).ifPresent(run -> run.getNetworks().add(network));
    }

    @Transactional
    public void setStatusStarted(Long id, String containerId) {
        findByIdOptionalLocked(id).ifPresent(run -> {
            run.setContainerId(containerId);
            if (run.getStatus() == OrchestrationEntityStatus.INIT) {
                run.setStatus(OrchestrationEntityStatus.STARTED);
            }
        });
    }

    @Transactional
    public void markStopRequested(String containerId) {
        findLockedByContainerId(containerId)
                .filter(ContainerRunEntity::isActive)
                .ifPresent(run -> run.setStatus(OrchestrationEntityStatus.STOPPED));
    }

    @Transactional
    public void recordExit(String containerId, Integer exitCode) {
        findLockedByContainerId(containerId).ifPresent(run -> {
            run.setExitCode(exitCode);
            if (run.isActive()) {
                run.setStatus(exitCode != null && exitCode == 0
                        ? OrchestrationEntityStatus.COMPLETED : OrchestrationEntityStatus.FAILED);
            }
        });
    }

    @Transactional
    public void markRemoved(String containerId) {
        findLockedByContainerId(containerId).ifPresent(run -> {
            if (run.isActive()) {
                run.setStatus(OrchestrationEntityStatus.UNKNOWN);
            }
            run.setRemoved(true);
        });
    }

    @Transactional
    public void markAborted(Long id) {
        findByIdOptionalLocked(id).ifPresent(run -> {
            run.setStatus(OrchestrationEntityStatus.ABORTED);
            run.setRemoved(true);
        });
    }

    private Optional<ContainerRunEntity> findByIdOptionalLocked(Long id) {
        return findByIdOptional(id, LockModeType.PESSIMISTIC_WRITE);
    }

    private Optional<ContainerRunEntity> findLockedByContainerId(String containerId) {
        return find("containerId", containerId).withLock(LockModeType.PESSIMISTIC_WRITE).firstResultOptional();
    }
}
