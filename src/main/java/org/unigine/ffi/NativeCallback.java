package org.unigine.ffi;

import org.unigine.*;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static java.lang.foreign.ValueLayout.*;

/**
 * A {@code Unigine::CallbackBaseN} implemented in Java: {vtable, EventConnection*, id}. The vtable is built from upcall
 * stubs, one per distinct native signature. The engine owns the object and deletes it through the vtable.
 */
public final class NativeCallback {
    private static final int SLOTS = Abi.SLOT_CALLBACK_RUN_N + 1;
    private static final Map<List<MemoryLayout>, MemorySegment> VTABLES = new ConcurrentHashMap<>();
    private static final Map<Long, NativeCallback> LIVE = new ConcurrentHashMap<>();
    private static final AtomicLong IDS = new AtomicLong();

    private final EventArg[] args;
    private final Object listener;

    private NativeCallback(Object listener, EventArg[] args) {
        this.listener = listener;
        this.args = args;
    }

    /** A null listener becomes a null callback. */
    public static MemorySegment create(Object listener, EventArg... args) {
        if (listener == null) return MemorySegment.NULL;
        MemorySegment vtable = VTABLES.computeIfAbsent(Arrays.stream(args).map(EventArg::layout).toList(), NativeCallback::vtable);
        long id = IDS.incrementAndGet();
        LIVE.put(id, new NativeCallback(listener, args));
        MemorySegment o = Native.allocate(24);
        o.set(JAVA_LONG, 0, vtable.address());
        o.set(JAVA_LONG, 16, id);
        return o;
    }

    public static long id(MemorySegment callback) { return callback.reinterpret(24).get(JAVA_LONG, 16); }

    /** False once the engine has deleted the callback. */
    public static boolean isLive(long id) { return LIVE.containsKey(id); }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void run(Object[] raw) {
        try {
            NativeCallback c = LIVE.get(id((MemorySegment) raw[0]));
            if (c == null) return;
            Object[] v = new Object[c.args.length];
            for (int i = 0; i < v.length; i++) v[i] = c.args[i].decode().apply(raw[i + 1]);
            switch (v.length) {
                case 0 -> ((Runnable) c.listener).run();
                case 1 -> ((Listener1) c.listener).run(v[0]);
                case 2 -> ((Listener2) c.listener).run(v[0], v[1]);
                case 3 -> ((Listener3) c.listener).run(v[0], v[1], v[2]);
                case 4 -> ((Listener4) c.listener).run(v[0], v[1], v[2], v[3]);
                default -> ((Listener5) c.listener).run(v[0], v[1], v[2], v[3], v[4]);
            }
        } catch (Throwable t) {
            Native.upcallFailed(t);
        }
    }

    // The deleting destructor also has to clear the EventConnection back-pointer; Java never sets one.
    private static void destroy(MemorySegment self) {}
    private static void delete(MemorySegment self) {
        try {
            LIVE.remove(id(self));
            Native.deallocate(self);
        } catch (Throwable t) {
            Native.upcallFailed(t);
        }
    }
    private static int hash(MemorySegment self) { return (int) id(self); }

    private static MemorySegment vtable(List<MemoryLayout> layouts) {
        try {
            MethodHandles.Lookup l = MethodHandles.lookup();
            MethodType onSelf = MethodType.methodType(void.class, MemorySegment.class);
            MethodHandle any = l.findStatic(NativeCallback.class, "run", MethodType.methodType(void.class, Object[].class));
            MemoryLayout[] all = new MemoryLayout[layouts.size() + 1];
            all[0] = ADDRESS;
            for (int i = 1; i < all.length; i++) all[i] = layouts.get(i - 1);
            FunctionDescriptor fd = FunctionDescriptor.ofVoid(all);
            MemorySegment run = stub(any.asCollector(Object[].class, all.length).asType(fd.toMethodType()), fd);

            MemorySegment t = Arena.global().allocate(8L * (SLOTS + 2), 16);      // offset-to-top and RTTI stay zero
            FunctionDescriptor v = FunctionDescriptor.ofVoid(ADDRESS);
            set(t, 0, stub(l.findStatic(NativeCallback.class, "destroy", onSelf), v));
            set(t, 1, stub(l.findStatic(NativeCallback.class, "delete", onSelf), v));
            set(t, Abi.SLOT_CALLBACK_HASH, stub(l.findStatic(NativeCallback.class, "hash", onSelf.changeReturnType(int.class)),
                    FunctionDescriptor.of(JAVA_INT, ADDRESS)));
            MethodHandle arity = MethodHandles.dropArguments(MethodHandles.constant(int.class, layouts.size()), 0, MemorySegment.class);
            set(t, Abi.SLOT_CALLBACK_ARITY, stub(arity, FunctionDescriptor.of(JAVA_INT, ADDRESS)));
            set(t, layouts.isEmpty() ? Abi.SLOT_CALLBACK_RUN : Abi.SLOT_CALLBACK_RUN_N, run);
            return t.asSlice(16);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static void set(MemorySegment t, int slot, MemorySegment fn) { t.set(JAVA_LONG, 16 + 8L * slot, fn.address()); }

    static MemorySegment stub(MethodHandle h, FunctionDescriptor fd) { return Native.LINKER.upcallStub(h, fd, Arena.global()); }
}
