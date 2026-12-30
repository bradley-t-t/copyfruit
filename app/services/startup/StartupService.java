package services.startup;

import models.platforms.Platform;
import services.firewall.FirewallService;
import services.registry.RegistryService;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/// Starts the program in the background now and at every sign-in.
public final class StartupService {
    private static final String LABEL = "io.github.bradley-t-t.copyfruit";
    private static final String RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run";
    /// The program that opens no console window at sign-in, unlike the one that prints the pairing code.
    private static final String WINDOWLESS = "Copyfruit.exe";
    private static final String AUTOSTART = "copyfruit.desktop";
    private static final Set<String> PROGRAMS = Set.of("javaw.exe", WINDOWLESS, "java", "Copyfruit");
    /// What Linux adds to the name of a running program whose file was since replaced.
    private static final String REPLACED = " (deleted)";
    private static final int START_ATTEMPTS = 50;
    private static final int START_DELAY = 200;
    private final Path folder;
    private final Platform platform;

    public StartupService(Path folder, Platform platform) {
        this.folder = folder;
        this.platform = platform;
    }

    public void install() throws IOException, InterruptedException, URISyntaxException {
        if (platform != Platform.MAC) stop();
        List<String> command = command();
        switch (platform) {
            case WINDOWS -> {
                String line = String.join(" ", command.stream().map(part -> "\"" + part + "\"").toList());
                new RegistryService().write(RegistryService.USER, RUN_KEY, "Copyfruit", line);
                new ProcessBuilder(command).start();
            }
            case MAC -> {
                Files.createDirectories(agent().getParent());
                Files.writeString(agent(), definition(command));
                run(false, "launchctl", "bootout", session() + "/" + LABEL);
                untilAccepted(() -> run(true, "launchctl", "bootstrap", session(), agent().toString()));
            }
            default -> {
                Files.createDirectories(autostart().getParent());
                Files.writeString(autostart(), entry(command));
                LaunchService.start(command);
            }
        }
    }

    /// Starts another copy of the background program, for one that is about to end.
    public void restart() throws IOException, InterruptedException {
        try {
            LaunchService.start(command());
        } catch (URISyntaxException e) {
            throw new IOException(e);
        }
    }

    /// The firewall as it treats the program in the background, or nothing where there is none to ask.
    public Optional<FirewallService> firewall() {
        String packaged = System.getProperty("jpackage.app-path");
        if (platform != Platform.WINDOWS || packaged == null) return Optional.empty();
        return Optional.of(new FirewallService(Path.of(packaged).resolveSibling(WINDOWLESS)));
    }

