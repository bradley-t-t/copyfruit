package services.startup;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/// Keeps a copy of the program in its own folder and starts it at every sign-in.
public final class StartupService {
    private static final String LABEL = "io.github.bradley-t-t.copyfruit";
    private static final String RUN_KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run";
    /// The program that opens no console window at sign-in, unlike the one that prints the pairing code.
    private static final String WINDOWLESS = "Copyfruit.exe";
    private static final Set<String> PROGRAMS = Set.of("javaw.exe", WINDOWLESS, "java", "Copyfruit");
    private static final int START_ATTEMPTS = 50;
    private static final int START_DELAY = 200;
    private final Path folder;
    private final boolean isWindows;

    public StartupService(Path folder, boolean isWindows) {
        this.folder = folder;
        this.isWindows = isWindows;
    }

    public void install() throws IOException, InterruptedException, URISyntaxException {
        if (isWindows) stop();
        List<String> command = command();
        if (isWindows) {
            String line = String.join(" ", command.stream().map(part -> "\\\"" + part + "\\\"").toList());
            run(true, "reg", "add", RUN_KEY, "/v", "Copyfruit", "/d", line, "/f");
            new ProcessBuilder(command).start();
        } else {
            Files.createDirectories(agent().getParent());
            Files.writeString(agent(), definition(command));
            run(false, "launchctl", "bootout", session() + "/" + LABEL);
            untilAccepted(() -> run(true, "launchctl", "bootstrap", session(), agent().toString()));
        }
    }

    /// The packaged app starts itself. A bare jar is first copied out of the build folder.
    private List<String> command() throws IOException, InterruptedException, URISyntaxException {
        String packaged = System.getProperty("jpackage.app-path");
        if (packaged != null && packaged.contains("/AppTranslocation/")) {
            throw new IOException("Move Copyfruit to the Applications folder, then open it again");
        }
        if (packaged != null) return List.of(isWindows ? Path.of(packaged).resolveSibling(WINDOWLESS).toString() : packaged, "run");
        Path running = Path.of(StartupService.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path program = folder.resolve("copyfruit.jar");
        if (!running.toRealPath().equals(program.toAbsolutePath())) {
            untilAccepted(() -> Files.copy(running, program, StandardCopyOption.REPLACE_EXISTING));
        }
        Path java = Path.of(System.getProperty("java.home"), "bin", isWindows ? "javaw.exe" : "java");
        return List.of(java.toString(), "-jar", program.toString(), "run");
    }

    public void uninstall() throws IOException, InterruptedException {
        if (isWindows) {
            stop();
            run(false, "reg", "delete", RUN_KEY, "/v", "Copyfruit", "/f");
        } else {
            run(false, "launchctl", "bootout", session() + "/" + LABEL);
            Files.deleteIfExists(agent());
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
        // The app is three folders above its program: Copyfruit.app/Contents/MacOS/Copyfruit.
        Path app = Path.of(packaged).getParent().getParent().getParent();
        new ProcessBuilder(isWindows ? List.of(packaged) : List.of("/usr/bin/open", app.toString())).start();
    }

    /// The name check matters because the system may since have given the same number to another
    /// program.
    private Optional<ProcessHandle> running() throws IOException {
        Path record = folder.resolve("running.pid");
        if (!Files.exists(record)) return Optional.empty();
        return ProcessHandle.of(Long.parseLong(Files.readString(record).strip()))
                .filter(process -> !process.equals(ProcessHandle.current()))
                .filter(process -> process.info().command().filter(name -> PROGRAMS.contains(Path.of(name).getFileName().toString())).isPresent());
    }

    /// Windows cannot replace a program that is still running.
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

    /// Both systems refuse to put a new copy in place for a moment after the old one stops.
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
