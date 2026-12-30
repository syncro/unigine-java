package org.unigine;

import org.unigine.ffi.*;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static java.lang.foreign.ValueLayout.*;

/**
 * The engine instance. Everything except worker-thread callbacks has to run on the thread that called {@link #init}.
 *
 * <pre>{@code
 * try (Engine engine = Engine.init(Engine.options().dataPath(data))) {
 *     engine.main(systemLogic, worldLogic);
 * }
 * }</pre>
 */
public final class Engine extends EngineApi implements AutoCloseable {
    private static Engine instance;

    private final MemorySegment self;
    private final Set<Object> logics = new HashSet<>();      // the engine holds raw pointers to their peers

    private Engine(MemorySegment self) { this.self = self; }

    /** Command-line options; {@link #arg} accepts everything the UNIGINE executable does. */
    public static final class Options {
        private final List<String> args = new ArrayList<>();
        private String title;
        private Path appPath;

        public Options arg(String name, Object... values) {
            args.add(name);
            for (Object v : values) args.add(v.toString());
            return this;
        }
        public Options dataPath(Path p) { return arg("-data_path", p.toAbsolutePath() + "/"); }
        public Options log(Path p) { return arg("-engine_log", p.toAbsolutePath()); }
        public Options console(String command) { return arg("-console_command", command); }
        public Options windowTitle(String t) { title = t; return this; }
        /** Directory treated as the location of the executable; the library directory by default. */
        public Options appPath(Path p) { appPath = p; return this; }
        /** No window, GPU or sound. */
        public Options headless() { return arg("-video_app", "null").arg("-sound_app", "null"); }
    }

    public static Options options() { return new Options(); }

    private static final class Fn {
        static final MethodHandle INIT = Native.LINKER.downcallHandle(Native.symbol(Abi.ENGINE_INIT), FunctionDescriptor.of(ADDRESS,
                JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS));
        static final MethodHandle SHUTDOWN = Native.LINKER.downcallHandle(Native.symbol("_ZN7Unigine6Engine8shutdownEv"), FunctionDescriptor.ofVoid());
        static final MethodHandle CALL = Native.link(FunctionDescriptor.ofVoid(ADDRESS));
        static final MethodHandle MAIN = Native.link(FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        static final MethodHandle LOGIC = Native.link(FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS, ADDRESS));
    }

    /** The running engine, or null. */
    public static synchronized Engine get() { return instance; }

    public static synchronized Engine init(Options o) {
        if (instance != null) throw new IllegalStateException("The engine is already running");
        String version = getVersion();
        if (!version.startsWith(Abi.ENGINE_VERSION.substring(0, Abi.ENGINE_VERSION.lastIndexOf('.'))))
            throw new UnsatisfiedLinkError("Bindings are for UNIGINE " + Abi.ENGINE_VERSION + ", the library is " + version);
        Path app = o.appPath == null ? Native.binDirectory() : o.appPath.toAbsolutePath();
        Arena arena = Arena.global();                       // the engine keeps argv
        List<String> args = new ArrayList<>(List.of(app.resolve("java").toString()));
        args.addAll(o.args);
        MemorySegment argv = arena.allocate(ADDRESS, args.size() + 1);
        for (int i = 0; i < args.size(); i++) argv.setAtIndex(ADDRESS, i, arena.allocateFrom(args.get(i)));
        MemorySegment nil = MemorySegment.NULL, title = o.title == null ? nil : arena.allocateFrom(o.title);
        NativeObject.engineStarted();
        try {
            MemorySegment e = (MemorySegment) Fn.INIT.invokeExact(1 /* double, release */, nil, title, nil,
                    arena.allocateFrom(app + "/"), nil, nil, nil, args.size(), argv);
            Signals.restore();
            if (e.address() == 0) throw new IllegalStateException("Engine initialization failed, see the engine log");
            return instance = new Engine(e);
        } catch (Throwable t) {
            throw Native.rethrow(t);
        }
    }

    @Override MemorySegment self() {
        if (instance != this) throw new IllegalStateException("The engine has been shut down");
        return self;
    }

    /** Runs the main loop until the engine quits. Either logic may be null. */
    public void main(SystemLogic system, WorldLogic world) {
        MemorySegment me = self();
        if (system == null) system = new SystemLogic() {};      // releases collected references every frame
        logics.add(system);
        if (world != null) logics.add(world);
        MemorySegment s = system.peer().address(), w = world == null ? MemorySegment.NULL : world.peer().address(), e = MemorySegment.NULL;
        Native.onUpcallFailure(this::quit);
        try {
            Fn.MAIN.invokeExact(Native.slot(me, Abi.SLOT_Engine_main), me, s, w, e);
        } catch (Throwable t) {
            throw Native.rethrow(t);
        } finally {
            Native.onUpcallFailure(null);
        }
        rethrowPending();
    }

    /** Runs one frame. */
    public void iterate() {
        MemorySegment me = self();
        NativeObject.drainReleased();
        try {
            Fn.CALL.invokeExact(Native.slot(me, Abi.SLOT_Engine_iterate), me);
        } catch (Throwable t) {
            throw Native.rethrow(t);
        }
        rethrowPending();
    }

    private static void rethrowPending() {
        Throwable t = Native.takePending();
        if (t != null) throw t instanceof RuntimeException e ? e : new IllegalStateException("Exception in an engine callback", t);
    }

    private boolean logic(int slot, MemorySegment peer) {
        MemorySegment me = self();
        try {
            return (boolean) Fn.LOGIC.invokeExact(Native.slot(me, slot), me, peer);
        } catch (Throwable t) {
            throw Native.rethrow(t);
        }
    }

    public boolean addSystemLogic(SystemLogic l) { return logic(Abi.SLOT_Engine_addSystemLogic, l.peer().address()) && logics.add(l); }
    public boolean addWorldLogic(WorldLogic l) { return logic(Abi.SLOT_Engine_addWorldLogic, l.peer().address()) && logics.add(l); }
    public boolean removeSystemLogic(SystemLogic l) { return logic(Abi.SLOT_Engine_removeSystemLogic, l.peer().address()) && logics.remove(l); }
    public boolean removeWorldLogic(WorldLogic l) { return logic(Abi.SLOT_Engine_removeWorldLogic, l.peer().address()) && logics.remove(l); }

    /** Shuts the engine down; every engine object becomes unusable. */
    @Override public void close() {
        synchronized (Engine.class) {
            if (instance != this) return;
            NativeObject.drainReleased();
            try {
                Fn.SHUTDOWN.invokeExact();
            } catch (Throwable t) {
                throw Native.rethrow(t);
            } finally {
                instance = null;
                NativeObject.engineStopped();
            }
        }
        rethrowPending();
    }
}
