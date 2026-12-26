package services.pairings;

import constants.transport.TransportConstants;
import models.pairings.Hello;
import models.pairings.Pairing;
import models.platforms.Platform;
import utils.encodings.HexUtility;

import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Optional;
import java.util.Properties;

/// Keeps the pairing and this device's own id in files only the signed-in user can read.
public final class PairingService {
    private final Path file;
    private final Path device;

    public PairingService(Path folder) {
        this.device = folder.resolve("device");
        this.file = folder.resolve("pairing.properties");
    }

    public Optional<Pairing> load() throws IOException {
        if (!Files.exists(file)) return Optional.empty();
        Properties saved = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            saved.load(reader);
        }
        // A file that does not say comes from a Windows PC paired with a Mac, where the PC is the hub.
        Pairing pairing = new Pairing(saved.getProperty("host"), Integer.parseInt(saved.getProperty("port")),
                HexUtility.read(saved.getProperty("secret")), null,
                Boolean.parseBoolean(saved.getProperty("hub", Boolean.toString(Platform.current() == Platform.WINDOWS))));
        String proxy = saved.getProperty("proxy");
        return Optional.of(proxy == null ? pairing : pairing.withProxy(proxy));
    }

    /// The pairing saved here, or that of a new hub. A hub's comes with the address it has now. At
    /// sign-in the network may not be up yet, and other devices find the hub without the address.
    public Pairing loadOrCreate() throws IOException {
        Optional<Pairing> saved = load();
        if (saved.isPresent() && !saved.get().isHub()) return saved.get();
        if (saved.isPresent()) return saved.get().withHost(currentAddress());
        return createHub();
    }

    /// Makes this computer the hub of a new group, and forgets the group it was in.
    public Pairing createHub() throws IOException {
        Pairing made = Pairing.create(currentAddress(), TransportConstants.DEFAULT_PORT);
        save(made);
        return made;
    }

    /// What this device tells the hub about itself.
    public Hello hello(String name) throws IOException {
        if (!Files.exists(device)) {
            byte[] made = new byte[Hello.ID_BYTES];
            new SecureRandom().nextBytes(made);
            write(device, HexUtility.write(made));
        }
        return new Hello(HexUtility.read(new String(Files.readAllBytes(device), StandardCharsets.UTF_8).strip()), Platform.current(), name, TransportConstants.SILENCE_LIMIT);
    }

    public void save(Pairing pairing) throws IOException {
        Properties saved = new Properties();
        saved.setProperty("host", pairing.host());
        saved.setProperty("port", Integer.toString(pairing.port()));
        saved.setProperty("hub", Boolean.toString(pairing.isHub()));
        saved.setProperty("secret", HexUtility.write(pairing.secret()));
        if (pairing.proxy() != null) {
            saved.setProperty("proxy", pairing.proxy().getHostString() + ":" + pairing.proxy().getPort());
        }
        StringWriter text = new StringWriter();
        saved.store(text, null);
        write(file, text.toString());
    }

    private static void write(Path target, String text) throws IOException {
        Files.deleteIfExists(target);
        if (target.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.createFile(target, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        }
        Files.write(target, text.getBytes(StandardCharsets.UTF_8));
    }

    private static String currentAddress() {
        try {
            return localAddress();
        } catch (IOException e) {
            return InetAddress.getLoopbackAddress().getHostAddress();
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
