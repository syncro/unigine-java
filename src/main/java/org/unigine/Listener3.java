package org.unigine;

@FunctionalInterface
public interface Listener3<A, B, C> {
    void run(A a, B b, C c);
}
