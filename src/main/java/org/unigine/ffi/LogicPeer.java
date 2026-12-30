package org.unigine.ffi;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

import static java.lang.foreign.ValueLayout.*;

/** Builds a C++ object whose virtual functions call back into one Java object (SystemLogic, WorldLogic). */
public final class LogicPeer {
    public interface Step { void run() throws Exception; }
    public interface ThreadStep { void run(int id, int size) throws Exception; }

    private final Arena arena = Arena.ofShared();
    private final MemorySegment vtable = arena.allocate(8 * 24, 16);
    private final MemorySegment object;

    public LogicPeer(long size) {
        object = arena.allocate(size, 16);                     // two empty Vectors: all zero
        object.set(JAVA_LONG, 0, vtable.address() + 16);
        MethodHandle nop = MethodHandles.dropArguments(MethodHandles.zero(void.class), 0, MemorySegment.class);
        slot(0, nop, FunctionDescriptor.ofVoid(ADDRESS));      // owned by Java: destructors do nothing
        slot(1, nop, FunctionDescriptor.ofVoid(ADDRESS));
    }

    public MemorySegment address() { return object; }

    private void slot(int i, MethodHandle h, FunctionDescriptor fd) {
        vtable.set(JAVA_LONG, 16 + 8L * i, Native.LINKER.upcallStub(h, fd, arena).address());
    }

    public LogicPeer on(int slot, Step step) {
        slot(slot, bind("call", MethodType.methodType(int.class, Step.class, MemorySegment.class), step), FunctionDescriptor.of(JAVA_INT, ADDRESS));
        return this;
    }

    public LogicPeer on(int slot, ThreadStep step) {
        slot(slot, bind("call", MethodType.methodType(void.class, ThreadStep.class, MemorySegment.class, int.class, int.class), step),
                FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, JAVA_INT));
        return this;
    }

    private static MethodHandle bind(String name, MethodType type, Object step) {
        try {
            return MethodHandles.lookup().findStatic(LogicPeer.class, name, type).bindTo(step);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static int call(Step step, MemorySegment self) {
        try {
            step.run();
            return 1;
        } catch (Throwable t) {
            Native.upcallFailed(t);
            return 0;
        }
    }

    private static void call(ThreadStep step, MemorySegment self, int id, int size) {
        try {
            step.run(id, size);
        } catch (Throwable t) {
            Native.upcallFailed(t);
        }
    }
}
