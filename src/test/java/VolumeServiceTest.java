import bio.cosy.featurecloud.orchestration.api.orchestration.volume.VolumeService;
import bio.cosy.featurecloud.orchestration.api.orchestration.workflow.StartWorkflowNodeDTO;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.service.DockerCleanupService;
import bio.cosy.featurecloud.orchestration.service.DockerVolumeService;
import io.quarkus.test.common.http.TestHTTPEndpoint;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.ws.rs.core.MediaType;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.exception.NotFoundException;
import jakarta.inject.Inject;

import static io.restassured.RestAssured.given;
import static io.restassured.RestAssured.withArgs;
import static org.hamcrest.CoreMatchers.notNullValue;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestHTTPEndpoint(VolumeService.class)
public class VolumeServiceTest {

    @Inject
    DockerClient dockerClient;

    @Inject
    DockerCleanupService cleanupService;

    @Inject
    DockerVolumeService volumeService;

    @Test
    public void missingDownloadDoesNotCreateAnEmptyVolume() {
        String missingVolume = "missing-output-" + UUID.randomUUID();
        given().when().get("{name}/download", missingVolume)
                .then().statusCode(404)
                .body(containsString("Output volume does not exist"));
        org.junit.jupiter.api.Assertions.assertThrows(
                com.github.dockerjava.api.exception.NotFoundException.class,
                () -> dockerClient.inspectVolumeCmd(missingVolume).exec());
    }

    private static final String VOLUME_NAME = "test-volume";
    private static final String TEST_IMAGE = "nginx:alpine";

    @Test
    @Order(1)
    public void cleanUpAll() {
        given()
                .when().delete()
                .then().statusCode(anyOf(is(200), is(204)));
    }

    @Test
    @Order(2)
    public void listVolumesInitially() {
        given()
                .when().get()
                .then()
                .statusCode(200)
                .contentType(ContentType.JSON)
                .body("size()", greaterThanOrEqualTo(0));
    }

    @Test
    @Order(3)
    public void createVolume() {
        given()
                .contentType(ContentType.JSON)
                .when().post("{name}", VOLUME_NAME)
                .then()
                .statusCode(201);
    }

    @Test
    @Order(4)
    public void listVolumesAfterCreate() {
        given()
                .contentType(ContentType.JSON)
                .when().get()
                .then()
                .statusCode(200)
                .body("find { it.Name == '%s' }", withArgs(VOLUME_NAME), notNullValue());
    }

    @Test
    @Order(5)
    public void getVolumeByName() {
        given()
                .when().get("{name}", VOLUME_NAME)
                .then()
                .statusCode(200)
                .contentType(ContentType.JSON)
                .body("Name", equalTo(VOLUME_NAME));
    }

    @Test
    @Order(6)
    public void uploadConfigToVolume() {
        given()
                .contentType(ContentType.JSON)
                .body(Map.of("content", "rounds: 1", "fileName", "config", "fileType", ".yml"))
                .when().post("{name}/config/upload", VOLUME_NAME)
                .then()
                .statusCode(204)
                .body(emptyString());
    }

    @Test
    @Order(7)
    public void uploadFilesToVolume(@TempDir Path tempDir) throws IOException {
        Path file = tempDir.resolve("hello.txt");
        Files.writeString(file, "Hello Volume!");

        given()
                .multiPart("file", file.toFile())
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .when().post("{name}/upload", VOLUME_NAME)
                .then()
                .statusCode(204)
                .body(emptyString());
    }

    @Test
    public void failedUploadDoesNotEchoTheRequest(@TempDir Path tempDir) throws IOException {
        Path file = tempDir.resolve("hello.txt");
        Files.writeString(file, "Hello Volume!");

        given()
                .multiPart("file", file.toFile())
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .when().post("{name}/upload", "bad<script>alert(1)</script>")
                .then()
                .statusCode(400)
                .body(emptyString());
    }

