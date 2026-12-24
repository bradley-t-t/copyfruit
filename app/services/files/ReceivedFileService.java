package services.files;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/// Holds copied files on the receiving computer until newer ones replace them.
public final class ReceivedFileService {
    private static final int KEPT = 2;
    private static final String FORBIDDEN = "[<>:\"|?*\\\\/\\p{Cntrl}]";
    private final Path folder;

    public ReceivedFileService(Path folder) {
        this.folder = folder.resolve("received");
    }

    /// Makes an empty folder for one copy, and removes all but the newest few before it.
    public Path begin() throws IOException {
        Files.createDirectories(folder);
        try (Stream<Path> found = Files.list(folder)) {
            List<Path> older = found.sorted(Comparator.comparing(Path::getFileName).reversed()).skip(KEPT - 1L).toList();
            for (Path copy : older) delete(copy);
        }
        // Names sort by age because the clock has a fixed number of digits.
        return Files.createTempDirectory(folder, System.currentTimeMillis() + "-");
    }

    /// Turns a sender's relative path into one inside the copy's folder. Each part is cleaned, so
    /// a path can never climb out, and a name Windows forbids still arrives.
    public static Path place(Path copy, String relative) throws IOException {
        Path target = copy;
        for (String part : relative.split("/")) {
            String name = part.replaceAll(FORBIDDEN, "_").replaceAll("[. ]+$", "");
            if (name.isEmpty()) throw new IOException("A file arrived with no usable name");
            target = target.resolve(name);
        }
        return target;
    }

    public static void delete(Path tree) throws IOException {
        Files.walkFileTree(tree, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException error) throws IOException {
                Files.delete(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
