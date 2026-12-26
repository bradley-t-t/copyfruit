package services.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/// Tells the setup window how the program running in the background is doing.
public final class StatusService {
    private final Path file;
    private final Path refused;

    public StatusService(Path folder) {
        this.file = folder.resolve("status");
        this.refused = folder.resolve("files-refused");
    }

    /// OUTDATED means that this device and the hub run versions that cannot talk to each other.
    /// NO_CLIPBOARD means that the desktop keeps its clipboard from programs in the background.
    public enum State { STARTING, WAITING, CONNECTED, NO_NETWORK, OUTDATED, NO_CLIPBOARD }

    public synchronized void set(State state) {
        Path next = file.resolveSibling("status.new");
        try {
            Files.write(next, state.name().getBytes(StandardCharsets.UTF_8));
            Files.move(next, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            // The window shows an older state for a moment. Carrying copies matters more.
        }
    }

    public State get() {
        try {
            return State.valueOf(new String(Files.readAllBytes(file), StandardCharsets.UTF_8).strip());
        } catch (IOException | IllegalArgumentException e) {
            return State.STARTING;
        }
    }

    /// Records that macOS would not open a file copied on another Apple device. Returns whether
    /// this is news, so the window opens for it once.
    public boolean refuseFiles() {
        try {
            Files.createFile(refused);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public boolean areFilesRefused() {
        return Files.exists(refused);
    }

    public void allowFiles() {
        try {
            Files.deleteIfExists(refused);
        } catch (IOException e) {
            // The window keeps offering the setting, which does no harm.
        }
    }
}
