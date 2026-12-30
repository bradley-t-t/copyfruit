package services.relays;

import services.network.TLSService;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/// One WebSocket connection to the relay, as RFC 6455 describes it. Written by hand because Java's
/// own is missing on Android. A thread pings to keep the way open and to notice when it is gone.
final class MessageService implements AutoCloseable {
    private static final String KEY_SUFFIX = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int TEXT = 1;
    private static final int BINARY = 2;
    private static final int CLOSE = 8;
    private static final int PING = 9;
    private static final int PONG = 10;
    private static final int LAST_FRAME = 0x80;
    private static final int MASKED = 0x80;
    private static final int MAX_BYTES = 256 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Socket socket;
    private final DataInputStream input;
    private final OutputStream output;
    private final Thread pulse;

    /// The text is null when the message holds bytes.
    record Message(String text, byte[] data) {
    }

    /// The relay answered, but would not open the connection.
    static final class RefusedException extends IOException {
        private final int status;

        private RefusedException(int status) {
            super("The relay refused with " + status);
            this.status = status;
        }

        int status() {
            return status;
        }
    }

    /// The timeout and the time between pings are in milliseconds.
    MessageService(URI server, String path, int timeout, int interval) throws IOException {
        socket = TLSService.connect(server, timeout);
        try {
            byte[] nonce = new byte[16];
            RANDOM.nextBytes(nonce);
            String key = Base64.getEncoder().encodeToString(nonce);
            output = socket.getOutputStream();
            output.write(("GET " + path + " HTTP/1.1\r\nHost: " + server.getRawAuthority()
                    + "\r\nUser-Agent: Copyfruit\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: "
                    + key + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            output.flush();
            checkAnswer(TLSService.readHead(socket), key);
            // Two pings may get lost before the connection counts as gone.
            socket.setSoTimeout(interval * 5 / 2);
            input = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 64 * 1024));
        } catch (IOException | RuntimeException e) {
            socket.close();
            throw e;
        }
        pulse = new Thread(() -> beat(interval), "relay ping");
        pulse.setDaemon(true);
        pulse.start();
    }

    private static void checkAnswer(String answer, String key) throws IOException {
        String[] lines = answer.split("\r\n");
        String[] first = lines[0].split(" ");
        if (first.length < 2 || !first[1].matches("[0-9]{3}")) throw new IOException("The relay gave no proper answer");
        if (!first[1].equals("101")) throw new RefusedException(Integer.parseInt(first[1]));
        String expected;
        try {
            expected = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + KEY_SUFFIX).getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
        boolean isRight = Arrays.stream(lines).anyMatch(line -> line.regionMatches(true, 0, "Sec-WebSocket-Accept:", 0, 21)
                && line.substring(21).strip().equals(expected));
        if (!isRight) throw new IOException("Something on the way to the relay does not let the connection through");
    }

    void send(String text) throws IOException {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        write(TEXT, data, 0, data.length);
    }

    void send(byte[] data, int offset, int length) throws IOException {
        write(BINARY, data, offset, length);
    }

    /// Waits for the next message. Throws IOException when the relay closes the connection or falls silent.
    Message receive() throws IOException {
        int kind = 0;
        byte[] whole = new byte[0];
        while (true) {
            int first = input.read();
            if (first < 0) throw new EOFException("The relay closed the connection");
            byte[] part = readFrame();
            int code = first & 15;
            if (code == PING) {
                write(PONG, part, 0, part.length);
            } else if (code == CLOSE) {
                String reason = part.length > 2 ? new String(part, 2, part.length - 2, StandardCharsets.UTF_8) : "";
                throw new EOFException(reason.isEmpty() ? "The relay closed the connection" : reason);
            } else if (code != PONG) {
                if (code != 0) kind = code;
                if (whole.length + part.length > MAX_BYTES) throw new IOException("The relay sent too much");
                whole = whole.length == 0 ? part : ByteBuffer.allocate(whole.length + part.length).put(whole).put(part).array();
                if ((first & LAST_FRAME) != 0) return kind == TEXT ? new Message(new String(whole, StandardCharsets.UTF_8), null) : new Message(null, whole);
            }
        }
    }

    private byte[] readFrame() throws IOException {
        long length = input.readUnsignedByte();
        if (length == 126) length = input.readUnsignedShort();
        else if (length == 127) length = input.readLong();
        if (length < 0 || length > MAX_BYTES) throw new IOException("The relay sent too much");
        byte[] data = new byte[(int) length];
        input.readFully(data);
        return data;
    }

    /// The mask hides nothing. It is there because proxies may trip over bytes that look like their own.
    private void write(int kind, byte[] data, int offset, int length) throws IOException {
        byte[] mask = new byte[4];
        RANDOM.nextBytes(mask);
        ByteBuffer frame = ByteBuffer.allocate(14 + length).put((byte) (LAST_FRAME | kind));
        if (length < 126) frame.put((byte) (MASKED | length));
        else if (length <= 0xFFFF) frame.put((byte) (MASKED | 126)).putShort((short) length);
        else frame.put((byte) (MASKED | 127)).putLong(length);
        frame.put(mask);
        for (int i = 0; i < length; i++) frame.put((byte) (data[offset + i] ^ mask[i & 3]));
        synchronized (output) {
            output.write(frame.array(), 0, frame.position());
            output.flush();
        }
    }

    private void beat(int interval) {
        try {
            while (true) {
                Thread.sleep(interval);
                write(PING, new byte[0], 0, 0);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            close();
        }
    }

    @Override
    public void close() {
        pulse.interrupt();
        try {
            socket.close();
        } catch (IOException e) {
            // It was already gone.
        }
    }
}
