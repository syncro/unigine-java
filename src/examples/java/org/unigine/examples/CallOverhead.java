package org.unigine.examples;

import org.unigine.*;
import org.unigine.math.Vec3d;

import java.nio.file.Path;

/** Rough cost of a call through the bindings, headless. */
public final class CallOverhead {
    interface Body { void run(int i); }

    static void measure(String name, Body b) {
        int n = 1_000_000;
        double best = Double.MAX_VALUE;
        for (int round = 0; round < 8; round++) {
            long t = System.nanoTime();
            for (int i = 0; i < n; i++) b.run(i);
            best = Math.min(best, (System.nanoTime() - t) / (double) n);
        }
        System.out.printf("RESULT %-34s %7.1f ns%n", name, best);
    }

    static double sink;

    public static void main(String[] args) {
        try (Engine engine = Engine.init(Engine.options().headless().dataPath(Path.of(System.getProperty("unigine.data")))
                .arg("-microprofile_enabled", 0).console("config_autosave 0"))) {
            engine.iterate();
            Node node = NodeDummy.create();
            node.setName("node");
            measure("Game.getIFps()  float", i -> sink += Game.getIFps());
            measure("node.getID()  int", i -> sink += node.getID());
            measure("node.getWorldPosition()  Vec3d", i -> sink += node.getWorldPosition().x());
            measure("node.setWorldPosition(Vec3d)", i -> node.setWorldPosition(new Vec3d(i, 0, 0)));
            measure("node.getName()  String", i -> sink += node.getName().length());
            measure("node.getRootNode()  object", i -> { Node r = node.getRootNode(); r.release(); });
        }
    }
}
