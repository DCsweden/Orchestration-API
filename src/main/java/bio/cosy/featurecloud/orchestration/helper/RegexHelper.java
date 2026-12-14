package bio.cosy.featurecloud.orchestration.helper;

import org.apache.commons.lang3.StringUtils;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RegexHelper {

    // id of a docker container, 64 hex chars
    private static final String CONTAINER_ID = "([0-9a-f]{64})";

    // <container or host>:<port>
    private static final Pattern ENDPOINT = Pattern.compile("([a-zA-Z0-9][a-zA-Z0-9_.-]*):([0-9]{1,5})");

    // fl-<owner container id>-network-<uuid>
    private static final Pattern DEDICATED_NETWORK = Pattern.compile("^fl-" + CONTAINER_ID + "-network-");

    // fl-<owner container id>-db-forwarder; docker lists container names with a leading slash
    private static final Pattern FORWARDER = Pattern.compile("^/?fl-" + CONTAINER_ID + "-db-forwarder$");

    // tool slug, e.g. my-tool
    private static final Pattern SLUG = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");

    // full git commit hash, sha-1 or sha-256
    private static final Pattern COMMIT_HASH = Pattern.compile("(?i)(?:[0-9a-f]{40}|[0-9a-f]{64})");

    private static final Pattern REPOSITORY = Pattern.compile("[a-z0-9]+(?:(?:[._-]+|/)[a-z0-9]+)*");

    private static final Pattern BACKUP_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");

    // 1.2.3, 1.2.3.dev or 1.2.3.rc1
    private static final Pattern VERSION = Pattern.compile("(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)(\\.dev|\\.rc(0|[1-9]\\d*))?");

    private static final Pattern ANSI_COLORS = Pattern.compile("\u001B\\[[;\\d]*m");

    private static final Pattern URL_SCHEME = Pattern.compile("^https?://");

    private static final Pattern TRAILING_SLASHES = Pattern.compile("/+$");

    private static final Pattern EDGE_SLASHES = Pattern.compile("^/+|/+$");

    private static final Pattern NON_DIGITS = Pattern.compile("[^0-9]");

    private static final Pattern NON_RESOURCE_CHARS = Pattern.compile("[^a-z0-9-]");

    public static Optional<String> hostOfEndpoint(String value) {
        Matcher matcher = ENDPOINT.matcher(StringUtils.defaultString(value));
        if (!matcher.matches()) {
            return Optional.empty();
        }
        int port = Integer.parseInt(matcher.group(2));
        return port >= 1 && port <= 65535 ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    public static boolean isEndpoint(String value) {
        return hostOfEndpoint(value).isPresent();
    }

    public static Optional<String> dedicatedNetworkOwner(String networkName) {
        return group(DEDICATED_NETWORK.matcher(StringUtils.defaultString(networkName)), true);
    }

    public static Optional<String> forwarderOwner(String containerName) {
        return group(FORWARDER.matcher(StringUtils.defaultString(containerName)), false);
    }

    public static boolean isSlug(String value) {
        return matches(SLUG, value);
    }

    public static boolean isCommitHash(String value) {
        return matches(COMMIT_HASH, value);
    }

    public static boolean isRepository(String value) {
        return matches(REPOSITORY, value);
    }

    public static boolean isBackupName(String value) {
        return matches(BACKUP_NAME, value);
    }

    public static boolean isVersion(String value) {
        return matches(VERSION, value);
    }

    public static String stripAnsiColors(String text) {
        return ANSI_COLORS.matcher(text).replaceAll("");
    }

    // https://registry.example.org/ gives registry.example.org
    public static String stripUrl(String url) {
        return TRAILING_SLASHES.matcher(URL_SCHEME.matcher(url).replaceFirst("")).replaceAll("");
    }

    // /flnet/tools/ gives flnet/tools
    public static String stripSlashes(String path) {
        return EDGE_SLASHES.matcher(path).replaceAll("");
    }

    public static String digitsOf(String text) {
        return NON_DIGITS.matcher(text).replaceAll("");
    }

    // every char a kubernetes resource name does not allow becomes '-'; expects lower case
    public static String toResourceChars(String name) {
        return NON_RESOURCE_CHARS.matcher(name).replaceAll("-");
    }

    private static boolean matches(Pattern pattern, String value) {
        return value != null && pattern.matcher(value).matches();
    }

    private static Optional<String> group(Matcher matcher, boolean prefix) {
        boolean found = prefix ? matcher.find() : matcher.matches();
        return found ? Optional.of(matcher.group(1)) : Optional.empty();
    }
}
