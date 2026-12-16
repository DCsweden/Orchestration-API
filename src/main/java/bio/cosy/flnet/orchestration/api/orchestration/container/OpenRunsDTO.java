package bio.cosy.flnet.orchestration.api.orchestration.container;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class OpenRunsDTO {

    @NotNull(message = "containerIds cannot be null")
    private List<String> containerIds = new ArrayList<>();

    private List<Long> executionAttemptIds = new ArrayList<>();
}
