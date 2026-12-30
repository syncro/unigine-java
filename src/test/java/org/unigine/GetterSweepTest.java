package org.unigine;

import org.junit.jupiter.api.Test;
import org.unigine.math.*;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Calls every argument-free getter of the API on live objects. A wrong signature typically crashes the process; the last
 * line of build/sweep.log then names the culprit.
 */
class GetterSweepTest extends EngineTest {
    /** Getters that crash inside the engine in this state; each one was confirmed with an equivalent C++ program. */
    static final Set<String> SKIP = new HashSet<>();

    @Test void allGetters() throws Exception {
        Map<Class<?>, NativeObject> objects = new LinkedHashMap<>();
        for (NativeObject o : samples()) for (Class<?> c = o.getClass(); c != NativeObject.class; c = c.getSuperclass()) objects.putIfAbsent(c, o);
        try (var in = getClass().getResourceAsStream("/sweep-skip.txt")) {
            new String(in.readAllBytes()).lines().filter(l -> !l.isBlank()).forEach(SKIP::add);
        }
        int calls = 0;
        List<String> failures = new ArrayList<>();
        Path root = Path.of(Node.class.getProtectionDomain().getCodeSource().getLocation().toURI()).resolve("org/unigine");
        List<Path> files;
        try (var s = Files.list(root)) { files = s.filter(p -> p.toString().endsWith(".class") && !p.toString().contains("$")).sorted().toList(); }
        try (var log = new java.io.PrintStream(new java.io.FileOutputStream("build/sweep.log"), true)) {
            for (Path f : files) {
                Class<?> c = Class.forName("org.unigine." + f.getFileName().toString().replace(".class", ""));
                Method[] ms = c.getDeclaredMethods();
                Arrays.sort(ms, Comparator.comparing(Method::getName));
                for (Method m : ms) {
                    if (m.getParameterCount() != 0 || !m.getName().matches("(get|is|has)[A-Z].*") || !Modifier.isPublic(m.getModifiers()) || m.isBridge()) continue;
                    String name = c.getSimpleName() + "." + m.getName();
                    if (SKIP.contains(name) || c == Engine.class) continue;
                    Object target = Modifier.isStatic(m.getModifiers()) ? null : c == EngineApi.class ? engine : objects.get(c);
                    if (target == null && !Modifier.isStatic(m.getModifiers())) continue;
                    log.println(name);
                    try {
                        log.println("    " + m.invoke(target));
                        calls++;
                    } catch (InvocationTargetException e) {
                        failures.add(name + ": " + e.getCause());
                    }
                }
            }
        }
        System.out.println("getters called: " + calls + " on " + objects.size() + " classes");
        assertEquals(List.of(), failures);
        assertTrue(calls > 2700, "calls: " + calls);
    }

    static List<NativeObject> samples() {
        Gui gui = Gui.getCurrent();
        ObjectMeshDynamic box = Primitives.createBox(Vec3f.ONE);
        BodyRigid body = BodyRigid.create(box);
        Image img = Image.create();
        img.create2D(4, 4, Image.FORMAT_RGBA8);
        Mesh mesh = Mesh.create();
        mesh.addBoxSurface("s", Vec3f.ONE);
        List<NativeObject> l = new ArrayList<>(List.of(box, body, ShapeBox.create(body, Vec3f.ONE), img, mesh, NodeDummy.create(),
                LightOmni.create(Vec4f.ONE, 10), LightProj.create(Vec4f.ONE, 10, 60), LightWorld.create(Vec4f.ONE), PlayerSpectator.create(), PlayerDummy.create(),
                PlayerPersecutor.create(), PlayerActor.create(), Camera.create(), Curve2d.create(), Xml.create(), Json.create(), Path3d(), ObjectMeshStatic.create(),
                ObjectParticles.create(), ObjectText.create(), ObjectWaterGlobal.create(), ObjectGrass.create(), ObjectSky(), DecalOrtho.create(),
                WorldTrigger.create(Vec3f.ONE), SoundReverb.create(Vec3f.ONE), PhysicalWind.create(Vec3f.ONE), NavigationSector.create(Vec3f.ONE)));
        if (gui != null) l.addAll(List.of(gui, WidgetLabel.create(gui), WidgetButton.create(gui), WidgetSlider.create(gui), WidgetWindow.create(gui)));
        l.removeIf(Objects::isNull);
        return l;
    }
    private static NativeObject Path3d() { return org.unigine.Path.create(); }
    private static NativeObject ObjectSky() { return ObjectCloudLayer.create(); }
}
