package services.clipboards;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/// A connection to an X server on this computer, which on a Wayland desktop is its Xwayland. Speaks
/// the X11 protocol itself, because the X library ends the whole program when a connection drops.
final class X11ConnectionService {
    private static final int PACKET = 32;
    private static final int ERROR = 0;
    private static final int REPLY = 1;
    private static final int REPLY_TIME = 5;
    private static final String COOKIE = "MIT-MAGIC-COOKIE-1";
    private final SocketChannel channel;
    private final Map<Integer, CompletableFuture<ByteBuffer>> waiting = new ConcurrentHashMap<>();
    private final Map<String, Integer> atoms = new ConcurrentHashMap<>();
    private final Map<Integer, String> names = new ConcurrentHashMap<>();
    private final int root;
    private final int firstId;
    private int sequence;

    /// Takes a display as programs find it in DISPLAY, such as :0.
    X11ConnectionService(String display) throws IOException {
        String number = display.substring(display.lastIndexOf(':') + 1).replaceAll("\\..*", "");
        String host = display.substring(0, Math.max(0, display.lastIndexOf(':')));
        if (!host.isEmpty() && !host.equals("unix")) throw new IOException("The display is on another computer");
        channel = SocketChannel.open(UnixDomainSocketAddress.of("/tmp/.X11-unix/X" + number));
        try {
            ByteBuffer setup = greet(cookie(number));
            firstId = setup.getInt(4);
            int vendor = padded(Short.toUnsignedInt(setup.getShort(16)));
            int formats = Byte.toUnsignedInt(setup.get(21)) * 8;
            root = setup.getInt(32 + vendor + formats);
        } catch (IOException | RuntimeException e) {
            channel.close();
            throw e;
        }
    }

    int root() {
        return root;
    }

    /// The first of the ids this program may give its own windows.
    int firstId() {
        return firstId;
    }

    /// Hands every event to the consumer on a thread of its own, and runs onEnd when the server goes.
    void start(Consumer<ByteBuffer> onEvent, Runnable onEnd) {
        Thread reader = new Thread(() -> {
            try {
                while (true) receive(onEvent);
            } catch (IOException e) {
                close();
                waiting.values().forEach(reply -> reply.completeExceptionally(e));
                onEnd.run();
            }
        }, "x11");
        reader.setDaemon(true);
        reader.start();
    }

    void close() {
        try {
            channel.close();
        } catch (IOException e) {
            // It was already gone.
        }
    }

    /// Starts a request. Its length is filled in when it is sent.
    static ByteBuffer request(int code, int detail, int bytes) {
        return ByteBuffer.allocate(padded(bytes)).order(ByteOrder.LITTLE_ENDIAN).put((byte) code).put((byte) detail).putShort((short) 0);
    }

    synchronized int send(ByteBuffer request) {
        request.putShort(2, (short) (request.capacity() / 4)).rewind();
        try {
            while (request.hasRemaining()) channel.write(request);
        } catch (IOException e) {
            throw new IllegalStateException("The desktop has gone away", e);
        }
        sequence = (sequence + 1) & 0xFFFF;
        return sequence;
    }

