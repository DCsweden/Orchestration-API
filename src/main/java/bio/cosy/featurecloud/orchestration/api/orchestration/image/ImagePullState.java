package bio.cosy.featurecloud.orchestration.api.orchestration.image;

// how an image got onto the runtime: PULLED by docker, LOCAL copy after a failed pull, or pulled ON_POD_START by the kubelet
public enum ImagePullState {
    PULLED, LOCAL, ON_POD_START
}
