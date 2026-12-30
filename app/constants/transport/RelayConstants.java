package constants.transport;

/// The relay that carries the connection between devices on different networks. Times are in milliseconds.
public final class RelayConstants {
    /// A test can put another one in the property.
    public static final String ADDRESS = System.getProperty("copyfruit.relay", "https://copyfruit-relay.copyfruit.workers.dev");
    /// Reaching the relay takes a lookup, a proxy at some workplaces and several round trips.
    public static final int CONNECT_TIMEOUT = 15_000;
    /// How long a device waits at the relay for a hub that is not there before it tries its own network again.
    public static final int HUB_WAIT = 300_000;
    /// Routers and proxies forget a connection that is quiet for about a minute.
    public static final int PING_INTERVAL = 25_000;
    /// A phone that has to wake for every ping empties its battery.
    public static final int PHONE_PING_INTERVAL = 240_000;
    /// The relay counts every message and notices a lost device by itself, so signs of life can be rare.
    public static final int SILENCE_LIMIT = 180_000;
    /// How often a device connected through the relay looks whether the hub is on its own network again.
    public static final int RETURN_INTERVAL = 300_000;
    public static final int LONGEST_DELAY = 300_000;
    /// The relay refuses larger messages than 128 KiB.
    public static final int MESSAGE_BYTES = 64 * 1024;
    /// How much may be on its way before the other device has read it, so that the relay never has to hold more.
    public static final int WINDOW_BYTES = 4 * 1024 * 1024;

    private RelayConstants() {
    }
}
