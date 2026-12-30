package org.unigine;

import org.unigine.ffi.EventArg;
import java.lang.foreign.MemorySegment;

/** An engine event with 1 argument(s). */
public final class Event1<A> extends EventBase {
    Event1(MemorySegment event, Object owner, EventArg... args) { super(event, owner, args); }

    public EventConnection connect(Listener1<? super A> listener) { return add(listener); }
}
