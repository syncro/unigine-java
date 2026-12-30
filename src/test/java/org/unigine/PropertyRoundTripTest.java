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
 * For every property with a matching getter and setter: writes a changed value, reads it back, restores the original. Values
 * may be clamped or rejected by the engine, so the changed value is only counted; restoring has to succeed.
 */
class PropertyRoundTripTest extends EngineTest {
    /** Getters that crash inside the engine in this state; each one was confirmed with an equivalent C++ program. */
    static final Set<String> SKIP = new HashSet<>();

    @Test void allProperties() throws Exception {
        Map<Class<?>, NativeObject> objects = new LinkedHashMap<>();
        for (NativeObject o : GetterSweepTest.samples()) for (Class<?> c = o.getClass(); c != NativeObject.class; c = c.getSuperclass()) objects.putIfAbsent(c, o);
        try (var in = getClass().getResourceAsStream("/roundtrip-skip.txt")) {
            new String(in.readAllBytes()).lines().filter(l -> !l.isBlank()).forEach(SKIP::add);
        }
        int calls = 0, exact = 0;
        List<String> failures = new ArrayList<>();
        Path root = Path.of(Node.class.getProtectionDomain().getCodeSource().getLocation().toURI()).resolve("org/unigine");
        List<Path> files;
        try (var s = Files.list(root)) { files = s.filter(p -> p.toString().endsWith(".class") && !p.toString().contains("$")).sorted().toList(); }
        try (var log = new java.io.PrintStream(new java.io.FileOutputStream("build/roundtrip.log"), true)) {
            for (Path f : files) {
                Class<?> c = Class.forName("org.unigine." + f.getFileName().toString().replace(".class", ""));
                Method[] ms = c.getDeclaredMethods();
                Arrays.sort(ms, Comparator.comparing(Method::getName));
                for (Method set : ms) {
                    if (set.getParameterCount() != 1 || !set.getName().startsWith("set") || !Modifier.isPublic(set.getModifiers())) continue;
                    String x = set.getName().substring(3), name = c.getSimpleName() + "." + set.getName();
                    Method get = Arrays.stream(ms).filter(m -> m.getParameterCount() == 0 && m.getReturnType() == set.getParameterTypes()[0]
                            && (m.getName().equals("get" + x) || m.getName().equals("is" + x))).findFirst().orElse(null);
                    if (get == null || SKIP.contains(name) || Modifier.isStatic(get.getModifiers()) != Modifier.isStatic(set.getModifiers())) continue;
                    Object target = Modifier.isStatic(set.getModifiers()) ? null : objects.get(c);
                    if (target == null && !Modifier.isStatic(set.getModifiers())) continue;
                    log.println(name);
                    try {
                        Object old = get.invoke(target), changed = change(old);
                        if (changed == null) continue;
                        calls++;
                        set.invoke(target, changed);
                        Object now = get.invoke(target);
                        if (now.equals(changed)) exact++;
                        else log.println("    " + old + " -> " + changed + " gave " + now);
                        set.invoke(target, old);
                        if (!close(old, get.invoke(target))) failures.add(name + ": " + old + " restored as " + get.invoke(target));
                    } catch (InvocationTargetException e) {
                        failures.add(name + ": " + e.getCause());
                    }
                }
            }
        }
        System.out.println("getters called: round trips " + calls + ", exact " + exact);
        assertEquals(List.of(), failures);
        assertTrue(exact > calls / 2, exact + " of " + calls);
    }

    /** Equal up to the rounding of a normalisation or a transform decomposition. */
    static boolean close(Object a, Object b) {
        if (a.equals(b)) return true;
        if (a instanceof Number x && b instanceof Number y) return Math.abs(x.doubleValue() - y.doubleValue()) <= 2e-5;
        return a instanceof Vec3f x && b instanceof Vec3f y && x.distance(y) < 1e-6;
    }

    static Object change(Object v) {
        return switch (v) {
            case Boolean b -> !b;
            case Integer i -> i + 1;
            case Long i -> i + 1;
            case Float f -> f == 0 ? 0.5f : f * 0.75f;
            case Double f -> f == 0 ? 0.5 : f * 0.75;
            case Vec2f a -> new Vec2f(a.y() * 0.5f + 0.25f, a.x() * 0.5f + 0.125f);
            case Vec3f a -> new Vec3f(a.y() * 0.5f + 0.25f, a.z() * 0.5f + 0.125f, a.x() * 0.5f + 0.5f);
            case Vec4f a -> new Vec4f(a.y() * 0.5f + 0.25f, a.z() * 0.5f + 0.125f, a.w() * 0.5f + 0.5f, a.x() * 0.5f + 0.0625f);
            case Vec3d a -> new Vec3d(a.y() + 0.25, a.z() + 0.125, a.x() + 0.5);
            case Vec2i a -> new Vec2i(a.y() + 1, a.x() + 2);
            case String s when s.isEmpty() -> "x";
            case Enum<?> e -> e.getClass().getEnumConstants()[(e.ordinal() + 1) % e.getClass().getEnumConstants().length];
            case null, default -> null;
        };
    }
}
