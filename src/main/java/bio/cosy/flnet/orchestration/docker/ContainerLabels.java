package bio.cosy.flnet.orchestration.docker;

public enum ContainerLabels {
    FL_NET_VERSION("flnet.version"),
    SYSTEM_NAME("system_name"),
    FL_NET_APP_ID("flnet.app.id"),
    FL_NET_GROUP_ID("flnet.group.id"),
    FL_NET_APP_VERSION("flnet.app.version"),
    FL_NET_WORKFLOW_ID("flnet.workflow.id"),
    FL_NET_WORKFLOW_NODE("flnet.workflow.node"),
    FL_NET_WORKFLOW_STEP("flnet.workflow.step"),
    FL_NET_PIPELINE("flnet.pipeline"),
    FL_NET_PIPELINE_VERSION("flnet.pipeline.version"),
    FL_NET_WORKFLOW_MAX_STEPS("flnet.workflow.maxsteps"),
    FL_NET_VOLUME_TYPE("flnet.volume.type"),
    FL_NET_MAINTENANCE("bio.cosy.flnet.maintenance.deployment"),
    FL_NET_MAINTENANCE_MODE("bio.cosy.flnet.maintenance.mode");


    private String name;

    ContainerLabels(String name) {
        this.name = name;
    }

    @Override
    public String toString() {
        return name;
    }
}
