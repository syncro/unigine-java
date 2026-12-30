package org.unigine;

import org.junit.jupiter.api.Test;
import org.unigine.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LifetimeTest extends EngineTest {

    /** Unigine::Memory::getLiveAllocations(). */
    static final class LiveAllocations {
        static final java.lang.invoke.MethodHandle H = org.unigine.ffi.Native.LINKER.downcallHandle(
                org.unigine.ffi.Native.symbol("_ZN7Unigine6Memory14getMemoryUsageEv"),
                java.lang.foreign.FunctionDescriptor.of(java.lang.foreign.ValueLayout.JAVA_LONG));
        static long get() { try { return (long) H.invokeExact(); } catch (Throwable t) { throw new AssertionError(t); } }
    }

    static void images(int n, boolean explicit) {
        for (int i = 0; i < n; i++) {
            Image img = Image.create();
            img.create2D(256, 256, Image.FORMAT_RGBA8);       // 256 KB on the engine heap
            if (explicit) img.release();
        }
    }

    @Test void explicitReleaseFreesNativeMemory() {
        images(10, true);
        long before = LiveAllocations.get();
        images(4000, true);                                    // 1 GB in total
        assertTrue(LiveAllocations.get() - before < 4 << 20, "leaked " + (LiveAllocations.get() - before));
    }

    @Test void garbageCollectionFreesNativeMemory() throws Exception {
        images(10, false);
        long before = LiveAllocations.get();
        images(1000, false);
        long peak = LiveAllocations.get();
        assertTrue(peak - before > 200L << 20, "nothing was allocated");
        for (int i = 0; i < 50 && LiveAllocations.get() - before > 4 << 20; i++) { System.gc(); Thread.sleep(20); engine.iterate(); }
        assertTrue(LiveAllocations.get() - before < 4 << 20, "leaked " + (LiveAllocations.get() - before));
    }

    @Test void collectedWrappersDoNotDeleteNodes() throws Exception {
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < 2000; i++) ids.add(NodeDummy.create().getID());
        for (int i = 0; i < 5; i++) { System.gc(); Thread.sleep(20); engine.iterate(); }
        for (int id : ids) assertTrue(Node.isNode(id));
    }

    @Test void repeatedCallsDoNotLeak() {
        Node n = NodeDummy.create();
        for (int warm = 0; warm < 2; warm++) calls(n, 2000);
        long before = LiveAllocations.get();
        calls(n, 50_000);
        assertTrue(LiveAllocations.get() - before < 1 << 20, "leaked " + (LiveAllocations.get() - before));
    }

    static void calls(Node n, int count) {
        List<Node> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            n.setVariable("s", Variable.of("a string longer than the inline buffer"));
            n.getVariable("s");
            n.getHierarchyPath();
            n.setWorldPosition(new Vec3d(i, 0, 0));
            out.add(n);
            n.getHierarchy(out);
            out.forEach(NativeObject::release);
            out.clear();
            if (n.isDeleted()) throw new AssertionError();
            n = Node.getNode(n.getID() );
        }
    }
}
