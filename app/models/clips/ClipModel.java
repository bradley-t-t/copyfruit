package models.clips;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/// One copy carried between devices, in every form the source offered. Text uses plain line
/// feeds and images are PNG on both sides. Any form may be null, and files may be empty. A relayed
/// copy reached this computer from another Apple device and was not made here.
public record ClipModel(String text, String html, byte[] rtf, byte[] png, List<Path> files, boolean isRelayed) {

    public ClipModel {
        files = files == null ? List.of() : List.copyOf(files);
    }

    public ClipModel(String text, String html, byte[] rtf, byte[] png, List<Path> files) {
        this(text, html, rtf, png, files, false);
    }

    public static ClipModel ofFiles(List<Path> files, boolean isRelayed) {
        return new ClipModel(null, null, null, null, files, isRelayed);
    }

    public boolean isEmpty() {
        return (text == null || text.isEmpty()) && html == null && rtf == null && png == null && files.isEmpty();
    }

    /// Identifies the content, so the same copy seen twice is carried once.
    public String fingerprint() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            add(digest, text == null ? null : text.getBytes(StandardCharsets.UTF_8));
            add(digest, html == null ? null : html.getBytes(StandardCharsets.UTF_8));
            add(digest, rtf);
            add(digest, png);
            for (Path file : files) {
                add(digest, file.toString().getBytes(StandardCharsets.UTF_8));
                add(digest, stamp(file).getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /// Names the forms present, never their contents, so it is safe to log.
    public String describe() {
        StringBuilder forms = new StringBuilder();
        if (text != null) forms.append(" text:").append(text.length());
        if (html != null) forms.append(" html:").append(html.length());
        if (rtf != null) forms.append(" rtf:").append(rtf.length);
        if (png != null) forms.append(" image:").append(png.length);
        if (!files.isEmpty()) forms.append(" files:").append(files.size());
        return forms.isEmpty() ? "empty" : forms.substring(1);
    }

    private static void add(MessageDigest digest, byte[] part) {
        digest.update(ByteBuffer.allocate(4).putInt(part == null ? -1 : part.length).flip());
        if (part != null) digest.update(part);
    }

    private static String stamp(Path file) {
        try {
            return Files.size(file) + "@" + Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            return "";
        }
    }
}
