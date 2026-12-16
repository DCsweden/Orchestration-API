import bio.cosy.flnet.orchestration.api.orchestration.image.ContainerImageBO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DockerImageNameTest {

    private final ContainerImageBO images = new ContainerImageBO();

    @Test
    void putsImagesWithoutRegistryOnDockerHub() {
        assertEquals("docker.io/library/nginx:alpine", images.addDockerHubDefaultsIfMissing("nginx:alpine"));
        assertEquals("docker.io/fl-net/code/transformer-1:abc", images.addDockerHubDefaultsIfMissing("fl-net/code/transformer-1:abc"));
    }

    @Test
    void keepsTheRegistryOfAnImage() {
        assertEquals("ghcr.io/fedlearnnet/x:latest", images.addDockerHubDefaultsIfMissing("ghcr.io/fedlearnnet/x:latest"));
        assertEquals("localhost:5000/x", images.addDockerHubDefaultsIfMissing("localhost:5000/x"));
        assertEquals("localhost/x", images.addDockerHubDefaultsIfMissing("localhost/x"));
    }
}
