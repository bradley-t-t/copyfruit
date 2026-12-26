package services.clipboards;

import java.io.IOException;
import java.util.Map;
import java.util.Set;

/// The clipboard of a Linux desktop, as named forms of the current copy. One implementation per way
/// a desktop shares it. Any call throws IllegalStateException once the desktop has gone away.
interface SelectionService {

    /// A desktop that keeps its clipboard from programs in the background.
    final class ClosedDesktopException extends IOException {
        private final transient SelectionService desktop;

        ClosedDesktopException(SelectionService desktop) {
            super("This desktop keeps its clipboard from programs in the background");
            this.desktop = desktop;
        }

        SelectionService desktop() {
            return desktop;
        }
    }

    /// Changes with every copy another program makes, and not with one offered here.
    long revision();

    /// Returns when the revision is no longer this one, and never once the desktop has gone away.
    void awaitChange(long known) throws InterruptedException;

    /// The forms the current copy comes in, which is none when nothing is copied.
    Set<String> types();

    /// One form of the current copy, or null when its program does not hand it over.
    byte[] read(String type);

    /// Replaces the clipboard with these forms.
    void offer(Map<String, byte[]> forms);

    /// Returns when the desktop has gone away.
    void awaitEnd() throws InterruptedException;
}
