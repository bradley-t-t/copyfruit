package utils.clips;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/// The two ways Linux programs write down a list of copied files.
public final class FileListUtility {
    private FileListUtility() {
    }

    /// Returns the files on this computer that a text/uri-list names, and leaves out web addresses.
    public static List<Path> parse(String list) {
        List<Path> files = new ArrayList<>();
        if (list == null) return files;
        for (String line : list.split("\\R")) {
            if (!line.startsWith("file:")) continue;
            try {
                // Some programs put the computer's own name in the address.
                Path file = Path.of(new URI("file", null, URI.create(line.strip()).getPath(), null));
                if (Files.exists(file)) files.add(file);
            } catch (IllegalArgumentException | URISyntaxException e) {
                // An address that names no file is not one to carry.
            }
        }
        return files;
    }

    public static String format(List<Path> files) {
        return files.stream().map(file -> address(file) + "\r\n").collect(Collectors.joining());
    }

    /// The list GNOME's file manager reads, which first says whether to copy or to move.
    public static String toCopy(List<Path> files) {
        return "copy\n" + files.stream().map(FileListUtility::address).collect(Collectors.joining("\n"));
    }

    /// Java ends a folder's address with a slash, and file managers then find no name in it.
    private static String address(Path file) {
        String address = "file://" + file.toUri().getRawPath();
        return address.endsWith("/") ? address.substring(0, address.length() - 1) : address;
    }
}
