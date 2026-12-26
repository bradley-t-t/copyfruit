package constants.transport;

/// Limits both ends of the connection agree on. Times are in milliseconds.
public final class TransportConstants {
    public static final int DEFAULT_PORT = 47823;
    /// Open only while a setup window shows a code.
    public static final int PAIRING_PORT = 47824;
    public static final int CONNECT_TIMEOUT = 5_000;
    public static final int SILENCE_LIMIT = 10_000;
    /// The most a device may ask for, which lets a phone sleep between signs of life.
    public static final int LONGEST_SILENCE = 900_000;
    /// How many signs of life each end gives within one silence limit.
    public static final int HEARTBEATS = 3;
    public static final int RETRY_DELAY = 1_000;
    /// How long a device that cannot reach the hub waits between searches for it.
    public static final int SEARCH_INTERVAL = 10_000;
    public static final int WATCH_INTERVAL = 100;
    /// Apple also stops offering a copy to other devices after two minutes.
    public static final int CLIP_LIFETIME = 120_000;
    /// A copy that arrives this soon after a send may have been made before that send got there.
    public static final int CROSSING_LIMIT = 2_000;
    public static final int MAX_FORM_BYTES = 256 * 1024 * 1024;
    public static final long MAX_FILE_BYTES = 1024L * 1024 * 1024;
    public static final int MAX_FILES = 10_000;

    private TransportConstants() {
    }
}
