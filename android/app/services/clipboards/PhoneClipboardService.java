package services.clipboards;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.net.Uri;
import constants.transport.TransportConstants;
import models.clips.Clip;
import services.files.FileContentService;
import services.files.ReceivedFileService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/// Places copies on the phone's clipboard, and reports the ones the user sends. Android lets a
/// background app write the clipboard but never read it, so a copy made here is known only once
/// the user hands it over.
public final class PhoneClipboardService implements ClipboardService {
    /// Android carries at most about a megabyte to the clipboard, less while it carries other things.
    private static final int MAX_TEXT_BYTES = 500_000;
    private final Context context;
    private final ReceivedFileService received;
    private Clip offered;
    private long revision;

    public PhoneClipboardService(Context context, ReceivedFileService received) {
        this.context = context;
        this.received = received;
    }

    /// Hands over a copy to send to the other devices.
    public synchronized void offer(Clip clip) {
        offered = clip;
        revision++;
        notifyAll();
    }

    @Override
    public synchronized long revision() {
        return revision;
    }

    /// Waits for the next copy, because asking again and again would drain the battery.
    @Override
    public synchronized void awaitChange(long known) throws InterruptedException {
        while (revision == known) wait();
    }

    @Override
    public synchronized Optional<Clip> read() {
        return Optional.ofNullable(offered);
    }

    @Override
    public boolean isPrivate() {
        return false;
    }

    @Override
    public void write(Clip clip) {
        try {
            ClipData data = data(clip);
            if (data == null) throw new IllegalStateException("It holds nothing Android can paste");
            context.getSystemService(ClipboardManager.class).setPrimaryClip(data);
        } catch (IOException e) {
            throw new IllegalStateException("The copy could not be stored", e);
        } catch (RuntimeException e) {
            // Android reports a refusal in many ways, and none of them may end the connection.
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    private ClipData data(Clip clip) throws IOException {
        if (!clip.files().isEmpty()) return files(clip.files());
        if (clip.text() != null && !clip.text().isEmpty()) return text(clip.text(), clip.html());
        if (clip.png() != null) return files(List.of(store("image.png", clip.png())));
        return null;
    }

    private ClipData text(String text, String html) throws IOException {
        byte[] plain = text.getBytes(StandardCharsets.UTF_8);
        if (plain.length > MAX_TEXT_BYTES) return files(List.of(store("text.txt", plain)));
        boolean isStyled = html != null && plain.length + html.getBytes(StandardCharsets.UTF_8).length <= MAX_TEXT_BYTES;
        return isStyled ? ClipData.newHtmlText("Copyfruit", text, html) : ClipData.newPlainText("Copyfruit", text);
    }

    /// Android pastes files one by one, so a folder arrives as the files inside it.
    private ClipData files(List<Path> roots) throws IOException {
        List<Uri> addresses = new ArrayList<>();
        List<String> types = new ArrayList<>();
        for (Path root : roots) {
            try (Stream<Path> tree = Files.walk(root)) {
                for (Path file : (Iterable<Path>) tree.filter(Files::isRegularFile)::iterator) {
                    if (addresses.size() == TransportConstants.MAX_FILES / 100) break;
                    addresses.add(FileContentService.address(context, file));
                    String type = FileContentService.type(file);
                    if (!types.contains(type)) types.add(type);
                }
            }
        }
        if (addresses.isEmpty()) return null;
        ClipData data = new ClipData(new ClipDescription("Copyfruit", types.toArray(String[]::new)), new ClipData.Item(addresses.get(0)));
        addresses.stream().skip(1).forEach(address -> data.addItem(new ClipData.Item(address)));
        return data;
    }

    private Path store(String name, byte[] content) throws IOException {
        Path copy = received.begin();
        try {
            return Files.write(copy.resolve(name), content);
        } finally {
            received.finish(copy);
        }
    }
}
