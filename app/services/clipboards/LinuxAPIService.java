package services.clipboards;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.function.IntConsumer;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

/// The Linux calls that pass an open file to another program over a socket, which Java cannot do.
/// Files and sockets are the system's own numbers for them.
final class LinuxAPIService {
    private static final int LOCAL = 1;
    private static final int STREAM = 1;
    private static final int CLOSE_ON_START = 0x80000;
    private static final int NO_SIGNAL = 0x4000;
    private static final int CLOSE_RECEIVED_ON_START = 0x40000000;
    private static final int SOCKET_LEVEL = 1;
    private static final int PASSED_FILES = 1;
    private static final int ADDRESS_BYTES = 110;
    private static final int HEADER_BYTES = 56;
    private static final int CONTROL_HEADER = 16;
    private static final int CONTROL_BYTES = 256;
    private static final int BUFFER = 64 * 1024;
    private static final short READABLE = 1;
    private static final short WRITABLE = 4;
    private final Linker linker = Linker.nativeLinker();
    private final MethodHandle socket = bind("socket", JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT);
    private final MethodHandle connect = bind("connect", JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT);
    private final MethodHandle send = bind("sendmsg", JAVA_LONG, JAVA_INT, ADDRESS, JAVA_INT);
    private final MethodHandle receive = bind("recvmsg", JAVA_LONG, JAVA_INT, ADDRESS, JAVA_INT);
    private final MethodHandle pipe = bind("pipe2", JAVA_INT, ADDRESS, JAVA_INT);
    private final MethodHandle read = bind("read", JAVA_LONG, JAVA_INT, ADDRESS, JAVA_LONG);
    private final MethodHandle write = bind("write", JAVA_LONG, JAVA_INT, ADDRESS, JAVA_LONG);
    private final MethodHandle poll = bind("poll", JAVA_INT, ADDRESS, JAVA_LONG, JAVA_INT);
    private final MethodHandle shutdown = bind("shutdown", JAVA_INT, JAVA_INT, JAVA_INT);
    private final MethodHandle close = bind("close", JAVA_INT, JAVA_INT);

