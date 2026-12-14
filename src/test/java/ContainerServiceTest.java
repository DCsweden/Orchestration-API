import bio.cosy.featurecloud.orchestration.api.info.RuntimeResourcesDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.StartAppDTO;
import bio.cosy.featurecloud.orchestration.service.OrchestrationInfoFacade;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.CreateContainerResponseDTO;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.common.QuarkusTestResource;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.*;

import java.io.InputStream;
import java.util.List;

import static io.restassured.RestAssured.given;
import static org.hamcrest.CoreMatchers.notNullValue;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.junit.jupiter.api.Assertions.fail;

@QuarkusTest
@QuarkusTestResource(LearningApiTestResource.class)
@Transactional
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class ContainerServiceTest {

    private static final String TEST_IMAGE = "nginx:alpine";

    @Inject
    OrchestrationInfoFacade orchestrationInfoFacade;
    protected static String containerId;

    @Test
    @Order(1)
    public void testListRunningContainers() {
        given()
                .when().get("/container/running")
                .then()
                .statusCode(200)
                .contentType(ContentType.JSON)
                .body("size()", greaterThanOrEqualTo(0));
    }

    @Test
    @Order(2)
    public void testStartContainer() {
        StartAppDTO dto = new StartAppDTO();
        dto.setAppImage(TEST_IMAGE);
        dto.setIdentifier(1L);
        dto.setGroupId(1L);


        CreateContainerResponseDTO resp = given()
                .contentType(ContentType.JSON)
                .body(dto)
                .when().post("/container")
                .then()
                .statusCode(200)
                .contentType(ContentType.JSON)
                .body("id", notNullValue())
                .extract().as(CreateContainerResponseDTO.class);

        containerId = resp.getId();
        Assertions.assertNotNull(containerId);
    }

    @Test
    @Order(3)
    public void testGetRunningContainer() {
        given()
                .when().get("/container/running/{id}", containerId)
                .then()
                .statusCode(200)
                .contentType(ContentType.JSON)
                .body("id", equalTo(containerId));
    }


    @Test
    @Order(4)
    public void testReplaceExistingContainer() {
        String previousContainerId = containerId;
        StartAppDTO dto = new StartAppDTO();
        dto.setAppImage(TEST_IMAGE);
        dto.setIdentifier(1L);
        dto.setGroupId(1L);

        CreateContainerResponseDTO response = given()
                .contentType(ContentType.JSON)
                .body(dto)
                .when().post("/container")
                .then()
                .statusCode(200)
                .body("id", notNullValue())
                .extract().as(CreateContainerResponseDTO.class);
        containerId = response.getId();
        Assertions.assertNotEquals(previousContainerId, containerId);

        given()
                .when().get("/container/running/{id}", previousContainerId)
                .then().statusCode(404);
        given()
                .when().get("/container/running/{id}", containerId)
                .then().statusCode(200);
    }

    @Test
    @Order(5)
    public void testListSavedContainers() {
        given()
                .when().get("/container/run")
                .then()
                .statusCode(200)
                .contentType(ContentType.JSON)
                .body(notNullValue())
                .body("size()", greaterThanOrEqualTo(3));

    }

    @Test
    @Order(6)
    public void testGetSavedContainer() {
        Long runId = 1L;
        given()
                .when().get("/container/run/{id}", runId)
                .then()
                .statusCode(200)
                .contentType(ContentType.JSON);
    }

    @Test
    @Order(7)
    public void testGetSavedContainerLogs() {
        Long runId = 1L;

        given()
                .when().get("/container/run/{id}/logs", runId)
                .then()
                .statusCode(200)
                .contentType(ContentType.JSON)
                .body("size()", greaterThanOrEqualTo(0));
    }

    @Test
    @Order(8)
    public void testDelete() {
        // Find previously started containers (in other tests)
        List<String> ids = given()
                .when().get("/container/running")
                .then()
                .statusCode(200)
                .extract().jsonPath().getList(
                        "findAll { it.labels['featurecloud.app.id'] == '1' && it.labels['featurecloud.group.id'] == '1' }.id");
        Assertions.assertFalse(ids.isEmpty(), "The started container should still exist");

        // Delete them all
        // Fail if that fails
        // We don't check whether they are actually stopped
        for (String id : ids) {
            given()
                    .queryParam("cleanup", true)
                    .when().delete("/container/{id}", id)
                    .then()
                    .statusCode(200);
        }
    }

    // capacity comes from the runtime itself, not from the native fallback
    @Test
    @Order(9)
    public void testRuntimeResources() {
        RuntimeResourcesDTO resources = orchestrationInfoFacade.loadResources();
        Assertions.assertTrue(resources.getCores() > 0);
        Assertions.assertTrue(resources.getMemoryBytes() > 0);

        given()
                .when().get("/info/computing")
                .then()
                .statusCode(200)
                .body("cpuDetails.logicalCores", equalTo(resources.getCores()));

        given()
                .when().get("/docker/info")
                .then()
                .statusCode(200)
                .body("version", notNullValue())
                .body("cores", equalTo(resources.getCores()));
    }
}
