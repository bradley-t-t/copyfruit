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
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/// Calls macOS frameworks through the Objective-C runtime. Objects are passed as raw addresses,
/// and 0 is nil.
final class ObjectiveCService {
    private static final int MAX_ARGUMENTS = 3;
    private static final int LOCAL_USER = 0;
    private final Linker linker = Linker.nativeLinker();
    private final MethodHandle getClass;
    private final MethodHandle getSelector;
    private final MethodHandle poolPush;
    private final MethodHandle poolPop;
    private final MethodHandle declareActivity;
    private final MethodHandle[] sends = new MethodHandle[MAX_ARGUMENTS + 1];
    private final ConcurrentHashMap<String, Long> selectors = new ConcurrentHashMap<>();
    private final MemorySegment activity = Arena.global().allocate(JAVA_INT);

    ObjectiveCService() {
        SymbolLookup runtime = SymbolLookup.libraryLookup("/usr/lib/libobjc.A.dylib", Arena.global());
        SymbolLookup.libraryLookup("/System/Library/Frameworks/AppKit.framework/AppKit", Arena.global());
        SymbolLookup power = SymbolLookup.libraryLookup("/System/Library/Frameworks/IOKit.framework/IOKit", Arena.global());
        getClass = bind(runtime, "objc_getClass", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
        getSelector = bind(runtime, "sel_registerName", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
        poolPush = bind(runtime, "objc_autoreleasePoolPush", FunctionDescriptor.of(JAVA_LONG));
        poolPop = bind(runtime, "objc_autoreleasePoolPop", FunctionDescriptor.ofVoid(JAVA_LONG));
        declareActivity = bind(power, "IOPMAssertionDeclareUserActivity",
                FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_INT, ADDRESS));
        for (int count = 0; count <= MAX_ARGUMENTS; count++) {
            MemoryLayout[] arguments = new MemoryLayout[count + 2];
            Arrays.fill(arguments, JAVA_LONG);
            sends[count] = bind(runtime, "objc_msgSend", FunctionDescriptor.of(JAVA_LONG, arguments));
        }
    }

    /// Runs work and then frees every temporary object it made.
    <T> T pooled(Supplier<T> work) {
        try {
            long pool = (long) poolPush.invokeExact();
            try {
                return work.get();
            } finally {
                poolPop.invokeExact(pool);
            }
        } catch (Throwable e) {
            throw failure(e);
        }
    }

    long type(String name) {
        return named(getClass, name);
    }

    long send(long target, String selector, long... arguments) {
        long action = selectors.computeIfAbsent(selector, name -> named(getSelector, name));
        try {
            return switch (arguments.length) {
                case 0 -> (long) sends[0].invokeExact(target, action);
                case 1 -> (long) sends[1].invokeExact(target, action, arguments[0]);
                case 2 -> (long) sends[2].invokeExact(target, action, arguments[0], arguments[1]);
                case 3 -> (long) sends[3].invokeExact(target, action, arguments[0], arguments[1], arguments[2]);
                default -> throw new IllegalArgumentException("Too many arguments for " + selector);
            };
        } catch (Throwable e) {
            throw failure(e);
        }
    }

    /// For a method that returns BOOL, where only the low byte of the result means anything.
    boolean test(long target, String selector, long... arguments) {
        return (send(target, selector, arguments) & 0xff) != 0;
    }

    long string(String value) {
        try (Arena arena = Arena.ofConfined()) {
            return send(type("NSString"), "stringWithUTF8String:", arena.allocateFrom(value).address());
        }
    }

    String text(long string) {
        // 4 is NSUTF8StringEncoding.
        return string == 0 ? null : new String(bytes(send(string, "dataUsingEncoding:", 4)), StandardCharsets.UTF_8);
    }

    long data(byte[] value) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment copy = arena.allocateFrom(JAVA_BYTE, value);
            return send(type("NSData"), "dataWithBytes:length:", copy.address(), value.length);
        }
    }

    byte[] bytes(long data) {
        long length = data == 0 ? 0 : send(data, "length");
        if (length == 0) return new byte[0];
        return MemorySegment.ofAddress(send(data, "bytes")).reinterpret(length).toArray(JAVA_BYTE);
    }

    /// Tells macOS someone is using this computer. Apple offers a Mac's copies to other devices
    /// only while that is so.
    synchronized void declareUserActivity() {
        pooled(() -> {
            try {
                return (int) declareActivity.invokeExact(string("Copyfruit shared clipboard"), LOCAL_USER, activity);
            } catch (Throwable e) {
                throw failure(e);
            }
        });
    }

    private long named(MethodHandle lookup, String name) {
        try (Arena arena = Arena.ofConfined()) {
            return (long) lookup.invokeExact(arena.allocateFrom(name));
        } catch (Throwable e) {
            throw failure(e);
        }
    }

    private MethodHandle bind(SymbolLookup library, String name, FunctionDescriptor shape) {
        return linker.downcallHandle(library.findOrThrow(name), shape);
    }

    private static RuntimeException failure(Throwable e) {
        return e instanceof RuntimeException known ? known : new IllegalStateException(e);
    }
}
