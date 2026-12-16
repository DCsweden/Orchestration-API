package bio.cosy.flnet.orchestration.api.orchestration.volume;

import bio.cosy.flnet.orchestration.api.orchestration.OrchestrationEntityStatus;
import io.quarkus.hibernate.orm.panache.PanacheRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Optional;

@ApplicationScoped
public class ContainerRunVolumeAO implements PanacheRepository<ContainerRunVolumeEntity> {

    @Transactional
    public ContainerRunVolumeEntity findOrCreate(String name) {
        Optional<ContainerRunVolumeEntity> existingVolume = findActiveByName(name);
        if (existingVolume.isPresent()) {
            return existingVolume.get();
        }

        ContainerRunVolumeEntity volume = new ContainerRunVolumeEntity();
        volume.setName(name);
        volume.setRemoved(false);
        volume.setStatus(OrchestrationEntityStatus.INIT);
        persist(volume);
        return volume;
    }

    public Optional<ContainerRunVolumeEntity> findActiveByName(String name) {
        return find("name = ?1 and removed = false", name).firstResultOptional();
    }

    @Transactional
    public void markCreated(String name) {
        findActiveLocked(name)
                .ifPresent(volume -> volume.setStatus(OrchestrationEntityStatus.STARTED));
    }

    @Transactional
    public void markCreationFailed(String name) {
        findActiveLocked(name)
                .filter(volume -> volume.getStatus() == OrchestrationEntityStatus.INIT)
                .ifPresent(volume -> {
                    volume.setStatus(OrchestrationEntityStatus.FAILED);
                    volume.setRemoved(true);
                });
    }

    @Transactional
    public void markRemoved(String name) {
        findActiveLocked(name).ifPresent(volume -> {
            volume.setStatus(OrchestrationEntityStatus.STOPPED);
            volume.setRemoved(true);
        });
    }

    @Transactional
    public void markRemovalFailed(String name) {
        findActiveLocked(name)
                .ifPresent(volume -> volume.setStatus(OrchestrationEntityStatus.FAILED));
    }

    @Transactional
    public List<String> findRemovableNamesOfContainer(String containerId) {
        return find("removed = false"
                        + " and exists (select r.id from this.containerRuns r where r.containerId = ?1)"
                        + " and not exists (select o.id from this.containerRuns o"
                        + " where o.removed = false and o.containerId is distinct from ?1)", containerId)
                .stream()
                .map(ContainerRunVolumeEntity::getName)
                .toList();
    }

    private Optional<ContainerRunVolumeEntity> findActiveLocked(String name) {
        return find("name = ?1 and removed = false", name).withLock(LockModeType.PESSIMISTIC_WRITE).firstResultOptional();
    }
}