    /// Connects to a socket in the file system.
    int connect(String path) throws IOException {
        byte[] name = path.getBytes(StandardCharsets.UTF_8);
        if (name.length > ADDRESS_BYTES - 3) throw new IOException("The path of the socket is too long");
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment address = arena.allocate(ADDRESS_BYTES);
            address.set(JAVA_SHORT, 0, (short) LOCAL);
            MemorySegment.copy(name, 0, address, JAVA_BYTE, 2, name.length);
            int made = (int) call(socket, LOCAL, STREAM | CLOSE_ON_START, 0);
            if (made < 0) throw new IOException("No socket is free");
            if ((int) call(connect, made, address, ADDRESS_BYTES) != 0) {
                close(made);
                throw new IOException("Nothing answers at " + path);
            }
            return made;
        }
    }

    /// Sends the bytes, and with the first of them an open file unless it is -1.
    void send(int target, byte[] data, int file) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment bytes = arena.allocateFrom(JAVA_BYTE, data);
            for (int sent = 0; sent < data.length; ) {
                boolean hasFile = file >= 0 && sent == 0;
                MemorySegment control = arena.allocate(CONTROL_HEADER + 8, 8);
                control.set(JAVA_LONG, 0, CONTROL_HEADER + 4);
                control.set(JAVA_INT, 8, SOCKET_LEVEL);
                control.set(JAVA_INT, 12, PASSED_FILES);
                control.set(JAVA_INT, CONTROL_HEADER, file);
                long part = (long) call(send, target, header(arena, bytes.asSlice(sent), control, hasFile ? control.byteSize() : 0), NO_SIGNAL);
                if (part <= 0) throw new IOException("The desktop has gone away");
                sent += (int) part;
            }
        }
    }

    /// Waits for bytes and returns them, after giving any files that came along to the consumer.
    byte[] receive(int source, IntConsumer onFile) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment bytes = arena.allocate(BUFFER);
            MemorySegment control = arena.allocate(CONTROL_BYTES, 8);
            MemorySegment header = header(arena, bytes, control, CONTROL_BYTES);
            long count = (long) call(receive, source, header, CLOSE_RECEIVED_ON_START);
            if (count <= 0) throw new IOException("The desktop has gone away");
            long filled = header.get(JAVA_LONG, 40);
            for (long at = 0; at + CONTROL_HEADER <= filled; ) {
                long length = control.get(JAVA_LONG, at);
                if (length < CONTROL_HEADER) break;
                if (control.get(JAVA_INT, at + 8) == SOCKET_LEVEL && control.get(JAVA_INT, at + 12) == PASSED_FILES) {
                    for (long file = CONTROL_HEADER; file + 4 <= length; file += 4) onFile.accept(control.get(JAVA_INT, at + file));
                }
                at += (length + 7) & ~7;
            }
            return bytes.asSlice(0, count).toArray(JAVA_BYTE);
        }
    }

    /// Returns the end to read from and the end to write to.
    int[] pipe() throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ends = arena.allocate(JAVA_INT, 2);
            if ((int) call(pipe, ends, CLOSE_ON_START) != 0) throw new IOException("No pipe is free");
            return ends.toArray(JAVA_INT);
        }
    }

    /// Reads to the end, or returns null when nothing comes for this many milliseconds.
    byte[] readAll(int source, int patience) {
        ByteArrayOutputStream whole = new ByteArrayOutputStream();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment bytes = arena.allocate(BUFFER);
            while (isReady(arena, source, READABLE, patience)) {
                long count = (long) call(read, source, bytes, (long) BUFFER);
                if (count < 0) return null;
                if (count == 0) return whole.toByteArray();
                whole.writeBytes(bytes.asSlice(0, count).toArray(JAVA_BYTE));
            }
            return null;
        }
    }

    /// Writes everything, or gives up when the reader takes nothing for this many milliseconds.
    void writeAll(int target, byte[] data, int patience) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment bytes = arena.allocateFrom(JAVA_BYTE, data);
            for (long sent = 0; sent < data.length && isReady(arena, target, WRITABLE, patience); ) {
                // A pipe that is ready takes this much without making the writer wait.
                long count = (long) call(write, target, bytes.asSlice(sent), Math.min(4096, data.length - sent));
                if (count <= 0) return;
                sent += count;
            }
        }
    }

    /// Ends a connection and wakes whoever waits on it.
    void shutdown(int target) {
        call(shutdown, target, 2);
    }

    void close(int file) {
        call(close, file);
    }

    private boolean isReady(Arena arena, int file, short event, int patience) {
        MemorySegment asked = arena.allocate(8, 4);
        asked.set(JAVA_INT, 0, file);
        asked.set(JAVA_SHORT, 4, event);
        return (int) call(poll, asked, 1L, patience) > 0;
    }

    private static MemorySegment header(Arena arena, MemorySegment bytes, MemorySegment control, long controlBytes) {
        MemorySegment vector = arena.allocate(16, 8);
        vector.set(ADDRESS, 0, bytes);
        vector.set(JAVA_LONG, 8, bytes.byteSize());
        MemorySegment header = arena.allocate(HEADER_BYTES, 8);
        header.set(ADDRESS, 16, vector);
        header.set(JAVA_LONG, 24, 1);
        if (controlBytes > 0) header.set(ADDRESS, 32, control);
        header.set(JAVA_LONG, 40, controlBytes);
        return header;
    }

    private MethodHandle bind(String name, MemoryLayout result, MemoryLayout... arguments) {
        return linker.downcallHandle(linker.defaultLookup().findOrThrow(name), FunctionDescriptor.of(result, arguments));
    }

    private static Object call(MethodHandle handle, Object... arguments) {
        try {
            return handle.invokeWithArguments(arguments);
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
