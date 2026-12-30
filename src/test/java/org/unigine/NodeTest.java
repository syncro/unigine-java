package org.unigine;

import org.junit.jupiter.api.Test;
import org.unigine.math.*;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NodeTest extends EngineTest {
    static void near(Vec3d a, Vec3d b) { assertTrue(a.distance(b) < 1e-5, a + " != " + b); }

    @Test void engineReportsItself() {
        assertTrue(EngineApi.getVersion().startsWith("2.22"));
        assertEquals("null", engine.getVideoApp());
        assertEquals(EngineApi.PRECISION.PRECISION_DOUBLE, EngineApi.getPrecision());
        assertTrue(engine.getNumArgs() > 5);
        assertSame(engine, Engine.get());
    }

    @Test void stringsAreUtf8() {
        Node n = NodeDummy.create();
        for (String s : List.of("", "box", "Привет, мир", "x".repeat(300_000))) {
            n.setName(s);
            assertEquals(s, n.getName());
        }
        assertTrue(n.getInfo() != null);      // Unigine::String by value
        assertNull(n.getParent());
    }

    @Test void runtimeTypeIsExact() {
        ObjectMeshDynamic box = Primitives.createBox(new Vec3f(1, 2, 3));
        Node viaId = Node.getNode(box.getID());
        assertEquals(ObjectMeshDynamic.class, viaId.getClass());
        assertEquals(box, viaId);
        assertEquals(Node.TYPE.OBJECT_MESH_DYNAMIC, viaId.getType());
        assertInstanceOf(LightOmni.class, Node.getNode(LightOmni.create(Vec4f.ONE, 10).getID()));
        BoundBoxf bb = box.getBoundBox();
        near(bb.size().toDouble(), new Vec3d(1, 2, 3));
        assertTrue(bb.isValid());
        BoundSphered ws = box.getWorldBoundSphere();
        assertEquals(Math.sqrt(14) / 2, ws.radius(), 0.2);
    }

    @Test void hierarchyAndVectors() {
        Node root = NodeDummy.create(), a = NodeDummy.create(), b = NodeDummy.create();
        a.setName("a"); b.setName("b");
        root.addChild(a); root.addChild(b);
        assertEquals(2, root.getNumChildren());
        assertEquals(b, root.getChild(1));
        assertEquals(root, a.getParent());
        assertEquals(b, root.findNode("b"));                 // default argument overload
        List<Node> all = new ArrayList<>();
        root.getHierarchy(all);
        assertTrue(all.containsAll(List.of(a, b)), all.toString());
        List<Node> world = new ArrayList<>();
        Node.getNodes(world);
        assertTrue(world.contains(root));
    }

    @Test void transformsAgreeWithTheEngine() {
        Node p = NodeDummy.create(), c = NodeDummy.create();
        Quat q = Quat.rotation(new Vec3f(0.3f, 1, -0.5f), 73);
        p.setWorldPosition(new Vec3d(1e7 + 0.125, -2, 3));
        p.setWorldRotation(q);
        c.setPosition(new Vec3d(4, 5, 6));
        p.addChild(c);
        Mat4d expected = Mat4d.compose(q, new Vec3d(1e7 + 0.125, -2, 3));
        near(expected.mul(new Vec3d(4, 5, 6)), c.getWorldPosition());
        assertEquals(1e7 + 0.125, p.getWorldPosition().x(), 0);          // double precision survives
        Mat4d w = p.getWorldTransform();
        near(expected.mul(new Vec3d(-1, 2, 9)), w.mul(new Vec3d(-1, 2, 9)));
        c.setTransform(Mat4d.compose(q.conjugate(), Vec3d.ZERO).mul(Mat4d.translation(new Vec3d(7, 8, 9))));
        near(new Vec3d(1e7 + 0.125, -2, 3).add(new Vec3d(7, 8, 9)), c.getWorldPosition());
        Vec3f d = p.getWorldDirection(AXIS.AXIS_Y);
        assertTrue(d.distance(q.rotate(new Vec3f(0, 1, 0))) < 1e-5);
    }

    @Test void variablesOfEveryType() {
        Node n = NodeDummy.create();
        for (Object v : List.of(42, 1L << 40, 1.5f, Math.PI, "строка", new Vec2f(1, 2), new Vec3f(1, 2, 3), new Vec4f(1, 2, 3, 4),
                new Vec2d(1, 2), new Vec3d(1, 2, 3), new Vec4d(1, 2, 3, 4), new Vec2i(1, 2), new Vec3i(1, 2, 3), new Vec4i(1, 2, 3, 4),
                Mat4f.translation(new Vec3f(1, 2, 3)), Mat4d.translation(new Vec3d(1, 2, 3)), new Quat(0, 0, 1, 0),
                UGUID.parse("92a0ee7917704584f2b913132a497d56e78094bd"))) {
            n.setVariable("v", Variable.of(v));
            assertEquals(v, n.getVariable("v").value());
        }
        assertTrue(n.hasVariable("v"));
        assertThrows(IllegalArgumentException.class, () -> Variable.of(new Object()));
    }

    @Test void smallStructsInRegisters() {
        Image img = Image.create();
        assertTrue(img.create2D(8, 4, Image.FORMAT_RGBA8));
        img.set2D(3, 2, new Pixel(10, 20, 30, 40));
        assertEquals(new Pixel(10, 20, 30, 40), img.get2D(3, 2));
        assertEquals(8, img.getWidth());
        LightOmni l = LightOmni.create(new Vec4f(0.1f, 0.2f, 0.3f, 1), 25);
        assertEquals(new Vec4f(0.1f, 0.2f, 0.3f, 1), l.getColor());
        assertEquals(25, l.getAttenuationDistance());
    }

    @Test void vectorsOfStringsAndStructs() {
        List<String> names = new ArrayList<>(List.of("stale"));
        FileSystem.getVirtualFiles(names);
        assertTrue(names.size() > 100, "files: " + names.size());
        assertTrue(names.stream().anyMatch(s -> s.endsWith("empty_cpp.world")));
        Mesh m = Mesh.create();
        m.addBoxSurface("box", new Vec3f(2, 2, 2));
        assertEquals("box", m.getSurfaceName(0));
        assertEquals(new Vec3f(1, 1, 1), m.getBoundBox().maximum());
        UGUID g = FileSystem.getGUID("empty_cpp.world");
        assertFalse(g.isEmpty());
        assertEquals(g, UGUID.parse(g.toString()));
    }

    @Test void deadObjectsAreRejected() {
        Node n = NodeDummy.create(), same = Node.getNode(n.getID());
        n.deleteLater();
        assertTrue(same.isDeleted());
        engine.iterate(); engine.iterate();
        assertThrows(IllegalStateException.class, same::getName);
        Node f = NodeDummy.create();
        f.deleteForce();
        assertThrows(IllegalStateException.class, f::getName);
        assertThrows(IllegalStateException.class, () -> NodeDummy.create().addChild(f));
        assertThrows(IllegalStateException.class, () -> Image.create().deleteLater());
    }
}
