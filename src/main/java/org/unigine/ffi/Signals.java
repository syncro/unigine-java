package org.unigine.ffi;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;

import static java.lang.foreign.ValueLayout.*;

/**
 * The engine installs its own crash handlers, but HotSpot needs its handlers for null checks, safepoints and stack
 * overflows. The JVM's handlers are recorded before the library is loaded and put back whenever the engine may have
 * replaced them.
 */
public final class Signals {
    private static final int[] NUMBERS = {1, 2, 3, 4, 5, 6, 7, 8, 11, 12, 13, 15, 25};
    private static final long SIZE = 152;                    // struct sigaction, x86-64 glibc
    private static final MethodHandle SIGACTION = Native.LINKER.downcallHandle(
            Native.LINKER.defaultLookup().find("sigaction").orElseThrow(), FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, ADDRESS));
    private static final MemorySegment SAVED = Arena.global().allocate(SIZE * NUMBERS.length, 16);

    private Signals() {}

    static { copy(false); }

    /** Records the JVM handlers (once, in the static initializer). */
    static void save() {}

    public static void restore() { copy(true); }

    private static void copy(boolean restore) {
        try {
            for (int i = 0; i < NUMBERS.length; i++) {
                MemorySegment a = SAVED.asSlice(i * SIZE, SIZE);
                MemorySegment set = restore ? a : MemorySegment.NULL, old = restore ? MemorySegment.NULL : a;
                int rc = (int) SIGACTION.invokeExact(NUMBERS[i], set, old);
                if (rc != 0) throw new IllegalStateException("sigaction(" + NUMBERS[i] + ") failed");
            }
        } catch (Throwable t) {
            throw Native.rethrow(t);
        }
    }
}