    @Test
    @Order(8)
    public void downloadFilesFromVolume() throws IOException {
        byte[] zip = given()
                .when().get("{name}/download", VOLUME_NAME)
                .then()
                .statusCode(200)
                .contentType("application/zip")
                .extract().asByteArray();

        Set<String> names = new HashSet<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry = zis.getNextEntry(); entry != null; entry = zis.getNextEntry()) {
                names.add(Paths.get(entry.getName()).getFileName().toString());
            }
        }
        org.junit.jupiter.api.Assertions.assertTrue(names.containsAll(Set.of("hello.txt", "config.yml")),
                "Download should contain the uploaded file and config, got " + names);
    }

    @Test
    @Order(9)
    public void removeVolumeByName() {
        given()
                .when().delete("{name}", VOLUME_NAME)
                .then()
                .statusCode(anyOf(is(200), is(204)));
    }

    @Test
    public void workflowCleanupRemovesInputOfFileUploadedBeforeStart(@TempDir Path tempDir) throws IOException {
        StartWorkflowNodeDTO node = node(700101L);
        Path file = tempDir.resolve("data.csv");
        Files.writeString(file, "patient,value");
        try {
            given()
                    .multiPart("file", file.toFile())
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .when().post("workflow/{workflowId}/node/{nodeId}/upload", node.getWorkflowId(), node.getWorkflowNodeId())
                    .then().statusCode(200);
            assertRemovedByWorkflowCleanup(node, node.getInputVolumeName());
        } finally {
            removeTestVolumes(node.getInputVolumeName());
        }
    }

    @Test
    public void workflowCleanupRemovesInputOfConfigUploadedBeforeStart() {
        StartWorkflowNodeDTO node = node(700102L);
        try {
            given()
                    .contentType(ContentType.JSON)
                    .body(Map.of("content", "key: value"))
                    .when().post("workflow/{workflowId}/node/{nodeId}/upload/config", node.getWorkflowId(), node.getWorkflowNodeId())
                    .then().statusCode(200);
            assertRemovedByWorkflowCleanup(node, node.getInputVolumeName());
        } finally {
            removeTestVolumes(node.getInputVolumeName());
        }
    }

    @Test
    public void workflowCleanupRemovesVolumesCreatedByMoveToOutput() {
        StartWorkflowNodeDTO node = node(700103L);
        try {
            given()
                    .contentType(ContentType.JSON)
                    .when().put("workflow/{workflowId}/node/{nodeId}/move-to-output", node.getWorkflowId(), node.getWorkflowNodeId())
                    .then().statusCode(200);
            assertRemovedByWorkflowCleanup(node, node.getInputVolumeName(), node.getOutputVolumeName());
        } finally {
            removeTestVolumes(node.getInputVolumeName(), node.getOutputVolumeName());
        }
    }

    @Test
    public void volumeCreatedByUploadByNameIsOwned(@TempDir Path tempDir) throws IOException {
        String volume = "orch-upload-" + UUID.randomUUID();
        Path file = tempDir.resolve("data.csv");
        Files.writeString(file, "patient,value");
        try {
            given()
                    .multiPart("file", file.toFile())
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .when().post("{name}/upload", volume)
                    .then().statusCode(200);
            assertTrue(LabelsHelper.isOwned(dockerClient.inspectVolumeCmd(volume).exec().getLabels()));
            volumeService.removeVolume(volume);
            assertThrows(NotFoundException.class, () -> dockerClient.inspectVolumeCmd(volume).exec());
        } finally {
            removeTestVolumes(volume);
        }
    }

    private static StartWorkflowNodeDTO node(Long workflowId) {
        StartWorkflowNodeDTO node = new StartWorkflowNodeDTO();
        node.setWorkflowId(workflowId);
        node.setWorkflowNodeId(1L);
        return node;
    }

    private void assertRemovedByWorkflowCleanup(StartWorkflowNodeDTO node, String... names) {
        for (String name : names) {
            assertNotNull(dockerClient.inspectVolumeCmd(name).exec());
        }
        cleanupService.cleanupWorkflow(node.getWorkflowId());
        for (String name : names) {
            assertThrows(NotFoundException.class, () -> dockerClient.inspectVolumeCmd(name).exec(),
                    name + " is left behind");
        }
    }

    private void removeTestVolumes(String... names) {
        for (String name : List.of(names)) {
            try {
                dockerClient.removeVolumeCmd(name).exec();
            } catch (NotFoundException ignored) {
                // Already removed by the operation under test.
            }
        }
    }

}
