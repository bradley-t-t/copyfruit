package services.transport;

import services.clipboards.ClipboardService;

/// Runs on the Windows PC: the meeting point every other device connects to, pairing by code so
/// no Apple account or private network is assumed. Not implemented yet.
public final class HubService {

    private final ClipboardService clipboard;

    public HubService(ClipboardService clipboard) {
        this.clipboard = clipboard;
    }

    public void run() {
        System.out.println("hub: waiting for the transport to be built (" + clipboard.platform() + ")");
    }
}