    /// Sends a request and returns its reply. Never call it from the thread that hands out events.
    ByteBuffer ask(ByteBuffer request) {
        CompletableFuture<ByteBuffer> reply = new CompletableFuture<>();
        int number;
        synchronized (this) {
            // Registered before it is sent, because the reply can come back at once.
            number = (sequence + 1) & 0xFFFF;
            waiting.put(number, reply);
            send(request);
        }
        try {
            return reply.get(REPLY_TIME, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("The desktop did not answer", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } finally {
            waiting.remove(number);
        }
    }

    int atom(String name) {
        Integer known = atoms.get(name);
        if (known != null) return known;
        byte[] bytes = name.getBytes(StandardCharsets.ISO_8859_1);
        int atom = ask(request(16, 0, 8 + bytes.length).putShort((short) bytes.length).putShort((short) 0).put(bytes)).getInt(8);
        atoms.put(name, atom);
        names.put(atom, name);
        return atom;
    }

    String name(int atom) {
        String known = names.get(atom);
        if (known != null) return known;
        ByteBuffer reply = ask(request(17, 0, 8).putInt(atom));
        byte[] bytes = new byte[Short.toUnsignedInt(reply.getShort(8))];
        reply.get(PACKET, bytes);
        String name = new String(bytes, StandardCharsets.ISO_8859_1);
        atoms.put(name, atom);
        names.put(atom, name);
        return name;
    }

    private void receive(Consumer<ByteBuffer> onEvent) throws IOException {
        ByteBuffer head = read(PACKET);
        int kind = head.get(0) & 0x7F;
        if (kind != ERROR && kind != REPLY) {
            onEvent.accept(head);
            return;
        }
        ByteBuffer whole = head;
        if (kind == REPLY && head.getInt(4) > 0) {
            ByteBuffer rest = read(head.getInt(4) * 4);
            whole = ByteBuffer.allocate(PACKET + rest.capacity()).order(ByteOrder.LITTLE_ENDIAN).put(head).put(rest).rewind();
        }
        CompletableFuture<ByteBuffer> reply = waiting.get(Short.toUnsignedInt(head.getShort(2)));
        // An error nobody waits for is about a window that closed in the meantime.
        if (reply == null) return;
        if (kind == REPLY) reply.complete(whole);
        else reply.completeExceptionally(new IOException("X11 error " + head.get(1)));
    }

    private ByteBuffer read(int bytes) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN);
        while (buffer.hasRemaining()) {
            if (channel.read(buffer) < 0) throw new EOFException("The X server closed the connection");
        }
        return buffer.rewind();
    }

    private ByteBuffer greet(byte[] cookie) throws IOException {
        byte[] name = cookie.length == 0 ? new byte[0] : COOKIE.getBytes(StandardCharsets.US_ASCII);
        ByteBuffer hello = ByteBuffer.allocate(12 + padded(name.length) + padded(cookie.length)).order(ByteOrder.LITTLE_ENDIAN)
                .put((byte) 'l').put((byte) 0).putShort((short) 11).putShort((short) 0)
                .putShort((short) name.length).putShort((short) cookie.length).putShort((short) 0)
                .put(name).position(12 + padded(name.length)).put(cookie).rewind();
        while (hello.hasRemaining()) channel.write(hello);
        ByteBuffer head = read(8);
        ByteBuffer rest = read(Short.toUnsignedInt(head.getShort(6)) * 4);
        if (head.get(0) != 1) throw new IOException("The X server refused the connection");
        return rest;
    }

    /// The secret the desktop keeps for its own user's programs, or nothing when it asks for none.
    private static byte[] cookie(String display) throws IOException {
        String place = System.getenv("XAUTHORITY");
        Path file = place == null || place.isEmpty() ? Path.of(System.getProperty("user.home"), ".Xauthority") : Path.of(place);
        if (!Files.isReadable(file)) return new byte[0];
        byte[] found = new byte[0];
        try (DataInputStream input = new DataInputStream(Files.newInputStream(file))) {
            while (true) {
                int family = input.read();
                if (family < 0) return found;
                input.readByte();
                field(input);
                String number = new String(field(input), StandardCharsets.US_ASCII);
                String name = new String(field(input), StandardCharsets.US_ASCII);
                byte[] data = field(input);
                if (found.length == 0 && name.equals(COOKIE) && (number.isEmpty() || number.equals(display))) found = data;
            }
        }
    }

    private static byte[] field(DataInputStream input) throws IOException {
        byte[] value = new byte[input.readUnsignedShort()];
        input.readFully(value);
        return value;
    }

    private static int padded(int bytes) {
        return (bytes + 3) & ~3;
    }
}
