package services.clipboards;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/// The Windows calls the clipboard needs. Handles are passed as raw addresses, and 0 is none.
final class WindowsAPIService {
    private static final int MOVEABLE = 2;
    private static final long MESSAGE_ONLY = -3;
    private final Linker linker = Linker.nativeLinker();
    private final SymbolLookup user = SymbolLookup.libraryLookup("user32", Arena.global());
    private final SymbolLookup kernel = SymbolLookup.libraryLookup("kernel32", Arena.global());
    private final SymbolLookup shell = SymbolLookup.libraryLookup("shell32", Arena.global());
    private final MethodHandle sequence = bind(user, "GetClipboardSequenceNumber", JAVA_INT);
    private final MethodHandle open = bind(user, "OpenClipboard", JAVA_INT, JAVA_LONG);
    private final MethodHandle close = bind(user, "CloseClipboard", JAVA_INT);
    private final MethodHandle empty = bind(user, "EmptyClipboard", JAVA_INT);
    private final MethodHandle available = bind(user, "IsClipboardFormatAvailable", JAVA_INT, JAVA_INT);
    private final MethodHandle register = bind(user, "RegisterClipboardFormatW", JAVA_INT, ADDRESS);
    private final MethodHandle get = bind(user, "GetClipboardData", JAVA_LONG, JAVA_INT);
    private final MethodHandle set = bind(user, "SetClipboardData", JAVA_LONG, JAVA_INT, JAVA_LONG);
    private final MethodHandle createWindow = bind(user, "CreateWindowExW", JAVA_LONG, JAVA_INT, ADDRESS, ADDRESS,
            JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG);
    private final MethodHandle destroyWindow = bind(user, "DestroyWindow", JAVA_INT, JAVA_LONG);
    private final MethodHandle allocate = bind(kernel, "GlobalAlloc", JAVA_LONG, JAVA_INT, JAVA_LONG);
    private final MethodHandle free = bind(kernel, "GlobalFree", JAVA_LONG, JAVA_LONG);
    private final MethodHandle lock = bind(kernel, "GlobalLock", JAVA_LONG, JAVA_LONG);
    private final MethodHandle unlock = bind(kernel, "GlobalUnlock", JAVA_INT, JAVA_LONG);
    private final MethodHandle size = bind(kernel, "GlobalSize", JAVA_LONG, JAVA_LONG);
    private final MethodHandle dropped = bind(shell, "DragQueryFileW", JAVA_INT, JAVA_LONG, JAVA_INT, ADDRESS, JAVA_INT);

    int sequence() {
        return (int) call(sequence);
    }

    boolean open(long window) {
        return (int) call(open, window) != 0;
    }

    void close() {
        call(close);
    }

    boolean empty() {
        return (int) call(empty) != 0;
    }

    boolean has(int format) {
        return (int) call(available, format) != 0;
    }

    int format(String name) {
        try (Arena arena = Arena.ofConfined()) {
            return (int) call(register, wide(arena, name));
        }
    }

    long createWindow() {
        try (Arena arena = Arena.ofConfined()) {
            return (long) call(createWindow, 0, wide(arena, "STATIC"), MemorySegment.NULL, 0, 0, 0, 0, 0,
                    MESSAGE_ONLY, 0L, 0L, 0L);
        }
    }

    void destroyWindow(long window) {
        call(destroyWindow, window);
    }

    /// The bytes of one form of the open clipboard, or null when it has none.
    byte[] read(int format) {
        long handle = has(format) ? (long) call(get, format) : 0;
        long address = handle == 0 ? 0 : (long) call(lock, handle);
        if (address == 0) return null;
        try {
            return MemorySegment.ofAddress(address).reinterpret((long) call(size, handle)).toArray(JAVA_BYTE);
        } finally {
            call(unlock, handle);
        }
    }

    /// Adds one form to the open clipboard. Windows owns the memory once it accepts it.
    boolean write(int format, byte[] value) {
        long handle = (long) call(allocate, MOVEABLE, (long) value.length);
        if (handle == 0) return false;
        long address = (long) call(lock, handle);
        MemorySegment.copy(value, 0, MemorySegment.ofAddress(address).reinterpret(value.length), JAVA_BYTE, 0, value.length);
        call(unlock, handle);
        if ((long) call(set, format, handle) != 0) return true;
        call(free, handle);
        return false;
    }

    /// The paths of the files on the open clipboard.
    String[] files(int format) {
        long handle = (long) call(get, format);
        if (handle == 0) return new String[0];
        String[] paths = new String[(int) call(dropped, handle, -1, MemorySegment.NULL, 0)];
        try (Arena arena = Arena.ofConfined()) {
            for (int i = 0; i < paths.length; i++) {
                int length = (int) call(dropped, handle, i, MemorySegment.NULL, 0) + 1;
                MemorySegment path = arena.allocate(length * 2L);
                call(dropped, handle, i, path, length);
                paths[i] = path.getString(0, StandardCharsets.UTF_16LE);
            }
        }
        return paths;
    }

    private static MemorySegment wide(Arena arena, String text) {
        return arena.allocateFrom(text, StandardCharsets.UTF_16LE);
    }

    private MethodHandle bind(SymbolLookup library, String name, MemoryLayout result, MemoryLayout... arguments) {
        return linker.downcallHandle(library.findOrThrow(name), FunctionDescriptor.of(result, arguments));
    }

    private static Object call(MethodHandle handle, Object... arguments) {
        try {
            return handle.invokeWithArguments(Arrays.asList(arguments));
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
