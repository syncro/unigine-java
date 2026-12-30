package org.unigine.ffi;

import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.util.function.Function;

import static java.lang.foreign.ValueLayout.*;

/** Decodes one argument of a C++ callback. */
public record EventArg(MemoryLayout layout, Function<Object, Object> decode) {
    /** References, and non-trivial classes by value: both arrive as a pointer to the object. */
    public static EventArg byRef(Codec<?> c) { return new EventArg(ADDRESS, p -> Native.deref(c, (MemorySegment) p)); }

    public static EventArg byValue(Codec<?> c) {
        if (c == Codec.CSTRING) return new EventArg(ADDRESS, p -> Native.string((MemorySegment) p));
        if (c == Codec.ADDRESS) return new EventArg(ADDRESS, p -> p);
        if (c == Codec.BOOLEAN) return new EventArg(JAVA_BOOLEAN, p -> p);
        if (c == Codec.BYTE) return new EventArg(JAVA_BYTE, p -> p);
        if (c == Codec.SHORT) return new EventArg(JAVA_SHORT, p -> p);
        if (c == Codec.INT) return new EventArg(JAVA_INT, p -> p);
        if (c == Codec.LONG) return new EventArg(JAVA_LONG, p -> p);
        if (c == Codec.FLOAT) return new EventArg(JAVA_FLOAT, p -> p);
        if (c == Codec.DOUBLE) return new EventArg(JAVA_DOUBLE, p -> p);
        return new EventArg(JAVA_INT, p -> {        // enum
            try (Scratch s = Scratch.push()) {
                MemorySegment m = s.allocate(4, 4);
                m.set(JAVA_INT, 0, (int) p);
                return c.read(m, 0);
            }
        });
    }
}
