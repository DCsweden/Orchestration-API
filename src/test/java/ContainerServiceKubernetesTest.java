import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static io.restassured.RestAssured.given;

// same REST flow as on docker, with pods on k3s
@QuarkusTest
@TestProfile(KubernetesK3sProfile.class)
@WithTestResource(K3sTestResource.class)
public class ContainerServiceKubernetesTest extends ContainerServiceTest {

    @Inject
    KubernetesClient kubernetesClient;

    // the single k3s node is the whole cluster
    @Test
    @Order(10)
    public void testResourcesAreTheNodeAllocatable() {
        var allocatable = kubernetesClient.nodes().list().getItems().getFirst().getStatus().getAllocatable();

        var resources = orchestrationInfoFacade.loadResources();

        Assertions.assertEquals(allocatable.get("cpu").getNumericalAmount().intValue(), resources.getCores());
        Assertions.assertEquals(allocatable.get("memory").getNumericalAmount().longValue(), resources.getMemoryBytes());
        Assertions.assertFalse(resources.isHostLocal());
    }

    @Test
    @Order(11)
    public void testInfoDescribesTheCluster() {
        String node = kubernetesClient.nodes().list().getItems().getFirst().getMetadata().getName();

        given()
                .when().get("/docker/info")
                .then()
                .statusCode(200)
                .body("runtime", org.hamcrest.Matchers.equalTo("KUBERNETES"))
                .body("nodes", org.hamcrest.Matchers.equalTo(1))
                .body("name", org.hamcrest.Matchers.equalTo(node))
                .body("containersPaused", org.hamcrest.Matchers.nullValue())
                .body("details.label", org.hamcrest.Matchers.hasItems("Container runtime", "Kubelet version"));
    }

    // the kubelet pulls on pod start, so running proves pull and scheduling;
    // no transaction, a slow pull would outlast its timeout
    @Test
    @Order(3)
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public void testPodIsRunning() throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(3));
        String state = null;
        while (Instant.now().isBefore(deadline)) {
            state = given()
                    .when().get("/container/running/{id}", containerId)
                    .then().statusCode(200)
                    .extract().path("state");
            if ("RUNNING".equals(state)) {
                return;
            }
            Thread.sleep(2000);
        }
        Assertions.fail("Pod " + containerId + " did not reach RUNNING, last state " + state);
    }
}
