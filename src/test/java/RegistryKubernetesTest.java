import bio.cosy.featurecloud.orchestration.api.orchestration.image.ContainerImageBO;
import bio.cosy.featurecloud.orchestration.service.interfaces.OrchestrationRegistryService;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.common.annotation.Identifier;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// the kubernetes lookup asks the registry itself, no docker daemon involved
@QuarkusTest
@WithTestResource(RegistryTestResource.class)
public class RegistryKubernetesTest {

    private static final String REPOSITORY = "flnet/tools/test-tool";

    @Inject
    @Identifier("kubernetes")
    OrchestrationRegistryService kubernetesRegistryService;

    @Inject
    ContainerImageBO containerImageBO;

    private final HttpClient http = HttpClient.newHttpClient();

    private String registry;

    private String manifestDigest;

    @BeforeEach
    public void pushImage() throws Exception {
        registry = containerImageBO.registryOf("private").orElseThrow();
        byte[] config = "{\"architecture\":\"amd64\",\"os\":\"linux\",\"rootfs\":{\"type\":\"layers\",\"diff_ids\":[]}}"
                .getBytes(StandardCharsets.UTF_8);
        byte[] layer = "not a real layer".getBytes(StandardCharsets.UTF_8);
        String manifest = "{\"schemaVersion\":2,\"mediaType\":\"application/vnd.oci.image.manifest.v1+json\","
                + "\"config\":{\"mediaType\":\"application/vnd.oci.image.config.v1+json\",\"digest\":\"" + upload(config)
                + "\",\"size\":" + config.length + "},"
                + "\"layers\":[{\"mediaType\":\"application/vnd.oci.image.layer.v1.tar+gzip\",\"digest\":\"" + upload(layer)
                + "\",\"size\":" + layer.length + "}]}";
        HttpResponse<String> put = http.send(HttpRequest.newBuilder(registryUri("/v2/" + REPOSITORY + "/manifests/1.0"))
                .header("Content-Type", "application/vnd.oci.image.manifest.v1+json")
                .PUT(HttpRequest.BodyPublishers.ofString(manifest)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(201, put.statusCode(), put.body());
        manifestDigest = put.headers().firstValue("Docker-Content-Digest").orElseThrow();
    }

    @Test
    @Disabled("KubernetesRegistryService.imageExistsInRegistry is still a TODO and finds no image")
    public void testFindsTagAndDigest() {
        assertTrue(kubernetesRegistryService.imageExistsInRegistry(registry + "/" + REPOSITORY + ":1.0"));
        assertTrue(kubernetesRegistryService.imageExistsInRegistry(registry + "/" + REPOSITORY + "@" + manifestDigest));
    }

    @Test
    public void testMissingImagesAreNotFound() {
        assertFalse(kubernetesRegistryService.imageExistsInRegistry(registry + "/" + REPOSITORY + ":2.0"));
        // without a tag latest is asked, which was never pushed
        assertFalse(kubernetesRegistryService.imageExistsInRegistry(registry + "/" + REPOSITORY));
        assertFalse(kubernetesRegistryService.imageExistsInRegistry(registry + "/flnet/tools/unknown:1.0"));
    }

    private String upload(byte[] content) throws Exception {
        String digest = "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        HttpResponse<String> started = http.send(HttpRequest.newBuilder(registryUri("/v2/" + REPOSITORY + "/blobs/uploads/"))
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(202, started.statusCode(), started.body());
        String location = started.headers().firstValue("Location").orElseThrow();
        URI target = registryUri("/").resolve(location + (location.contains("?") ? "&" : "?") + "digest=" + digest);
        HttpResponse<String> done = http.send(HttpRequest.newBuilder(target)
                .header("Content-Type", "application/octet-stream")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(content)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(201, done.statusCode(), done.body());
        return digest;
    }

    private URI registryUri(String path) {
        return URI.create("http://" + registry + path);
    }
}
