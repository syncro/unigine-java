package org.unigine;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LogicFailureTest {
    @Test void exceptionLeavesMain() throws Exception {
        try (Engine engine = Engine.init(EngineTest.options())) {
            Exception e = assertThrows(IllegalStateException.class, () -> engine.main(new SystemLogic() {
                int n;
                @Override public void update() throws Exception { if (++n == 5) throw new java.io.IOException("disk"); }
            }, null));
            assertEquals("disk", e.getCause().getMessage());
            assertThrows(IllegalStateException.class, () -> Engine.init(EngineTest.options()));
        }
    }
}
