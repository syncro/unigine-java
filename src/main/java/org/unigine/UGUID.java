package org.unigine;

import org.unigine.ffi.Codec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;

import static java.lang.foreign.ValueLayout.JAVA_INT;

/** {@code Unigine::UGUID}: 160 bits, written as 40 hex digits. */
public record UGUID(int a, int b, int c, int d, int e) {
    public static final UGUID EMPTY = new UGUID(0, 0, 0, 0, 0);

    public static final Codec<UGUID> CODEC = new Codec<>(20, 4) {
        @Override public UGUID read(MemorySegment m, long o) {
            return new UGUID(m.get(JAVA_INT, o), m.get(JAVA_INT, o + 4), m.get(JAVA_INT, o + 8), m.get(JAVA_INT, o + 12), m.get(JAVA_INT, o + 16));
        }
        @Override public void write(MemorySegment m, long o, UGUID v, SegmentAllocator x) {
            if (v == null) v = EMPTY;
            m.set(JAVA_INT, o, v.a); m.set(JAVA_INT, o + 4, v.b); m.set(JAVA_INT, o + 8, v.c); m.set(JAVA_INT, o + 12, v.d); m.set(JAVA_INT, o + 16, v.e);
        }
    };

    public static UGUID parse(String s) {
        if (s.length() != 40) throw new IllegalArgumentException("A UGUID has 40 hex digits: " + s);
        int[] v = new int[5];
        for (int i = 0; i < 5; i++) v[i] = Integer.parseUnsignedInt(s, i * 8, i * 8 + 8, 16);
        return new UGUID(v[0], v[1], v[2], v[3], v[4]);
    }

    public boolean isEmpty() { return equals(EMPTY); }

    @Override public String toString() { return String.format("%08x%08x%08x%08x%08x", a, b, c, d, e); }
}
