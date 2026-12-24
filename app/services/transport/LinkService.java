package services.transport;

import services.clipboards.ClipboardService;

/// Runs on a Mac: joins the hub and carries copies both ways, reconnecting after sleep. Not
/// implemented yet.
public final class LinkService {

    private final ClipboardService clipboard;

    public LinkService(ClipboardService clipboard) {
        this.clipboard = clipboard;
    }

    public void run() {
        System.out.println("link: waiting for the transport to be built (" + clipboard.platform() + ")");
    }
}
