package bio.cosy.featurecloud.orchestration.service.kubernetes.mapper;

import bio.cosy.featurecloud.orchestration.api.orchestration.volume.dto.VolumeDTO;
import bio.cosy.featurecloud.orchestration.helper.QuarkusMappingConfig;
import io.fabric8.kubernetes.api.model.ObjectMeta;
import io.fabric8.kubernetes.api.model.PersistentVolumeClaim;
import io.fabric8.kubernetes.api.model.Quantity;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.NullValueCheckStrategy;

import java.util.LinkedHashMap;
import java.util.Map;

@Mapper(config = QuarkusMappingConfig.class, nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface KubernetesVolumeMapper {

    String VOLUME_NAME_KEY = "featurecloud.volume.name";

    @Mapping(target = "name", source = "metadata", qualifiedByName = "nameOf")
    @Mapping(target = "labels", source = "metadata.labels")
    @Mapping(target = "driver", source = "spec.storageClassName")
    // the bound persistent volume, empty until a pod uses the claim
    @Mapping(target = "mountpoint", source = "spec.volumeName")
    @Mapping(target = "options", source = "claim", qualifiedByName = "optionsOf")
    VolumeDTO mapClaimToDTO(PersistentVolumeClaim claim);

    @Named("nameOf")
    default String nameOf(ObjectMeta metadata) {
        if (metadata.getAnnotations() != null && metadata.getAnnotations().containsKey(VOLUME_NAME_KEY)) {
            return metadata.getAnnotations().get(VOLUME_NAME_KEY);
        }
        return metadata.getName();
    }

    @Named("optionsOf")
    default Map<String, String> optionsOf(PersistentVolumeClaim claim) {
        Map<String, String> options = new LinkedHashMap<>();
        if (claim.getStatus() != null && claim.getStatus().getPhase() != null) {
            options.put("phase", claim.getStatus().getPhase());
        }
        if (claim.getSpec() != null && claim.getSpec().getResources() != null && claim.getSpec().getResources().getRequests() != null) {
            Quantity size = claim.getSpec().getResources().getRequests().get("storage");
            if (size != null) {
                options.put("size", size.toString());
            }
        }
        return options;
    }
}
