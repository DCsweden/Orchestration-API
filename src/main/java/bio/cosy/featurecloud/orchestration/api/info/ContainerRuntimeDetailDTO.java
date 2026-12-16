package bio.cosy.featurecloud.orchestration.api.info;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// Row of runtime info for the admin page
// e.g. "Networking & proxies" / "HTTP proxy" / "http://proxy:3128"
@Data
@AllArgsConstructor
@NoArgsConstructor
public class ContainerRuntimeDetailDTO {

    // group heading the row is shown under
    private String section;

    // display name of the row, not a docker label
    private String label;

    // shown as is; lists comma-joined, booleans Yes/No, null if unset
    private String value;
}
