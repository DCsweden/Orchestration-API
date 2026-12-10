import bio.cosy.featurecloud.orchestration.api.orchestration.workflow.StartWorkflowNodeDTO;
import bio.cosy.featurecloud.orchestration.api.orchestration.workflow.actions.WorkflowNodeInputActionDTO;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.api.orchestration.container.dto.CreateContainerResponseDTO;
import com.github.dockerjava.api.command.InspectVolumeResponse;
import com.github.dockerjava.api.model.Container;
import com.github.dockerjava.api.model.Frame;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.common.QuarkusTestResource;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.MediaType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

@QuarkusTest
@QuarkusTestResource(LearningApiTestResource.class)
public class WorkflowIntegrationTest {

    private static final String TEST_IMAGE = "nginx:alpine";
    private static final long WORKFLOW_ID = 1L;

    @Inject
    DockerClient dockerClient;


    @Test
    public void fullWorkflowScenario(@TempDir Path tempDir) throws IOException {
        // 1. Start workflow step 1
        Long workflowNodeId = 1L;
        StartWorkflowNodeDTO step1 = getStartDTO(workflowNodeId);
        step1.setIsFistNode(true);

        CreateContainerResponseDTO resp1 = given()
                .contentType(ContentType.JSON)
                .body(step1)
                .when().post("/container/workflow")
                .then()
                .statusCode(200)
                .contentType(ContentType.JSON)
                .body("id", notNullValue())
                .extract().as(CreateContainerResponseDTO.class);
        Assertions.assertNotNull(resp1.getId(), "Step 1 container should be created");

        // 2. Upload two files into the workflow input volume
        // File 1
        Path file1 = tempDir.resolve("test_1.txt");
        Files.writeString(file1, "Hello Workflow 1!");
        given()
                .multiPart("file", file1.toFile())
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .when().post("/volume/workflow/{workflowId}/node/{workflowNodeId}/upload",
                        WORKFLOW_ID,
                        workflowNodeId)
                .then()
                .statusCode(anyOf(is(200), is(204)));

        // File 2
        Path file2 = tempDir.resolve("test_2.txt");
        Files.writeString(file2, "Hello Workflow 2!");
        given()
                .multiPart("file", file2.toFile())
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .when().post("/volume/workflow/{workflowId}/node/{workflowNodeId}/upload",
                        WORKFLOW_ID,
                        workflowNodeId)
                .then()
                .statusCode(anyOf(is(200), is(204)));

        // Move both files to the output directory
        given()
                .contentType(MediaType.APPLICATION_JSON)
                .when().put("/volume/workflow/{workflowId}/node/{workflowNodeId}/move-to-output",
                        WORKFLOW_ID,
                        workflowNodeId)
                .then()
                .statusCode(anyOf(is(200), is(204)));

        // 3. Start workflow step 2 with file 1, rename to processed_test_1.txt
        workflowNodeId += 1;
        StartWorkflowNodeDTO step2 = getStartDTO(workflowNodeId);
        step2.setInputs(getActionDTOs(1L, false, "test_1.txt"));
        startStep(step2);


        // 4. Start workflow step 3 with file 2, rename to processed_test_2.txt
        workflowNodeId += 1;
        StartWorkflowNodeDTO step3 = getStartDTO(workflowNodeId);
        step3.setInputs(getActionDTOs(1L, true, "test_2.txt"));
        startStep(step3);

        // 4. Start workflow step 4, requesting both processed files as inputs
        workflowNodeId += 1;
        StartWorkflowNodeDTO step4 = getStartDTO(workflowNodeId);
        List<WorkflowNodeInputActionDTO> inputs = getActionDTOs(2L, true, "processed_test_1.txt");
        inputs.addAll(getActionDTOs(3L, true, "processed_test_2.txt"));
        step4.setInputs(inputs);
        step4.setIsLastNode(true);
        startStep(step4);

        // 5. Download both files and verify their contents match the upload
        byte[] zipBytes = given()
            .when().get("/volume/workflow/{workflowId}/node/{workflowNodeId}/download",
                WORKFLOW_ID,
                workflowNodeId)
            .then()
            .statusCode(200)
            .contentType("application/zip")
            .extract().asByteArray();

        Map<String, byte[]> downloadedFiles = new HashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (!entry.isDirectory()) {
                    // shallow iteration is enough
                    downloadedFiles.put(entry.getName(), zis.readAllBytes());
                }
            }
        }

        Assertions.assertEquals(2, downloadedFiles.size(), "Both processed files should be present");
        Assertions.assertArrayEquals(
            Files.readAllBytes(file1),
            downloadedFiles.get("processed_processed_test_1.txt"),
            "Processed file 1 must match the original file 1"
        );
        Assertions.assertArrayEquals(
            Files.readAllBytes(file2),
            downloadedFiles.get("processed_processed_test_2.txt"),
            "Processed file 2 must match the original file 2"
        );

        // 6. Stop the workflow (hard cleanup of all step containers & volume)
        given()
                .when().delete("/docker/workflow/{workflowId}/cleanup", WORKFLOW_ID)
                .then()
                .statusCode(anyOf(is(200), is(204)));

        // 7. Verify no containers or volumes of this workflow are left
        given()
                .when().get("/container/running")
                .then()
                .statusCode(200)
                .body("findAll { it.labels['featurecloud.workflow.id'] == '" + WORKFLOW_ID + "' }.size()", equalTo(0));
        Assertions.assertTrue(workflowVolumes(WORKFLOW_ID).isEmpty(), "Workflow cleanup should remove its volumes");
    }

    @Test
    public void missingInputFileFailsTheNextStep(@TempDir Path tempDir) throws IOException {
        long workflowId = 501L;
        try {
            StartWorkflowNodeDTO first = getStartDTO(workflowId, 1L);
            first.setIsFistNode(true);
            startNode(first).statusCode(200);

            Path file = tempDir.resolve("present.txt");
            Files.writeString(file, "present");
            given()
                    .multiPart("file", file.toFile())
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .when().post("/volume/workflow/{workflowId}/node/{workflowNodeId}/upload", workflowId, 1L)
                    .then()
                    .statusCode(204);
            given()
                    .when().put("/volume/workflow/{workflowId}/node/{workflowNodeId}/move-to-output", workflowId, 1L)
                    .then()
                    .statusCode(200);

            StartWorkflowNodeDTO second = getStartDTO(workflowId, 2L);
            second.setInputs(getActionDTOs(1L, true, "missing.txt"));
            startNode(second).statusCode(400);

            Assertions.assertTrue(workflowNodeContainers(workflowId, 2L).isEmpty(),
                    "A step whose input could not be copied must not start");
        } finally {
            cleanupWorkflow(workflowId);
        }
    }

    @Test
    public void missingPreviousNodeVolumeReturnsNotFound() {
        long workflowId = 502L;
        try {
            StartWorkflowNodeDTO step = getStartDTO(workflowId, 2L);
            step.setInputs(getActionDTOs(7L, true, "anything.txt"));
            startNode(step).statusCode(404);
        } finally {
            cleanupWorkflow(workflowId);
        }
    }

    @Test
    public void stepCleanupRemovesTheStepContainer() {
        long workflowId = 503L;
        try {
            StartWorkflowNodeDTO step = getStartDTO(workflowId, 1L);
            step.setIsFistNode(true);
            step.addEnvironment("APP_ID=503001");
            startNode(step).statusCode(200);
            Assertions.assertEquals(1, workflowNodeContainers(workflowId, 1L).size());

            given()
                    .queryParam("cleanup", true)
                    .queryParam("background", false)
                    .when().delete("/container/workflow/step/{appId}", "503001")
                    .then()
                    .statusCode(200);

            Assertions.assertTrue(workflowNodeContainers(workflowId, 1L).isEmpty(),
                    "Step cleanup should remove the container labelled with its APP_ID");
        } finally {
            cleanupWorkflow(workflowId);
        }
    }

    // Start a dumnmy workflow step with needsInternetAccess=false
    // Exec into it, run wget to google.com, and verify it fails!
    // Timeout is set to 5 seconds, so the test should not take too long
    @Test
    public void cannotReachInternetWithoutInternetAccess() throws Exception {
        // Start the container
        long workflowId = 999L;
        StartWorkflowNodeDTO step = getStartDTO(1L);
        step.setWorkflowId(workflowId);
        step.setIsFistNode(true);
        step.setNeedsInternetAccess(false);
        step.setNeedsHostAccess(false);
        step.setNeedsFederatedLearningAccess(false);

        String containerId = null;
        try {
            CreateContainerResponseDTO response = given()
                .contentType(ContentType.JSON)
                .body(step)
                .when().post("/container/workflow")
                .then()
                .statusCode(200)
                .body("id", notNullValue())
                .extract().as(CreateContainerResponseDTO.class);
            containerId = response.getId();

            // Exec into the container and run wget to google.com, expecting it to fail
            var exec = dockerClient.execCreateCmd(containerId)
                .withAttachStdout(true)
                .withAttachStderr(true)
                .withCmd("wget", "-T", "5", "-q", "-O", "-", "https://google.com")
                .exec();
            dockerClient.execStartCmd(exec.getId())
                .exec(new ResultCallback.Adapter<Frame>())
                .awaitCompletion();

            // Verify the exit code is non-zero (wget should fail)
            Long exitCode = dockerClient.inspectExecCmd(exec.getId()).exec().getExitCodeLong();
            Assertions.assertNotNull(exitCode, "Docker should report the wget exit code");
            Assertions.assertNotEquals(0L, exitCode,
                "wget should fail because the container has no internet access");
        } finally {
            given()
                .when().delete("/docker/workflow/{workflowId}/cleanup", workflowId)
                .then()
                .statusCode(anyOf(is(200), is(204)));
        }
    }


    private StartWorkflowNodeDTO getStartDTO(Long workflowNodeId) {
        return getStartDTO(WORKFLOW_ID, workflowNodeId);
    }

    private StartWorkflowNodeDTO getStartDTO(long workflowId, Long workflowNodeId) {
        StartWorkflowNodeDTO step = new StartWorkflowNodeDTO();
        step.setAppImage(TEST_IMAGE);
        step.setWorkflowNodeId(workflowNodeId);
        step.setWorkflowId(workflowId);
        return step;
    }

    private ValidatableResponse startNode(StartWorkflowNodeDTO step) {
        return given()
                .contentType(ContentType.JSON)
                .body(step)
                .when().post("/container/workflow")
                .then();
    }

    private void cleanupWorkflow(long workflowId) {
        given()
                .when().delete("/docker/workflow/{workflowId}/cleanup", workflowId)
                .then()
                .statusCode(200);
    }

    private List<Container> workflowNodeContainers(long workflowId, long workflowNodeId) {
        return dockerClient.listContainersCmd()
                .withShowAll(true)
                .withLabelFilter(LabelsHelper.createLabelsForWorkflowNode(workflowId, workflowNodeId))
                .exec();
    }

    private List<InspectVolumeResponse> workflowVolumes(long workflowId) {
        return Objects.requireNonNullElse(dockerClient.listVolumesCmd()
                .withFilter("label", LabelsHelper.toFilters(LabelsHelper.createLabelsWorkflow(workflowId)))
                .exec()
                .getVolumes(), List.of());
    }

    private void startStep(StartWorkflowNodeDTO step) {
        given()
                .contentType(ContentType.JSON)
                .body(step)
                .when().post("/container/workflow")
                .then()
                .statusCode(200)
                .body("id", notNullValue());

        given()
                .contentType(MediaType.APPLICATION_JSON)
                .when().put("/volume/workflow/{workflowId}/node/{workflowNodeId}/move-to-output",
                        WORKFLOW_ID,
                        step.getWorkflowNodeId())
                .then()
                .statusCode(anyOf(is(200), is(204)));
    }

    private List<WorkflowNodeInputActionDTO> getActionDTOs(Long workflowNodeId, boolean isLastUsage, String originalFileName) {
        List<WorkflowNodeInputActionDTO> steps = new ArrayList<>();
        WorkflowNodeInputActionDTO action = new WorkflowNodeInputActionDTO();
        action.setOriginalFileName(originalFileName);
        action.setNewFileName("processed_" + originalFileName);
        action.setInputNodeId(workflowNodeId);
        action.setLastUsage(isLastUsage);
        steps.add(action);
        return steps;
    }
}
