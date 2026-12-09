package bio.cosy.featurecloud.orchestration;


import io.quarkus.logging.Log;
import bio.cosy.featurecloud.orchestration.base.ErrorResponseDTO;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

@Provider
public class UnhandledExceptionMapper implements ExceptionMapper<Exception> {

    @Override
    public Response toResponse(Exception ex) {
        Log.error("Unhandled exception", ex);
        var body = new ErrorResponseDTO(500, "Internal Server Error", "Unexpected error, details are in the orch-api log");
        return Response.status(500)
                .type(MediaType.APPLICATION_JSON)
                .entity(body)
                .build();
    }
}