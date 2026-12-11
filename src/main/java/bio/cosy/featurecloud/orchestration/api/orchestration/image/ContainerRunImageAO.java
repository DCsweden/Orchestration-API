package bio.cosy.featurecloud.orchestration.api.orchestration.image;

import io.quarkus.hibernate.orm.panache.PanacheRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;

import java.util.Date;
import java.util.Optional;

@ApplicationScoped
public class ContainerRunImageAO implements PanacheRepository<ContainerRunImageEntity> {

    @Transactional
    public ContainerRunImageEntity create(String name, String registry, ImagePullState pullState) {
        ContainerRunImageEntity image = new ContainerRunImageEntity();
        image.setName(name);
        image.setRemoved(false);
        image.setRegistry(registry);
        image.setLocalOnly(pullState == ImagePullState.LOCAL);
        image.setPullState(pullState);
        image.setLastChecked(new Date());
        persist(image);
        return image;
    }

    @Transactional
    public void createError(String name, String registry, Boolean localOnly, String error) {
        ContainerRunImageEntity image = new ContainerRunImageEntity();
        image.setName(name);
        image.setRemoved(true);
        image.setRegistry(registry);
        image.setLocalOnly(localOnly);
        image.setLastChecked(new Date());
        image.setError(error);
        persist(image);
    }

    @Transactional
    public Optional<ContainerRunImageEntity> findByName(String name) {
        return find("name", name).firstResultOptional();
    }

    @Transactional
    public Optional<ContainerRunImageEntity> findAndUpdateLastCheckedByName(String imageName, ImagePullState pullState) {
        Optional<ContainerRunImageEntity> image = findLockedByName(imageName);
        image.ifPresent(existing -> {
            existing.setLastChecked(new Date());
            existing.setLocalOnly(pullState == ImagePullState.LOCAL);
            existing.setPullState(pullState);
            existing.setError(null);
            existing.setRemoved(false);
        });
        return image;
    }

    @Transactional
    public void updateError(Long id, String error) {
        findByIdOptional(id, LockModeType.PESSIMISTIC_WRITE).ifPresent(image -> {
            image.setError(error);
            image.setRemoved(true);
            image.setLastChecked(new Date());
        });
    }

    @Transactional
    public void markRemoved(String name) {
        findLockedByName(name).ifPresent(image -> image.setRemoved(true));
    }

    private Optional<ContainerRunImageEntity> findLockedByName(String name) {
        return find("name", name).withLock(LockModeType.PESSIMISTIC_WRITE).firstResultOptional();
    }
}
