package services.setups;

import constants.transport.TransportConstants;
import models.pairings.Pairing;
import models.platforms.Platform;
import services.network.DiscoveryService;
import services.pairings.PairingGuestService;
import services.pairings.PairingHostService;
import services.pairings.PairingService;
import services.startup.StartupService;
import services.status.StatusService;
import services.updates.UpdateService;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Consumer;

/// Does what the setup window asks for: starts the program in the background and pairs this
/// computer with other devices.
public class SetupService {
    private final PairingService pairings;
    private final StartupService startup;
    private final StatusService status;
    private final Platform platform;
    private PairingHostService host;

    public SetupService(PairingService pairings, StartupService startup, StatusService status, Platform platform) {
        this.pairings = pairings;
        this.startup = startup;
        this.status = status;
        this.platform = platform;
    }

    public Platform platform() {
        return platform;
    }

    public boolean isPaired() throws IOException {
        return pairings.load().isPresent();
    }

    /// Whether other devices connect to this computer, and not this one to another.
    public boolean isHub() throws IOException {
        return pairings.load().filter(Pairing::isHub).isPresent();
    }

    public StatusService.State state() {
        return startup.isRunning() ? status.get() : StatusService.State.STARTING;
    }

    public boolean areFilesRefused() {
        return platform == Platform.MAC && status.areFilesRefused();
    }

    /// The address to type on a device that cannot find this one.
    public String address() throws IOException {
        return PairingService.localAddress();
    }

    /// The newest release's version when it is newer than this one.
    public Optional<String> newer() throws IOException {
        return UpdateService.newer();
    }

    /// Starts the program in the background now and at every sign-in, unless it already runs.
    public void start() throws Exception {
        if (platform == Platform.MAC && !isPaired()) {
            requestNetwork();
            return;
        }
        pairings.loadOrCreate();
        if (!startup.isRunning()) startup.install();
    }

    /// macOS asks for the Local Network permission on the first use, and answers slowly.
    private static void requestNetwork() {
        try {
            DiscoveryService.find(TransportConstants.PAIRING_PORT, DiscoveryService.SETUP_KEY, true);
        } catch (IOException e) {
            // Expected until the question is answered. Connecting searches again and explains.
        }
    }

    /// Prepares this computer to show a code. One that is in no group, or whose hub is out of reach,
    /// starts a group of its own.
    public void becomeHost() throws Exception {
        if (isPaired() && (isHub() || state() == StatusService.State.CONNECTED)) return;
        pairings.createHub();
        startup.install();
    }

    /// Shows codes until stopPairing.
    public synchronized void offerPairing(Consumer<String> onCode, Consumer<String> onPaired) throws IOException {
        stopPairing();
        host = new PairingHostService(pairings.loadOrCreate(), name(), onCode, onPaired);
    }

    public synchronized void stopPairing() throws IOException {
        if (host != null) host.close();
        host = null;
    }

    /// Joins the device that shows this code.
    public void join(String code, String address) throws Exception {
        Pairing pairing = PairingGuestService.pair(code, address, name());
        pairings.save(pairing);
        startup.install();
    }

    /// Starts the program again, because macOS applies a new permission only to a fresh start.
    public void retryFiles() throws Exception {
        status.allowFiles();
        startup.install();
    }

    /// What this computer is called on its network.
    public static String name() {
        String windows = System.getenv("COMPUTERNAME");
        if (windows != null) return windows;
        try {
            // Java only knows the name of a Linux computer when its network does.
            Path linux = Path.of("/proc/sys/kernel/hostname");
            if (Files.exists(linux)) return Files.readString(linux).strip();
            return InetAddress.getLocalHost().getHostName();
        } catch (IOException e) {
            return "Computer";
        }
    }
}
