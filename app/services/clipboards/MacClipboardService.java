package services.clipboards;

import models.clips.ClipModel;

import java.util.Optional;

/// macOS clipboard, through NSPasteboard and marked current-host-only so Universal Clipboard
/// leaves what this program writes alone. Not implemented yet.
public final class MacClipboardService implements ClipboardService {

    @Override
    public String platform() {
        return "macOS";
    }

    @Override
    public Optional<ClipModel> read() {
        return Optional.empty();
    }

    @Override
    public void write(ClipModel clip) {
        throw new UnsupportedOperationException("MacClipboardService.write is not implemented yet");
    }
}
