package org.unigine;

import org.unigine.ffi.Codec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;

import static java.lang.foreign.ValueLayout.JAVA_INT;

/** {@code Unigine::Image::Pixel}: a union of four ints and four floats; the image format decides which view applies. */
public record Pixel(int r, int g, int b, int a) {
    public static final Codec<Pixel> CODEC = new Codec<>(16, 16) {
        @Override public Pixel read(MemorySegment m, long o) {
            return new Pixel(m.get(JAVA_INT, o), m.get(JAVA_INT, o + 4), m.get(JAVA_INT, o + 8), m.get(JAVA_INT, o + 12));
        }
        @Override public void write(MemorySegment m, long o, Pixel v, SegmentAllocator x) {
            m.set(JAVA_INT, o, v.r); m.set(JAVA_INT, o + 4, v.g); m.set(JAVA_INT, o + 8, v.b); m.set(JAVA_INT, o + 12, v.a);
        }
    };

    public static Pixel ofFloats(float r, float g, float b, float a) {
        return new Pixel(Float.floatToRawIntBits(r), Float.floatToRawIntBits(g), Float.floatToRawIntBits(b), Float.floatToRawIntBits(a));
    }

    public float rf() { return Float.intBitsToFloat(r); }
    public float gf() { return Float.intBitsToFloat(g); }
    public float bf() { return Float.intBitsToFloat(b); }
    public float af() { return Float.intBitsToFloat(a); }
}
