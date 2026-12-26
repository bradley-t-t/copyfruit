package models.platforms;

import java.util.Locale;

/// The systems a device can run.
public enum Platform {
    WINDOWS, MAC, LINUX, ANDROID, UNKNOWN;

    public static Platform current() {
        String name = System.getProperty("os.name");
        if (name.startsWith("Windows")) return WINDOWS;
        if (name.startsWith("Mac")) return MAC;
        // Android also calls itself Linux.
        return System.getProperty("java.vendor", "").contains("Android") ? ANDROID : LINUX;
    }

    /// Whether Apple shares this device's clipboard with the user's other Apple devices.
    public boolean isApple() {
        return this == MAC;
    }

    /// The name devices tell each other.
    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }

    /// A device this version has no name for is treated like any that is not a Mac.
    public static Platform of(String label) {
        for (Platform platform : values()) {
            if (platform.label().equals(label)) return platform;
        }
        return UNKNOWN;
    }
}
