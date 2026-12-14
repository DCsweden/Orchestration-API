package bio.cosy.featurecloud.orchestration.helper;

import org.apache.commons.lang3.StringUtils;


public class VersionHelper {


    public static boolean isValidVersion(String version) {
        return StringUtils.isNotBlank(version) && RegexHelper.isVersion(version);
    }

}
