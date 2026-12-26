package services.network;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/// Finds a device on the local network, so nobody has to know its address. The one that looks asks
/// every network it is on, and the other answers. A question and its answer are both signed with a
/// key, so a hub answers only its own devices. During setup nothing is shared yet and the key is public.
public final class DiscoveryService {
    public static final byte[] SETUP_KEY = "Copyfruit setup".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] QUESTION = "COPYFRUIT?".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ANSWER = "COPYFRUIT!".getBytes(StandardCharsets.US_ASCII);
    private static final int NONCE_BYTES = 16;
    private static final int SEAL_BYTES = 32;
    private static final int MAX_BYTES = 512;
    private static final int ROUNDS = 3;
    private static final int ROUND_TIME = 500;

    private DiscoveryService() {
    }

    /// A device that answered.
    public record Found(String address, String name) {
    }

    /// Answers until the socket is closed.
    public static void answer(DatagramSocket socket, byte[] key, String name) throws IOException {
        byte[] label = name.getBytes(StandardCharsets.UTF_8);
        while (!socket.isClosed()) {
            DatagramPacket packet = new DatagramPacket(new byte[MAX_BYTES], MAX_BYTES);
            socket.receive(packet);
            byte[] asked = open(packet, QUESTION, key);
            if (asked == null || asked.length != NONCE_BYTES) continue;
            byte[] reply = seal(ANSWER, key, ByteBuffer.allocate(NONCE_BYTES + label.length).put(asked).put(label).array());
            try {
                socket.send(new DatagramPacket(reply, reply.length, packet.getSocketAddress()));
            } catch (IOException e) {
                // One device that cannot be reached must not stop answers to the others.
                if (socket.isClosed()) return;
            }
        }
    }

    /// Returns every device that answers within a second and a half, or as soon as one does when only
    /// one is wanted. Throws IOException when no network lets the question out, which on a Mac
    /// usually means the Local Network permission is off.
    public static List<Found> find(int port, byte[] key, boolean isOneEnough) throws IOException {
        byte[] nonce = new byte[NONCE_BYTES];
        new SecureRandom().nextBytes(nonce);
        byte[] question = seal(QUESTION, key, nonce);
        Map<String, Found> found = new LinkedHashMap<>();
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            for (int round = 0; round < ROUNDS; round++) {
                ask(socket, question, port);
                long end = System.nanoTime() + ROUND_TIME * 1_000_000L;
                for (long left = ROUND_TIME; left > 0; left = (end - System.nanoTime()) / 1_000_000) {
                    socket.setSoTimeout((int) left);
                    DatagramPacket packet = new DatagramPacket(new byte[MAX_BYTES], MAX_BYTES);
                    try {
                        socket.receive(packet);
                    } catch (SocketTimeoutException e) {
                        break;
                    }
                    byte[] answer = open(packet, ANSWER, key);
                    if (answer == null || answer.length < NONCE_BYTES || !Arrays.equals(answer, 0, NONCE_BYTES, nonce, 0, NONCE_BYTES)) continue;
                    String address = packet.getAddress().getHostAddress();
                    String name = new String(answer, NONCE_BYTES, answer.length - NONCE_BYTES, StandardCharsets.UTF_8);
                    found.putIfAbsent(address, new Found(address, name));
                    if (isOneEnough) return List.copyOf(found.values());
                }
            }
        }
        return List.copyOf(found.values());
    }

    private static void ask(DatagramSocket socket, byte[] question, int port) throws IOException {
        IOException problem = new IOException("This computer is not on a network");
        boolean isSent = false;
        for (InetAddress network : networks()) {
            try {
                socket.send(new DatagramPacket(question, question.length, new InetSocketAddress(network, port)));
                isSent = true;
            } catch (IOException e) {
                problem = e;
            }
        }
        if (!isSent) throw problem;
    }

    private static List<InetAddress> networks() throws IOException {
        List<InetAddress> networks = new ArrayList<>();
        for (NetworkInterface adapter : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!adapter.isUp() || adapter.isLoopback()) continue;
            for (InterfaceAddress address : adapter.getInterfaceAddresses()) {
                if (address.getBroadcast() != null) networks.add(address.getBroadcast());
            }
        }
        return networks;
    }

    private static byte[] seal(byte[] kind, byte[] key, byte[] body) {
        return ByteBuffer.allocate(kind.length + SEAL_BYTES + body.length).put(kind).put(sign(kind, key, body)).put(body).array();
    }

    /// Returns the body, or null when the packet is of another kind or signed with another key.
    private static byte[] open(DatagramPacket packet, byte[] kind, byte[] key) {
        byte[] data = Arrays.copyOf(packet.getData(), packet.getLength());
        int start = kind.length + SEAL_BYTES;
        if (data.length < start || !Arrays.equals(data, 0, kind.length, kind, 0, kind.length)) return null;
        byte[] body = Arrays.copyOfRange(data, start, data.length);
        return MessageDigest.isEqual(Arrays.copyOfRange(data, kind.length, start), sign(kind, key, body)) ? body : null;
    }

    private static byte[] sign(byte[] kind, byte[] key, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update(kind);
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
