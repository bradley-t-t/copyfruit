package models.clips;

import java.util.Arrays;

/// One clipboard item carried between devices: its kind, its bytes, when it was copied, and a
/// fingerprint used to drop echoes so an item is never sent back where it came from.
public record ClipModel(Kind kind, byte[] bytes, long copiedAtMillis, String fingerprint) {

    public enum Kind {
        TEXT,
        RICH_TEXT,
        IMAGE,
        FILE
    }

    public int size() {
        return bytes == null ? 0 : bytes.length;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ClipModel clip && fingerprint.equals(clip.fingerprint);
    }

    @Override
    public int hashCode() {
        return fingerprint.hashCode();
    }

    @Override
    public String toString() {
        return "ClipModel[" + kind + ", " + size() + " bytes, " + fingerprint + "]";
    }

    public byte[] bytes() {
        return bytes == null ? new byte[0] : Arrays.copyOf(bytes, bytes.length);
    }
}
