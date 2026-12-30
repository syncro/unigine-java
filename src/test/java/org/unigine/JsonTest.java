package org.unigine;

import org.junit.jupiter.api.Test;
import org.unigine.math.*;

import static org.junit.jupiter.api.Assertions.*;

class JsonTest extends EngineTest {
    @Test void freshObjects() {
        for (int i = 0; i < 50; i++) {
            Json a = Json.create(), b = Json.create(), c = Json.create();
            a.setVec4(new Vec4f(1, 2, 3, 4));
            b.setDVec4(new Vec4d(1, 2, 3, 4));
            c.setIVec4(new Vec4i(1, 2, 3, 4));
            assertEquals(new Vec4f(1, 2, 3, 4), a.getVec4());
            assertEquals(new Vec4d(1, 2, 3, 4), b.getDVec4());
            assertEquals(new Vec4i(1, 2, 3, 4), c.getIVec4());
        }
    }
}
