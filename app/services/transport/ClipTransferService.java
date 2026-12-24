package services.transport;

import constants.transport.TransportConstants;
import models.clips.Clip;
import services.files.ReceivedFileService;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/// Turns a clip into bytes on a connection and back.
public final class ClipTransferService {
    private final ReceivedFileService received;

    public ClipTransferService(ReceivedFileService received) {
        this.received = received;
    }

    /// One file or folder inside a copy. A folder has a size of -1.
    private record Entry(String relative, Path source, long size) {
    }

    /// Throws IOException before sending anything when the copy is too large or cannot be read.
    public void send(Clip clip, DataOutputStream output, Runnable begin) throws IOException {
        List<Path> held = received.hold(clip.files());
        try {
            List<Entry> entries = entries(clip.files());
            begin.run();
            writeForm(output, clip.text() == null ? null : clip.text().getBytes(StandardCharsets.UTF_8));
            writeForm(output, clip.html() == null ? null : clip.html().getBytes(StandardCharsets.UTF_8));
            writeForm(output, clip.rtf());
            writeForm(output, clip.png());
            output.writeInt(entries.size());
            for (Entry entry : entries) {
                output.writeUTF(entry.relative());
                output.writeLong(entry.size());
                if (entry.size() >= 0) writeFile(output, entry);
            }
            output.flush();
        } finally {
            held.forEach(received::finish);
        }
    }

    public Clip receive(DataInputStream input) throws IOException {
        byte[] text = readForm(input);
        byte[] html = readForm(input);
        byte[] rtf = readForm(input);
        byte[] png = readForm(input);
        return new Clip(text == null ? null : new String(text, StandardCharsets.UTF_8),
                html == null ? null : new String(html, StandardCharsets.UTF_8), rtf, png, readFiles(input));
    }

    private List<Path> readFiles(DataInputStream input) throws IOException {
        int count = input.readInt();
        if (count == 0) return List.of();
        if (count < 0 || count > TransportConstants.MAX_FILES) throw new IOException("Too many files");
        Path copy = received.begin();
        try {
            Set<Path> roots = new LinkedHashSet<>();
            long total = 0;
            for (int i = 0; i < count; i++) {
                Path target = ReceivedFileService.place(copy, input.readUTF());
                roots.add(copy.resolve(copy.relativize(target).getName(0)));
                long size = input.readLong();
                if (size < 0) {
                    Files.createDirectories(target);
                    continue;
                }
                total += size;
                if (total > TransportConstants.MAX_FILE_BYTES) throw new IOException("The copy is too large");
                Files.createDirectories(target.getParent());
                try (OutputStream file = Files.newOutputStream(target)) {
                    pass(input, file, size);
                }
            }
            return List.copyOf(roots);
        } catch (IOException | RuntimeException e) {
            // A part folder would count as the newest copy and push out the one still in use.
            try {
                ReceivedFileService.delete(copy);
            } catch (IOException problem) {
                e.addSuppressed(problem);
            }
            throw e;
        } finally {
            received.finish(copy);
        }
    }

    private static List<Entry> entries(List<Path> files) throws IOException {
        List<Entry> entries = new ArrayList<>();
        long total = 0;
        for (Path root : files) {
            Path parent = root.getParent();
            if (parent == null) throw new IOException("A whole disk cannot be copied");
            try (Stream<Path> tree = Files.walk(root)) {
                for (Path path : (Iterable<Path>) tree::iterator) {
                    boolean isFolder = Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS);
                    if (!isFolder && !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
                    if (!isFolder) Files.newInputStream(path).close();
                    long size = isFolder ? -1 : Files.size(path);
                    total += Math.max(size, 0);
                    entries.add(new Entry(parent.relativize(path).toString().replace('\\', '/'), path, size));
                    if (total > TransportConstants.MAX_FILE_BYTES || entries.size() > TransportConstants.MAX_FILES) {
                        throw new IOException("The copy is too large to carry");
                    }
                }
            }
        }
        return entries;
    }

    /// The announced size is always what goes out, or the other end would lose its place.
    private static void writeFile(DataOutputStream output, Entry entry) throws IOException {
        try (InputStream file = Files.newInputStream(entry.source())) {
            pass(file, output, entry.size());
        }
    }

    private static void pass(InputStream from, OutputStream to, long size) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        for (long left = size; left > 0; ) {
            int read = from.read(buffer, 0, (int) Math.min(buffer.length, left));
            if (read < 0) throw new IOException("A file ended early");
            to.write(buffer, 0, read);
            left -= read;
        }
    }

    private static void writeForm(DataOutputStream output, byte[] form) throws IOException {
        output.writeInt(form == null ? -1 : form.length);
        if (form != null) output.write(form);
    }

    private static byte[] readForm(DataInputStream input) throws IOException {
        int length = input.readInt();
        if (length < 0) return null;
        if (length > TransportConstants.MAX_FORM_BYTES) throw new IOException("The copy is too large");
        byte[] form = new byte[length];
        input.readFully(form);
        return form;
    }
}
