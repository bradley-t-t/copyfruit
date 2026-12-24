package models.pairings;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.Arrays;

/// What a Mac needs to join a PC: where the PC listens, the secret both sides share, and the SOCKS
/// proxy to go through, or null for none.
public record PairingModel(String host, int port, byte[] secret, InetSocketAddress proxy) {
    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTVWXYZ0123456789";
    private static final int SECRET_BYTES = 16;
    private static final int CODE_BYTES = 4 + 2 + SECRET_BYTES;

    public static PairingModel create(String host, int port) {
        byte[] secret = new byte[SECRET_BYTES];
        new SecureRandom().nextBytes(secret);
        return new PairingModel(host, port, secret, null);
    }

    public PairingModel withHost(String other) {
        return new PairingModel(other, port, secret, proxy);
    }

    /// Takes the proxy as host:port.
    public PairingModel withProxy(String address) {
        int colon = address.lastIndexOf(':');
        if (colon < 1) throw new IllegalArgumentException("Give the proxy as host:port");
        return new PairingModel(host, port, secret,
                new InetSocketAddress(address.substring(0, colon), Integer.parseInt(address.substring(colon + 1))));
    }

    /// The code a person types on the Mac. It holds the shared secret.
    public String code() {
        try {
            byte[] address = InetAddress.getByName(host).getAddress();
            if (address.length != 4) throw new IllegalStateException("The PC needs an IPv4 address to make a code");
            byte[] packed = ByteBuffer.allocate(CODE_BYTES).put(address).putShort((short) port).put(secret).array();
            return encode(packed).replaceAll("(.{6})(?!$)", "$1-");
        } catch (UnknownHostException e) {
            throw new IllegalStateException("Cannot find this PC's address", e);
        }
    }

    /// Throws IllegalArgumentException when the code was mistyped or cut short.
    public static PairingModel fromCode(String code) {
        byte[] packed = decode(code.toUpperCase().replaceAll("[\\s-]", ""));
        ByteBuffer buffer = ByteBuffer.wrap(packed);
        byte[] address = new byte[4];
        buffer.get(address);
        int port = Short.toUnsignedInt(buffer.getShort());
        String host = (address[0] & 255) + "." + (address[1] & 255) + "." + (address[2] & 255) + "." + (address[3] & 255);
        return new PairingModel(host, port, Arrays.copyOfRange(packed, 6, CODE_BYTES), null);
    }

    private static String encode(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        int held = 0;
        int bits = 0;
        for (byte b : bytes) {
            held = (held << 8) | (b & 255);
            bits += 8;
            while (bits >= 5) {
                bits -= 5;
                out.append(ALPHABET.charAt((held >> bits) & 31));
            }
            held &= (1 << bits) - 1;
        }
        if (bits > 0) out.append(ALPHABET.charAt((held << (5 - bits)) & 31));
        return out.toString();
    }

    private static byte[] decode(String text) {
        if (text.length() != (CODE_BYTES * 8 + 4) / 5) throw new IllegalArgumentException("That code is not complete");
        ByteBuffer out = ByteBuffer.allocate(CODE_BYTES);
        int held = 0;
        int bits = 0;
        for (char c : text.toCharArray()) {
            int value = ALPHABET.indexOf(c);
            if (value < 0) throw new IllegalArgumentException("That code has a character no code uses: " + c);
            held = (held << 5) | value;
            bits += 5;
            if (bits >= 8 && out.hasRemaining()) {
                bits -= 8;
                out.put((byte) (held >> bits));
                held &= (1 << bits) - 1;
            }
        }
        return out.array();
    }
}
