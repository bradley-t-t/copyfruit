package services.updates;

import models.platforms.Platform;
import services.startup.LaunchService;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/// Looks for a newer release and installs it.
public final class UpdateService {
    private static final String LATEST = "https://api.github.com/repos/bradley-t-t/copyfruit/releases/latest";
    private static final String DOWNLOADS = "https://github.com/bradley-t-t/copyfruit/releases/download/v";
    private static final Pattern TAG = Pattern.compile("\"tag_name\"\\s*:\\s*\"v([0-9]+(?:\\.[0-9]+)*)\"");
    private static final int TIMEOUT = 10_000;

    private UpdateService() {
    }

    /// This program's version, or an empty string when it runs outside its jar.
    public static String current() {
        String version = UpdateService.class.getPackage().getImplementationVersion();
        return version == null ? "" : version;
    }

    /// The newest release's version when it is newer than this one.
    public static Optional<String> newer() throws IOException {
        if (current().isEmpty()) return Optional.empty();
        Matcher tag = TAG.matcher(new String(read(LATEST), StandardCharsets.UTF_8));
        return tag.find() && isAfter(tag.group(1), current()) ? Optional.of(tag.group(1)) : Optional.empty();
    }

    /// Starts the installer, which closes this program and opens the new one.
    public static void install(String version, Platform platform) throws IOException {
        List<String> script = List.of("/bin/sh", "-c", "curl -fsSL " + DOWNLOADS + version + "/install.sh | sh");
        if (platform == Platform.LINUX) {
            LaunchService.start(script);
            return;
        }
        if (platform == Platform.MAC) {
            new ProcessBuilder("/usr/bin/nohup", script.get(0), script.get(1), script.get(2))
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            return;
        }
        String name = "Copyfruit-windows-setup.exe";
        byte[] installer = read(DOWNLOADS + version + "/" + name);
        if (!new String(read(DOWNLOADS + version + "/SHA256SUMS.txt"), StandardCharsets.UTF_8).contains(hash(installer) + "  " + name)) {
            throw new IOException("The download is damaged");
        }
        Path file = Files.createTempDirectory("copyfruit").resolve(name);
        Files.write(file, installer);
        // Only the shell can ask for the approval an installer needs.
        new ProcessBuilder("cmd", "/c", "start", "\"\"", file.toString(), "/SILENT").start();
    }

    private static boolean isAfter(String one, String other) {
        int[] first = numbers(one);
        int[] second = numbers(other);
        return Arrays.compare(first, second) > 0;
    }

    private static int[] numbers(String version) {
        return Arrays.stream(version.split("\\.")).mapToInt(Integer::parseInt).toArray();
    }

    private static byte[] read(String address) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) URI.create(address).toURL().openConnection();
        connection.setConnectTimeout(TIMEOUT);
        connection.setReadTimeout(TIMEOUT);
        connection.setRequestProperty("User-Agent", "Copyfruit");
        try (InputStream answer = connection.getInputStream()) {
            return answer.readAllBytes();
        } finally {
            connection.disconnect();
        }
    }

    private static String hash(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
