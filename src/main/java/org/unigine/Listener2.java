package org.unigine;

@FunctionalInterface
public interface Listener2<A, B> {
    void run(A a, B b);
}
