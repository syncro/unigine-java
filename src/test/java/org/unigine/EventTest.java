package org.unigine;

import org.junit.jupiter.api.Test;
import org.unigine.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EventTest extends EngineTest {
    @Test void instanceEvent() {
        Node n = NodeDummy.create();
        List<Node> seen = new ArrayList<>();
        EventConnection c = n.getEventTransformChanged().connect(seen::add);
        n.setWorldPosition(new Vec3d(1, 2, 3));
        engine.iterate();
        assertFalse(seen.isEmpty());
        assertEquals(n, seen.getFirst());
        assertTrue(c.isConnected());
        c.disconnect();
        assertFalse(c.isConnected());
        c.disconnect();
        seen.clear();
        n.setWorldPosition(new Vec3d(4, 5, 6));
        engine.iterate();
        assertTrue(seen.isEmpty());
    }

    @Test void staticEventWithTwoArguments() {
        List<String> log = new ArrayList<>();
        Node n = NodeDummy.create();
        n.setName("original");
        try (EventConnection c = Node.getEventNodeClone().connect((a, b) -> log.add(a.getName() + ">" + b.getClass().getSimpleName()))) {
            n.clone();
        }
        n.clone();
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.getFirst().contains("NodeDummy"));
    }

    @Test void consoleCallback() {
        List<Integer> argc = new ArrayList<>();
        Console.addCommand("java_test", "test", (n, argv) -> argc.add(n));
        Console.run("java_test a b");
        for (int i = 0; i < 3; i++) engine.iterate();
        assertEquals(List.of(3), argc);
        Console.removeCommand("java_test");
    }

    @Test void listenerExceptionReachesTheCaller() {
        Node n = NodeDummy.create();
        try (EventConnection c = Node.getEventNodeClone().connect((a, b) -> { throw new IllegalArgumentException("boom"); })) {
            n.clone();
        }
        assertEquals("boom", assertThrows(IllegalArgumentException.class, engine::iterate).getMessage());
        engine.iterate();
    }

    @Test void ownerDeletionDisconnects() {
        Node n = NodeDummy.create();
        EventConnection c = n.getEventTransformChanged().connect(x -> {});
        n.deleteForce();
        n.release();
        for (int i = 0; i < 3; i++) engine.iterate();
        c.disconnect();
    }
}
