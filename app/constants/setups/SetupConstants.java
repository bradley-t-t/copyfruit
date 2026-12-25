package constants.setups;

import java.awt.Color;

/// The look of the setup window and the addresses it opens.
public final class SetupConstants {
    public static final Color PAPER = new Color(0xFFFFFF);
    public static final Color PANEL = new Color(0xF6F4F1);
    public static final Color LINE = new Color(0xD9D4CD);
    public static final Color INK = new Color(0x231F1C);
    public static final Color QUIET = new Color(0x6A625A);
    public static final Color ACTION = new Color(0xB9520B);
    public static final Color ACTION_PRESSED = new Color(0x97420A);
    public static final Color GOOD = new Color(0x1F7F49);
    public static final Color BUSY = new Color(0xC77700);
    public static final Color BAD = new Color(0xC2313C);
    public static final Color LOGO_RED = new Color(0xEE4B55);
    public static final Color LOGO_ORANGE = new Color(0xE0701A);
    public static final Color LOGO_GREEN = new Color(0x2A9D5C);
    public static final int WIDTH = 440;
    public static final int MARGIN = 32;
    public static final int CORNER = 12;
    public static final int REFRESH = 1_000;
    public static final String GUIDE = "https://bradley-t-t.github.io/copyfruit/";
    public static final String NETWORK_SETTINGS = "x-apple.systempreferences:com.apple.preference.security?Privacy_LocalNetwork";
    public static final String FILE_SETTINGS = "x-apple.systempreferences:com.apple.preference.security?Privacy_AllFiles";

    private SetupConstants() {
    }
}
