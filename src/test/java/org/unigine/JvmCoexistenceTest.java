package org.unigine;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** The engine shares the process with HotSpot: signal handlers and the FPU mode have to survive. */
class JvmCoexistenceTest extends EngineTest {
    static double half(double d) { return d / 2; }
    static int length(int[] a) { return a.length; }

    @Test void denormalsStillWork() {
        assertTrue(half(Double.MIN_NORMAL) > 0, "the engine left flush-to-zero enabled");
        assertTrue(Float.MIN_NORMAL / Float.parseFloat("2") > 0);
    }

    @Test void implicitNullChecksUseTheJvmHandler() {
        int[] a = new int[3];
        long sum = 0;
        for (int i = 0; i < 200_000; i++) sum += length(a);     // compiled: the null check becomes a SIGSEGV
        assertEquals(600_000, sum);
        for (int i = 0; i < 3; i++) assertThrows(NullPointerException.class, () -> length(null));
        System.gc();
    }

    @Test void stackOverflowIsStillAnError() {
        assertThrows(StackOverflowError.class, this::recurse);
    }
    private int recurse() { return recurse() + 1; }
}
