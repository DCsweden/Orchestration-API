package bio.cosy.flnet.orchestration.base;

public record ErrorResponseDTO(
        int status,
        String error,
        String message
) {
}