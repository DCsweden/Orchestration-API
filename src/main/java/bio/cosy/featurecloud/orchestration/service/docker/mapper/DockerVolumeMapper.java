package bio.cosy.featurecloud.orchestration.service.docker.mapper;

import bio.cosy.featurecloud.orchestration.api.orchestration.volume.dto.VolumeDTO;
import bio.cosy.featurecloud.orchestration.helper.QuarkusMappingConfig;
import com.github.dockerjava.api.command.CreateVolumeResponse;
import com.github.dockerjava.api.command.InspectVolumeResponse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;

@Mapper(config = QuarkusMappingConfig.class, nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface DockerVolumeMapper {

    VolumeDTO mapVolumeToDTO(InspectVolumeResponse volume);

    @Mapping(target = "options", ignore = true)
    VolumeDTO mapCreatedToDTO(CreateVolumeResponse volume);
}
