package org.unigine.ffi;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.nio.charset.StandardCharsets;
import java.util.function.IntFunction;

import static java.lang.foreign.ValueLayout.*;

/** Converts between a Java value and the C++ object stored in native memory. */
public abstract class Codec<T> {
    public final long size;
    public final long align;

    protected Codec(long size, long align) {
        this.size = size;
        this.align = align;
    }

    /** Copies the value out; the native object stays valid. */
    public abstract T read(MemorySegment m, long offset);

    /** Writes a temporary that native code only reads; auxiliary memory comes from {@code a}. */
    public abstract void write(MemorySegment m, long offset, T value, SegmentAllocator a);

    /** Constructs an object native code may modify, move or free. */
    public void construct(MemorySegment m, long offset, T value) { write(m, offset, value, null); }

    /** Runs the C++ destructor. */
    public void destroy(MemorySegment m, long offset) {}

    public static <T> T take(Codec<T> c, MemorySegment m) {
        T v = c.read(m, 0);
        c.destroy(m, 0);
        return v;
    }

    private interface Get<T> { T get(MemorySegment m, long o); }
    private interface Set<T> { void set(MemorySegment m, long o, T v); }

    private static <T> Codec<T> simple(long size, T zero, Get<T> g, Set<T> s) {
        return new Codec<>(size, size) {
            @Override public T read(MemorySegment m, long o) { return g.get(m, o); }
            @Override public void write(MemorySegment m, long o, T v, SegmentAllocator a) { s.set(m, o, v == null ? zero : v); }
        };
    }

    public static final Codec<Boolean> BOOLEAN = simple(1, false, (m, o) -> m.get(JAVA_BYTE, o) != 0, (m, o, v) -> m.set(JAVA_BYTE, o, (byte) (v ? 1 : 0)));
    public static final Codec<Byte> BYTE = simple(1, (byte) 0, (m, o) -> m.get(JAVA_BYTE, o), (m, o, v) -> m.set(JAVA_BYTE, o, v));
    public static final Codec<Short> SHORT = simple(2, (short) 0, (m, o) -> m.get(JAVA_SHORT, o), (m, o, v) -> m.set(JAVA_SHORT, o, v));
    public static final Codec<Integer> INT = simple(4, 0, (m, o) -> m.get(JAVA_INT, o), (m, o, v) -> m.set(JAVA_INT, o, v));
    public static final Codec<Long> LONG = simple(8, 0L, (m, o) -> m.get(JAVA_LONG, o), (m, o, v) -> m.set(JAVA_LONG, o, v));
    public static final Codec<Float> FLOAT = simple(4, 0f, (m, o) -> m.get(JAVA_FLOAT, o), (m, o, v) -> m.set(JAVA_FLOAT, o, v));
    public static final Codec<Double> DOUBLE = simple(8, 0d, (m, o) -> m.get(JAVA_DOUBLE, o), (m, o, v) -> m.set(JAVA_DOUBLE, o, v));
    public static final Codec<MemorySegment> ADDRESS = simple(8, MemorySegment.NULL, (m, o) -> MemorySegment.ofAddress(m.get(JAVA_LONG, o)), (m, o, v) -> m.set(JAVA_LONG, o, v.address()));

    public static <E extends NativeEnum> Codec<E> ofEnum(IntFunction<E> of) {
        return new Codec<>(4, 4) {
            @Override public E read(MemorySegment m, long o) { return of.apply(m.get(JAVA_INT, o)); }
            @Override public void write(MemorySegment m, long o, E v, SegmentAllocator a) { m.set(JAVA_INT, o, v == null ? 0 : v.value()); }
        };
    }

    /** {@code const char *} stored in memory. */
    public static final Codec<String> CSTRING = new Codec<>(8, 8) {
        @Override public String read(MemorySegment m, long o) { return Native.string(MemorySegment.ofAddress(m.get(JAVA_LONG, o))); }
        @Override public void write(MemorySegment m, long o, String v, SegmentAllocator a) {
            m.set(JAVA_LONG, o, v == null ? 0 : a.allocateFrom(v).address());
        }
        @Override public void construct(MemorySegment m, long o, String v) { throw new UnsupportedOperationException("mutable const char *"); }
    };

    /** {@code Unigine::String}. */
    public static final Codec<String> STRING = new Codec<>(Abi.STRING_SIZE, 8) {
        @Override public String read(MemorySegment m, long o) {
            int n = m.get(JAVA_INT, o + Abi.STRING_LENGTH);
            MemorySegment d = Native.at(m.get(JAVA_LONG, o + Abi.STRING_DATA), n);
            return new String(d.toArray(JAVA_BYTE), StandardCharsets.UTF_8);
        }

        private void fields(MemorySegment m, long o, int length, int capacity, long data) {
            m.set(JAVA_INT, o + Abi.STRING_LENGTH, length);
            m.set(JAVA_INT, o + Abi.STRING_LENGTH + 4, capacity);
            m.set(JAVA_LONG, o + Abi.STRING_DATA, data);
        }

        @Override public void write(MemorySegment m, long o, String v, SegmentAllocator a) {
            byte[] b = (v == null ? "" : v).getBytes(StandardCharsets.UTF_8);
            MemorySegment d = a.allocate(b.length + 1L);
            MemorySegment.copy(b, 0, d, JAVA_BYTE, 0, b.length);
            d.set(JAVA_BYTE, b.length, (byte) 0);
            fields(m, o, b.length, b.length + 1, d.address());
        }

        @Override public void construct(MemorySegment m, long o, String v) {
            byte[] b = (v == null ? "" : v).getBytes(StandardCharsets.UTF_8);
            MemorySegment d = Native.allocate(b.length + 1L);
            MemorySegment.copy(b, 0, d, JAVA_BYTE, 0, b.length);
            fields(m, o, b.length, (b.length + 1) | Abi.STRING_DYNAMIC, d.address());
        }

        @Override public void destroy(MemorySegment m, long o) {
            if ((m.get(JAVA_INT, o + Abi.STRING_LENGTH + 4) & Abi.STRING_DYNAMIC) != 0)
                Native.deallocate(MemorySegment.ofAddress(m.get(JAVA_LONG, o + Abi.STRING_DATA)));
        }
    };
}
