package org.unigine;

import org.unigine.ffi.*;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.VarHandle;
import java.lang.ref.Cleaner;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.LongFunction;

import static java.lang.foreign.ValueLayout.*;

/**
 * Base of all engine classes: the Java counterpart of {@code Unigine::Ptr<T>}. Each wrapper owns one reference of the
 * engine's intrusive counter. It is dropped by {@link #release()} or after the wrapper is garbage collected; collected
 * references are released on the engine thread, between frames, because that may run C++ destructors.
 *
 * <p>As in C++, dropping the last reference destroys only objects the pointer owns (images, meshes, ...). Nodes belong to
 * the world: use {@link #deleteLater()}.
 */
public class NativeObject {
    private static final Cleaner CLEANER = Cleaner.create();
    private static final ConcurrentLinkedQueue<Long> RELEASED = new ConcurrentLinkedQueue<>();
    private static final long SIZE = 32;      // vtable .. is_deleted, whole words
    private static final VarHandle COUNTER = JAVA_INT.varHandle();
    private static final VarHandle INT = JAVA_INT.varHandle();
    private static final MethodHandle CALL = Native.link(FunctionDescriptor.ofVoid(ADDRESS));
    private static volatile boolean engineGone;

    private static final class Release implements Runnable {
        final long address;
        boolean done;
        Release(long address) { this.address = address; }
        @Override public void run() { if (take()) RELEASED.add(address); }
        synchronized boolean take() { boolean first = !done; done = true; return first; }
    }

    private final MemorySegment self;
    private final Release release;
    private final Cleaner.Cleanable cleanable;

    /** Takes over one reference. */
    protected NativeObject(long address) {
        self = Native.at(address, SIZE);
        release = new Release(address);
        cleanable = CLEANER.register(this, release);
    }

    // ---- lifetime

    static boolean engineGone() { return engineGone; }
    static void checkEngine() { if (engineGone) throw new IllegalStateException("The engine has been shut down"); }

    /** After shutdown native memory is gone: pending references are dropped without touching it. */
    static void engineStarted() { RELEASED.clear(); engineGone = false; }
    static void engineStopped() { engineGone = true; RELEASED.clear(); }

    static void drainReleased() {
        for (Long a; (a = RELEASED.poll()) != null; ) releaseReference(a);
    }

    static void retain(long address) { int ignored = (int) COUNTER.getAndAdd(Native.at(address, SIZE), (long) Abi.COUNTER, 1); }

    /** {@code APIInterface::counterAPIInterfaceDec()}. */
    static void releaseReference(long address) {
        MemorySegment p = Native.at(address, SIZE);
        if ((int) COUNTER.getAndAdd(p, (long) Abi.COUNTER, -1) != 1) return;
        long object = p.get(JAVA_LONG, Abi.OBJ);
        if (object == 0) callVirtual(p, 1);                                                  // delete this
        else if (p.get(JAVA_BYTE, Abi.OWNER) != 0) callVirtual(MemorySegment.ofAddress(object), Abi.SLOT_DELETE_SAFE);
    }

    private static void callVirtual(MemorySegment object, int slot) {
        try {
            CALL.invokeExact(Native.slot(object, slot), object);
        } catch (Throwable t) {
            throw Native.rethrow(t);
        }
    }

    /** Drops this reference now. The wrapper must not be used afterwards. */
    public final void release() {
        if (release.take()) {
            cleanable.clean();
            if (!engineGone) releaseReference(release.address);
        }
    }

    /** Pointer for a call on this object; fails instead of letting native code use a dead object. */
    protected final MemorySegment self() {
        checkEngine();
        if (release.done) throw new IllegalStateException(getClass().getSimpleName() + " wrapper was released");
        if (self.get(JAVA_LONG, Abi.OBJ) == 0) throw new IllegalStateException(getClass().getSimpleName() + " was deleted by the engine");
        return self;
    }

    /** {@code Ptr::isDeleted()}: the engine object is gone or queued for deletion. */
    public final boolean isDeleted() {
        return engineGone || release.done || self.get(JAVA_LONG, Abi.OBJ) == 0 || self.get(JAVA_BYTE, Abi.IS_DELETED) != 0;
    }

    /** True when dropping the last reference deletes the object. */
    public final boolean isOwner() { return self().get(JAVA_BYTE, Abi.OWNER) != 0; }

    /** Deletes the engine object at the end of the frame. */
    public final void deleteLater() { delete("_ZN7Unigine17UnigineBaseObject12delete_laterEv"); }

    /** Deletes the engine object immediately. */
    public final void deleteForce() { delete("_ZN7Unigine17UnigineBaseObject12delete_forceEv"); }

