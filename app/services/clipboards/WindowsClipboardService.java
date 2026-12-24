package services.clipboards;

import models.clips.ClipModel;

import java.util.Optional;

/// Windows clipboard, offering its contents only when something pastes (delayed rendering) so a
/// copy crosses in under the time budget. Not implemented yet.
public final class WindowsClipboardService implements ClipboardService {

    @Override
    public String platform() {
        return "Windows";
    }

    @Override
    public Optional<ClipModel> read() {
        return Optional.empty();
    }

    @Override
    public void write(ClipModel clip) {
        throw new UnsupportedOperationException("WindowsClipboardService.write is not implemented yet");
    }
}
