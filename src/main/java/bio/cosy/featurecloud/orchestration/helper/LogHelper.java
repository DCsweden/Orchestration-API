package bio.cosy.featurecloud.orchestration.helper;

import java.util.List;

public class LogHelper {

    public static String lastLine(List<String> frames) {
        String[] lines = RegexHelper.stripAnsiColors(String.join("", frames)).strip().split("\\R");
        return lines[lines.length - 1].strip();
    }
}
