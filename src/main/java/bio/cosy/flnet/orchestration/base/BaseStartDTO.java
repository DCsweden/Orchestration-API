package bio.cosy.flnet.orchestration.base;

import jakarta.validation.constraints.NotBlank;
import jakarta.ws.rs.BadRequestException;
import lombok.Data;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Data
public abstract class BaseStartDTO {

    @NotBlank(message = "appImage cannot be blank")
    private String appImage;

    private List<String> environments = new ArrayList<>();

    private Long executionAttemptId;

    public abstract String getContainerName();

    public void addEnvironment(String env) {
        if (env != null && !env.isBlank()) {
            environments.add(env);
        }
    }

    public void addEnv(String key, Object value) {
        addEnvironment(key + "=" + value);
    }

    public void addOptionalEnv(String key, Optional<?> value) {
        value.ifPresent(v -> addEnvironment(key + "=" + v));
    }

    public void addJsonArrayEnv(String key, List<String> values) {
        try {
            ObjectMapper objectMapper = new ObjectMapper();
            String value = objectMapper.writeValueAsString(values);
            addEnv(key, value);
        } catch (JacksonException e) {
            throw new BadRequestException("Failed to serialize pipeline configuration value", e);
        }
    }

}
