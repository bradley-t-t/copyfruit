import constants.transport.TransportConstants;
import models.pairings.PairingModel;
import services.clipboards.ClipSyncService;
import services.clipboards.ClipboardService;
import services.clipboards.MacClipboardService;
import services.clipboards.WindowsClipboardService;
import services.files.ReceivedFileService;
import services.logs.LogService;
import services.pairings.PairingService;
import services.startup.StartupService;
import services.transport.ClipTransferService;
import services.transport.HubService;
import services.transport.LinkService;
import services.transport.SessionService;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Optional;

/// Entry point. The PC runs the hub and a Mac runs the link that joins it.
public final class Copyfruit {
    private static final boolean IS_WINDOWS = System.getProperty("os.name").startsWith("Windows");
    private static final String USAGE = """
            On the PC:   copyfruit install                     start now and at every sign-in, and show the pairing code
            On the Mac:  copyfruit pair <code> [PC address] [SOCKS proxy]    join the PC
                         copyfruit install                     start now and at every sign-in

            Either one:  copyfruit run                         run in this window
                         copyfruit uninstall                   stop starting at sign-in""";

    private Copyfruit() {
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Path folder = Files.createDirectories(folder());
        PairingService pairings = new PairingService(folder);
        String command = args.length == 0 ? "" : args[0];
        switch (command) {
            case "pair" -> pair(pairings, args);
            case "install" -> {
                PairingModel pairing = pairing(pairings);
                new StartupService(folder, IS_WINDOWS).install();
                System.out.println(IS_WINDOWS ? "Pairing code: " + pairing.code() : "Copyfruit is running.");
            }
            case "uninstall" -> new StartupService(folder, IS_WINDOWS).uninstall();
            case "run" -> run(folder, pairing(pairings));
            default -> System.out.println(USAGE);
        }
    }

    private static void pair(PairingService pairings, String[] args) throws IOException {
        if (IS_WINDOWS || args.length < 2) {
            System.out.println(USAGE);
            return;
        }
        PairingModel pairing = PairingModel.fromCode(args[1]);
        if (args.length > 2) pairing = pairing.withHost(args[2]);
        if (args.length > 3) pairing = pairing.withProxy(args[3]);
        pairings.save(pairing);
        System.out.println("Paired.");
    }

    private static PairingModel pairing(PairingService pairings) throws IOException {
        Optional<PairingModel> saved = pairings.load();
        if (IS_WINDOWS) {
            String address = PairingService.localAddress();
            if (saved.isPresent()) return saved.get().withHost(address);
            PairingModel made = PairingModel.create(address, TransportConstants.DEFAULT_PORT);
            pairings.save(made);
            return made;
        }
        return saved.orElseThrow(() -> new IllegalStateException("Run copyfruit pair with the code from the PC first"));
    }

    private static void run(Path folder, PairingModel pairing) throws Exception {
        LogService log = new LogService(folder);
        try (FileChannel only = FileChannel.open(folder.resolve("running.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            FileLock held = only.tryLock();
            if (held == null) {
                log.write("already running");
                return;
            }
            new StartupService(folder, IS_WINDOWS).announce();
            ClipboardService clipboard = IS_WINDOWS ? new WindowsClipboardService() : new MacClipboardService();
            ClipSyncService sync = new ClipSyncService(clipboard, log);
            sync.start();
            SessionService session = new SessionService(sync, new ClipTransferService(new ReceivedFileService(folder)), log);
            if (IS_WINDOWS) {
                new HubService(pairing, session, log).run();
            } else {
                new LinkService(pairing, session, log).run();
            }
        }
    }

    private static Path folder() {
        return IS_WINDOWS
                ? Path.of(System.getenv("LOCALAPPDATA"), "Copyfruit")
                : Path.of(System.getProperty("user.home"), "Library", "Application Support", "Copyfruit");
    }
}
