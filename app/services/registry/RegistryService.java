package services.registry;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalInt;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/// Reads and writes the Windows registry directly, because a company may keep its users from the
/// reg command.
public final class RegistryService {
    /// Settings of the signed-in user.
    public static final long USER = 0xFFFFFFFF80000001L;
    /// Settings of the whole computer, which any user may read.
    public static final long COMPUTER = 0xFFFFFFFF80000002L;
    private static final int TEXT = 1;
    private static final int ONLY_NUMBERS = 0x10;
    private static final int READ = 0x20019;
    private static final int DONE = 0;
    private static final int NOT_FOUND = 2;
    private static final int NO_MORE = 259;
    private static final int NAME_LENGTH = 16_384;
    private static final int VALUE_BYTES = 65_536;
    private final SymbolLookup library = SymbolLookup.libraryLookup("advapi32", Arena.global());
    private final MethodHandle open = bind("RegOpenKeyExW", JAVA_LONG, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS);
    private final MethodHandle close = bind("RegCloseKey", JAVA_LONG);
    private final MethodHandle next = bind("RegEnumValueW", JAVA_LONG, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS);
    private final MethodHandle get = bind("RegGetValueW", JAVA_LONG, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS);
    private final MethodHandle set = bind("RegSetKeyValueW", JAVA_LONG, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT);
    private final MethodHandle delete = bind("RegDeleteKeyValueW", JAVA_LONG, ADDRESS, ADDRESS);

    /// Every text in a key, without its name. A key that does not exist has none.
    public List<String> texts(long root, String key) {
        List<String> texts = new ArrayList<>();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment opened = arena.allocate(JAVA_LONG);
            if (call(open, root, wide(arena, key), 0, READ, opened) != DONE) return texts;
            long handle = opened.get(JAVA_LONG, 0);
            MemorySegment name = arena.allocate(NAME_LENGTH * 2L, 2);
            // Room for the end mark, which a stored text may lack.
            MemorySegment value = arena.allocate(VALUE_BYTES + 2L, 2);
            MemorySegment nameLength = arena.allocate(JAVA_INT);
            MemorySegment type = arena.allocate(JAVA_INT);
            MemorySegment bytes = arena.allocate(JAVA_INT);
            for (int i = 0; ; i++) {
                value.fill((byte) 0);
                nameLength.set(JAVA_INT, 0, NAME_LENGTH);
                bytes.set(JAVA_INT, 0, VALUE_BYTES);
                int result = call(next, handle, i, name, nameLength, MemorySegment.NULL, type, value, bytes);
                if (result == NO_MORE) break;
                if (result == DONE && type.get(JAVA_INT, 0) == TEXT) texts.add(value.getString(0, StandardCharsets.UTF_16LE));
            }
            call(close, handle);
        }
        return texts;
    }

    public OptionalInt number(long root, String key, String name) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment value = arena.allocate(JAVA_INT);
            MemorySegment bytes = arena.allocate(JAVA_INT);
            bytes.set(JAVA_INT, 0, (int) JAVA_INT.byteSize());
            int result = call(get, root, wide(arena, key), wide(arena, name), ONLY_NUMBERS, MemorySegment.NULL, value, bytes);
            return result == DONE ? OptionalInt.of(value.get(JAVA_INT, 0)) : OptionalInt.empty();
        }
    }

    public void write(long root, String key, String name, String text) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment value = wide(arena, text);
            int result = call(set, root, wide(arena, key), wide(arena, name), TEXT, value, (int) value.byteSize());
            if (result != DONE) throw new IOException("Windows refused a setting with error " + result);
        }
    }

    /// Does nothing when there is no such value.
    public void delete(long root, String key, String name) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            int result = call(delete, root, wide(arena, key), wide(arena, name));
            if (result != DONE && result != NOT_FOUND) throw new IOException("Windows kept a setting with error " + result);
        }
    }

    private static MemorySegment wide(Arena arena, String text) {
        return arena.allocateFrom(text, StandardCharsets.UTF_16LE);
    }

    private MethodHandle bind(String name, MemoryLayout... arguments) {
        return Linker.nativeLinker().downcallHandle(library.findOrThrow(name), FunctionDescriptor.of(JAVA_INT, arguments));
    }

    private static int call(MethodHandle handle, Object... arguments) {
        try {
            return (int) handle.invokeWithArguments(Arrays.asList(arguments));
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
