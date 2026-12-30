package org.unigine;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;

import java.nio.file.Files;
import java.nio.file.Path;

/** Starts a headless engine for the test class; Gradle gives every class its own process. */
abstract class EngineTest {
    static Engine engine;

    static Engine.Options options() throws Exception {
        Path tmp = Files.createTempDirectory("unigine-test");
        return Engine.options().headless().dataPath(Path.of(System.getProperty("unigine.data")))
                .arg("-cache_path", tmp + "/").log(tmp.resolve("log.txt"))
                .arg("-microprofile_enabled", 0).arg("-extern_plugin", "").console("config_autosave 0");
    }

    @BeforeAll static void start() throws Exception {
        engine = Engine.init(options());
        for (int i = 0; i < 3; i++) engine.iterate();
    }

    @AfterAll static void stop() { if (engine != null) engine.close(); }
}
