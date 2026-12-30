package org.unigine.ffi;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.lang.foreign.ValueLayout.*;

/** Library loading, symbol lookup and linking. */
public final class Native {
    public static final Linker LINKER = Linker.nativeLinker();
    private static final AddressLayout PTR = ADDRESS.withTargetLayout(MemoryLayout.sequenceLayout(Long.MAX_VALUE, JAVA_BYTE));

    private Native() {}

    /** Loaded on first use, so that merely touching math classes does not require the engine. */
    private static final class Lib {
        static final Path BIN = locate();
        static final SymbolLookup LOOKUP;

        static {
            Signals.save();
            LOOKUP = SymbolLookup.libraryLookup(BIN.resolve(Abi.LIBRARY), Arena.global());
            Signals.restore();
        }

        private static Path locate() {
            String dir = System.getProperty("unigine.bin", System.getenv("UNIGINE_BIN"));
            if (dir == null) throw new UnsatisfiedLinkError(
                    "Set -Dunigine.bin=<project>/bin (or UNIGINE_BIN) to the directory that contains " + Abi.LIBRARY);
            Path p = Path.of(dir).toAbsolutePath().normalize();
            if (!Files.isReadable(p.resolve(Abi.LIBRARY)))
                throw new UnsatisfiedLinkError(Abi.LIBRARY + " not found in " + p);
            return p;
        }
    }

    /** Directory of the engine libraries. */
    public static Path binDirectory() { return Lib.BIN; }

    public static MemorySegment symbol(String name) {
        return Lib.LOOKUP.find(name).orElseThrow(() -> new UnsatisfiedLinkError(name + " is missing from " + Abi.LIBRARY
                + "; the bindings were generated for UNIGINE " + Abi.ENGINE_VERSION));
    }

    public static MethodHandle link(FunctionDescriptor fd) { return LINKER.downcallHandle(fd); }

    /** Address of the {@code index}-th virtual function of a C++ object. */
    public static MemorySegment slot(MemorySegment object, int index) {
        long vtable = object.reinterpret(8).get(JAVA_LONG, 0);
        return MemorySegment.ofAddress(MemorySegment.ofAddress(vtable + 8L * index).reinterpret(8).get(JAVA_LONG, 0));
    }

    public static MemorySegment at(long address, long size) { return MemorySegment.ofAddress(address).reinterpret(size); }

    public static MemorySegment nn(MemorySegment s) { return s == null ? MemorySegment.NULL : s; }

    /** Copies a C string; NULL becomes {@code null}. */
    public static String string(MemorySegment s) {
        return s.address() == 0 ? null : s.reinterpret(Long.MAX_VALUE).getString(0);
    }

    /** Copies the value behind a C++ reference. */
    public static <T> T deref(Codec<T> codec, MemorySegment s) {
        return s.address() == 0 ? null : codec.read(s.reinterpret(codec.size), 0);
    }

    public static RuntimeException rethrow(Throwable t) {
        if (t instanceof RuntimeException e) return e;
        if (t instanceof Error e) throw e;
        return new IllegalStateException(t);
    }

    // engine heap: anything the engine may later free or grow has to come from here
    private static final class Heap {
        static final MethodHandle ALLOCATE = LINKER.downcallHandle(symbol("_ZN7Unigine6Memory8allocateEm"), FunctionDescriptor.of(PTR, JAVA_LONG));
        static final MethodHandle DEALLOCATE = LINKER.downcallHandle(symbol("_ZN7Unigine6Memory10deallocateEPv"), FunctionDescriptor.ofVoid(ADDRESS));
    }

    public static MemorySegment allocate(long size) {
        try {
            return ((MemorySegment) Heap.ALLOCATE.invokeExact(size)).reinterpret(size).fill((byte) 0);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    public static void deallocate(MemorySegment s) {
        try {
            Heap.DEALLOCATE.invokeExact(s);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    // ---- exceptions must never unwind into C++: the first one is kept and rethrown by Engine

    private static Throwable pending;
    private static Runnable onFailure;

    /** Called after a callback has failed, on the failing thread. */
    public static synchronized void onUpcallFailure(Runnable r) { onFailure = r; }

    public static synchronized void upcallFailed(Throwable t) {
        if (pending == null) pending = t;
        else if (pending != t) pending.addSuppressed(t);
        if (onFailure != null) onFailure.run();
    }

    public static synchronized Throwable takePending() {
        Throwable t = pending;
        pending = null;
        return t;
    }
}