    /// The packaged app starts itself. A bare jar is first copied out of the build folder.
    private List<String> command() throws IOException, InterruptedException, URISyntaxException {
        String packaged = System.getProperty("jpackage.app-path");
        if (packaged != null && packaged.contains("/AppTranslocation/")) {
            throw new IOException("Move Copyfruit to the Applications folder, then open it again");
        }
        if (packaged != null) return List.of(platform == Platform.WINDOWS ? Path.of(packaged).resolveSibling(WINDOWLESS).toString() : packaged, "run");
        Path running = Path.of(StartupService.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path program = folder.resolve("copyfruit.jar");
        if (!running.toRealPath().equals(program.toAbsolutePath())) {
            untilAccepted(() -> Files.copy(running, program, StandardCopyOption.REPLACE_EXISTING));
        }
        Path java = Path.of(System.getProperty("java.home"), "bin", platform == Platform.WINDOWS ? "javaw.exe" : "java");
        return List.of(java.toString(), "-jar", program.toString(), "run");
    }

    public void uninstall() throws IOException, InterruptedException {
        switch (platform) {
            case WINDOWS -> {
                stop();
                new RegistryService().delete(RegistryService.USER, RUN_KEY, "Copyfruit");
            }
            case MAC -> {
                run(false, "launchctl", "bootout", session() + "/" + LABEL);
                Files.deleteIfExists(agent());
            }
            default -> {
                stop();
                Files.deleteIfExists(autostart());
            }
        }
    }

    /// Records which process is running, so an update can stop it.
    public void announce() throws IOException {
        Files.writeString(folder.resolve("running.pid"), Long.toString(ProcessHandle.current().pid()));
    }

    public boolean isRunning() {
        try {
            return running().isPresent();
        } catch (IOException e) {
            return false;
        }
    }

    /// Opens the setup window from the program in the background.
    public void openWindow() throws IOException {
        String packaged = System.getProperty("jpackage.app-path");
        if (packaged == null) return;
        if (platform == Platform.MAC) {
            // The app is three folders above its program: Copyfruit.app/Contents/MacOS/Copyfruit.
            Path app = Path.of(packaged).getParent().getParent().getParent();
            new ProcessBuilder("/usr/bin/open", app.toString()).start();
        } else if (platform == Platform.LINUX) {
            LaunchService.start(List.of(packaged));
        } else {
            new ProcessBuilder(packaged).start();
        }
    }

    /// The name check matters because the system may since have given the same number to another
    /// program.
    private Optional<ProcessHandle> running() throws IOException {
        Path record = folder.resolve("running.pid");
        if (!Files.exists(record)) return Optional.empty();
        return ProcessHandle.of(Long.parseLong(Files.readString(record).strip()))
                .filter(process -> !process.equals(ProcessHandle.current()))
                .filter(process -> process.info().command().filter(name -> PROGRAMS.contains(Path.of(name).getFileName().toString().replace(REPLACED, ""))).isPresent());
    }

    /// Windows cannot replace a program that is still running, and Linux has nothing that ends the old
    /// one when a new one starts.
    private void stop() throws IOException {
        running().ifPresent(process -> {
            process.destroyForcibly();
            process.onExit().join();
        });
        Files.deleteIfExists(folder.resolve("running.pid"));
    }

    private interface Step {
        void run() throws IOException, InterruptedException;
    }

    /// Windows and macOS refuse to put a new copy in place for a moment after the old one stops.
    private static void untilAccepted(Step step) throws IOException, InterruptedException {
        for (int attempt = 1; ; attempt++) {
            try {
                step.run();
                return;
            } catch (IOException e) {
                if (attempt == START_ATTEMPTS) throw e;
                Thread.sleep(START_DELAY);
            }
        }
    }

    private static Path agent() {
        return Path.of(System.getProperty("user.home"), "Library", "LaunchAgents", LABEL + ".plist");
    }

    private static Path autostart() {
        String settings = System.getenv("XDG_CONFIG_HOME");
        Path folder = settings == null || settings.isEmpty() ? Path.of(System.getProperty("user.home"), ".config") : Path.of(settings);
        return folder.resolve("autostart").resolve(AUTOSTART);
    }

    /// What desktops read at sign-in to know what to start.
    private static String entry(List<String> command) {
        String line = String.join(" ", command.stream().map(part -> "\"" + part.replaceAll("([\"`$\\\\])", "\\\\\\\\$1").replace("%", "%%") + "\"").toList());
        return """
                [Desktop Entry]
                Type=Application
                Name=Copyfruit
                Comment=Shares the clipboard with your other devices
                Exec=%s
                Icon=copyfruit
                Terminal=false
                """.formatted(line);
    }

    private static String session() throws IOException {
        return "gui/" + Files.getAttribute(Path.of(System.getProperty("user.home")), "unix:uid");
    }

    /// The bundle identifier lets macOS treat this as the app, so both share its permissions.
    private static String definition(List<String> command) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
                <plist version="1.0">
                <dict>
                    <key>Label</key><string>%s</string>
                    <key>ProgramArguments</key>
                    <array><string>%s</string></array>
                    <key>RunAtLoad</key><true/>
                    <key>KeepAlive</key><true/>
                    <key>ProcessType</key><string>Interactive</string>
                    <key>AssociatedBundleIdentifiers</key><string>%s</string>
                </dict>
                </plist>
                """.formatted(LABEL, String.join("</string><string>", command), LABEL);
    }

    private static void run(boolean isRequired, String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String said = new String(process.getInputStream().readAllBytes()).strip();
        if (process.waitFor() != 0 && isRequired) throw new IOException(command[0] + " failed: " + said);
    }
}
