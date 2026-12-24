package utils.markup;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/// Converts between plain HTML and the Windows "HTML Format", which wraps a fragment in a header
/// of byte offsets.
public final class HTMLFormatUtility {
    private static final String HEADER = "Version:0.9\r\nStartHTML:%010d\r\nEndHTML:%010d\r\nStartFragment:%010d\r\nEndFragment:%010d\r\n";
    private static final String BEFORE = "<html><head><meta charset=\"utf-8\"></head><body>\r\n<!--StartFragment-->";
    private static final String AFTER = "<!--EndFragment-->\r\n</body></html>";

    private HTMLFormatUtility() {
    }

    public static byte[] wrap(String html) {
        int start = HEADER.formatted(0, 0, 0, 0).length();
        int fragmentStart = start + BEFORE.length();
        int fragmentEnd = fragmentStart + html.getBytes(StandardCharsets.UTF_8).length;
        int end = fragmentEnd + AFTER.length();
        return (HEADER.formatted(start, end, fragmentStart, fragmentEnd) + BEFORE + html + AFTER)
                .getBytes(StandardCharsets.UTF_8);
    }

    /// Returns null when the header is missing or its offsets do not fit the data.
    public static String unwrap(byte[] data) {
        int start = offset(data, "StartFragment:");
        int end = offset(data, "EndFragment:");
        if (start < 0 || end < start || end > data.length) return null;
        return new String(Arrays.copyOfRange(data, start, end), StandardCharsets.UTF_8);
    }

    private static int offset(byte[] data, String label) {
        String head = new String(data, 0, Math.min(data.length, 512), StandardCharsets.ISO_8859_1);
        int at = head.indexOf(label);
        if (at < 0) return -1;
        int value = 0;
        int digits = 0;
        for (int i = at + label.length(); i < head.length() && Character.isDigit(head.charAt(i)) && digits < 10; i++, digits++) {
            value = value * 10 + head.charAt(i) - '0';
        }
        return digits == 0 ? -1 : value;
    }
}
