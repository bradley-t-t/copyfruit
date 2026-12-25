package services.pairings;

import constants.transport.TransportConstants;
import models.pairings.Pairing;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Properties;

/// Keeps the pairing in a file only the signed-in user can read.
public final class PairingService {
    private final Path file;

    public PairingService(Path folder) {
        this.file = folder.resolve("pairing.properties");
    }

    public Optional<Pairing> load() throws IOException {
        if (!Files.exists(file)) return Optional.empty();
        Properties saved = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            saved.load(reader);
        }
        Pairing pairing = new Pairing(saved.getProperty("host"), Integer.parseInt(saved.getProperty("port")),
                HexFormat.of().parseHex(saved.getProperty("secret")), null);
        String proxy = saved.getProperty("proxy");
        return Optional.of(proxy == null ? pairing : pairing.withProxy(proxy));
    }

    /// The PC's own pairing, made on first use, with the address the PC has now. At sign-in the
    /// network may not be up yet, and a Mac finds the PC without the address.
    public Pairing loadOrCreate() throws IOException {
        Optional<Pairing> saved = load();
        String address;
        try {
            address = localAddress();
        } catch (IOException e) {
            address = InetAddress.getLoopbackAddress().getHostAddress();
        }
        if (saved.isPresent()) return saved.get().withHost(address);
        Pairing made = Pairing.create(address, TransportConstants.DEFAULT_PORT);
        save(made);
        return made;
    }

    public void save(Pairing pairing) throws IOException {
        Properties saved = new Properties();
        saved.setProperty("host", pairing.host());
        saved.setProperty("port", Integer.toString(pairing.port()));
        saved.setProperty("secret", HexFormat.of().formatHex(pairing.secret()));
        if (pairing.proxy() != null) {
            saved.setProperty("proxy", pairing.proxy().getHostString() + ":" + pairing.proxy().getPort());
        }
        Files.deleteIfExists(file);
        if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        }
        try (Writer writer = Files.newBufferedWriter(file)) {
            saved.store(writer, null);
        }
    }

    /// The address other devices on the network reach this computer at.
    public static String localAddress() throws IOException {
        // Connecting a datagram socket sends nothing; it only makes the system choose a route.
        try (DatagramSocket probe = new DatagramSocket()) {
            probe.connect(new InetSocketAddress(InetAddress.getByName("192.0.2.1"), 9));
            return probe.getLocalAddress().getHostAddress();
        }
    }
}
