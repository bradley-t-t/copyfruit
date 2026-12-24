package services.clipboards;

import models.clips.Clip;
import utils.images.BitmapUtility;
import utils.markup.HTMLFormatUtility;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/// The Windows clipboard, for text, formatted text, images and files.
public final class WindowsClipboardService implements ClipboardService {
    private static final int BITMAP = 8;
    private static final int TEXT = 13;
    private static final int FILES = 15;
    private static final int DROP_HEADER = 20;
    private static final int OPEN_ATTEMPTS = 50;
    private static final int OPEN_DELAY = 10;
    private final WindowsAPIService windows = new WindowsAPIService();
    private final int html = windows.format("HTML Format");
    private final int rtf = windows.format("Rich Text Format");
    private final int png = windows.format("PNG");
    private final int dropEffect = windows.format("Preferred DropEffect");
    private final int excluded = windows.format("ExcludeClipboardContentFromMonitorProcessing");
    private final int ignored = windows.format("Clipboard Viewer Ignore");
    private final int history = windows.format("CanIncludeInClipboardHistory");

    @Override
    public long revision() {
        return Integer.toUnsignedLong(windows.sequence());
    }

    @Override
    public Optional<Clip> read() {
        byte[] picture;
        Clip clip;
        openClipboard(0);
        try {
            if (isMarkedPrivate()) return Optional.empty();
            if (windows.has(FILES)) {
                List<Path> files = Stream.of(windows.files(FILES)).map(Path::of).toList();
                return files.isEmpty() ? Optional.empty() : Optional.of(Clip.ofFiles(files, false));
            }
            byte[] fragment = windows.read(html);
            clip = new Clip(text(windows.read(TEXT)), fragment == null ? null : HTMLFormatUtility.unwrap(fragment),
                    trimmed(windows.read(rtf)), windows.read(png), null);
            picture = clip.png() == null ? windows.read(BITMAP) : null;
        } finally {
            windows.close();
        }
        if (picture != null) {
            clip = new Clip(clip.text(), clip.html(), clip.rtf(), convert(picture), null);
        }
        return clip.isEmpty() ? Optional.empty() : Optional.of(clip);
    }

    @Override
    public boolean isPrivate() {
        openClipboard(0);
        try {
            return isMarkedPrivate();
        } finally {
            windows.close();
        }
    }

    @Override
    public void write(Clip clip) {
        byte[] bitmap = null;
        try {
            if (clip.png() != null) bitmap = BitmapUtility.fromPNG(clip.png());
        } catch (IOException e) {
            throw new IllegalStateException("The image cannot be read", e);
        }
        // The window lives only for this call: one left behind with no message loop would freeze
        // the next program that empties the clipboard.
        long window = windows.createWindow();
        try {
            openClipboard(window);
            try {
                if (!windows.empty() || !writeForms(clip, bitmap)) throw new IllegalStateException("Windows refused the copy");
            } finally {
                windows.close();
            }
        } finally {
            windows.destroyWindow(window);
        }
    }

    private boolean writeForms(Clip clip, byte[] bitmap) {
        if (!clip.files().isEmpty()) {
            return windows.write(FILES, dropList(clip.files())) && windows.write(dropEffect, new byte[]{1, 0, 0, 0});
        }
        boolean written = true;
        if (clip.html() != null) written = windows.write(html, HTMLFormatUtility.wrap(clip.html()));
        if (clip.rtf() != null) written &= windows.write(rtf, Arrays.copyOf(clip.rtf(), clip.rtf().length + 1));
        if (clip.text() != null) {
            String lines = clip.text().replace("\r\n", "\n").replace("\n", "\r\n") + "\0";
            written &= windows.write(TEXT, lines.getBytes(StandardCharsets.UTF_16LE));
        }
        if (clip.png() != null) written &= windows.write(png, clip.png());
        if (bitmap != null) written &= windows.write(BITMAP, bitmap);
        return written;
    }

    private boolean isMarkedPrivate() {
        if (windows.has(excluded) || windows.has(ignored)) return true;
        byte[] allowed = windows.read(history);
        return allowed != null && allowed.length > 0 && allowed[0] == 0;
    }

    /// Only one program can hold the clipboard, and others usually let go within milliseconds.
    private void openClipboard(long window) {
        for (int attempt = 0; attempt < OPEN_ATTEMPTS; attempt++) {
            if (windows.open(window)) return;
            try {
                Thread.sleep(OPEN_DELAY);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new IllegalStateException("Another program is holding the clipboard");
    }

    private static byte[] convert(byte[] bitmap) {
        try {
            return BitmapUtility.toPNG(bitmap);
        } catch (IOException e) {
            return null;
        }
    }

    private static String text(byte[] wide) {
        if (wide == null) return null;
        String text = new String(wide, StandardCharsets.UTF_16LE);
        int end = text.indexOf('\0');
        return (end < 0 ? text : text.substring(0, end)).replace("\r\n", "\n");
    }

    private static byte[] trimmed(byte[] value) {
        if (value == null) return null;
        int end = 0;
        while (end < value.length && value[end] != 0) end++;
        return Arrays.copyOf(value, end);
    }

    private static byte[] dropList(List<Path> files) {
        byte[] paths = (String.join("\0", files.stream().map(Path::toString).toList()) + "\0\0")
                .getBytes(StandardCharsets.UTF_16LE);
        return ByteBuffer.allocate(DROP_HEADER + paths.length).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(DROP_HEADER).putInt(0).putInt(0).putInt(0).putInt(1).put(paths).array();
    }
}
