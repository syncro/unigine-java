package org.unigine;

/** An in/out argument: stands in for a C++ {@code T &}. */
public final class Ref<T> {
    public T value;

    public Ref() {}
    public Ref(T value) { this.value = value; }

    @Override public String toString() { return "Ref[" + value + "]"; }
}
