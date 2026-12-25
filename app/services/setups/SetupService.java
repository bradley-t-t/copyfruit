package services.setups;

import constants.transport.TransportConstants;
import models.pairings.Pairing;
import services.network.DiscoveryService;
import services.pairings.PairingGuestService;
import services.pairings.PairingHostService;
import services.pairings.PairingService;
import services.startup.StartupService;
import services.status.StatusService;
import services.updates.UpdateService;

import java.io.IOException;
import java.net.InetAddress;
import java.util.Optional;
import java.util.function.Consumer;

/// Does what the setup window asks for: starts the program in the background and pairs the two
/// computers.
public class SetupService {
    private final PairingService pairings;
    private final StartupService startup;
    private final StatusService status;
    private final boolean isWindows;
    private PairingHostService host;

    public SetupService(PairingService pairings, StartupService startup, StatusService status, boolean isWindows) {
        this.pairings = pairings;
        this.startup = startup;
        this.status = status;
        this.isWindows = isWindows;
    }

    public boolean isWindows() {
        return isWindows;
    }

    public boolean isPaired() throws IOException {
        return pairings.load().isPresent();
    }

    public StatusService.State state() {
        return startup.isRunning() ? status.get() : StatusService.State.STARTING;
    }

    public boolean areFilesRefused() {
        return !isWindows && status.areFilesRefused();
    }

    /// The address a Mac can type when it cannot find this PC.
    public String address() throws IOException {
        return PairingService.localAddress();
    }

    /// The newest release's version when it is newer than this one.
    public Optional<String> newer() throws IOException {
        return UpdateService.newer();
    }

    /// Starts the program in the background now and at every sign-in, unless it already runs.
    public void start() throws Exception {
        if (isWindows) {
            pairings.loadOrCreate();
        } else if (!isPaired()) {
            // macOS asks for the Local Network permission on the first use, and answers slowly.
            try {
                DiscoveryService.find(TransportConstants.PAIRING_PORT, DiscoveryService.SETUP_KEY, true);
            } catch (IOException e) {
                // Expected until the question is answered. Connecting searches again and explains.
            }
            return;
        }
        if (!startup.isRunning()) startup.install();
    }

    /// Shows codes on the PC until stopPairing.
    public synchronized void offerPairing(Consumer<String> onCode, Consumer<String> onPaired) throws IOException {
        stopPairing();
        host = new PairingHostService(pairings.loadOrCreate(), name(), onCode, onPaired);
    }

    public synchronized void stopPairing() throws IOException {
        if (host != null) host.close();
        host = null;
    }

    /// Joins the PC that shows this code, from the Mac.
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

    private String name() {
        String windows = System.getenv("COMPUTERNAME");
        if (windows != null) return windows;
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (IOException e) {
            return "Mac";
        }
    }
}
