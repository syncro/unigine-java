package org.unigine;

import org.unigine.ffi.*;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.util.Objects;

import static java.lang.foreign.ValueLayout.*;

/** Base of the typed engine events. */
public abstract sealed class EventBase permits Event0, Event1, Event2, Event3, Event4, Event5 {
    private static final MethodHandle APPEND = Native.link(FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
    private static final MethodHandle REMOVE = Native.link(FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS, ADDRESS));
    private static final MethodHandle SET = Native.link(FunctionDescriptor.ofVoid(ADDRESS, JAVA_BOOLEAN));
    private static final MethodHandle GET = Native.link(FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS));

    private final MemorySegment event;
    private final Object owner;      // keeps the wrapper, and so the native event, alive
    private final EventArg[] args;

    EventBase(MemorySegment event, Object owner, EventArg... args) {
        this.event = event;
        this.owner = owner;
        this.args = args;
    }

    private void check() {
        if (owner instanceof NativeObject o) o.self();
        else NativeObject.checkEngine();
    }

    final EventConnection add(Object listener) {
        check();
        MemorySegment callback = NativeCallback.create(Objects.requireNonNull(listener), args);
        try {
            MemorySegment ignored = (MemorySegment) APPEND.invokeExact(Native.slot(event, Abi.SLOT_EVENT_APPEND), event, callback);
        } catch (Throwable t) {
            throw Native.rethrow(t);
        }
        return new EventConnection(this, callback);
    }

    final void remove(MemorySegment callback) {
        try {
            boolean ignored = (boolean) REMOVE.invokeExact(Native.slot(event, Abi.SLOT_EVENT_REMOVE), event, callback);
        } catch (Throwable t) {
            throw Native.rethrow(t);
        }
    }

    public final void setEnabled(boolean enabled) {
        check();
        try {
            SET.invokeExact(Native.slot(event, Abi.SLOT_EVENT_SET_ENABLED), event, enabled);
        } catch (Throwable t) {
            throw Native.rethrow(t);
        }
    }

    public final boolean isEnabled() {
        check();
        try {
            return (boolean) GET.invokeExact(Native.slot(event, Abi.SLOT_EVENT_IS_ENABLED), event);
        } catch (Throwable t) {
            throw Native.rethrow(t);
        }
    }
}
