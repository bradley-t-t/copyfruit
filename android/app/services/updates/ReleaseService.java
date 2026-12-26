package services.updates;

import io.github.bradleytt.copyfruit.BuildConfig;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

/// Looks for a newer release.
public final class ReleaseService {
    public static final String DOWNLOAD = "https://github.com/bradley-t-t/copyfruit/releases/latest/download/Copyfruit-android.apk";
    private static final String LATEST = "https://api.github.com/repos/bradley-t-t/copyfruit/releases/latest";
    private static final int TIMEOUT = 10_000;

    private ReleaseService() {
    }

    /// The newest release's version when it is newer than this one.
    public static Optional<String> newer() throws IOException {
        HttpURLConnection connection = (HttpURLConnection) URI.create(LATEST).toURL().openConnection();
        connection.setConnectTimeout(TIMEOUT);
        connection.setReadTimeout(TIMEOUT);
        connection.setRequestProperty("User-Agent", "Copyfruit");
        try (InputStream answer = connection.getInputStream()) {
            String version = new JSONObject(new String(answer.readAllBytes(), StandardCharsets.UTF_8)).getString("tag_name").substring(1);
            return Arrays.compare(numbers(version), numbers(BuildConfig.VERSION_NAME)) > 0 ? Optional.of(version) : Optional.empty();
        } catch (JSONException | NumberFormatException e) {
            throw new IOException("GitHub sent an answer that cannot be read", e);
        } finally {
            connection.disconnect();
        }
    }

    private static int[] numbers(String version) {
        return Arrays.stream(version.split("\\.")).mapToInt(Integer::parseInt).toArray();
    }
}