    private void delete(String symbol) {
        if (isDeleted()) return;
        if (isOwner()) throw new IllegalStateException(getClass().getSimpleName() + " is reference counted; use release()");
        while (!tryLock(self, Abi.DELETED_MUTEX)) Thread.onSpinWait();
        boolean first = self.get(JAVA_BYTE, Abi.IS_DELETED) == 0;
        if (first) self.set(JAVA_BYTE, Abi.IS_DELETED, (byte) 1);
        VarHandle.releaseFence();
        self.set(JAVA_BYTE, Abi.DELETED_MUTEX, (byte) 0);
        if (!first) return;
        MemorySegment object = MemorySegment.ofAddress(self.get(JAVA_LONG, Abi.OBJ));
        try {
            CALL.invokeExact(Native.symbol(symbol), object);
        } catch (Throwable t) {
            throw Native.rethrow(t);
        }
    }

    /** Memory segments have no byte CAS: swap the aligned int around the lock byte. */
    private static boolean tryLock(MemorySegment m, int offset) {
        long word = offset & ~3;
        int shift = (offset & 3) * 8, old = (int) INT.getVolatile(m, word);
        return (old >>> shift & 0xff) == 0 && INT.compareAndSet(m, word, old, old | 1 << shift);
    }

    // ---- identity

    public final long address() { return self.address(); }

    /** Pointer for passing as an argument, 0 for null. */
    public static long addressOf(NativeObject o) { return o == null ? 0 : o.self().address(); }

    @Override public final boolean equals(Object o) { return o instanceof NativeObject n && n.address() == address(); }
    @Override public final int hashCode() { return Long.hashCode(address()); }
    @Override public String toString() { return getClass().getSimpleName() + "@" + Long.toHexString(address()); }

    // ---- wrapping: the C++ vtable identifies the exact runtime class

    /** Known vtables; filled by the generated {@code Wrappers}. */
    static final class Registry {
        final Map<Long, LongFunction<NativeObject>> byVtable = new HashMap<>();
        final Map<Long, LongFunction<NativeObject>> byTypeInfo = new HashMap<>();
        final Map<Long, LongFunction<NativeObject>> resolved = new ConcurrentHashMap<>();

        void add(String vtableSymbol, LongFunction<NativeObject> factory) {
            MemorySegment v = Native.symbol(vtableSymbol).reinterpret(24);
            byVtable.put(v.address() + 16, factory);
            byTypeInfo.put(v.get(JAVA_LONG, 8), factory);
        }

        /** Unknown (internal) classes: walk the single-inheritance RTTI chain up to a public class. */
        LongFunction<NativeObject> resolve(long vtable) {
            LongFunction<NativeObject> f = byVtable.get(vtable);
            if (f != null) return f;
            return resolved.computeIfAbsent(vtable, v -> {
                for (long ti = Native.at(v - 8, 8).get(JAVA_LONG, 0); ti != 0; ti = Native.at(ti + 16, 8).get(JAVA_LONG, 0)) {
                    LongFunction<NativeObject> g = byTypeInfo.get(ti);
                    if (g != null) return g;
                    if (byTypeInfo.isEmpty()) break;
                }
                return NativeObject::new;
            });
        }
    }

    private static final class Known {
        static final Registry R = new Registry();
        static { Wrappers.register(R); }
    }

    /** Wraps the pointer in a returned {@code Ptr<T>}, taking over its reference. */
    static NativeObject adopt(MemorySegment cell) {
        long a = cell.get(JAVA_LONG, 0);
        return a == 0 ? null : Known.R.resolve(Native.at(a, 8).get(JAVA_LONG, 0)).apply(a);
    }

    private static final Codec<NativeObject> CODEC = new Codec<>(8, 8) {
        @Override public NativeObject read(MemorySegment m, long o) {
            long a = m.get(JAVA_LONG, o);
            if (a == 0) return null;
            retain(a);
            return adopt(m.asSlice(o, 8));
        }
        @Override public void write(MemorySegment m, long o, NativeObject v, SegmentAllocator x) { m.set(JAVA_LONG, o, addressOf(v)); }
        @Override public void construct(MemorySegment m, long o, NativeObject v) {
            long a = addressOf(v);
            if (a != 0) retain(a);
            m.set(JAVA_LONG, o, a);
        }
        @Override public void destroy(MemorySegment m, long o) {
            long a = m.get(JAVA_LONG, o);
            if (a != 0) releaseReference(a);
        }
    };

    static Codec<NativeObject> codec() { return CODEC; }
}
