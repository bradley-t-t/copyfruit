import models.clips.ClipModel;
import services.clipboards.ClipboardService;
import services.clipboards.MacClipboardService;
import services.clipboards.WindowsClipboardService;
import services.transport.HubService;
import services.transport.LinkService;

/// Entry point. Picks the clipboard for the host operating system, then runs the hub on
/// Windows or the link on a Mac. Both halves are stubs today; see .agents/Project.md.
public final class Copyfruit {
    private Copyfruit() {
    }

    public static void main(String[] args) {
        String os = System.getProperty("os.name", "").toLowerCase();
        ClipboardService clipboard = os.contains("win")
                ? new WindowsClipboardService()
                : new MacClipboardService();
        System.out.println("Copyfruit " + version() + " on " + clipboard.platform());

        if (os.contains("win")) {
            new HubService(clipboard).run();
        } else {
            new LinkService(clipboard).run();
        }
    }

    public static String version() {
        return "0.1.0";
    }
}
