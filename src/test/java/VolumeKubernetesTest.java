import bio.cosy.featurecloud.orchestration.api.orchestration.volume.dto.VolumeDTO;
import bio.cosy.featurecloud.orchestration.docker.DockerVolumeType;
import bio.cosy.featurecloud.orchestration.docker.LabelsHelper;
import bio.cosy.featurecloud.orchestration.service.OrchestrationVolumeFacade;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.NotFoundException;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusTest
@TestProfile(KubernetesK3sProfile.class)
@WithTestResource(K3sTestResource.class)
public class VolumeKubernetesTest {

    @Inject
    OrchestrationVolumeFacade orchestrationVolumeFacade;

    @Inject
    KubernetesClient kubernetesClient;

    @Test
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public void testFileGoesThroughTwoClaims() throws Exception {
        String input = "fl-test-volume-input";
        String output = "fl-test-volume-output";
        Path upload = Files.createTempFile("upload-", ".csv");
        Files.writeString(upload, "a,b\n1,2\n");
        Path download = Files.createTempDirectory("download-");
        try {
            VolumeDTO created = orchestrationVolumeFacade.createVolume(1L, DockerVolumeType.INPUT, input);
            assertEquals(input, created.getName());
            assertTrue(LabelsHelper.isOwned(created.getLabels()));

            orchestrationVolumeFacade.moveDataToWorkspace(input, upload, "data.csv");
            orchestrationVolumeFacade.createVolume(1L, DockerVolumeType.OUTPUT, output);
            orchestrationVolumeFacade.moveDataFromInputToOutput(input, output);
            orchestrationVolumeFacade.moveDataToHost(output, download.toString());

            assertEquals("a,b\n1,2\n", Files.readString(download.resolve("data.csv")));
            assertTrue(orchestrationVolumeFacade.listVolumes().stream().anyMatch(volume -> input.equals(volume.getName())));
            // the helper pods are gone
            assertTrue(kubernetesClient.pods().list().getItems().stream()
                    .noneMatch(pod -> pod.getMetadata().getName().startsWith("fl-volume-helper-")
                            && pod.getMetadata().getDeletionTimestamp() == null));
        } finally {
            assertTrue(orchestrationVolumeFacade.removeVolume(input));
            assertTrue(orchestrationVolumeFacade.removeVolume(output));
            Files.deleteIfExists(upload);
        }
        assertFalse(orchestrationVolumeFacade.findVolume(input).isPresent());
        assertThrows(NotFoundException.class, () -> orchestrationVolumeFacade.moveDataToHost(input, download.toString()));
    }
}
