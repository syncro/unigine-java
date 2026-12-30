package org.unigine;

import org.junit.jupiter.api.Test;
import org.unigine.math.*;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

/** The whole life of an application: main loop, world callbacks, worker threads, physics, exceptions, shutdown. */
class LogicTest {
    @Test void application() throws Exception {
        List<String> log = new ArrayList<>();
        Set<String> threads = ConcurrentHashMap.newKeySet();
        Set<String> counters = ConcurrentHashMap.newKeySet();
        double[] z = {0, 0, 0};
        Thread main = Thread.currentThread();

        SystemLogic system = new SystemLogic() {
            @Override public void init() { log.add("system.init"); World.loadWorld("empty_cpp"); }
            @Override public void update() { assertSame(main, Thread.currentThread()); counters.add("system.update"); }
            @Override public void postUpdate() { counters.add("system.postUpdate"); }
            @Override public void shutdown() { log.add("system.shutdown"); }
        };
        WorldLogic world = new WorldLogic() {
            Node box;
            int ticks;
            @Override public void init() {
                log.add("world.init");
                ObjectMeshDynamic o = Primitives.createBox(Vec3f.ONE);
                o.setWorldPosition(new Vec3d(0, 0, 100));
                BodyRigid body = BodyRigid.create(o);
                ShapeBox.create(body, Vec3f.ONE);
                z[0] = o.getWorldPosition().z();
                box = o;
                PlayerSpectator camera = PlayerSpectator.create();      // physics only runs with an active player
                camera.setWorldPosition(new Vec3d(0, -5, 100));
                Game.setPlayer(camera);
            }
            @Override public void update() {
                counters.add("update");
                if (ticks >= 30) { z[1] = box.getWorldPosition().z(); z[2] = ticks; Engine.get().quit(); }
            }
            @Override public void postUpdate() { counters.add("postUpdate"); }
            @Override public void updatePhysics() { counters.add("updatePhysics"); ticks++; }
            @Override public void swap() { counters.add("swap"); }
            @Override public void updateAsyncThread(int id, int size) { counters.add("async"); if (id < size) threads.add(Thread.currentThread().getName()); }
            @Override public void updateSyncThread(int id, int size) { counters.add("sync"); }
            @Override public void shutdown() { log.add("world.shutdown"); }
        };
        Node leaked;
        try (Engine engine = Engine.init(EngineTest.options())) {
            engine.main(system, world);
            leaked = NodeDummy.create();
        }
        assertEquals(List.of("system.init", "world.init", "world.shutdown", "system.shutdown"), log);
        assertEquals(Set.of("system.update", "system.postUpdate", "update", "postUpdate", "updatePhysics", "swap", "async", "sync"), counters);
        assertTrue(threads.size() > 1, "worker threads: " + threads);
        double fall = 9.8 / 2 * z[2] * (z[2] + 1) / 3600;       // physics runs at 60 Hz
        assertEquals(z[0] - fall, z[1], fall * 0.1, "free fall for " + z[2] + " ticks");
        assertNull(Engine.get());
        assertThrows(IllegalStateException.class, leaked::getName);
        assertTrue(leaked.isDeleted());
        leaked.release();
    }
}
