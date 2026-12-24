package services.clipboards;

import models.clips.ClipModel;

import java.util.Optional;

/// Reads and writes the host operating system's clipboard. One implementation per platform.
public interface ClipboardService {

    /// A human name for the platform, for logging.
    String platform();

    /// The current clipboard item, or empty when there is nothing this program should carry
    /// (including anything a password manager marked private).
    Optional<ClipModel> read();

    /// Places an item on the host clipboard, marked so the platform's own sync never re-shares it.
    void write(ClipModel clip);
}
