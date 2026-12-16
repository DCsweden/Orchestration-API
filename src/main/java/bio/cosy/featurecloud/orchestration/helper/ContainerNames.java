package bio.cosy.featurecloud.orchestration.helper;

import bio.cosy.featurecloud.orchestration.docker.VolumeType;

public class ContainerNames {

    public static String appContainer(Long groupId, Long id) {
        return dashed("_fc_g" + groupId + "_id" + id);
    }

    public static String pipelineContainer(Long pipelineId) {
        return dashed("_fc_p" + pipelineId);
    }

    public static String workflowNodeContainer(Long workflowId, Long workflowNodeId) {
        return dashed("_fc_w" + workflowId + "_n" + workflowNodeId);
    }

    public static String inputVolume(Long workflowId, Long workflowNodeId) {
        return volume(workflowNodeContainer(workflowId, workflowNodeId), VolumeType.INPUT);
    }

    public static String outputVolume(Long workflowId, Long workflowNodeId) {
        return volume(workflowNodeContainer(workflowId, workflowNodeId), VolumeType.OUTPUT);
    }

    private static String volume(String containerName, VolumeType type) {
        return containerName + "_volume_" + type.toString().toLowerCase();
    }

    private static String dashed(String suffix) {
        return (NamingService.getSystemName() + suffix).replace("_", "-");
    }
}
