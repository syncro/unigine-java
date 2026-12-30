package org.unigine.ffi;

/** A C++ enum; {@link #value()} is the native value. */
public interface NativeEnum {
    int value();

    static <E extends NativeEnum> E find(E[] values, int value, String name) {
        if (value >= 0 && value < values.length && values[value].value() == value) return values[value];
        for (E e : values) if (e.value() == value) return e;
        throw new IllegalArgumentException(name + " has no constant with value " + value);
    }
}
