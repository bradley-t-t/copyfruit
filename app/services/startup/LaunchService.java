package services.startup;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/// Starts other programs on Linux so that they outlive this one.
public final class LaunchService {
    /// The packaged program marks its own surroundings with this, and a second copy that finds the
    /// mark takes its first argument for a class to run.
    private static final String MARK = "_JPACKAGE_LAUNCHER";
    private static final String LIBRARIES = "LD_LIBRARY_PATH";

    private LaunchService() {
    }

    /// In a session of its own, so closing the terminal or window it came from does not end it.
    public static void start(List<String> command) throws IOException {
        List<String> line = new ArrayList<>(List.of("setsid"));
        line.addAll(command);
        ProcessBuilder program = new ProcessBuilder(line).directory(Path.of(System.getProperty("user.home")).toFile())
                .redirectInput(Path.of("/dev/null").toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
        program.environment().keySet().removeAll(List.of(MARK, LIBRARIES));
        program.start();
    }
}
