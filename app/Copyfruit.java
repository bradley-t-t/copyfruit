import models.pairings.Pairing;
import models.platforms.Platform;
import services.clipboards.ClipSyncService;
import services.clipboards.ClipboardService;
import services.clipboards.LinuxClipboardService;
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
import java.time.Duration;
import java.util.Optional;

/// Entry point. One computer runs the hub, and every other device runs the link that joins it.
public final class Copyfruit {
    private static final Platform PLATFORM = Platform.current();
    /// Longer than the wait for the desktop, so the program from before has always given up by then.
    private static final int START_ATTEMPTS = 30;
    private static final Duration DESKTOP_WAIT = Duration.ofSeconds(15);
    private static final int START_DELAY = 1_000;
    private static final String USAGE = """
            copyfruit alone opens the setup window. The commands do the same without one.

            On the first computer:  copyfruit install          start now and at every sign-in, and show the pairing code
            On any other:           copyfruit pair <code> [address] [SOCKS proxy]    join the first computer
                                    copyfruit install          start now and at every sign-in

            On any of them:         copyfruit run              run in this window
                                    copyfruit uninstall        stop starting at sign-in
            On a Windows PC:        copyfruit allow            let other devices connect to it, with an administrator's approval""";

    private Copyfruit() {
    }

    public static void main(String[] args) throws Exception {
        String command = args.length == 0 ? "" : args[0];
        System.setProperty("java.awt.headless", Boolean.toString(!command.isEmpty()));
        // Some workplaces let programs reach the internet only through a proxy named in the system's settings.
        if (PLATFORM != Platform.LINUX) System.setProperty("java.net.useSystemProxies", "true");
        Path folder = Files.createDirectories(folder());
        PairingService pairings = new PairingService(folder);
        StartupService startup = new StartupService(folder, PLATFORM);
        StatusService status = new StatusService(folder);
        switch (command) {
            case "" -> new SetupView(new SetupService(pairings, startup, status, PLATFORM)).open();
            case "pair" -> pair(pairings, args);
            case "install" -> {
                Pairing pairing = pairings.loadOrCreate();
                startup.install();
                System.out.println(pairing.isHub() ? "Pairing code: " + pairing.code() : "Copyfruit is running.");
            }
            case "uninstall" -> startup.uninstall();
            case "allow" -> {
                if (startup.firewall().isPresent()) startup.firewall().get().open();
            }
            // For the Windows uninstaller, so that no rule outlives the program.
            case "disallow" -> {
                if (startup.firewall().isPresent()) startup.firewall().get().close();
            }
            case "run" -> run(folder, pairings, startup, status);
            default -> System.out.println(USAGE);
        }
    }

    private static void pair(PairingService pairings, String[] args) throws IOException {
        if (args.length < 2) {
            System.out.println(USAGE);
            return;
        }
        Pairing pairing = Pairing.fromCode(args[1]);
        if (args.length > 2) pairing = pairing.withHost(args[2]);
        if (args.length > 3) pairing = pairing.withProxy(args[3]);
        pairings.save(pairing);
        System.out.println("Paired.");
    }

    private static void run(Path folder, PairingService pairings, StartupService startup, StatusService status) throws Exception {
        LogService log = new LogService(folder);
        try (FileChannel only = FileChannel.open(folder.resolve("running.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            if (!isOnlyOne(only)) {
                log.write("already running");
                return;
            }
            status.set(StatusService.State.STARTING);
            startup.announce();
            Pairing pairing = pairings.loadOrCreate();
            ClipboardService clipboard = switch (PLATFORM) {
                case WINDOWS -> new WindowsClipboardService();
                case MAC -> new MacClipboardService();
                default -> openLinuxClipboard(startup, status, log);
            };
            ClipSyncService sync = new ClipSyncService(clipboard, log, pairing.isHub(), PLATFORM);
            sync.start();
            SessionService session = new SessionService(sync, new ClipTransferService(new ReceivedFileService(folder)), log, status, () -> {
                try {
                    startup.openWindow();
                } catch (IOException e) {
                    log.write("could not open the window: " + e.getMessage());
                }
            });
            if (pairing.isHub()) {
                new HubService(pairing, session, log, status, PLATFORM).run();
            } else {
                new LinkService(pairing, pairings, session, log, status, pairings.hello(SetupService.name())).run();
            }
        }
    }

    /// After a quick sign-out and sign-in on Linux, the program from before may take a moment to end.
    private static boolean isOnlyOne(FileChannel only) throws IOException, InterruptedException {
        for (int attempt = 1; ; attempt++) {
            FileLock held = only.tryLock();
            if (held != null) return true;
            if (PLATFORM != Platform.LINUX || attempt == START_ATTEMPTS) return false;
            Thread.sleep(START_DELAY);
        }
    }

    /// Linux does not end a program at sign-out, so this one ends when its desktop does. When only
    /// the clipboard's part of the desktop went down and came back, it starts again first.
    private static ClipboardService openLinuxClipboard(StartupService startup, StatusService status, LogService log) throws Exception {
        Optional<LinuxClipboardService> found = awaitDesktop(status, log);
        if (found.isEmpty()) {
            log.write("no desktop to share the clipboard of");
            System.exit(1);
        }
        LinuxClipboardService clipboard = found.get();
        new Thread(() -> {
            try {
                clipboard.awaitEnd();
                log.write("the desktop has gone away");
                if (awaitDesktop(status, log).isPresent()) startup.restart();
            } catch (IOException | InterruptedException e) {
                log.write("could not start again: " + e.getMessage());
            }
            System.exit(0);
        }, "desktop").start();
        return clipboard;
    }

    private static Optional<LinuxClipboardService> awaitDesktop(StatusService status, LogService log) throws InterruptedException {
        long end = System.nanoTime() + DESKTOP_WAIT.toNanos();
        for (boolean isFirst = true; System.nanoTime() < end; isFirst = false) {
            try {
                return Optional.of(new LinuxClipboardService());
            } catch (LinuxClipboardService.UnsupportedException e) {
                log.write(e.getMessage());
                status.set(StatusService.State.NO_CLIPBOARD);
                e.awaitEnd();
                return Optional.empty();
            } catch (IOException e) {
                if (isFirst) log.write("waiting for the desktop: " + e.getMessage());
                Thread.sleep(START_DELAY);
            }
        }
        return Optional.empty();
    }

    private static Path folder() {
        String home = System.getProperty("user.home");
        return switch (PLATFORM) {
            case WINDOWS -> Path.of(System.getenv("LOCALAPPDATA"), "Copyfruit");
            case MAC -> Path.of(home, "Library", "Application Support", "Copyfruit");
            default -> Path.of(home, ".local", "share", "copyfruit");
        };
    }
}
