package org.unigine;

@FunctionalInterface
public interface Listener4<A, B, C, D> {
    void run(A a, B b, C c, D d);
}
