package services.logs;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/// Writes events to the console and a log file. Clipboard contents never go here.
public final class LogService {
    private static final long MAX_BYTES = 1024 * 1024;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private final Path file;

    public LogService(Path folder) {
        this.file = folder.resolve("copyfruit.log");
    }

    public synchronized void write(String event) {
        String line = LocalDateTime.now().format(TIME) + " " + event + System.lineSeparator();
        System.out.print(line);
        try {
            if (Files.exists(file) && Files.size(file) > MAX_BYTES) {
                Files.move(file, file.resolveSibling("copyfruit.old.log"), StandardCopyOption.REPLACE_EXISTING);
            }
            Files.write(file, line.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("Cannot write the log: " + e.getMessage());
        }
    }
}
