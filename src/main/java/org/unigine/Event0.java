package org.unigine;

import java.lang.foreign.MemorySegment;

/** An engine event without arguments. */
public final class Event0 extends EventBase {
    Event0(MemorySegment event, Object owner) { super(event, owner); }

    public EventConnection connect(Runnable listener) { return add(listener); }
}
