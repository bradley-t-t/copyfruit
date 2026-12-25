import models.pairings.Pairing;
import services.clipboards.ClipSyncService;
import services.clipboards.ClipboardService;
import services.clipboards.MacClipboardService;
import services.clipboards.WindowsClipboardService;
import services.files.ReceivedFileService;
import services.logs.LogService;
import services.pairings.PairingService;
import services.setups.SetupService;
import services.startup.StartupService;
import services.status.StatusService;
import services.transport.ClipTransferService;
import services.transport.HubService;
import services.transport.LinkService;
import services.transport.SessionService;
import views.setups.SetupView;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/// Entry point. The PC runs the hub and a Mac runs the link that joins it.
public final class Copyfruit {
    private static final boolean IS_WINDOWS = System.getProperty("os.name").startsWith("Windows");
    private static final String USAGE = """
            copyfruit alone opens the setup window. The commands do the same without one.

            On the PC:   copyfruit install                     start now and at every sign-in, and show the pairing code
            On the Mac:  copyfruit pair <code> [PC address] [SOCKS proxy]    join the PC
                         copyfruit install                     start now and at every sign-in

            Either one:  copyfruit run                         run in this window
                         copyfruit uninstall                   stop starting at sign-in""";

    private Copyfruit() {
    }

    public static void main(String[] args) throws Exception {
        String command = args.length == 0 ? "" : args[0];
        System.setProperty("java.awt.headless", Boolean.toString(!command.isEmpty()));
        Path folder = Files.createDirectories(folder());
        PairingService pairings = new PairingService(folder);
        StartupService startup = new StartupService(folder, IS_WINDOWS);
        StatusService status = new StatusService(folder);
        switch (command) {
            case "" -> new SetupView(new SetupService(pairings, startup, status, IS_WINDOWS)).open();
            case "pair" -> pair(pairings, args);
            case "install" -> {
                Pairing pairing = pairing(pairings);
                startup.install();
                System.out.println(IS_WINDOWS ? "Pairing code: " + pairing.code() : "Copyfruit is running.");
            }
            case "uninstall" -> startup.uninstall();
            case "run" -> run(folder, pairing(pairings), pairings, startup, status);
            default -> System.out.println(USAGE);
        }
    }

    private static void pair(PairingService pairings, String[] args) throws IOException {
        if (IS_WINDOWS || args.length < 2) {
            System.out.println(USAGE);
            return;
        }
        Pairing pairing = Pairing.fromCode(args[1]);
        if (args.length > 2) pairing = pairing.withHost(args[2]);
        if (args.length > 3) pairing = pairing.withProxy(args[3]);
        pairings.save(pairing);
        System.out.println("Paired.");
    }

    private static Pairing pairing(PairingService pairings) throws IOException {
        if (IS_WINDOWS) return pairings.loadOrCreate();
        return pairings.load().orElseThrow(() -> new IllegalStateException("Run copyfruit pair with the code from the PC first"));
    }

    private static void run(Path folder, Pairing pairing, PairingService pairings, StartupService startup, StatusService status) throws Exception {
        LogService log = new LogService(folder);
        try (FileChannel only = FileChannel.open(folder.resolve("running.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            FileLock held = only.tryLock();
            if (held == null) {
                log.write("already running");
                return;
            }
            status.set(StatusService.State.STARTING);
            startup.announce();
            ClipboardService clipboard = IS_WINDOWS ? new WindowsClipboardService() : new MacClipboardService();
            ClipSyncService sync = new ClipSyncService(clipboard, log, IS_WINDOWS);
            sync.start();
            SessionService session = new SessionService(sync, new ClipTransferService(new ReceivedFileService(folder)), log, status, () -> {
                try {
                    startup.openWindow();
                } catch (IOException e) {
                    log.write("could not open the window: " + e.getMessage());
                }
            });
            if (IS_WINDOWS) {
                new HubService(pairing, session, log, status).run();
            } else {
                new LinkService(pairing, pairings, session, log, status).run();
            }
        }
    }

    private static Path folder() {
        return IS_WINDOWS
                ? Path.of(System.getenv("LOCALAPPDATA"), "Copyfruit")
                : Path.of(System.getProperty("user.home"), "Library", "Application Support", "Copyfruit");
    }
}
