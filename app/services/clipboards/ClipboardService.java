package services.clipboards;

import constants.transport.TransportConstants;
import models.clips.Clip;

import java.util.Optional;

/// Reads and writes the host operating system's clipboard. One implementation per platform.
public interface ClipboardService {

    /// A number that changes whenever anything is copied. Cheap enough to ask ten times a second.
    long revision();

    /// Returns when the revision may no longer be this one. A system that announces its copies waits
    /// for the announcement here.
    default void awaitChange(long known) throws InterruptedException {
        Thread.sleep(TransportConstants.WATCH_INTERVAL);
    }

    /// The current copy, or empty when there is nothing to carry, which includes anything a
    /// password manager marked private.
    Optional<Clip> read();

    /// Whether the current copy is one a password manager marked private.
    boolean isPrivate();

    /// Replaces the clipboard. Throws IllegalStateException when the system refuses.
    void write(Clip clip);
}
