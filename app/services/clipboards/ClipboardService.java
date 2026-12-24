package services.clipboards;

import models.clips.Clip;

import java.util.Optional;

/// Reads and writes the host operating system's clipboard. One implementation per platform.
public interface ClipboardService {

    /// A number that changes whenever anything is copied. Cheap enough to ask ten times a second.
    long revision();

    /// The current copy, or empty when there is nothing to carry, which includes anything a
    /// password manager marked private.
    Optional<Clip> read();

    /// Whether the current copy is one a password manager marked private.
    boolean isPrivate();

    /// Replaces the clipboard. Throws IllegalStateException when the system refuses.
    void write(Clip clip);
}
