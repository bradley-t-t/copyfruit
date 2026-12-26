package services.clipboards;

import models.clips.Clip;
import utils.clips.FileListUtility;
import utils.images.PictureUtility;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/// The clipboard of a Linux desktop, for text, formatted text, images and files.
public final class LinuxClipboardService implements ClipboardService {
    private static final List<String> TEXT = List.of("text/plain;charset=utf-8", "UTF8_STRING", "text/plain", "STRING");
    private static final String LATIN = "STRING";
    private static final String HTML = "text/html";
    private static final List<String> RTF = List.of("text/rtf", "application/rtf");
    private static final String PNG = "image/png";
    private static final List<String> OTHER_IMAGES = List.of("image/bmp", "image/jpeg", "image/tiff", "image/gif");
    private static final String FILES = "text/uri-list";
    /// What the GNOME, Cinnamon, MATE and Xfce file managers ask for.
    private static final String FILES_TO_COPY = "x-special/gnome-copied-files";
    private static final String PRIVATE = "x-kde-passwordManagerHint";
    private final SelectionService desktop;

    /// Thrown when the desktop keeps its clipboard from programs in the background.
    public static final class UnsupportedException extends IOException {
        private final transient SelectionService desktop;

        private UnsupportedException(SelectionService.ClosedDesktopException cause) {
            super(cause.getMessage(), cause);
            this.desktop = cause.desktop();
        }

        /// Returns when that desktop has gone away.
        public void awaitEnd() throws InterruptedException {
            desktop.awaitEnd();
        }
    }

    /// Throws IOException when no desktop answers, which at sign-in can mean that it is not up yet.
    public LinuxClipboardService() throws IOException {
        try {
            desktop = open();
        } catch (SelectionService.ClosedDesktopException e) {
            throw new UnsupportedException(e);
        }
    }

    private static SelectionService open() throws IOException {
        String wayland = System.getenv("WAYLAND_DISPLAY");
        if (wayland != null && !wayland.isEmpty()) {
            try {
                return new WaylandSelectionService(Path.of(System.getenv().getOrDefault("XDG_RUNTIME_DIR", "/")).resolve(wayland).toString());
            } catch (WaylandSelectionService.BehindXwaylandException e) {
                // The X11 clipboard below is the one this desktop shares.
            }
        }
        String display = System.getenv("DISPLAY");
        if (display == null || display.isEmpty()) throw new IOException("No desktop is running here");
        return new X11SelectionService(display);
    }

    /// Returns when the desktop has gone away, as it does at sign-out.
    public void awaitEnd() throws InterruptedException {
        desktop.awaitEnd();
    }

    @Override
    public long revision() {
        return desktop.revision();
    }

    @Override
    public void awaitChange(long known) throws InterruptedException {
        desktop.awaitChange(known);
    }

    @Override
    public Optional<Clip> read() {
        Set<String> types = desktop.types();
        if (isMarkedPrivate(types)) return Optional.empty();
        List<Path> files = types.contains(FILES) ? FileListUtility.parse(text(desktop.read(FILES))) : List.of();
        if (!files.isEmpty()) return Optional.of(Clip.ofFiles(files, false));
        Clip clip = new Clip(plain(types), types.contains(HTML) ? text(desktop.read(HTML)) : null, first(types, RTF), image(types), null);
        return clip.isEmpty() ? Optional.empty() : Optional.of(clip);
    }

    @Override
    public boolean isPrivate() {
        return isMarkedPrivate(desktop.types());
    }

    private boolean isMarkedPrivate(Set<String> types) {
        if (!types.contains(PRIVATE)) return false;
        byte[] hint = desktop.read(PRIVATE);
        return hint == null || new String(hint, StandardCharsets.UTF_8).strip().equals("secret");
    }

    @Override
    public void write(Clip clip) {
        Map<String, byte[]> forms = new LinkedHashMap<>();
        if (clip.files().isEmpty()) {
            if (clip.png() != null) forms.put(PNG, clip.png());
            if (clip.html() != null) forms.put(HTML, clip.html().getBytes(StandardCharsets.UTF_8));
            if (clip.rtf() != null) RTF.forEach(type -> forms.put(type, clip.rtf()));
            if (clip.text() != null) {
                for (String type : TEXT) {
                    forms.put(type, clip.text().getBytes(type.equals(LATIN) ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_8));
                }
            }
        } else {
            forms.put(FILES_TO_COPY, FileListUtility.toCopy(clip.files()).getBytes(StandardCharsets.UTF_8));
            forms.put(FILES, FileListUtility.format(clip.files()).getBytes(StandardCharsets.UTF_8));
        }
        desktop.offer(forms);
    }

    private String plain(Set<String> types) {
        for (String type : TEXT) {
            if (!types.contains(type)) continue;
            byte[] value = desktop.read(type);
            if (value == null || value.length == 0) continue;
            String text = type.equals(LATIN) ? new String(value, StandardCharsets.ISO_8859_1) : text(value);
            return text.replace("\r\n", "\n");
        }
        return null;
    }

    private byte[] first(Set<String> types, List<String> wanted) {
        for (String type : wanted) {
            byte[] value = types.contains(type) ? desktop.read(type) : null;
            if (value != null && value.length > 0) return value;
        }
        return null;
    }

    private byte[] image(Set<String> types) {
        byte[] png = first(types, List.of(PNG));
        if (png != null) return png;
        byte[] other = first(types, OTHER_IMAGES);
        try {
            return other == null ? null : PictureUtility.toPNG(other);
        } catch (IOException e) {
            return null;
        }
    }

    /// Firefox hands over UTF-16 on X11, with a mark in front. Some programs end text with a zero.
    private static String text(byte[] value) {
        if (value == null || value.length == 0) return null;
        boolean isWide = value.length > 1 && (value[0] == (byte) 0xFF && value[1] == (byte) 0xFE || value[0] == (byte) 0xFE && value[1] == (byte) 0xFF);
        String text = new String(value, isWide ? StandardCharsets.UTF_16 : StandardCharsets.UTF_8);
        return text.endsWith("\0") ? text.substring(0, text.length() - 1) : text;
    }
}
