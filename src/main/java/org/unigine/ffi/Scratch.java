package org.unigine.ffi;

import org.unigine.NativeObject;
import org.unigine.Ref;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.util.ArrayList;
import java.util.List;

import static java.lang.foreign.ValueLayout.*;

/** Per-thread stack of call temporaries. Nested frames (Java - C++ - Java) are released in LIFO order. */
public final class Scratch implements AutoCloseable, SegmentAllocator {
    private static final long BLOCK = 256 * 1024;
    private static final ThreadLocal<Stack> STACK = ThreadLocal.withInitial(Stack::new);

    private static final class Stack {
        final MemorySegment block = Arena.ofAuto().allocate(BLOCK, 16);
        long top;
    }

    private final Stack stack;
    private final long mark;
    private Arena overflow;
    private ArrayList<Runnable> cleanup;

    private Scratch(Stack stack) {
        this.stack = stack;
        this.mark = stack.top;
    }

    public static Scratch push() { return new Scratch(STACK.get()); }

    /** Memory is zeroed. */
    @Override public MemorySegment allocate(long size, long align) {
        long start = (stack.top + Math.max(align, 16) - 1) & -Math.max(align, 16);
        if (align <= 16 && size <= BLOCK - start) {
            stack.top = start + size;
            return stack.block.asSlice(start, size).fill((byte) 0);
        }
        if (overflow == null) overflow = Arena.ofConfined();
        return overflow.allocate(size, align);
    }

    /** Registers a destructor for a temporary of this frame. */
    public void onClose(Runnable r) {
        if (cleanup == null) cleanup = new ArrayList<>();
        cleanup.add(r);
    }

    @Override public void close() {
        if (cleanup != null) cleanup.forEach(Runnable::run);
        stack.top = mark;
        if (overflow != null) overflow.close();
    }

    public MemorySegment utf8(String v) { return v == null ? MemorySegment.NULL : allocateFrom(v); }

    /** {@code const Ptr<T> &}: a cell with the borrowed pointer. */
    public MemorySegment cell(NativeObject v) {
        MemorySegment m = allocate(8, 8);
        m.set(JAVA_LONG, 0, NativeObject.addressOf(v));
        return m;
    }

    /** {@code const T &}. */
    public <T> MemorySegment in(Codec<T> c, T v) {
        MemorySegment m = allocate(c.size, c.align);
        c.write(m, 0, v, this);
        return m;
    }

    /** By-value class argument: the caller destroys it after the call. */
    @SuppressWarnings("unchecked")
    public <T> MemorySegment temp(Codec<? super T> c, T v) {
        MemorySegment m = allocate(c.size, c.align);
        ((Codec<T>) c).construct(m, 0, v);
        return m;
    }

    /** {@code T &}. */
    @SuppressWarnings("unchecked")
    public <T> MemorySegment inout(Codec<? super T> c, Ref<T> ref) {
        MemorySegment m = allocate(c.size, c.align);
        ((Codec<T>) c).construct(m, 0, ref.value);
        return m;
    }

    @SuppressWarnings("unchecked")
    public <T> void finish(Codec<? super T> c, MemorySegment m, Ref<T> ref) { ref.value = Codec.take((Codec<T>) c, m); }

    /** {@code const Vector<T> &}. */
    @SuppressWarnings("unchecked")
    public <T> MemorySegment list(Codec<? super T> codec, List<? extends T> v) {
        Codec<T> c = (Codec<T>) codec;
        MemorySegment m = allocate(Abi.VECTOR_SIZE, 8);
        int n = v == null ? 0 : v.size();
        if (n > 0) {
            MemorySegment d = allocate(c.size * n, c.align);
            long o = 0;
            for (T e : v) {
                c.write(d, o, e, this);
                o += c.size;
            }
            vector(m, d, n);
        }
        return m;
    }

    /** {@code Vector<T> &}: starts with the current elements, on the engine heap. */
    @SuppressWarnings("unchecked")
    public <T> MemorySegment inoutList(Codec<? super T> codec, List<T> v) {
        Codec<T> c = (Codec<T>) codec;
        MemorySegment m = allocate(Abi.VECTOR_SIZE, 8);
        int n = v.size();
        if (n > 0) {
            MemorySegment d = Native.allocate(c.size * n);
            for (int i = 0; i < n; i++) c.construct(d, i * c.size, v.get(i));
            vector(m, d, n);
        }
        return m;
    }

    @SuppressWarnings("unchecked")
    public <T> void finishList(Codec<? super T> c, MemorySegment m, List<T> v) {
        List<T> r = takeList((Codec<T>) c, m);
        v.clear();
        v.addAll(r);
    }

    private static void vector(MemorySegment m, MemorySegment data, int n) {
        m.set(JAVA_LONG, 0, data.address());
        m.set(JAVA_INT, Abi.VECTOR_LENGTH, n);
        m.set(JAVA_INT, Abi.VECTOR_CAPACITY, n);
    }

    /** Copies the elements and runs the vector destructor. */
    @SuppressWarnings("unchecked")
    public static <T> List<T> takeList(Codec<? super T> c, MemorySegment m) {
        List<T> r = (List<T>) copyList(c, m);
        long data = m.get(JAVA_LONG, 0);
        int n = m.get(JAVA_INT, Abi.VECTOR_LENGTH);
        if (n > 0) {
            MemorySegment d = Native.at(data, c.size * n);
            for (int i = 0; i < n; i++) c.destroy(d, i * c.size);
        }
        if (data != 0) Native.deallocate(MemorySegment.ofAddress(data));
        return r;
    }

    /** Copies a vector that stays owned by the engine. */
    @SuppressWarnings("unchecked")
    public static <T> List<T> copyList(Codec<? super T> codec, MemorySegment ref) {
        Codec<T> c = (Codec<T>) codec;
        MemorySegment m = ref.reinterpret(Abi.VECTOR_SIZE);
        int n = m.get(JAVA_INT, Abi.VECTOR_LENGTH);
        List<T> r = new ArrayList<>(n);
        if (n > 0) {
            MemorySegment d = Native.at(m.get(JAVA_LONG, 0), c.size * n);
            for (int i = 0; i < n; i++) r.add(c.read(d, i * c.size));
        }
        return r;
    }
}
