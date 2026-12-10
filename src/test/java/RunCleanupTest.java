import bio.cosy.featurecloud.orchestration.api.orchestration.container.OpenRunsDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.StartAppDTO;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static io.restassured.RestAssured.given;

@QuarkusTest
@QuarkusTestResource(LearningApiTestResource.class)
public class RunCleanupTest {

    private static final String TEST_IMAGE = "nginx:alpine";
    private static final long GROUP_ID = 900L;
    private static final long OPEN_ATTEMPT_ID = 9001L;

    @Test
    public void removesClosedRunsAndKeepsOpenOnes() throws InterruptedException {
        String closed = startApp(1L, null);
        String open = startApp(2L, OPEN_ATTEMPT_ID);
        try {
            // every other active run stays open, other tests share the daemon and the database
            OpenRunsDTO openRuns = new OpenRunsDTO();
            openRuns.setContainerIds(new ArrayList<>(activeContainerIdsExcept(List.of(closed, open))));
            openRuns.setExecutionAttemptIds(List.of(OPEN_ATTEMPT_ID));

            given()
                    .contentType(ContentType.JSON)
                    .body(openRuns)
                    .when().post("/container/run/cleanup")
                    .then()
                    .statusCode(202);

            awaitRemoved(closed);
            given().when().get("/container/running/{id}", open).then().statusCode(200);

            JsonPath closedRun = given().when().get("/container/run/container/{id}", closed)
                    .then().statusCode(200).extract().jsonPath();
            Assertions.assertTrue(closedRun.getBoolean("removed"));
            Assertions.assertEquals("STOPPED", closedRun.getString("status"));

            JsonPath openRun = given().when().get("/container/run/container/{id}", open)
                    .then().statusCode(200).extract().jsonPath();
            Assertions.assertFalse(openRun.getBoolean("removed"));
            Assertions.assertEquals("STARTED", openRun.getString("status"));
            Assertions.assertEquals(OPEN_ATTEMPT_ID, openRun.getLong("executionAttemptId"));
        } finally {
            given().queryParam("cleanup", true).when().delete("/container/{id}", open);
            given().queryParam("cleanup", true).when().delete("/container/{id}", closed);
        }
    }

    // the cleanup runs in the background
    private void awaitRemoved(String containerId) throws InterruptedException {
        for (int i = 0; i < 60; i++) {
            boolean removed = given().when().get("/container/run/container/{id}", containerId)
                    .then().statusCode(200).extract().jsonPath().getBoolean("removed");
            if (removed) {
                return;
            }
            Thread.sleep(500);
        }
        Assertions.fail("Container " + containerId + " was not cleaned up");
    }

    private String startApp(Long identifier, Long executionAttemptId) {
        StartAppDTO dto = new StartAppDTO();
        dto.setAppImage(TEST_IMAGE);
        dto.setIdentifier(identifier);
        dto.setGroupId(GROUP_ID);
        dto.setExecutionAttemptId(executionAttemptId);
        return given()
                .contentType(ContentType.JSON)
                .body(dto)
                .when().post("/container")
                .then()
                .statusCode(200)
                .extract().jsonPath().getString("id");
    }

    private List<String> activeContainerIdsExcept(List<String> excluded) {
        List<String> ids = given().when().get("/container/run")
                .then().statusCode(200)
                .extract().jsonPath().getList("findAll { !it.removed && it.containerId != null }.containerId");
        return ids.stream().filter(id -> !excluded.contains(id)).toList();
    }
}
