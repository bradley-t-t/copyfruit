package services.transport;

import constants.transport.TransportConstants;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;

/// One encrypted connection. Each connection makes fresh X25519 keys and mixes in the paired
/// secret, so only a paired device can read or write, and an old recording stays unreadable even
/// if the secret leaks later.
public final class ChannelService implements AutoCloseable {
    private static final byte[] MAGIC = "COPYFRUIT3".getBytes(StandardCharsets.US_ASCII);
    private static final int FAMILY_BYTES = MAGIC.length - 1;
    /// The name both Java and Android 13 know X25519 by.
    private static final String KEY_KIND = "XDH";
    private static final String KEY_HASH = "HmacSHA256";
    private static final int PUBLIC_KEY_BYTES = 44;
    private static final int RECORD_BYTES = 64 * 1024;
    private static final int TAG_BYTES = 16;
    private final Socket socket;
    private final DataInputStream input;
    private final DataOutputStream output;

    private ChannelService(Socket socket, byte[] secret, boolean isHub) throws IOException, GeneralSecurityException {
        this.socket = socket;
        socket.setTcpNoDelay(true);
        socket.setSoTimeout(TransportConstants.CONNECT_TIMEOUT);
        DataInputStream rawInput = new DataInputStream(new BufferedInputStream(socket.getInputStream(), RECORD_BYTES));
        DataOutputStream rawOutput = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), RECORD_BYTES));

        KeyPair own = KeyPairGenerator.getInstance(KEY_KIND).generateKeyPair();
        byte[] ownKey = own.getPublic().getEncoded();
        rawOutput.write(MAGIC);
        rawOutput.write(ownKey);
        rawOutput.flush();
        byte[] magic = rawInput.readNBytes(MAGIC.length);
        if (!Arrays.equals(magic, MAGIC)) {
            boolean isFamily = magic.length == MAGIC.length && Arrays.equals(magic, 0, FAMILY_BYTES, MAGIC, 0, FAMILY_BYTES);
            throw isFamily ? new VersionException() : new IOException("Not a Copyfruit device");
        }
        byte[] otherKey = rawInput.readNBytes(PUBLIC_KEY_BYTES);
        PublicKey other = KeyFactory.getInstance(KEY_KIND).generatePublic(new X509EncodedKeySpec(otherKey));
        KeyAgreement agreement = KeyAgreement.getInstance(KEY_KIND);
        agreement.init(own.getPrivate());
        agreement.doPhase(other, true);
        byte[] shared = agreement.generateSecret();

        byte[] context = ByteBuffer.allocate(PUBLIC_KEY_BYTES * 2)
                .put(isHub ? ownKey : otherKey).put(isHub ? otherKey : ownKey).array();
        SecretKey fromHub = derive(shared, secret, "hub", context);
        SecretKey fromLink = derive(shared, secret, "link", context);
        output = new DataOutputStream(new BufferedOutputStream(
                new SealedOutput(rawOutput, isHub ? fromHub : fromLink), RECORD_BYTES));
        input = new DataInputStream(new BufferedInputStream(
                new SealedInput(rawInput, isHub ? fromLink : fromHub), RECORD_BYTES));
        prove();
        socket.setSoTimeout(TransportConstants.SILENCE_LIMIT);
    }

    /// The other device runs a Copyfruit that speaks another version of this connection.
    public static final class VersionException extends IOException {
        private VersionException() {
            super("The other device has another version of Copyfruit");
        }
    }

    /// Throws IOException when the other end is not paired with this one.
    public static ChannelService open(Socket socket, byte[] secret, boolean isHub) throws IOException {
        try {
            return new ChannelService(socket, secret, isHub);
        } catch (GeneralSecurityException e) {
            throw new IOException("The connection could not be secured", e);
        }
    }

    public DataInputStream input() {
        return input;
    }

    public DataOutputStream output() {
        return output;
    }

    /// Gives the connection up after this many milliseconds with nothing heard.
    public void limitSilence(int milliseconds) throws IOException {
        socket.setSoTimeout(milliseconds);
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }

    /// Both ends send one sealed word, which only opens when both hold the same secret.
    private void prove() throws IOException {
        output.writeUTF("ready");
        output.flush();
        if (!input.readUTF().equals("ready")) throw new IOException("The other device is not paired with this one");
    }

    private static SecretKey derive(byte[] shared, byte[] secret, String role, byte[] context) throws GeneralSecurityException {
        byte[] label = role.getBytes(StandardCharsets.US_ASCII);
        byte[] info = ByteBuffer.allocate(label.length + context.length).put(label).put(context).array();
        // HKDF by hand, because Android has no ready one. One round gives the 32 bytes needed.
        byte[] extracted = hash(secret, shared);
        return new SecretKeySpec(hash(extracted, ByteBuffer.allocate(info.length + 1).put(info).put((byte) 1).array()), "AES");
    }

    private static byte[] hash(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance(KEY_HASH);
        mac.init(new SecretKeySpec(key, KEY_HASH));
        return mac.doFinal(data);
    }

    /// The record number is the nonce, so a dropped, repeated or reordered record fails to open.
    private static Cipher cipher(int mode, SecretKey key, long record) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BYTES * 8, ByteBuffer.allocate(12).putInt(0).putLong(record).array()));
        return cipher;
    }

    private static final class SealedOutput extends OutputStream {
        private final DataOutputStream target;
        private final SecretKey key;
        private long record;

        SealedOutput(DataOutputStream target, SecretKey key) {
            this.target = target;
            this.key = key;
        }

        @Override
        public void write(int value) throws IOException {
            write(new byte[]{(byte) value}, 0, 1);
        }

        @Override
        public void write(byte[] data, int offset, int length) throws IOException {
            try {
                for (int sent = 0; sent < length; ) {
                    int part = Math.min(RECORD_BYTES, length - sent);
                    byte[] sealed = cipher(Cipher.ENCRYPT_MODE, key, record++).doFinal(data, offset + sent, part);
                    target.writeInt(sealed.length);
                    target.write(sealed);
                    sent += part;
                }
            } catch (GeneralSecurityException e) {
                throw new IOException("Cannot encrypt", e);
            }
        }

        @Override
        public void flush() throws IOException {
            target.flush();
        }
    }

    private static final class SealedInput extends InputStream {
        private final DataInputStream source;
        private final SecretKey key;
        private byte[] opened = new byte[0];
        private int position;
        private long record;

        SealedInput(DataInputStream source, SecretKey key) {
            this.source = source;
            this.key = key;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            if (length == 0) return 0;
            if (position == opened.length) next();
            int part = Math.min(length, opened.length - position);
            System.arraycopy(opened, position, target, offset, part);
            position += part;
            return part;
        }

        /// Without this, a buffered reader would wait for a second record it does not need.
        @Override
        public int available() {
            return opened.length - position;
        }

        private void next() throws IOException {
            int length = source.readInt();
            if (length <= TAG_BYTES || length > RECORD_BYTES + TAG_BYTES) throw new IOException("Damaged record");
            byte[] sealed = source.readNBytes(length);
            if (sealed.length < length) throw new EOFException();
            try {
                opened = cipher(Cipher.DECRYPT_MODE, key, record++).doFinal(sealed);
                position = 0;
            } catch (GeneralSecurityException e) {
                throw new IOException("The other device is not paired with this one", e);
            }
        }
    }
}
