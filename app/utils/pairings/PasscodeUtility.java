package utils.pairings;

import java.io.IOException;
import java.math.BigInteger;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;

/// Turns a short code typed on both computers into a strong secret, following CPace. Each run lets
/// the other end test one guess and gives a listener nothing to try codes against later, so eight
/// digits are enough as long as the caller limits how many runs one code allows.
public final class PasscodeUtility {
    /// The 3072-bit group from RFC 3526. Half of one less than it is also prime.
    private static final BigInteger PRIME = new BigInteger("""
            FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DD
            EF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED
            EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F
            83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B
            E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA0510
            15728E5A8AAAC42DAD33170D04507A33A85521ABDF1CBA64ECFB850458DBEF0A8AEA71575D060C7DB3970F85A6E1E4C7
            ABF5AE8CDB0933D71E8C94E04A25619DCEE3D2261AD2EE6BF12FFA06D98A0864D87602733EC86A64521F2B18177B200C
            BBE117577A615D6C770988C0BAD946E208E24FA074E5AB3143DB5BFCE0FD108E4B82D120A93AD2CAFFFFFFFFFFFFFFFF
            """.replaceAll("\\s", ""), 16);
    private static final int NUMBER_BYTES = 384;
    private static final int NONCE_BYTES = 16;
    private static final int EXPONENT_BITS = 512;
    private static final int DIGITS = 8;
    /// These come first and only say where the devices meet when they are on different networks. They
    /// are known to the relay, so they add nothing to the secret.
    private static final int ROOM_DIGITS = 4;
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasscodeUtility() {
    }

    public static String create() {
        return String.format(Locale.ROOT, "%08d", RANDOM.nextInt(100_000_000));
    }

    public static String createRoom() {
        return String.format(Locale.ROOT, "%04d", RANDOM.nextInt(10_000));
    }

    /// The code in groups of four, which are easier to read across a room.
    public static String spaced(String code) {
        return code.replaceAll("(.{4})(?!$)", "$1 ");
    }

    /// Returns the digits of what was typed, or null when there are not as many as a code has.
    public static String parse(String typed) {
        String digits = typed.replaceAll("[\\s-]", "");
        return digits.matches("([0-9]{" + ROOM_DIGITS + "})?[0-9]{" + DIGITS + "}") ? digits : null;
    }

    /// The part of a whole code that both devices prove to each other.
    public static String secret(String digits) {
        return digits.substring(digits.length() - DIGITS);
    }

    /// The part of a whole code that says where the devices meet, or an empty string when it has none.
    public static String room(String digits) {
        return digits.substring(0, digits.length() - DIGITS);
    }

    /// Runs the exchange over a new connection. Both ends get the same secret only when both hold
    /// the same code, and neither knows whether they do until the secret is used.
    public static byte[] agree(Socket socket, String code, boolean isHub) throws IOException {
        byte[] ownNonce = new byte[NONCE_BYTES];
        RANDOM.nextBytes(ownNonce);
        byte[] otherNonce = swap(socket, ownNonce);
        byte[] session = joined(isHub ? ownNonce : otherNonce, isHub ? otherNonce : ownNonce);

        BigInteger exponent = new BigInteger(EXPONENT_BITS, RANDOM).setBit(EXPONENT_BITS - 1);
        byte[] own = bytes(base(code, session).modPow(exponent, PRIME));
        byte[] other = swap(socket, own);
        BigInteger received = new BigInteger(1, other);
        // Zero, one and one less than the prime would make the secret the same for every code.
        if (received.compareTo(BigInteger.ONE) <= 0 || received.compareTo(PRIME.subtract(BigInteger.ONE)) >= 0) {
            throw new IOException("The other computer sent a bad number");
        }
        byte[] shared = bytes(received.modPow(exponent, PRIME));
        return hash("secret", session, isHub ? own : other, isHub ? other : own, shared);
    }

    /// Hashes the code to a number and squares it, which puts it in the group's large prime part.
    private static BigInteger base(String code, byte[] session) {
        ByteBuffer wide = ByteBuffer.allocate(NUMBER_BYTES + 32);
        for (byte block = 0; wide.hasRemaining(); block++) {
            wide.put(hash("base", session, code.getBytes(StandardCharsets.US_ASCII), new byte[]{block}));
        }
        return new BigInteger(1, wide.array()).mod(PRIME).modPow(BigInteger.TWO, PRIME);
    }

    private static byte[] swap(Socket socket, byte[] own) throws IOException {
        socket.getOutputStream().write(own);
        socket.getOutputStream().flush();
        byte[] other = socket.getInputStream().readNBytes(own.length);
        if (other.length < own.length) throw new IOException("The other computer stopped");
        return other;
    }

    private static byte[] bytes(BigInteger number) {
        byte[] raw = number.toByteArray();
        byte[] fixed = new byte[NUMBER_BYTES];
        int length = Math.min(raw.length, NUMBER_BYTES);
        System.arraycopy(raw, raw.length - length, fixed, NUMBER_BYTES - length, length);
        return fixed;
    }

    private static byte[] joined(byte[] first, byte[] second) {
        byte[] both = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, both, first.length, second.length);
        return both;
    }

    private static byte[] hash(String use, byte[]... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(("Copyfruit pairing " + use).getBytes(StandardCharsets.US_ASCII));
            for (byte[] part : parts) {
                digest.update(ByteBuffer.allocate(4).putInt(part.length).array());
                digest.update(part);
            }
            return digest.digest();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
