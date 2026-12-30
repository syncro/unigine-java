package org.unigine;

import org.unigine.ffi.*;
import org.unigine.math.*;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.lang.invoke.MethodHandle;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import static java.lang.foreign.ValueLayout.*;

/**
 * {@code Unigine::Variable}, the UnigineScript variant type. {@link #value()} is an Integer, Long, Float, Double, String,
 * UGUID or a math record. Script class instances and palettes are not representable and are rejected when read.
 */
public record Variable(Object value) {
    public static final Variable NULL = new Variable(0);

    public Variable {
        Objects.requireNonNull(value);
        if (!(value instanceof Integer || value instanceof Long || value instanceof Float || value instanceof Double
                || value instanceof String || Kind.BY_CLASS.containsKey(value.getClass())))
            throw new IllegalArgumentException("Not a Variable type: " + value.getClass().getName());
    }

    public static Variable of(Object value) { return new Variable(value); }

    public int asInt() { return ((Number) value).intValue(); }
    public long asLong() { return ((Number) value).longValue(); }
    public float asFloat() { return ((Number) value).floatValue(); }
    public double asDouble() { return ((Number) value).doubleValue(); }

    @Override public String toString() { return value.toString(); }

    /** Types passed to C++ by reference; {@code id} is the native type number. */
    private record Kind(int id, Codec<?> codec, String ctor, String getter) {
        static final Map<Class<?>, Kind> BY_CLASS = new LinkedHashMap<>();
        static final Map<Integer, Kind> BY_ID = new LinkedHashMap<>();

        static void add(int id, Class<?> type, Codec<?> codec, String arg, String getter) {
            Kind k = new Kind(id, codec, "_ZN7Unigine8VariableC1ERKNS_" + arg, "_ZNK7Unigine8Variable" + getter + "Ev");
            BY_CLASS.put(type, k);
            BY_ID.put(id, k);
        }

        static {
            add(4, Vec2f.class, Vec2f.CODEC, "4Math4vec2E", "7getVec2");
            add(5, Vec3f.class, Vec3f.CODEC, "4Math4vec3E", "7getVec3");
            add(6, Vec4f.class, Vec4f.CODEC, "4Math4vec4E", "7getVec4");
            add(7, Vec2d.class, Vec2d.CODEC, "4Math5dvec2E", "8getDVec2");
            add(8, Vec3d.class, Vec3d.CODEC, "4Math5dvec3E", "8getDVec3");
            add(9, Vec4d.class, Vec4d.CODEC, "4Math5dvec4E", "8getDVec4");
            add(10, Vec2i.class, Vec2i.CODEC, "4Math5ivec2E", "8getIVec2");
            add(11, Vec3i.class, Vec3i.CODEC, "4Math5ivec3E", "8getIVec3");
            add(12, Vec4i.class, Vec4i.CODEC, "4Math5ivec4E", "8getIVec4");
            add(13, Mat4f.class, Mat4f.CODEC, "4Math4mat4E", "7getMat4");
            add(14, Mat4d.class, Mat4d.CODEC, "4Math5dmat4E", "8getDMat4");
            add(15, Quat.class, Quat.CODEC, "4Math4quatE", "7getQuat");
            add(17, UGUID.class, UGUID.CODEC, "5UGUIDE", "7getGUID");
        }
    }

    private static final class Fn {
        static final MethodHandle INT = ctor("i", JAVA_INT), LONG = ctor("x", JAVA_LONG), FLOAT = ctor("f", JAVA_FLOAT),
                DOUBLE = ctor("d", JAVA_DOUBLE), STRING = ctor("PKc", ADDRESS);
        static final MethodHandle TYPE = getter("7getType", JAVA_INT), GET_INT = getter("6getInt", JAVA_INT), GET_LONG = getter("7getLong", JAVA_LONG),
                GET_FLOAT = getter("8getFloat", JAVA_FLOAT), GET_DOUBLE = getter("9getDouble", JAVA_DOUBLE), GET_STRING = getter("9getString", ADDRESS);
        static final MethodHandle DESTROY = Native.LINKER.downcallHandle(Native.symbol("_ZN7Unigine8VariableD1Ev"), FunctionDescriptor.ofVoid(ADDRESS));
        static final MethodHandle REF_CTOR = Native.link(FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));
        static final MethodHandle REF_GET = Native.link(FunctionDescriptor.of(ADDRESS, ADDRESS));

        static MethodHandle ctor(String arg, java.lang.foreign.MemoryLayout l) {
            return Native.LINKER.downcallHandle(Native.symbol("_ZN7Unigine8VariableC1E" + arg), FunctionDescriptor.ofVoid(ADDRESS, l));
        }
        static MethodHandle getter(String name, java.lang.foreign.MemoryLayout l) {
            return Native.LINKER.downcallHandle(Native.symbol("_ZNK7Unigine8Variable" + name + "Ev"), FunctionDescriptor.of(l, ADDRESS));
        }
    }

    public static final Codec<Variable> CODEC = new Codec<>(Abi.VARIABLE_SIZE, 16) {
        @Override public Variable read(MemorySegment m, long o) {
            MemorySegment v = m.asSlice(o, size);
            try {
                int type = (int) Fn.TYPE.invokeExact(v);
                return new Variable(switch (type) {
                    case 0 -> (Object) (int) Fn.GET_INT.invokeExact(v);
                    case 1 -> (Object) (long) Fn.GET_LONG.invokeExact(v);
                    case 2 -> (Object) (float) Fn.GET_FLOAT.invokeExact(v);
                    case 3 -> (Object) (double) Fn.GET_DOUBLE.invokeExact(v);
                    case 16 -> Native.string((MemorySegment) Fn.GET_STRING.invokeExact(v));
                    default -> {
                        Kind k = Kind.BY_ID.get(type);
                        if (k == null) throw new UnsupportedOperationException("Unigine::Variable of type " + type);
                        yield Native.deref(k.codec, (MemorySegment) Fn.REF_GET.invokeExact(Native.symbol(k.getter), v));
                    }
                });
            } catch (Throwable t) {
                throw Native.rethrow(t);
            }
        }

        // String variables own heap memory, so even read-only arguments need construct() + destroy().
        @Override public void write(MemorySegment m, long o, Variable v, SegmentAllocator a) {
            construct(m, o, v);
            if (a instanceof Scratch s) s.onClose(() -> destroy(m, o));
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        @Override public void construct(MemorySegment m, long o, Variable var) {
            MemorySegment v = m.asSlice(o, size);
            Object x = var == null ? (Object) 0 : var.value;
            try (Scratch s = Scratch.push()) {
                if (x instanceof Integer i) Fn.INT.invokeExact(v, (int) i);
                else if (x instanceof Long i) Fn.LONG.invokeExact(v, (long) i);
                else if (x instanceof Float i) Fn.FLOAT.invokeExact(v, (float) i);
                else if (x instanceof Double i) Fn.DOUBLE.invokeExact(v, (double) i);
                else if (x instanceof String i) Fn.STRING.invokeExact(v, s.utf8(i));
                else {
                    Kind k = Kind.BY_CLASS.get(x.getClass());
                    MemorySegment arg = s.in((Codec) k.codec, x);
                    Fn.REF_CTOR.invokeExact(Native.symbol(k.ctor), v, arg);
                }
            } catch (Throwable t) {
                throw Native.rethrow(t);
            }
        }

        @Override public void destroy(MemorySegment m, long o) {
            try {
                Fn.DESTROY.invokeExact(m.asSlice(o, size));
            } catch (Throwable t) {
                throw Native.rethrow(t);
            }
        }
    };
}
