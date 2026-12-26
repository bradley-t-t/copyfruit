package utils.encodings;

/// Writes bytes as hex and reads them back. Android before version 14 has no HexFormat.
public final class HexUtility {
    private static final int RADIX = 16;

    private HexUtility() {
    }

    public static String write(byte[] data) {
        StringBuilder text = new StringBuilder(data.length * 2);
        for (byte part : data) {
            text.append(Character.forDigit(part >> 4 & 0xF, RADIX)).append(Character.forDigit(part & 0xF, RADIX));
        }
        return text.toString();
    }

    /// Throws IllegalArgumentException when the text is not hex.
    public static byte[] read(String text) {
        if (text.length() % 2 != 0) throw new IllegalArgumentException("Hex comes in pairs");
        byte[] data = new byte[text.length() / 2];
        for (int at = 0; at < data.length; at++) {
            int high = Character.digit(text.charAt(at * 2), RADIX);
            int low = Character.digit(text.charAt(at * 2 + 1), RADIX);
            if (high < 0 || low < 0) throw new IllegalArgumentException("Not hex");
            data[at] = (byte) (high << 4 | low);
        }
        return data;
    }
}
