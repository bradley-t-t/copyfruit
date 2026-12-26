package services.clipboards;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/// A connection to a Wayland desktop. Objects are the numbers both ends know them by, and an event
/// goes to whoever listens to its object.
final class WaylandConnectionService {
    private static final int DISPLAY = 1;
    private static final int HEADER = 8;
    private final LinuxAPIService linux;
    private final int socket;
    private final Map<Integer, Listener> listeners = new ConcurrentHashMap<>();
    /// Files that came in and whose events have not been read yet. Only the reading thread uses it.
    private final Deque<Integer> files = new ArrayDeque<>();
    private int lastId = DISPLAY;

    interface Listener {
        void handle(int event, Arguments arguments);
    }

    /// What an event carries, read in order.
    final class Arguments {
        private final ByteBuffer bytes;

        private Arguments(ByteBuffer bytes) {
            this.bytes = bytes;
        }

        int number() {
            return bytes.getInt();
        }

        String text() {
            byte[] text = new byte[bytes.getInt()];
            bytes.get(text).position(bytes.position() + (-text.length & 3));
            return new String(text, 0, Math.max(0, text.length - 1), StandardCharsets.UTF_8);
        }

        /// An open file, which the listener has to close.
        int file() {
            return files.removeFirst();
        }
    }

    WaylandConnectionService(LinuxAPIService linux, String path) throws IOException {
        this.linux = linux;
        this.socket = linux.connect(path);
    }

    /// Reads events on a thread of its own, and runs onEnd when the desktop goes.
    void start(Runnable onEnd) {
        Thread reader = new Thread(() -> {
            try {
                read();
            } catch (IOException | RuntimeException e) {
                linux.close(socket);
                onEnd.run();
            }
        }, "wayland");
        reader.setDaemon(true);
        reader.start();
    }

    void close() {
        linux.shutdown(socket);
    }

    /// Makes the number of a new object. The desktop expects them without gaps, in the order they
    /// are first sent, so hold this connection's lock from here until the request is out.
    synchronized int create(Listener listener) {
        int id = ++lastId;
        if (listener != null) listeners.put(id, listener);
        return id;
    }

    /// Listens to an object the desktop made.
    void listen(int id, Listener listener) {
        listeners.put(id, listener);
    }

    void forget(int id) {
        listeners.remove(id);
    }

    void send(int object, int request, Object... arguments) {
        sendWithFile(-1, object, request, arguments);
    }

    /// Arguments are whole numbers and strings. A file goes along beside them unless it is -1.
    synchronized void sendWithFile(int file, int object, int request, Object... arguments) {
        int size = HEADER;
        for (Object argument : arguments) {
            size += argument instanceof String text ? 4 + padded(text.getBytes(StandardCharsets.UTF_8).length + 1) : 4;
        }
        ByteBuffer message = ByteBuffer.allocate(size).order(ByteOrder.nativeOrder()).putInt(object).putInt(size << 16 | request);
        for (Object argument : arguments) {
            if (argument instanceof String text) {
                byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
                message.putInt(bytes.length + 1).put(bytes).position(message.position() + padded(bytes.length + 1) - bytes.length);
            } else {
                message.putInt((Integer) argument);
            }
        }
        try {
            linux.send(socket, message.array(), file);
        } catch (IOException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    private void read() throws IOException {
        ByteBuffer held = ByteBuffer.allocate(0).order(ByteOrder.nativeOrder());
        while (true) {
            byte[] more = linux.receive(socket, files::addLast);
            held = ByteBuffer.allocate(held.remaining() + more.length).order(ByteOrder.nativeOrder()).put(held).put(more).flip();
            while (held.remaining() >= HEADER) {
                int size = held.getInt(held.position() + 4) >>> 16;
                if (held.remaining() < size) break;
                int object = held.getInt();
                int event = held.getInt() & 0xFFFF;
                ByteBuffer body = held.slice(held.position(), size - HEADER).order(ByteOrder.nativeOrder());
                held.position(held.position() + size - HEADER);
                dispatch(object, event, new Arguments(body));
            }
        }
    }

    private void dispatch(int object, int event, Arguments arguments) throws IOException {
        if (object == DISPLAY) {
            if (event == 0) throw new IOException("The desktop refused object " + arguments.number() + ", error " + arguments.number() + ": " + arguments.text());
            forget(arguments.number());
            return;
        }
        Listener listener = listeners.get(object);
        if (listener != null) listener.handle(event, arguments);
    }

    private static int padded(int bytes) {
        return (bytes + 3) & ~3;
    }
}
